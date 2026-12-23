package vacademy.io.admin_core_service.features.user_subscription.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;

@RestController
@RequestMapping("/admin-core-service/open/v1/payment-log")
public class OpenPaymentLogController {
    @Autowired
    private PaymentLogService paymentLogService;

    /** {@code open.extra-fields.answer}: {@code full} unless the deployment says {@code minimal}. */
    @Autowired
    OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    @GetMapping
    public ResponseEntity<PaymentLogDTO> getPaymentLog(String paymentLogId) {
        PaymentLogDTO dto = paymentLogService.getPaymentLog(paymentLogId);
        // No login here: keep out how an offline payment was recorded (option labels can name
        // bank accounts; payer, notes and proof are the institute's business).
        if (dto != null) {
            dto.setPaymentSubMode(null);
            dto.setPaymentReference(null);
            dto.setPaymentDetailsJson(null);
            dto.setRecordedByUserId(null);
        }
        if (dto != null && extraFields.isMinimal()) {
            return ResponseEntity.ok(whatThePaymentPagesRead(dto));
        }
        return ResponseEntity.ok(dto);
    }

    /**
     * The payment with only what the pages that wait for a payment read: its id, both statuses,
     * the amount and its currency. Every other field is as it is for a payment in which it was
     * never filled.
     */
    private static PaymentLogDTO whatThePaymentPagesRead(PaymentLogDTO payment) {
        PaymentLogDTO read = new PaymentLogDTO();
        read.setId(payment.getId());
        read.setPaymentStatus(payment.getPaymentStatus());
        read.setStatus(payment.getStatus());
        read.setPaymentAmount(payment.getPaymentAmount());
        read.setCurrency(payment.getCurrency());
        return read;
    }
}
