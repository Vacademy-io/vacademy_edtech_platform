package vacademy.io.admin_core_service.features.user_subscription.controller;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralLinkService;

import java.util.List;
import java.util.Map;

/**
 * Members' referral links for the notification service, which fills
 * {{short_referral_link}} / {{referral_link}} / {{referral_code}} per recipient in
 * announcements.
 */
@RestController
@RequestMapping("/admin-core-service/internal/referral")
@RequiredArgsConstructor
public class ReferralLinkInternalController {

    private final ReferralLinkService referralLinkService;

    @PostMapping("/links")
    public ResponseEntity<Map<String, Map<String, String>>> links(@RequestBody ReferralLinksRequest request) {
        return ResponseEntity.ok(referralLinkService.linksFor(
                request.getInstituteId(), request.getUserIds(), request.getEnrollInviteId()));
    }

    /**
     * One members referral details keyed on their phone, for the chatbot flow. An inbound
     * WhatsApp message carries a phone and nothing else, and the chatbot session user_id is
     * almost never populated, so the bulk links endpoint above cannot serve that path.
     *
     * 204 No Content when the number matches no ACTIVE member of the institute. The caller
     * turns that into no message rather than one with a blank code -- fail closed.
     */
    @PostMapping("/links-by-phone")
    public ResponseEntity<Map<String, String>> linksByPhone(
            @RequestBody ReferralLinksByPhoneRequest request) {
        Map<String, String> links = referralLinkService.linksForPhone(
                request.getInstituteId(), request.getPhone(), request.getEnrollInviteId());
        if (links == null || links.isEmpty()) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(links);
    }

    @Data
    public static class ReferralLinksRequest {
        private String instituteId;
        private List<String> userIds;
        private String enrollInviteId;
    }

    @Data
    public static class ReferralLinksByPhoneRequest {
        private String instituteId;
        private String phone;
        private String enrollInviteId;
    }
}
