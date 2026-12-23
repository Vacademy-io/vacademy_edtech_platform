package vacademy.io.admin_core_service.features.learner.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.learner.dto.OpenLearnerEnrollRequestDTO;
import vacademy.io.admin_core_service.features.learner.service.AdditionalChargeValidator;
import vacademy.io.admin_core_service.features.learner.service.EnrollAccountOrigin;
import vacademy.io.admin_core_service.features.learner.service.EnrollNamedUserGuard;
import vacademy.io.admin_core_service.features.learner.service.LearnerEnrollRequestService;
import vacademy.io.admin_core_service.features.learner.service.OpenLearnerEnrollService;
import vacademy.io.admin_core_service.features.learner.service.PublicEnrollAnswer;
import vacademy.io.admin_core_service.features.learner.service.PublicEnrollRoleGuard;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;

@RestController
@RequestMapping("/admin-core-service/v1/learner/enroll")
public class LearnerEnrollRequestController {
    @Autowired
    private LearnerEnrollRequestService learnerEnrollRequestService;

    @Autowired
    private OpenLearnerEnrollService openLearnerEnrollService;

    @Autowired
    private AdditionalChargeValidator additionalChargeValidator;

    @Autowired
    private PublicEnrollRoleGuard publicEnrollRoleGuard;

    /** Null only where a test builds this controller by hand: the answer is then the service's own. */
    @Autowired
    private PublicEnrollAnswer publicEnrollAnswer;

    /** Null only where a test builds this controller by hand: no request is then looked at. */
    @Autowired
    private EnrollNamedUserGuard enrollNamedUserGuard;

    @PostMapping
    public ResponseEntity<LearnerEnrollResponseDTO> enrollLearner(@RequestBody LearnerEnrollRequestDTO learnerEnrollRequestDTO){
        // No login on this route: the body's role names never reach auth-service as written.
        publicEnrollRoleGuard.restrictToLearnerRoles(learnerEnrollRequestDTO.getUser(),
                learnerEnrollRequestDTO.getInstituteId());
        // Public entry point only (the v2 order, admin, manual and renewal paths call the service
        // directly): a membership whose security deposit is due must go through the v2 rent
        // order, which carries it, and rent picks are capped and must be this institute's. A
        // gateway's payment confirmation of an enrollment already made is never refused here.
        if (!learnerEnrollRequestService.isClientPaymentConfirmation(learnerEnrollRequestDTO)) {
            // A request that names the account to enrol by its id (security.enrol-named-user.mode).
            // A payment confirmation enrols nobody new: its account is the payment's own.
            if (enrollNamedUserGuard != null) {
                enrollNamedUserGuard.checkV1(learnerEnrollRequestDTO);
            }
            additionalChargeValidator.validateLegacyRentRequest(learnerEnrollRequestDTO);
        }
        if (publicEnrollAnswer == null || !publicEnrollAnswer.minimal()) {
            // Public learner entry point: an expired / inactive link must not enroll.
            return ResponseEntity.ok(learnerEnrollRequestService.recordLearnerRequest(learnerEnrollRequestDTO,
                    java.util.Map.of(LearnerEnrollRequestService.ENFORCE_INVITE_AVAILABILITY, true)));
        }
        // enrol.answer.existing-account=minimal. The service replaces the request's user with the
        // account, so the user and the e-mail address the request carried are read first.
        UserDTO requestUser = learnerEnrollRequestDTO.getUser();
        String typedEmail = requestUser != null ? requestUser.getEmail() : null;
        EnrollAccountOrigin accountOrigin = new EnrollAccountOrigin();
        LearnerEnrollResponseDTO answer = learnerEnrollRequestService.recordLearnerRequest(learnerEnrollRequestDTO,
                java.util.Map.of(LearnerEnrollRequestService.ENFORCE_INVITE_AVAILABILITY, true), accountOrigin);
        return ResponseEntity.ok(
                publicEnrollAnswer.withExistingAccountReduced(answer, accountOrigin, requestUser, typedEmail));
    }

    @PostMapping("/detail")
    public ResponseEntity<String> enrollLearnerDetail(@RequestBody OpenLearnerEnrollRequestDTO openLearnerEnrollRequestDTO,String instituteId){
        publicEnrollRoleGuard.restrictToLearnerRoles(openLearnerEnrollRequestDTO.getUserDTO(), instituteId);
        return ResponseEntity.ok(openLearnerEnrollService.enrollUserInPackageSession(openLearnerEnrollRequestDTO,instituteId));
    }
}
