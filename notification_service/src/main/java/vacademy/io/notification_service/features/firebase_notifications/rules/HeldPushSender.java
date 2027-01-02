package vacademy.io.notification_service.features.firebase_notifications.rules;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sends pushes whose waiting time is over. Several of the same kind for the same person go out as one.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HeldPushSender {

    private static final int PAGE = 500;

    private final HeldPushRepository held;
    private final PushRules rules;
    private final PushNotificationService push;
    private final ObjectMapper objectMapper;

    /** Its own thread: a long morning run must not hold up the other scheduled jobs. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "held-push");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean stopping;

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void tick() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        worker.execute(() -> {
            try {
                while (!stopping && sendDue(Instant.now()) == PAGE) {
                    // next page
                }
            } catch (Exception e) {
                log.error("Sending held pushes failed", e);
            } finally {
                running.set(false);
            }
        });
    }

    /** One page. Returns how many rows it read. */
    int sendDue(Instant now) {
        List<HeldPush> due = held.findDue(now, PageRequest.of(0, PAGE));
        List<HeldPush> same = new ArrayList<>();
        for (HeldPush h : due) {
            if (!same.isEmpty() && !sameKind(same.get(0), h)) {
                send(same, now);
                same.clear();
            }
            if (stopping) {
                return 0; // not taken yet, so the next server sends the rest
            }
            if (held.take(h.getId()) == 1) {
                same.add(h);
            }
        }
        if (!same.isEmpty()) {
            send(same, now);
        }
        return due.size();
    }

    private static boolean sameKind(HeldPush a, HeldPush b) {
        return a.getInstituteId().equals(b.getInstituteId()) && a.getUserId().equals(b.getUserId())
                && a.getUseCase().equals(b.getUseCase());
    }

    private void send(List<HeldPush> same, Instant now) {
        HeldPush last = same.get(same.size() - 1);
        try {
            if (rules.isOff(last.getInstituteId(), PushUseCase.byName(last.getUseCase()), now)) {
                return; // switched off while it waited
            }
            String body = last.getBody() == null ? "" : last.getBody();
            if (same.size() > 1) {
                body = (body + " (+" + (same.size() - 1) + " more)").trim();
            }
            push.sendNow(last.getInstituteId(), last.getUserId(), last.getTitle(), body, data(last));
        } catch (Exception e) {
            log.error("Held push for user {} failed: {}", last.getUserId(), e.getMessage());
        }
    }

    private Map<String, String> data(HeldPush h) throws JsonProcessingException {
        return h.getData() == null ? Map.of() : objectMapper.readValue(h.getData(), new TypeReference<>() {
        });
    }

    @PreDestroy
    void shutdown() {
        stopping = true;
        worker.shutdown();
    }
}
