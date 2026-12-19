package vacademy.io.admin_core_service.features.payments.job;

import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.payments.service.PhonePeActiveStatusCheck;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.common.payment.enums.PaymentGateway;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Confirms PhonePe payments whose webhook never arrived (or was not accepted).
 *
 * <p>Every 10 minutes ({@code payments.phonepe.sweep.cron}) it takes the PhonePe payment logs
 * still PAYMENT_PENDING that were created between 15 minutes and 3 days ago (newest first, at
 * most {@link #BATCH} a run) and runs {@link PhonePeActiveStatusCheck} on the order id PhonePe
 * knows each one by. Only a COMPLETED answer with the right amount, for the institute that owns
 * the log, marks it paid. Errors are logged per order; the job never throws.
 * Off with {@code payments.phonepe.sweep.enabled=false}.
 */
@Slf4j
@Component
public class PhonePePendingPaymentSweepJob {

    static final int BATCH = 200;
    static final Duration MIN_AGE = Duration.ofMinutes(15);
    static final Duration MAX_AGE = Duration.ofDays(3);
    static final Duration MAX_RUN = Duration.ofMinutes(8);

    private final PaymentLogRepository paymentLogRepository;
    private final PaymentLogService paymentLogService;
    private final PhonePeActiveStatusCheck activeStatusCheck;
    private final boolean enabled;
    private final Clock clock;

    @Autowired
    public PhonePePendingPaymentSweepJob(PaymentLogRepository paymentLogRepository,
            PaymentLogService paymentLogService,
            PhonePeActiveStatusCheck activeStatusCheck,
            @Value("${payments.phonepe.sweep.enabled:true}") boolean enabled) {
        this(paymentLogRepository, paymentLogService, activeStatusCheck, enabled, Clock.systemUTC());
    }

    PhonePePendingPaymentSweepJob(PaymentLogRepository paymentLogRepository, PaymentLogService paymentLogService,
            PhonePeActiveStatusCheck activeStatusCheck, boolean enabled, Clock clock) {
        this.paymentLogRepository = paymentLogRepository;
        this.paymentLogService = paymentLogService;
        this.activeStatusCheck = activeStatusCheck;
        this.enabled = enabled;
        this.clock = clock;
    }

    @Scheduled(cron = "${payments.phonepe.sweep.cron:0 5-59/10 * * * *}")
    @SchedulerLock(name = "PhonePePendingPaymentSweepJob", lockAtMostFor = "PT9M", lockAtLeastFor = "PT30S")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            sweep();
        } catch (Exception e) {
            log.error("PHONEPE_SWEEP failed: {}", e.getMessage(), e);
        }
    }

    /** One run. Returns {checked, marked paid, errors}. Package-visible for the test. */
    int[] sweep() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<String> ids = paymentLogRepository.findIdsByVendorAndStatusCreatedBetween(
                PaymentGateway.PHONEPE.name(), PaymentStatusEnum.PAYMENT_PENDING.name(),
                now.minus(MAX_AGE), now.minus(MIN_AGE), BATCH);
        int paid = 0;
        int errors = 0;
        int checked = 0;
        long deadline = System.nanoTime() + MAX_RUN.toNanos();
        // Several logs of one multi-package order share its order id: ask once per order.
        Set<String> seen = new LinkedHashSet<>();
        for (String id : ids) {
            if (System.nanoTime() > deadline) {
                log.warn("PHONEPE_SWEEP stopped after {} of {} logs: run time limit", checked, ids.size());
                break;
            }
            try {
                String orderId = paymentLogService.findGatewayOrderId(id);
                if (orderId == null || !seen.add(orderId)) {
                    continue;
                }
                checked++;
                PhonePeActiveStatusCheck.Result result = activeStatusCheck.check(orderId, "sweep");
                if (result != null && result.action() == PhonePeActiveStatusCheck.Action.MARKED_PAID) {
                    paid++;
                }
            } catch (Exception e) {
                errors++;
                log.error("PHONEPE_SWEEP log={} check failed: {}", id, e.getMessage(), e);
            }
        }
        if (!ids.isEmpty()) {
            log.info("PHONEPE_SWEEP checked={} marked_paid={} errors={}", checked, paid, errors);
        }
        return new int[] { checked, paid, errors };
    }
}
