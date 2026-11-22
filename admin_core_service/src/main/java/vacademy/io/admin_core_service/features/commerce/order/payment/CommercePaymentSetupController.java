package vacademy.io.admin_core_service.features.commerce.order.payment;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * How a shop can be paid, for the Payments settings card:
 * <pre>
 * GET /admin-core-service/commerce/v1/payment-setup?instituteId=
 * → { "online": { "vendor", "status": ACTIVE|INACTIVE|NOT_SET, "key_hint": "…ab12"|null,
 *                 "mode": LIVE|TEST|UNKNOWN },
 *     "cod": { "enabled", "platform_enabled", "max_order_value", "staff_confirm_threshold" },
 *     "pos": { "tenders_all", "tenders_on", "tenders_configured" }, "accounts_on" }
 * </pre>
 * Read only: gateway keys are entered by the institute ADMIN in the institute settings and never
 * pass through here; the counter's payment modes are saved with {@code PUT /pos/settings}.
 */
@RestController
@RequestMapping("/admin-core-service/commerce/v1/payment-setup")
public class CommercePaymentSetupController {

    private final CommercePaymentSetupService service;

    public CommercePaymentSetupController(CommercePaymentSetupService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<CommercePaymentSetupService.PaymentSetup> get(
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.get(user, instituteId));
    }
}
