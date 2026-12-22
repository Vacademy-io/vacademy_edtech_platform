package vacademy.io.admin_core_service.features.payments.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.service.InstitutePaymentGatewayMappingService;
import vacademy.io.admin_core_service.features.payments.enums.WebHookStatus;
import vacademy.io.admin_core_service.features.payments.manager.EasebuzzPaymentManager;
import vacademy.io.admin_core_service.features.payments.util.WebHookErrorUtils;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.common.payment.enums.PaymentGateway;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Easebuzz callbacks: the transaction webhook and the browser's return from the payment page.
 *
 * <p>Webhook ({@code POST /payments/webhook/callback/easebuzz}, form-urlencoded, set once in
 * the merchant's Easebuzz dashboard): the form is stored as JSON, {@code txnid} is our order
 * id, and the claimed status is applied only after {@link EasebuzzPaymentVerifier} has read
 * the transaction back from Easebuzz with the owning institute's credentials. Easebuzz
 * retries a non-200 answer every 30 minutes, five times, then blocks the webhook, so anything
 * that is not ours or cannot change is answered 200.
 *
 * <p>Return ({@code /payments/webhook/callback/easebuzz/return}, the {@code surl}/{@code furl}
 * of every payment): changes nothing; it only sends the browser on to the learner's
 * payment-result page, which asks for the status.
 */
@Slf4j
@Service
public class EasebuzzWebHookService {

    @Autowired
    private WebHookService webHookService;

    @Autowired
    private PaymentLogService paymentLogService;

    @Autowired
    private EasebuzzPaymentVerifier verifier;

    @Autowired
    private PaymentWebhookVerifier webhookVerifier;

    @Autowired
    private InstitutePaymentGatewayMappingService gatewayMappingService;

    @Autowired
    private EasebuzzPaymentManager easebuzzPaymentManager;

    @Autowired
    private ObjectMapper objectMapper;

    public ResponseEntity<String> processWebHook(Map<String, String> form) {
        String webhookId = null;
        try {
            String payload = objectMapper.writeValueAsString(form == null ? Map.of() : form);
            webhookId = webHookService.saveWebhook(PaymentGateway.EASEBUZZ.name(), payload, null);
            return process(webhookId, payload, form == null ? Map.of() : form);
        } catch (Exception e) {
            String detailedMessage = WebHookErrorUtils.describeException(e);
            log.error("Error processing Easebuzz webhook: {}", detailedMessage, e);
            if (webhookId != null) {
                webHookService.updateWebHookStatus(webhookId, WebHookStatus.FAILED, detailedMessage);
            }
            return ResponseEntity.status(500).body("Error processing webhook");
        }
    }

    /** Re-runs a stored Easebuzz webhook by id; the transaction is read back as on live delivery. */
    public ResponseEntity<String> reprocessWebhook(String webhookId) {
        var webhookOpt = webHookService.findById(webhookId);
        if (webhookOpt.isEmpty()) {
            return ResponseEntity.status(404).body("WebHook not found: " + webhookId);
        }
        var webhook = webhookOpt.get();
        if (!PaymentGateway.EASEBUZZ.name().equalsIgnoreCase(webhook.getVendor())) {
            return ResponseEntity.status(400)
                    .body("WebHook vendor is " + webhook.getVendor() + ", expected EASEBUZZ for this endpoint.");
        }
        String payload = webhook.getPayload();
        if (payload == null || payload.isBlank()) {
            webHookService.updateWebHookStatus(webhookId, WebHookStatus.FAILED,
                    "Stored payload is empty, cannot reprocess");
            return ResponseEntity.status(400).body("Stored payload is empty for webhook " + webhookId);
        }
        webHookService.resetForReprocess(webhookId);
        try {
            Map<String, String> form = objectMapper.readValue(payload, new TypeReference<LinkedHashMap<String, String>>() {
            });
            return process(webhookId, payload, form);
        } catch (Exception e) {
            String detailedMessage = WebHookErrorUtils.describeException(e);
            log.error("Manual reprocess failed for Easebuzz webhookId={}: {}", webhookId, detailedMessage, e);
            webHookService.updateWebHookStatus(webhookId, WebHookStatus.FAILED, detailedMessage);
            return ResponseEntity.status(500).body("Reprocess failed: " + detailedMessage);
        }
    }

    private ResponseEntity<String> process(String webhookId, String payload, Map<String, String> form) {
        String txnId = trim(form.get("txnid"));
        String status = trim(form.get("status"));

        if (!StringUtils.hasText(txnId)) {
            // Refund and payout webhooks (status=1&data={...}) and dashboard tests carry no
            // top-level txnid; there is nothing of a checkout to apply.
            webHookService.updateWebHookStatus(webhookId, WebHookStatus.IGNORED,
                    "Ignored: no txnid, not a transaction event");
            return ResponseEntity.ok("IGNORED");
        }
        webHookService.updateWebHook(webhookId, payload, txnId, status);

        PaymentStatusEnum claimed = EasebuzzPaymentVerifier.isSuccess(status) ? PaymentStatusEnum.PAID
                : EasebuzzPaymentVerifier.isFailed(status) ? PaymentStatusEnum.FAILED : null;
        if (claimed == null) {
            log.info("Easebuzz webhook for {} with status {}: nothing to apply", txnId, status);
            webHookService.updateWebHookStatus(webhookId, WebHookStatus.PROCESSED, null);
            return ResponseEntity.ok("SUCCESS");
        }

        PaymentWebhookVerifier.Outcome outcome = verifier.verify(txnId, claimed);
        webhookVerifier.report(PaymentGateway.EASEBUZZ.name(), PaymentWebhookVerifier.Mode.ENFORCE, webhookId, txnId,
                claimed, outcome, trim(form.get("udf1")));

        if (outcome.result() == PaymentWebhookVerifier.Result.LOG_NOT_FOUND && !StringUtils.hasText(form.get("udf1"))) {
            // Our checkout always sends the institute in udf1. A transaction without it and
            // without a payment log belongs to another site on the same Easebuzz account.
            webHookService.updateWebHookStatus(webhookId, WebHookStatus.IGNORED,
                    "Ignored: transaction " + txnId + " is not a Vacademy checkout order");
            return ResponseEntity.ok("IGNORED");
        }
        if (!outcome.ok()) {
            webHookService.updateWebHookStatus(webhookId, WebHookStatus.FAILED,
                    "Not applied, gateway check: " + outcome.result().code());
            if (outcome.retryable()) {
                return ResponseEntity.status(503).body("Payment could not be confirmed yet");
            }
            return ResponseEntity.ok("IGNORED");
        }

        paymentLogService.updatePaymentLogsForWebhook(txnId, PaymentGateway.EASEBUZZ.name(), claimed.name(),
                outcome.instituteId());
        log.info("Easebuzz webhook updated payment log(s) for order {} to {}", txnId, claimed.name());
        webHookService.updateWebHookStatus(webhookId, WebHookStatus.PROCESSED, null);
        return ResponseEntity.ok("SUCCESS");
    }

    /**
     * Where the browser goes after the Easebuzz page. The page kept in udf2 (and udf3) is used only when
     * the response hash checks out with the salt of the institute in udf1; otherwise the
     * institute's own learner portal. Never throws; nothing is written.
     */
    public ResponseEntity<Void> handleReturn(Map<String, String> params) {
        Map<String, String> form = params == null ? Map.of() : params;
        String txnId = trim(form.get("txnid"));
        String instituteId = trim(form.get("udf1"));
        String page = null;
        try {
            if (StringUtils.hasText(instituteId)) {
                Map<String, Object> data = gatewayMappingService
                        .findInstitutePaymentGatewaySpecifData(PaymentGateway.EASEBUZZ.name(), instituteId);
                Object salt = data == null ? null : data.get("saltKey");
                if (salt instanceof String s && EasebuzzPaymentManager.responseHashMatches(form, s)) {
                    page = EasebuzzPaymentManager.returnUrlFrom(form);
                } else {
                    log.warn("Easebuzz return for {}: response hash did not match", txnId);
                }
            }
        } catch (Exception e) {
            log.warn("Easebuzz return for {}: could not check the response: {}", txnId, e.getMessage());
            // An institute id that is not one of ours must not pick the portal either.
            instituteId = null;
        }
        String target;
        try {
            if (page == null) {
                page = easebuzzPaymentManager.defaultReturnPage(instituteId);
            }
            target = EasebuzzPaymentManager.withReturnParams(page, txnId, instituteId);
            URI.create(target);
        } catch (Exception e) {
            target = EasebuzzPaymentManager.withReturnParams(easebuzzPaymentManager.defaultReturnPage(null), null,
                    null);
        }
        // 303: the browser arrived with a POST and must fetch the learner page with a GET.
        return ResponseEntity.status(303).header(HttpHeaders.LOCATION, target).build();
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }
}
