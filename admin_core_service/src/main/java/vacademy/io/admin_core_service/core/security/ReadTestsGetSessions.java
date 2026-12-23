package vacademy.io.admin_core_service.core.security;

import org.springframework.stereotype.Component;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * Who the class lists and class details under {@code /get-sessions} answer. Every method only
 * answers; the route asks it through {@link ReadRule}, which decides what follows. A lookup that
 * fails is thrown and never answered as false.
 */
@Component
public class ReadTestsGetSessions {

    private final InstituteAccessValidator validator;

    public ReadTestsGetSessions(InstituteAccessValidator validator) {
        this.validator = validator;
    }

    /**
     * Staff of {@code instituteId} ({@link InstituteAccessValidator#isStaffOfInstitute}), or a
     * platform super admin. A principal that holds learner roles only is answered from the
     * principal, without the role lookup the validator would make for it.
     */
    public boolean staffOf(CustomUserDetails user, String instituteId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        return validator.isStaffPrincipal(user) && validator.isStaffOfInstitute(user, instituteId);
    }
}
