package vacademy.io.auth_service.feature.login_link.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.login_link.repository.LearnerLoginCodeRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Removes learner login codes some days after they expired. Every message with a learner link makes
 * a code per recipient, so the table would only grow.
 *
 * <p>Runs on its own thread: Spring's @Scheduled is not enabled in this service, and enabling it
 * would also start its other, currently idle, jobs. Safe to run on several pods at once.
 */
@Slf4j
@Component
public class LoginCodeCleanup {

    static final int BATCH = 5000;

    private final LearnerLoginCodeRepository repository;
    private final int keepDays;
    private ScheduledExecutorService executor;

    /** @param keepDays days an expired code is kept (to look into a complaint); below 0 = never delete */
    public LoginCodeCleanup(LearnerLoginCodeRepository repository,
                            @Value("${login-links.codes.keep-expired-days:7}") int keepDays) {
        this.repository = repository;
        this.keepDays = keepDays;
    }

    @PostConstruct
    void start() {
        if (keepDays < 0) return;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "login-code-cleanup");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::run, 15, 12 * 60, TimeUnit.MINUTES);
    }

    @PreDestroy
    void stop() {
        if (executor != null) executor.shutdownNow();
    }

    /** Never throws: a scheduled task that does is not run again. */
    int run() {
        int total = 0;
        try {
            Instant before = Instant.now().minus(Duration.ofDays(keepDays));
            int deleted;
            do {
                deleted = repository.deleteExpiredBefore(before, BATCH);
                total += deleted;
            } while (deleted == BATCH && !Thread.currentThread().isInterrupted());
            log.info("login-code: removed {} expired codes", total);
        } catch (RuntimeException e) {
            log.warn("login-code: cleanup stopped after {} codes: {}", total, e.getClass().getSimpleName());
        }
        return total;
    }
}
