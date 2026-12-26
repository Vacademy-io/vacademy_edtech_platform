package vacademy.io.admin_core_service.features.payments.job;

import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.payments.service.EasebuzzActiveStatusCheck;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.common.payment.enums.PaymentGateway;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Confirms Easebuzz payments whose webhook never arrived.
 *
 * <p>Every 10 minutes ({@code payments.easebuzz.sweep.cron}) it takes the Easebuzz payment logs
 * still PAYMENT_PENDING that were created between 15 minutes and 3 days ago (newest first, at
 * most {@link #BATCH} a run) and runs {@link EasebuzzActiveStatusCheck} on each: Easebuzz is asked
 * about the transaction and, only when it reports it successful with the right amount, the webhook's
 * PAID path is applied. The institute (and so the credentials) comes from the log's own records
 * (its plan's enrolment invite, the admin invoice it pays, or the institute stored with the
 * payment request), never from the request.
 *
 * <p>ShedLock runs it on one pod per tick. Even if two pods ran it, the PAID transition is a
 * conditional update, so a payment is applied once. Errors are logged per order; the job never
 * throws. Off with {@code payments.easebuzz.sweep.enabled=false}.
 */
@Slf4j
@Component
public class EasebuzzPendingPaymentSweepJob {

    static final int BATCH = 200;
    /** A younger order is left to the webhook and the learner's own status page. */
    static final Duration MIN_AGE = Duration.ofMinutes(15);
    /** An older order is a case for a person (Easebuzz access keys expire well before this). */
    static final Duration MAX_AGE = Duration.ofDays(3);
    /** A run stops taking new orders after this, inside the 9-minute lock; the rest wait a tick. */
    static final Duration MAX_RUN = Duration.ofMinutes(8);

    private final PaymentLogRepository paymentLogRepository;
    private final EasebuzzActiveStatusCheck activeStatusCheck;
    private final boolean enabled;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public EasebuzzPendingPaymentSweepJob(PaymentLogRepository paymentLogRepository,
            EasebuzzActiveStatusCheck activeStatusCheck,
            @Value("${payments.easebuzz.sweep.enabled:true}") boolean enabled) {
        this(paymentLogRepository, activeStatusCheck, enabled, Clock.systemUTC());
    }

    EasebuzzPendingPaymentSweepJob(PaymentLogRepository paymentLogRepository,
            EasebuzzActiveStatusCheck activeStatusCheck, boolean enabled, Clock clock) {
        this.paymentLogRepository = paymentLogRepository;
        this.activeStatusCheck = activeStatusCheck;
        this.enabled = enabled;
        this.clock = clock;
    }

    @Scheduled(cron = "${payments.easebuzz.sweep.cron:0 */10 * * * *}")
    @SchedulerLock(name = "EasebuzzPendingPaymentSweepJob", lockAtMostFor = "PT9M", lockAtLeastFor = "PT30S")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            sweep();
        } catch (Exception e) {
            log.error("EASEBUZZ_SWEEP failed: {}", e.getMessage(), e);
        }
    }

    /** One run. Returns {checked, marked paid, errors}. Package-visible for the test. */
    int[] sweep() {
        // created_at is stored in UTC (the service JVM runs in UTC).
        LocalDateTime now = LocalDateTime.now(clock);
        List<String> ids = paymentLogRepository.findIdsByVendorAndStatusCreatedBetween(
                PaymentGateway.EASEBUZZ.name(), PaymentStatusEnum.PAYMENT_PENDING.name(),
                now.minus(MAX_AGE), now.minus(MIN_AGE), BATCH);
        int paid = 0;
        int errors = 0;
        int checked = 0;
        long deadline = System.nanoTime() + MAX_RUN.toNanos();
        for (String id : ids) {
            if (System.nanoTime() > deadline) {
                log.warn("EASEBUZZ_SWEEP stopped after {} of {} orders: run time limit", checked, ids.size());
                break;
            }
            checked++;
            try {
                EasebuzzActiveStatusCheck.Result result = activeStatusCheck.check(id, "sweep");
                if (result != null && result.action() == EasebuzzActiveStatusCheck.Action.MARKED_PAID) {
                    paid++;
                }
            } catch (Exception e) {
                errors++;
                log.error("EASEBUZZ_SWEEP order={} check failed: {}", id, e.getMessage(), e);
            }
        }
        if (!ids.isEmpty()) {
            log.info("EASEBUZZ_SWEEP checked={} marked_paid={} errors={}", checked, paid, errors);
        }
        return new int[] { checked, paid, errors };
    }
}
