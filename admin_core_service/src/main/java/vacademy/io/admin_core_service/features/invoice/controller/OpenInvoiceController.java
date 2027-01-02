package vacademy.io.admin_core_service.features.invoice.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

/**
 * Public (no-auth) invoice endpoints.
 * Mapped under /open/** which is in ALLOWED_PATHS in ApplicationSecurityConfig.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/invoices")
public class OpenInvoiceController {

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private vacademy.io.admin_core_service.features.invoice.service.InvoiceLinkSigner linkSigner;

    /**
     * {@code invoice.links.coupon-text} (env INVOICE_LINK_COUPON_TEXT): how a coupon's discount
     * line reads on the payment link. {@code show} (default): as on the invoice, with the
     * coupon's code. {@code hide}: named without the code. Any other value means show.
     */
    @Value("${invoice.links.coupon-text:show}")
    String couponText = "show";

    /**
     * Invoice details for a payment link, without a login. {@code invoiceId} is the signed
     * reference from the link (InvoiceLinkSigner), not the id alone.
     * Used by the learner's shareable payment link page (/pay/invoice/{invoiceId}).
     */
    @GetMapping("/{invoiceId}")
    public ResponseEntity<InvoiceDTO> getInvoicePublic(@PathVariable String invoiceId) {
        InvoiceDTO invoice = invoiceService.getInvoiceById(linkSigner.open(invoiceId));
        if ("hide".equalsIgnoreCase(couponText == null ? "" : couponText.trim())) {
            invoice.withoutCouponCodes();
        }
        // Opens without a login, so it carries only what the payment page shows.
        return ResponseEntity.ok(invoice.forPaymentLink());
    }

    /**
     * Initiate gateway payment for an admin-created invoice without authentication.
     * The invoice already contains the user_id, so no session is required.
     * Used by the shareable invoice payment link (/pay/invoice/{invoiceId}).
     */
    @PostMapping("/{invoiceId}/initiate-payment")
    public ResponseEntity<PaymentResponseDTO> initiatePaymentPublic(
            @PathVariable String invoiceId,
            @RequestParam String instituteId,
            @RequestBody(required = false) vacademy.io.common.payment.dto.PaymentInitiationRequestDTO clientData) {
        // Body is the vendor-specific data the page collected (Stripe payment_method_id,
        // eWay encrypted card, redirect URLs). Amount/currency/vendor are always taken
        // from the invoice + institute config server-side, never from this body.
        PaymentResponseDTO response = invoiceService.initiatePaymentForAdminInvoice(
                linkSigner.open(invoiceId), instituteId, null, clientData);
        return ResponseEntity.ok(response);
    }
}
