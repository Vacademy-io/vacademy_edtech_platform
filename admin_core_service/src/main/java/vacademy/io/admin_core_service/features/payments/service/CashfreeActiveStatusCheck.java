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
 * Asks Cashfree about an order our payment log still shows as unpaid, so a payment whose
 * webhook was missed (or not yet delivered) is still confirmed.
 *
 * <p>Only a PAID answer is acted on, and only through the path an enforced webhook takes:
 * {@link PaymentWebhookVerifier#verifyCashfree} finds the order's logs by exact match, takes
 * the institute from server-side records, reads the order back with that institute's
 * credentials and requires {@code order_status=PAID} and a matching amount; then
 * {@link PaymentLogService#updatePaymentLogsForWebhook} applies PAID exactly as the webhook
 * does (status, enrolment, invoice, ledger credit, notifications). Failed, expired or
 * still-active orders are left as they are; the webhook stays the only path that marks a
 * payment failed.
 *
 * <p>Exactly once: the PAID transition in {@code updatePaymentLogsForWebhook} is the
 * conditional {@code UPDATE ... WHERE payment_status <> 'PAID'} ({@code markPaidIfNotAlready});
 * of a webhook, a status poll and the sweep arriving together, only the one whose update
 * changes the row runs the side effects, the others skip them. If the side effects fail, the
 * whole transition rolls back and the log stays unpaid for the next attempt.
 *
 * <p>Runs outside any caller transaction: the gateway call holds no database connection, and
 * the update commits (or rolls back) on its own.
 */
@Slf4j
@Service
public class CashfreeActiveStatusCheck {

    /** One gateway read per order per this interval on a pod; the status page polls every 12 s. */
    static final long MIN_INTERVAL_MS = 10_000L;
    private static final int THROTTLE_MAX_ENTRIES = 5_000;

    public enum Action { NONE, MARKED_PAID }

    /**
     * @param paymentStatus  the log's payment_status after the check (null when no such log)
     * @param action         what the check did
     * @param cashfreeStatus the order status Cashfree reported, null when it was not asked
     */
    public record Result(String paymentStatus, Action action, String cashfreeStatus) {
    }

    private final PaymentWebhookVerifier webhookVerifier;
    private final PaymentLogService paymentLogService;
    private final Map<String, Long> lastCheckedAt = new ConcurrentHashMap<>();
    private LongSupplier clock = System::currentTimeMillis;

    public CashfreeActiveStatusCheck(PaymentWebhookVerifier webhookVerifier, PaymentLogService paymentLogService) {
        this.webhookVerifier = webhookVerifier;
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
     * @param orderId our payment log id, which is the Cashfree order_id
     * @param trigger who asked ("status" for the status route, "sweep" for the job), for the log
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Result check(String orderId, String trigger) {
        String before;
        try {
            before = paymentLogService.findCurrentPaymentStatus(orderId);
        } catch (Exception e) {
            log.warn("CASHFREE_ACTIVE_CHECK order={} cashfree_status=- action=none trigger={} reason=read_error {}",
                    orderId, trigger, e.getMessage());
            return new Result(null, Action.NONE, null);
        }
        if (before == null || PaymentStatusEnum.PAID.name().equals(before)) {
            log.debug("CASHFREE_ACTIVE_CHECK order={} skipped: status {}", orderId, before);
            return new Result(before, Action.NONE, null);
        }
        if (!claimSlot(orderId)) {
            return new Result(before, Action.NONE, null);
        }

        PaymentWebhookVerifier.Outcome outcome = webhookVerifier.verifyCashfree(orderId, PaymentStatusEnum.PAID);
        String cashfreeStatus = outcome.gatewayStatus();
        if (!outcome.ok()) {
            log.info("CASHFREE_ACTIVE_CHECK order={} cashfree_status={} action=none trigger={} result={}",
                    orderId, label(cashfreeStatus), trigger, outcome.result().code());
            return new Result(before, Action.NONE, cashfreeStatus);
        }

        try {
            paymentLogService.updatePaymentLogsForWebhook(orderId, PaymentGateway.CASHFREE.name(),
                    PaymentStatusEnum.PAID.name(), outcome.instituteId());
        } catch (Exception e) {
            log.error("CASHFREE_ACTIVE_CHECK order={} cashfree_status={} action=none trigger={} reason=apply_failed {}",
                    orderId, label(cashfreeStatus), trigger, e.getMessage(), e);
            return new Result(currentStatusOr(orderId, before), Action.NONE, cashfreeStatus);
        }
        String after = currentStatusOr(orderId, before);
        Action action = PaymentStatusEnum.PAID.name().equals(after) ? Action.MARKED_PAID : Action.NONE;
        log.info("CASHFREE_ACTIVE_CHECK order={} cashfree_status={} action={} trigger={} institute={}",
                orderId, label(cashfreeStatus), action.name().toLowerCase(), trigger, outcome.instituteId());
        return new Result(after, action, cashfreeStatus);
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
