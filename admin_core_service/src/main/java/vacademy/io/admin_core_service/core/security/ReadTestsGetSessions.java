package vacademy.io.admin_core_service.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who the class lists and class details under {@code /get-sessions} answer. Every method only
 * answers; the route asks it through {@link ReadRule}, which decides what follows. A lookup that
 * fails is thrown and never answered as false.
 */
@Component
public class ReadTestsGetSessions {

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final AuthService authService;
    /** The institutes a person holds a role row in, as last read from auth-service. */
    private final Cache<String, Set<String>> roleInstitutes = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1)).maximumSize(20_000).build();

    public ReadTestsGetSessions(InstituteAccessValidator validator, RecordInstituteResolver records,
                                AuthService authService) {
        this.validator = validator;
        this.records = records;
        this.authService = authService;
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

    /**
     * Staff of the institute of the class with this session id, or a platform super admin. One
     * indexed statement, and none for a principal that is not staff anywhere. An id that names no
     * class leaves nothing to ask: the route answers it as it answers any unknown id. A class with
     * no institute on record has no staff.
     */
    public boolean staffOfLiveSession(CustomUserDetails user, String sessionId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        if (!validator.isStaffPrincipal(user)) {
            return false;
        }
        Map<String, Set<String>> found = records.institutesOf(InstituteRecord.LIVE_SESSION,
                sessionId == null ? List.of() : List.of(sessionId));
        if (found.isEmpty()) {
            return true;
        }
        return found.values().stream().flatMap(Set::stream)
                .anyMatch(institute -> validator.isStaffOfInstitute(user, institute));
    }

    /**
     * A member of {@code instituteId}, learner or staff, or a platform super admin. Read from the
     * principal when the request is made in that institute: the principal carries roles and the
     * {@code clientId} header names the institute (the test of
     * {@link InstituteAccessValidator#requireInstituteMember}, here as a boolean); otherwise from
     * the caller's own role rows, ACTIVE or INVITED: one auth-service call, kept for a minute.
     * With no institute to compare with there is nobody to tell apart.
     */
    public boolean memberOf(CustomUserDetails user, String instituteId) {
        if (validator.isPlatformSuperAdmin(user) || !StringUtils.hasText(instituteId)) {
            return true;
        }
        if (user == null) {
            return false;
        }
        boolean byThePrincipal = user.getAuthorities() != null && !user.getAuthorities().isEmpty()
                && instituteId.equals(validator.clientInstituteId());
        return byThePrincipal || roleInstitutesOf(user.getUserId()).contains(instituteId);
    }

    private Set<String> roleInstitutesOf(String userId) {
        if (!StringUtils.hasText(userId)) {
            return Set.of();
        }
        Set<String> own = roleInstitutes.getIfPresent(userId);
        if (own == null) {
            own = new LinkedHashSet<>();
            for (Map<String, String> row : authService.getRoleMembershipsStrict(userId)) {
                String status = row.get("status");
                if (("ACTIVE".equals(status) || "INVITED".equals(status)) && row.get("institute_id") != null) {
                    own.add(row.get("institute_id"));
                }
            }
            roleInstitutes.put(userId, own);
        }
        return own;
    }
}
