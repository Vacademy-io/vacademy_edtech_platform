package vacademy.io.admin_core_service.features.whatsapp_account_alert.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.whatsapp_account_alert.dto.WhatsAppAccountAlertRequest;
import vacademy.io.admin_core_service.features.whatsapp_account_alert.service.WhatsAppAccountAlertService;

import java.util.Map;

/**
 * Called by notification_service when the WhatsApp provider rejects messages for an account-level
 * reason (payment, restricted account, number registration). Lights the bell of every ADMIN and
 * emails them.
 *
 * <p>Guarded by {@code InternalAuthFilter} (HMAC clientName/Signature) via the
 * {@code /admin-core-service/internal/**} matcher.
 */
@RestController
@RequestMapping("/admin-core-service/internal/whatsapp-account-alert/v1")
@RequiredArgsConstructor
public class InternalWhatsAppAccountAlertController {

    private final WhatsAppAccountAlertService alertService;

    @PostMapping("/notify-admins")
    public ResponseEntity<Map<String, Integer>> notifyAdmins(@RequestBody WhatsAppAccountAlertRequest request) {
        return ResponseEntity.ok(alertService.notifyAdmins(request));
    }
}
