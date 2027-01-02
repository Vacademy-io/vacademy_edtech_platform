package vacademy.io.admin_core_service.features.payments.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.service.InstitutePaymentGatewayMappingService;
import vacademy.io.admin_core_service.features.payments.manager.EasebuzzPaymentManager;
import vacademy.io.admin_core_service.features.payments.service.PaymentWebhookVerifier.Outcome;
import vacademy.io.admin_core_service.features.payments.service.PaymentWebhookVerifier.Result;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService.WebhookOrderMatch;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Confirms an Easebuzz payment claim with Easebuzz before a payment log changes status, the
 * way {@link PaymentWebhookVerifier} does for Cashfree and PhonePe.
 *
 * <p>The logs are found by an exact match of the transaction id for this gateway; the
 * institute is the one that owns those logs (never one named in the request); the
 * transaction is read back with that institute's credentials (Transaction API v2.1). A paid
 * claim needs status {@code success} and a matching amount; a failed claim needs one of
 * Easebuzz's failed statuses.
 */
@Slf4j
@Component
public class EasebuzzPaymentVerifier {

    /** Easebuzz statuses after which the transaction can no longer succeed. */
    static final Set<String> FAILED_STATUSES = Set.of("failure", "failed", "usercancelled", "dropped", "bounced");

    private final PaymentLogService paymentLogService;
    private final InstitutePaymentGatewayMappingService gatewayMappingService;
    private final EasebuzzPaymentManager easebuzzPaymentManager;

    public EasebuzzPaymentVerifier(PaymentLogService paymentLogService,
            InstitutePaymentGatewayMappingService gatewayMappingService,
            EasebuzzPaymentManager easebuzzPaymentManager) {
        this.paymentLogService = paymentLogService;
        this.gatewayMappingService = gatewayMappingService;
        this.easebuzzPaymentManager = easebuzzPaymentManager;
    }

    public static boolean isSuccess(String status) {
        return status != null && "success".equals(status.trim().toLowerCase(Locale.ROOT));
    }

    public static boolean isFailed(String status) {
        return status != null && FAILED_STATUSES.contains(status.trim().toLowerCase(Locale.ROOT));
    }

    /** Verifies a PAID or FAILED claim for {@code txnId}. Never throws. */
    public Outcome verify(String txnId, PaymentStatusEnum claimed) {
        try {
            WebhookOrderMatch match = paymentLogService.matchWebhookOrder(txnId, EasebuzzPaymentManager.VENDOR);
            if (match.logIds().isEmpty()) {
                return new Outcome(Result.LOG_NOT_FOUND, null, null);
            }
            Set<String> institutes = match.instituteIds();
            String instituteId = institutes != null && institutes.size() == 1 ? institutes.iterator().next() : null;
            if (!StringUtils.hasText(instituteId)) {
                return new Outcome(Result.INSTITUTE_UNRESOLVED, null, null);
            }
            EasebuzzPaymentManager.EasebuzzTransaction transaction;
            try {
                Map<String, Object> data = gatewayMappingService
                        .findInstitutePaymentGatewaySpecifData(EasebuzzPaymentManager.VENDOR, instituteId);
                transaction = easebuzzPaymentManager.fetchTransaction(txnId, data);
            } catch (Exception e) {
                log.warn("WEBHOOK_VERIFY vendor=EASEBUZZ orderId={} could not read the transaction: {}", txnId,
                        e.getMessage());
                return new Outcome(Result.FETCH_ERROR, instituteId, null);
            }
            String status = transaction.status();
            if (claimed == PaymentStatusEnum.PAID) {
                if (!isSuccess(status)) {
                    return new Outcome(Result.STATUS_MISMATCH, instituteId, status);
                }
                if (!PaymentWebhookVerifier.amountMatches(transaction.amount(), match)) {
                    return new Outcome(Result.AMOUNT_MISMATCH, instituteId, status);
                }
                return new Outcome(Result.OK, instituteId, status);
            }
            return new Outcome(isFailed(status) ? Result.OK : Result.STATUS_MISMATCH, instituteId, status);
        } catch (Exception e) {
            log.warn("WEBHOOK_VERIFY vendor=EASEBUZZ orderId={} verification error: {}", txnId, e.getMessage());
            return new Outcome(Result.FETCH_ERROR, null, null);
        }
    }
}
