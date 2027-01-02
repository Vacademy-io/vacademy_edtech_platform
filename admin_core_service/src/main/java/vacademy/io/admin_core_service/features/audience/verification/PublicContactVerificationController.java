package vacademy.io.admin_core_service.features.audience.verification;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.SendRequest;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.SendResponse;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.VerifyRequest;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.VerifyResponse;

/**
 * One-time codes for a lead list's Email and Phone fields. Open, because the lead filling
 * the public form is not logged in; the front desk's "Add lead" screen uses the same calls.
 * What is sent, and from where, comes from the list's saved setting.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/audience/verification")
public class PublicContactVerificationController {

    @Autowired
    private ContactVerificationService contactVerificationService;

    @PostMapping("/send")
    public ResponseEntity<SendResponse> send(@RequestBody SendRequest body, HttpServletRequest request) {
        return ResponseEntity.ok(contactVerificationService.send(body, clientIp(request)));
    }

    @PostMapping("/verify")
    public ResponseEntity<VerifyResponse> verify(@RequestBody VerifyRequest body) {
        return ResponseEntity.ok(contactVerificationService.verify(body));
    }

    /** Same reading as PublicAudienceController: left-most X-Forwarded-For entry. */
    private static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String real = request.getHeader("X-Real-IP");
        return (real != null && !real.isBlank()) ? real.trim() : request.getRemoteAddr();
    }
}
