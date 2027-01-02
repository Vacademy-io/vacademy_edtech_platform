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
 * Asks PhonePe about an order our payment logs still show as unpaid, so a payment whose webhook
 * was missed, not yet delivered, or not accepted is still confirmed. The PhonePe counterpart of
 * {@link CashfreeActiveStatusCheck}.
 *
 * <p>Only a PAID answer is acted on, and only through the path an enforced webhook takes:
 * {@link PaymentWebhookVerifier#verifyPhonePe} finds the order's logs by exact match, takes the
 * institute from server-side records (never from the request), asks PhonePe's status API with
 * that institute's credentials and requires state COMPLETED and a matching amount; then
 * {@link PaymentLogService#updatePaymentLogsForWebhook} applies PAID exactly as the webhook
 * does. The PAID transition is a conditional update, so a webhook, a status poll and the sweep
 * arriving together apply it once.
 *
 * <p>Runs outside any caller transaction: the gateway call holds no database connection.
 */
@Slf4j
@Service
public class PhonePeActiveStatusCheck {

    /** One gateway read per order per this interval on a pod. */
    static final long MIN_INTERVAL_MS = 10_000L;
    private static final int THROTTLE_MAX_ENTRIES = 5_000;

    public enum Action { NONE, MARKED_PAID }

    /**
     * @param paymentStatus the logs' payment_status after the check (null when no such order)
     * @param action        what the check did
     * @param phonePeState  the state PhonePe reported, null when it was not asked or could not answer
     */
    public record Result(String paymentStatus, Action action, String phonePeState) {
    }

    private final PaymentWebhookVerifier webhookVerifier;
    private final PaymentLogService paymentLogService;
    private final Map<String, Long> lastCheckedAt = new ConcurrentHashMap<>();
    private LongSupplier clock = System::currentTimeMillis;

    public PhonePeActiveStatusCheck(PaymentWebhookVerifier webhookVerifier, PaymentLogService paymentLogService) {
        this.webhookVerifier = webhookVerifier;
        this.paymentLogService = paymentLogService;
    }

    /** For tests. */
    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Checks one order. Never throws: on any error the logs are left as they were.
     *
     * @param merchantOrderId the order id PhonePe knows (payment log id or the stored order id)
     * @param trigger         who asked ("status" for the status route, "sweep" for the job)
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Result check(String merchantOrderId, String trigger) {
        String vendor = PaymentGateway.PHONEPE.name();
        String before;
        try {
            before = paymentLogService.findCurrentPaymentStatusForOrder(merchantOrderId, vendor);
        } catch (Exception e) {
            log.warn("PHONEPE_ACTIVE_CHECK order={} phonepe_state=- action=none trigger={} reason=read_error {}",
                    merchantOrderId, trigger, e.getMessage());
            return new Result(null, Action.NONE, null);
        }
        if (before == null || PaymentStatusEnum.PAID.name().equals(before)) {
            return new Result(before, Action.NONE, null);
        }
        if (!claimSlot(merchantOrderId)) {
            return new Result(before, Action.NONE, null);
        }

        PaymentWebhookVerifier.Outcome outcome = webhookVerifier.verifyPhonePe(merchantOrderId, PaymentStatusEnum.PAID);
        String state = outcome.gatewayStatus();
        if (!outcome.ok()) {
            log.info("PHONEPE_ACTIVE_CHECK order={} phonepe_state={} action=none trigger={} result={}",
                    merchantOrderId, label(state), trigger, outcome.result().code());
            return new Result(before, Action.NONE, state);
        }

        try {
            paymentLogService.updatePaymentLogsForWebhook(merchantOrderId, vendor, PaymentStatusEnum.PAID.name(),
                    outcome.instituteId());
        } catch (Exception e) {
            log.error("PHONEPE_ACTIVE_CHECK order={} phonepe_state={} action=none trigger={} reason=apply_failed {}",
                    merchantOrderId, label(state), trigger, e.getMessage(), e);
            return new Result(currentStatusOr(merchantOrderId, before), Action.NONE, state);
        }
        String after = currentStatusOr(merchantOrderId, before);
        Action action = PaymentStatusEnum.PAID.name().equals(after) ? Action.MARKED_PAID : Action.NONE;
        log.info("PHONEPE_ACTIVE_CHECK order={} phonepe_state={} action={} trigger={} institute={}",
                merchantOrderId, label(state), action.name().toLowerCase(), trigger, outcome.instituteId());
        return new Result(after, action, state);
    }

    private String currentStatusOr(String merchantOrderId, String fallback) {
        try {
            String status = paymentLogService.findCurrentPaymentStatusForOrder(merchantOrderId,
                    PaymentGateway.PHONEPE.name());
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
