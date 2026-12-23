package vacademy.io.admin_core_service.core.security;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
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
}
