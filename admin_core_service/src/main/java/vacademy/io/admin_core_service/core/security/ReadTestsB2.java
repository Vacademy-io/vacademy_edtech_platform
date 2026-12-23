package vacademy.io.admin_core_service.core.security;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Questions about the caller of a read, for {@link ReadRule}. Each method only answers: none
 * refuses, and none writes a line. A lookup of a record's institute that fails throws, so that the
 * rule refuses nobody; the role lookup inside the staff test answers false when it fails. The root
 * flag is not read.
 */
@Component
@RequiredArgsConstructor
public class ReadTestsB2 {

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;

    /**
     * Staff of the institute of the class named by its session id, by the id of one of its dates, or
     * by both; or a platform super admin. One statement finds the institute. A class that is not on
     * record, or that has no institute, has no staff.
     */
    public boolean isStaffOfLiveClass(CustomUserDetails user, String sessionId, String scheduleId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        List<String> institutes = records.ofLiveClass(sessionId, scheduleId);
        if (institutes.isEmpty()) {
            return false;
        }
        for (String institute : institutes) {
            if (!validator.isStaffOfInstitute(user, institute)) {
                return false;
            }
        }
        return true;
    }

    /** Staff of this institute (the request names it and the caller holds a staff role there), or a platform super admin. */
    public boolean isStaffOfInstitute(CustomUserDetails user, String instituteId) {
        return validator.isPlatformSuperAdmin(user) || validator.isStaffOfInstitute(user, instituteId);
    }

    /**
     * A learner or staff member of this institute: the request names it and the caller holds a role
     * there (the roles of a signed-in caller are the ones held in the institute the request names).
     * Or a platform super admin. Nothing is looked up.
     */
    public boolean isMemberOfInstitute(CustomUserDetails user, String instituteId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        return user != null && StringUtils.hasText(instituteId)
                && user.getAuthorities() != null && !user.getAuthorities().isEmpty()
                && instituteId.equals(validator.clientInstituteId());
    }

    /** Staff of the institute the request is made in (the one its clientId header names), or a platform super admin. */
    public boolean isStaffOfInstituteInUse(CustomUserDetails user) {
        return isStaffOfInstitute(user, validator.clientInstituteId());
    }

    public boolean isPlatformSuperAdmin(CustomUserDetails user) {
        return validator.isPlatformSuperAdmin(user);
    }
}
