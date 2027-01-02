package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vacademy.io.common.tracing.MdcTaskDecorator;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs the checks of {@link StartRegistrationRule} in log mode, on two threads of its own, after
 * the transaction that created the registration has committed. The request waits for nothing: a
 * check that finds the queue full is dropped, and {@code TEST_START_CHECKS_DROPPED count=<n>} says
 * how many were, at most once a minute.
 */
@Slf4j
class StartRegistrationChecker {

    private final ThreadPoolExecutor threads;
    private final long lineEveryMs;
    private final AtomicLong dropped = new AtomicLong();

    StartRegistrationChecker() {
        this(1_000, 60_000);
    }

    StartRegistrationChecker(int queued, long lineEveryMs) {
        this.threads = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queued), task -> {
            Thread thread = new Thread(task, "start-registration-check");
            thread.setDaemon(true);
            return thread;
        });
        // Started here, so that no request starts one of these two.
        this.threads.prestartAllCoreThreads();
        this.lineEveryMs = lineEveryMs;
    }

    /**
     * Hands the check over when the running transaction has committed, at once without one, never
     * after a rollback. Nothing thrown while it is handed over reaches the request: Spring keeps
     * what {@code afterCompletion} throws.
     */
    void afterCommit(Runnable check) {
        Runnable handed = MdcTaskDecorator.wrap(check);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            hand(handed);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    hand(handed);
                }
            }
        });
    }

    private void hand(Runnable check) {
        try {
            threads.execute(check);
        } catch (RejectedExecutionException e) {
            if (dropped.getAndIncrement() == 0) {
                CompletableFuture.delayedExecutor(lineEveryMs, TimeUnit.MILLISECONDS).execute(this::sayDropped);
            }
        }
    }

    private void sayDropped() {
        long count = dropped.getAndSet(0);
        if (count > 0) {
            log.warn("TEST_START_CHECKS_DROPPED count={} mode=log", count);
        }
    }

    /** What is queued may still be checked for three seconds; the rest counts as dropped. */
    void stop() {
        threads.shutdown();
        try {
            threads.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        dropped.addAndGet(threads.shutdownNow().size());
        sayDropped();
    }
}
