package vacademy.io.admin_core_service.features.learner.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.learner.dto.LearnerPortalAccessResponse;
import vacademy.io.admin_core_service.features.learner.service.LearnerPortalAccessService;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.common.auth.model.CustomUserDetails;

@RestController
@RequestMapping("/admin-core-service/admin/learner-portal/v1")
@RequiredArgsConstructor
public class LearnerPortalAccessController {

    private final LearnerPortalAccessService learnerPortalAccessService;
    private final CredentialSendGuard credentialSendGuard;

    @GetMapping("/access")
    public ResponseEntity<LearnerPortalAccessResponse> getLearnerPortalAccess(
        @RequestAttribute("user") CustomUserDetails userDetails,
        @RequestParam("instituteId") String instituteId,
        @RequestParam(name = "packageId",required = false) String packageId,
        @RequestParam("userId") String userId) {
        LearnerPortalAccessResponse response = learnerPortalAccessService.generateLearnerPortalAccessUrl(instituteId,packageId,
            userId, userDetails.getUserId());
        return ResponseEntity.ok(response);
    }

    /**
     * Sends the person their login details: the same send as the built-in mail of
     * {@code /learner-password-reset/v1/send}, and under the same rules: for staff of the
     * institute, and a person of the institute whose login the caller may see
     * ({@link CredentialSendGuard}).
     */
    @GetMapping("/send-cred")
    public ResponseEntity<Boolean> sendLearnerPortalCred(
        @RequestAttribute("user") CustomUserDetails userDetails,
        @RequestParam("instituteId") String instituteId,
        @RequestParam(name = "packageId",required = false)String packageId,
        @RequestParam("userId") String userId) {
        credentialSendGuard.requireStaff(CredentialSendGuard.LEARNER_PORTAL_SEND_CRED, userDetails, instituteId,
            userId);
        credentialSendGuard.requirePersonOfInstitute(CredentialSendGuard.LEARNER_PORTAL_SEND_CRED, userDetails,
            instituteId, userId);
        credentialSendGuard.requireVisibleLogin(CredentialSendGuard.LEARNER_PORTAL_SEND_CRED, userDetails,
            instituteId, userId);
        Boolean response = learnerPortalAccessService.sendCredForLMS(instituteId,packageId,
            userId);
        return ResponseEntity.ok(response);
    }
}
