package vacademy.io.admin_core_service.features.fee_dues.controller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.PayAll;
import vacademy.io.admin_core_service.features.fee_dues.service.FeeDuesService;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.util.List;

/**
 * The "pay all my dues" page, opened from a reminder without a login. {@code ref} is the signed
 * reference from the link (FeeDuesLinks); amount, currency and gateway always come from the
 * invoices and the institute, never from the body.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/fee-dues")
@RequiredArgsConstructor
public class FeeDuesOpenController {

    private final FeeDuesService service;

    @GetMapping("/{ref}")
    public PayAll page(@PathVariable String ref, @RequestParam String instituteId) {
        return service.payAll(ref, instituteId);
    }

    @PostMapping("/{ref}/initiate-payment")
    public PaymentResponseDTO pay(@PathVariable String ref, @RequestParam String instituteId,
                                  @RequestBody(required = false) PayAllRequest body) {
        return service.initiatePayAll(ref, instituteId, body != null ? body.getInvoiceIds() : null, body);
    }

    /** The gateway data the page collected, plus optionally which invoices to pay (default all). */
    @Data
    @EqualsAndHashCode(callSuper = true)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class PayAllRequest extends PaymentInitiationRequestDTO {
        private List<String> invoiceIds;
    }
}
