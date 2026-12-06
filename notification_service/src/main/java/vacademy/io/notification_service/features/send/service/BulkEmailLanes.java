package vacademy.io.notification_service.features.send.service;

import com.google.common.util.concurrent.RateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lanes for paced email batches.
 *
 * <p>Two kinds of paced email are kept apart, so one never slows the other:
 * <ul>
 *   <li><b>Blasts</b> ({@link #BLAST_SOURCES}: an admin emailing many learners or leads at once). An
 *   institute may send up to {@code per-minute} of them, and all institutes together share one platform
 *   budget ({@code global-per-minute}), kept well under the email provider's own limit so that OTP,
 *   enrollment and workflow mail always has room. When more institutes are sending than that budget
 *   covers, each gets an equal share: an institute takes one turn at a time on the shared budget, however
 *   many batches it has running.</li>
 *   <li><b>Everything else that is paced</b> (workflow mail). Its own per-institute budget, outside the
 *   blast budget, so an institute's own blast never holds back its workflow mail.</li>
 * </ul>
 * System mail (OTP, enrollment, live class) never comes here at all.
 *
 * <p>Batches wait in one lane per institute and source, run a few at a time. Inside a lane the waiting
 * batches are taken in turns by send ({@code groupId}): a send split into many parts does not make a
 * smaller send queued after it wait for all of them.
 *
 * <p>Limits apply per pod. With more than one replica the effective rates are multiplied.
 */
@Component
public class BulkEmailLanes {

    /** Admin blasts. They share the platform budget; anything else paced (workflow) does not. */
    static final Set<String> BLAST_SOURCES = Set.of("STUDENT_MANAGEMENT_BULK_EMAIL", "AUDIENCE");

    private final double perInstitutePerSecond;
    private final int workersPerSource;
    private final RateLimiter blastBudget;
    private final Map<String, Lane> lanes = new ConcurrentHashMap<>();
    private final Map<String, RateLimiter> limiters = new ConcurrentHashMap<>();
    private final Map<String, Object> instituteTurns = new ConcurrentHashMap<>();
    private final Set<String> pendingBatchIds = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "bulk-email-lane");
        thread.setDaemon(true);
        return thread;
    });

    public BulkEmailLanes(
            @Value("${notification.bulk-email.per-minute:500}") int perMinute,
            @Value("${notification.bulk-email.global-per-minute:2000}") int globalPerMinute,
            @Value("${notification.bulk-email.batches-per-source:3}") int workersPerSource) {
        this.perInstitutePerSecond = Math.max(1, perMinute) / 60.0;
        this.blastBudget = RateLimiter.create(Math.max(1, globalPerMinute) / 60.0);
        this.workersPerSource = Math.max(1, workersPerSource);
    }

    /** True for an admin blast, which shares the platform budget. */
    public static boolean isBlast(String source) {
        return source != null && BLAST_SOURCES.contains(source);
    }

    /**
     * Queues a batch. {@code groupId} ties the parts of one send together (null = the batch is a send
     * on its own). Returns false if this pod already holds that batch.
     */
    public boolean submit(String instituteId, String source, String groupId, String batchId, Runnable task) {
        if (!pendingBatchIds.add(batchId)) {
            return false;
        }
        String group = groupId != null && !groupId.isBlank() ? groupId : batchId;
        lanes.computeIfAbsent(key(instituteId) + "|" + key(source), k -> new Lane()).add(group, () -> {
            try {
                task.run();
            } finally {
                pendingBatchIds.remove(batchId);
            }
        });
        return true;
    }

    /** True while this pod has the batch queued or running. */
    public boolean isPending(String batchId) {
        return pendingBatchIds.contains(batchId);
    }

    /**
     * Blocks until this many more emails may go out. A blast waits for its institute's budget and then
     * for a turn on the platform budget; workflow mail only for its own institute budget.
     */
    public void acquire(String instituteId, String source, int emails) {
        if (emails <= 0) {
            return;
        }
        if (!isBlast(source)) {
            limiter(key(instituteId) + "|" + key(source)).acquire(emails);
            return;
        }
        // One thread per institute at a time on the shared budget, so an institute running three
        // batches is not served three times as often as one running a single batch.
        synchronized (instituteTurns.computeIfAbsent(key(instituteId), k -> new Object())) {
            limiter(key(instituteId) + "|BLAST").acquire(emails);
            blastBudget.acquire(emails);
        }
    }

    private RateLimiter limiter(String limiterKey) {
        return limiters.computeIfAbsent(limiterKey, k -> RateLimiter.create(perInstitutePerSecond));
    }

    private static String key(String value) {
        return value == null ? "" : value;
    }

    /**
     * Waiting batches of one institute and source, at most {@link #workersPerSource} running. When a
     * slot frees up, the next batch comes from the send that has waited longest for a turn, and that
     * send then goes to the back of the line.
     */
    private final class Lane {
        private final LinkedHashMap<String, ArrayDeque<Runnable>> waiting = new LinkedHashMap<>();
        private int running;

        synchronized void add(String group, Runnable task) {
            waiting.computeIfAbsent(group, g -> new ArrayDeque<>()).add(task);
            dispatch();
        }

        private synchronized void finished() {
            running--;
            dispatch();
        }

        private void dispatch() {
            while (running < workersPerSource && !waiting.isEmpty()) {
                Iterator<Map.Entry<String, ArrayDeque<Runnable>>> first = waiting.entrySet().iterator();
                Map.Entry<String, ArrayDeque<Runnable>> turn = first.next();
                Runnable next = turn.getValue().poll();
                first.remove();
                if (!turn.getValue().isEmpty()) {
                    waiting.put(turn.getKey(), turn.getValue());
                }
                running++;
                workers.execute(() -> {
                    try {
                        next.run();
                    } finally {
                        finished();
                    }
                });
            }
        }
    }
}
