package vacademy.io.admin_core_service.features.payments.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.common.payment.enums.PaymentGateway;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Asks Easebuzz about a transaction our payment log still shows as unpaid, so a payment whose
 * webhook was missed (or is not set up yet in the merchant's Easebuzz dashboard) is still
 * confirmed. Same rules as {@link CashfreeActiveStatusCheck}: only a paid answer is acted on,
 * through {@link EasebuzzPaymentVerifier#verify} (exact log match, owning institute's
 * credentials, status {@code success}, matching amount) and then
 * {@link PaymentLogService#updatePaymentLogsForWebhook}, whose PAID transition is a conditional
 * update, so a webhook, a status poll and the sweep arriving together apply it once. A failed
 * or still-open transaction is left as it is; its Easebuzz status is returned for the caller.
 *
 * <p>Runs outside any caller transaction: the gateway call holds no database connection.
 */
@Slf4j
@Service
public class EasebuzzActiveStatusCheck {

    /** One gateway read per order per this interval on a pod; the status page polls every 12 s. */
    static final long MIN_INTERVAL_MS = 10_000L;
    private static final int THROTTLE_MAX_ENTRIES = 5_000;

    public enum Action { NONE, MARKED_PAID }

    /**
     * @param paymentStatus  the log's payment_status after the check (null when no such log)
     * @param action         what the check did
     * @param easebuzzStatus the transaction status Easebuzz reported, null when it was not asked
     */
    public record Result(String paymentStatus, Action action, String easebuzzStatus) {
    }

    private final EasebuzzPaymentVerifier verifier;
    private final PaymentLogService paymentLogService;
    private final Map<String, Long> lastCheckedAt = new ConcurrentHashMap<>();
    private LongSupplier clock = System::currentTimeMillis;

    public EasebuzzActiveStatusCheck(EasebuzzPaymentVerifier verifier, PaymentLogService paymentLogService) {
        this.verifier = verifier;
        this.paymentLogService = paymentLogService;
    }

    /** For tests. */
    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Checks one order. Never throws: on any error the log is left as it was and its current
     * status is returned.
     *
     * @param orderId our payment log id, which is the Easebuzz txnid
     * @param trigger who asked ("status" for the status route, "sweep" for the job), for the log
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Result check(String orderId, String trigger) {
        String before;
        try {
            before = paymentLogService.findCurrentPaymentStatus(orderId);
        } catch (Exception e) {
            log.warn("EASEBUZZ_ACTIVE_CHECK order={} easebuzz_status=- action=none trigger={} reason=read_error {}",
                    orderId, trigger, e.getMessage());
            return new Result(null, Action.NONE, null);
        }
        if (before == null || PaymentStatusEnum.PAID.name().equals(before)) {
            log.debug("EASEBUZZ_ACTIVE_CHECK order={} skipped: status {}", orderId, before);
            return new Result(before, Action.NONE, null);
        }
        if (!claimSlot(orderId)) {
            return new Result(before, Action.NONE, null);
        }

        PaymentWebhookVerifier.Outcome outcome = verifier.verify(orderId, PaymentStatusEnum.PAID);
        String easebuzzStatus = outcome.gatewayStatus();
        if (!outcome.ok()) {
            log.info("EASEBUZZ_ACTIVE_CHECK order={} easebuzz_status={} action=none trigger={} result={}",
                    orderId, label(easebuzzStatus), trigger, outcome.result().code());
            return new Result(before, Action.NONE, easebuzzStatus);
        }

        try {
            paymentLogService.updatePaymentLogsForWebhook(orderId, PaymentGateway.EASEBUZZ.name(),
                    PaymentStatusEnum.PAID.name(), outcome.instituteId());
        } catch (Exception e) {
            log.error("EASEBUZZ_ACTIVE_CHECK order={} easebuzz_status={} action=none trigger={} reason=apply_failed {}",
                    orderId, label(easebuzzStatus), trigger, e.getMessage(), e);
            return new Result(currentStatusOr(orderId, before), Action.NONE, easebuzzStatus);
        }
        String after = currentStatusOr(orderId, before);
        Action action = PaymentStatusEnum.PAID.name().equals(after) ? Action.MARKED_PAID : Action.NONE;
        log.info("EASEBUZZ_ACTIVE_CHECK order={} easebuzz_status={} action={} trigger={} institute={}",
                orderId, label(easebuzzStatus), action.name().toLowerCase(), trigger, outcome.instituteId());
        return new Result(after, action, easebuzzStatus);
    }

    private String currentStatusOr(String orderId, String fallback) {
        try {
            String status = paymentLogService.findCurrentPaymentStatus(orderId);
            return status != null ? status : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** False when this order was asked about less than {@link #MIN_INTERVAL_MS} ago on this pod. */
    boolean claimSlot(String orderId) {
        long now = clock.getAsLong();
        if (lastCheckedAt.size() > THROTTLE_MAX_ENTRIES) {
            for (Iterator<Map.Entry<String, Long>> it = lastCheckedAt.entrySet().iterator(); it.hasNext();) {
                if (now - it.next().getValue() >= MIN_INTERVAL_MS) {
                    it.remove();
                }
            }
        }
        boolean[] claimed = {false};
        lastCheckedAt.compute(orderId, (id, last) -> {
            if (last == null || now - last >= MIN_INTERVAL_MS) {
                claimed[0] = true;
                return now;
            }
            return last;
        });
        return claimed[0];
    }

    private static String label(String status) {
        return StringUtils.hasText(status) ? status : "-";
    }
}
