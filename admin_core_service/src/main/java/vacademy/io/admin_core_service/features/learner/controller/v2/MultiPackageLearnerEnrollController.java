package vacademy.io.admin_core_service.features.learner.controller.v2;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.learner.dto.v2.MultiPackageLearnerEnrollRequestDTO;
import vacademy.io.admin_core_service.features.learner.service.EnrollAccountOrigin;
import vacademy.io.admin_core_service.features.learner.service.EnrollNamedUserGuard;
import vacademy.io.admin_core_service.features.learner.service.MultiPackageLearnerEnrollService;
import vacademy.io.admin_core_service.features.learner.service.PublicEnrollAnswer;
import vacademy.io.admin_core_service.features.learner.service.PublicEnrollRoleGuard;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.exceptions.ForbiddenException;

/**
 * Public (no login) multi-item checkout: the learner storefront. A MANUAL enrollment skips
 * payment and forces it PAID, so it is refused here and only accepted on the admin endpoint
 * ({@link AdminMultiPackageLearnerEnrollController}), which needs an institute admin's login.
 */
@RestController
@RequestMapping("/admin-core-service/v2/learner/enroll")
public class MultiPackageLearnerEnrollController {

    @Autowired
    private MultiPackageLearnerEnrollService multiPackageLearnerEnrollService;

    @Autowired
    private PublicEnrollRoleGuard publicEnrollRoleGuard;

    /** Null only where a test builds this controller by hand: the answer is then the service's own. */
    @Autowired
    private PublicEnrollAnswer publicEnrollAnswer;

    /** Null only where a test builds this controller by hand: no request is then looked at. */
    @Autowired
    private EnrollNamedUserGuard enrollNamedUserGuard;

    @PostMapping
    public ResponseEntity<LearnerEnrollResponseDTO> enrollMultiPackage(
            @RequestBody MultiPackageLearnerEnrollRequestDTO request) {
        if ("MANUAL".equalsIgnoreCase(request.getEnrollmentType())) {
            throw new ForbiddenException("Manual enrollment needs an admin login");
        }
        // No login on this route: the body's role names never reach auth-service as written.
        publicEnrollRoleGuard.restrictToLearnerRoles(request.getUser(), request.getInstituteId());
        // A request that names the account to enrol by its id (security.enrol-named-user.mode).
        if (enrollNamedUserGuard != null) {
            enrollNamedUserGuard.checkV2(request);
        }
        if (publicEnrollAnswer == null || !publicEnrollAnswer.minimal()) {
            return ResponseEntity.ok(multiPackageLearnerEnrollService.enrollMultiPackage(request));
        }
        // enrol.answer.existing-account=minimal. The service replaces the request's user with the
        // account, so the user and the e-mail address the request carried are read first.
        UserDTO requestUser = request.getUser();
        String typedEmail = requestUser != null ? requestUser.getEmail() : null;
        EnrollAccountOrigin accountOrigin = new EnrollAccountOrigin();
        LearnerEnrollResponseDTO answer = multiPackageLearnerEnrollService.enrollMultiPackage(request, accountOrigin);
        return ResponseEntity.ok(
                publicEnrollAnswer.withExistingAccountReduced(answer, accountOrigin, requestUser, typedEmail));
    }
}
