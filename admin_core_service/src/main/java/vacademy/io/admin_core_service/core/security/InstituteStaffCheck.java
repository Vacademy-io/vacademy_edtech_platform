package vacademy.io.admin_core_service.core.security;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.HashSet;
import java.util.Set;

/**
 * Whether the caller works in the institute a record belongs to, which need not be the institute
 * the caller has selected.
 *
 * <ul>
 *   <li>The selected institute (the {@code clientId} header names it): the roles loaded for this
 *       request decide ({@link InstituteAccessValidator#isStaffOfInstitute}).</li>
 *   <li>Any other institute, and every institute when no header was sent: the entry for it in the
 *       caller's own token decides ({@link #staffAmong}). Shop roles do not count there, and next
 *       to a learner role only ADMIN or COUNSELLOR makes the caller staff, so a person with a
 *       learner role next to another staff role can pass only for the institute they have
 *       selected.</li>
 * </ul>
 * A platform super admin passes for every institute. The root flag is not read.
 *
 * <p>Another institute than the selected one costs nothing but reading the token. For the selected
 * institute {@code isStaffOfInstitute} asks auth_service for the caller's role names (kept for a
 * minute) when the caller holds a learner role without ADMIN or COUNSELLOR, and reads one settings
 * value of the institute when TEACHER is the only role next to it. When the role names cannot be
 * read, such a caller does not count as staff.
 */
@Component
public class InstituteStaffCheck {

    private static final Set<String> LEARNER_ROLES = Set.of("STUDENT", "PARENT", "GUARDIAN");

    private final InstituteAccessValidator validator;
    private final AudienceRoleAccessService tokenRoles;

    public InstituteStaffCheck(InstituteAccessValidator validator, AudienceRoleAccessService tokenRoles) {
        this.validator = validator;
        this.tokenRoles = tokenRoles;
    }

    /** False for a missing caller, and for a missing institute unless the caller is a platform super admin. */
    public boolean worksIn(CustomUserDetails user, String instituteId) {
        if (user == null) {
            return false;
        }
        if (isPlatformSuperAdmin(user)) {
            return true;
        }
        if (!StringUtils.hasText(instituteId)) {
            return false;
        }
        if (instituteId.equals(validator.clientInstituteId())) {
            return validator.isStaffOfInstitute(user, instituteId);
        }
        Set<String> names = new HashSet<>(tokenRoles.currentRequestRoles(instituteId));
        names.removeIf(InstituteAccessValidator::isCommerceRoleName);
        return staffAmong(names);
    }

    /**
     * Refuses a caller who does not work in this institute. For a staff route whose institute is in the
     * body or on the stored record: {@link CallerRouteRules} sees only the address and the selected one.
     */
    public void requireWorksIn(CustomUserDetails user, String instituteId) {
        if (!worksIn(user, instituteId)) {
            throw new ForbiddenException("Only staff of this institute can do this");
        }
    }

    /**
     * Whether the caller may be one of the staff here: any role that is not a learner's, in the selected
     * institute or in this one. Wider than {@link #worksIn}: a learner who also holds TEACHER counts,
     * whatever the institute lets learners do. For answers that are shortened only for people who surely
     * are not staff, because a staff screen saves what it was answered. Reads nothing but the token.
     */
    public boolean mayWorkIn(CustomUserDetails user, String instituteId) {
        if (user == null) {
            return false;
        }
        if (validator.isStaffPrincipal(user)) {
            return true;
        }
        if (!StringUtils.hasText(instituteId) || instituteId.equals(validator.clientInstituteId())) {
            return false;
        }
        Set<String> names = new HashSet<>(tokenRoles.currentRequestRoles(instituteId));
        names.removeIf(InstituteAccessValidator::isCommerceRoleName);
        names.removeAll(LEARNER_ROLES);
        return !names.isEmpty();
    }

    /**
     * Whether the caller is an ADMIN of this institute, which need not be the selected one: for the
     * selected institute the roles loaded for the request decide, for any other, and when no header
     * was sent, the entry for it in the caller's own token. A platform super admin passes. Costs
     * nothing but reading the token.
     */
    public boolean isAdminIn(CustomUserDetails user, String instituteId) {
        if (user == null) {
            return false;
        }
        if (isPlatformSuperAdmin(user)) {
            return true;
        }
        if (!StringUtils.hasText(instituteId)) {
            return false;
        }
        return instituteId.equals(validator.clientInstituteId())
                ? InstituteAccessValidator.isAdminPrincipalOf(user, instituteId)
                : tokenRoles.currentRequestRoles(instituteId).contains("ADMIN");
    }

    /** Whether the caller is on the platform's list of super admins. */
    public boolean isPlatformSuperAdmin(CustomUserDetails user) {
        return validator.isPlatformSuperAdmin(user);
    }

    /**
     * The staff rule for the names one institute has in a token (role and permission names in
     * upper case, as {@link AudienceRoleAccessService#currentRequestRoles} reads them): at least
     * one name, and no learner role unless ADMIN or COUNSELLOR is there too.
     */
    public static boolean staffAmong(Set<String> names) {
        boolean learnerOnly = names.stream().anyMatch(LEARNER_ROLES::contains)
                && !names.contains("ADMIN") && !names.contains("COUNSELLOR");
        return !names.isEmpty() && !learnerOnly;
    }

    /**
     * An id as a rule's log line writes it: letters, digits, {@code _} and {@code -}, at most 64
     * characters; other text is {@code invalid} and a missing id is {@code -}.
     */
    public static String logId(String id) {
        return StringUtils.hasText(id) ? InstituteAccessValidator.logId(id) : "-";
    }
}
