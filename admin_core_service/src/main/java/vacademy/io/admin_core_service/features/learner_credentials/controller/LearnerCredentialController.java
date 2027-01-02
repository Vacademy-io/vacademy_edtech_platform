package vacademy.io.admin_core_service.features.learner_credentials.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.learner_credentials.dto.LearnerCredentialSendResult;
import vacademy.io.admin_core_service.features.learner_credentials.enums.CredentialDeliveryMode;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.admin_core_service.features.learner_credentials.service.LearnerCredentialShareService;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;
import vacademy.io.admin_core_service.features.parent_link.dto.CredentialTemplateConfigDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Admin-facing endpoints for sharing a learner's portal credentials and for
 * choosing which template each channel uses.
 *
 * <p>The send action is intentionally separate from the credential UPDATE in
 * auth_service: changing a password and telling the learner about it are
 * different decisions. An admin may rotate a password without notifying, or
 * re-share existing credentials without changing anything.
 *
 * <p>Every route here is for staff of the institute it names, and a template chosen here is the
 * institute's own or a platform template ({@link CredentialSendGuard}).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin-core-service/learner-credentials/v1")
public class LearnerCredentialController {

    private final LearnerCredentialShareService learnerCredentialShareService;
    private final CredentialSendGuard credentialSendGuard;

    /**
     * Sends the learner's current credentials on each requested channel.
     *
     * @param channels   EMAIL and/or WHATSAPP
     * @param mode       DEFAULT sends the platform's built-in credentials mail (email only);
     *                   TEMPLATE renders the institute's own. Omitted means TEMPLATE, which is
     *                   what every existing caller of this endpoint already got.
     * @param templateId optional one-off template for this send; TEMPLATE mode otherwise uses the
     *                   institute's standing binding
     */
    @PostMapping("/send")
    public ResponseEntity<LearnerCredentialSendResult> send(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam String instituteId,
            @RequestParam String userId,
            @RequestParam(required = false) List<NotificationTemplateType> channels,
            @RequestParam(required = false) CredentialDeliveryMode mode,
            @RequestParam(required = false) String templateId) {
        credentialSendGuard.requireStaff(CredentialSendGuard.LEARNER_CREDENTIALS_SEND, userDetails, instituteId, userId);
        return ResponseEntity.ok(
                learnerCredentialShareService.share(userDetails, instituteId, userId, channels, mode, templateId));
    }

    @GetMapping("/template-config")
    public ResponseEntity<CredentialTemplateConfigDTO> getTemplateConfig(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam String instituteId,
            @RequestParam NotificationTemplateType channel) {
        credentialSendGuard.requireStaff(CredentialSendGuard.LEARNER_CREDENTIALS_GET_TEMPLATE, userDetails,
                instituteId, null);
        return ResponseEntity.ok(learnerCredentialShareService.getTemplateConfig(instituteId, channel));
    }

    @PostMapping("/template-config")
    public ResponseEntity<Void> setTemplateConfig(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam String instituteId,
            @RequestParam NotificationTemplateType channel,
            @RequestParam String templateId,
            // WhatsApp: the number it goes from (blank = the default). Not sent: the number stays as it was.
            @RequestParam(required = false) String whatsappSender) {
        credentialSendGuard.requireStaff(CredentialSendGuard.LEARNER_CREDENTIALS_SET_TEMPLATE, userDetails,
                instituteId, null);
        credentialSendGuard.requireOwnTemplates(CredentialSendGuard.LEARNER_CREDENTIALS_SET_TEMPLATE, userDetails,
                instituteId, null, () -> List.of(templateId));
        if (whatsappSender == null) {
            learnerCredentialShareService.setTemplate(instituteId, channel, templateId);
        } else {
            learnerCredentialShareService.setTemplate(instituteId, channel, templateId, whatsappSender);
        }
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/template-config")
    public ResponseEntity<Void> clearTemplateConfig(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam String instituteId,
            @RequestParam NotificationTemplateType channel) {
        credentialSendGuard.requireStaff(CredentialSendGuard.LEARNER_CREDENTIALS_CLEAR_TEMPLATE, userDetails,
                instituteId, null);
        learnerCredentialShareService.clearTemplate(instituteId, channel);
        return ResponseEntity.ok().build();
    }
}
