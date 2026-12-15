package vacademy.io.assessment_service.core.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Staff routes of this service: the caller must be staff of the institute they work in (the
 * {@code clientId} header), and the institute and records the request names must be that one's.
 *
 * <p>Who is staff follows admin_core InstituteAccessValidator.requireInstituteStaffOrSuperAdmin:
 * ADMIN, TEACHER, EVALUATOR, MENTOR, COUNSELLOR and custom institute roles are; learner and
 * commerce roles alone are not; next to a learner role, an assigned staff role counts, except a
 * TEACHER role where learners may create courses (sign-up grants it). A platform super admin on
 * the allowlist passes everything. The root flag is not consulted.
 *
 * <p>{@code assessment.institute-guard.mode} (env ASSESSMENT_INSTITUTE_GUARD_MODE): {@code off} =
 * no check; {@code log} (default, and any unknown value) = write
 * {@code ASSESSMENT_INSTITUTE_GUARD_WOULD_REFUSE} and go on; {@code enforce} = 403. In log mode no
 * error of the check reaches the caller. The line carries ids only.
 */
@Slf4j
@Component
public class AssessmentInstituteGuard {

    /** What one request names. Empty lists = nothing to check. */
    public record Claim(boolean openToParticipants, List<String> institutes, List<String> assessments,
                        List<String> sections, List<String> attempts, List<String> registrations,
                        List<String> reattemptRequests, List<String> exportJobs, List<String> papersRead,
                        List<String> papersChanged, List<String> questionsUsed, List<String> questionsChanged) {
    }

    private static final Set<String> LEARNER = Set.of("STUDENT", "PARENT", "GUARDIAN");
    private static final Set<String> COMMERCE = Set.of("COMMERCE_STORE_MANAGER",
            "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_POS_CASHIER", "COMMERCE_ACCOUNTANT");
    private static final Set<String> OVERRIDES_LEARNER = Set.of("ADMIN", "COUNSELLOR");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final String mode;
    private final InstituteRoleLookup roleLookup;
    private final RecordInstituteChecks records;

    public AssessmentInstituteGuard(@Value("${assessment.institute-guard.mode:log}") String mode,
                                    InstituteRoleLookup roleLookup, RecordInstituteChecks records) {
        String given = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = Set.of("off", "enforce").contains(given) ? given : "log";
        this.roleLookup = roleLookup;
        this.records = records;
    }

    public boolean isOn() {
        return !"off".equals(mode);
    }

    /** Returns normally when the request may go on; throws only in enforce mode. */
    public void check(String route, CustomUserDetails user, String clientId, Supplier<Claim> claim) {
        if (!allowed(route, user, clientId, claim)) {
            throw new ForbiddenException("You do not have access to this in your institute");
        }
    }

    /**
     * For a route staff and learners share: may this staff caller have the staff view (answer
     * keys) of these assessments and sections? False only in enforce mode.
     */
    public boolean staffViewAllowed(String route, CustomUserDetails user, String clientId,
                                    List<String> assessments, List<String> sections) {
        return !isOn() || allowed(route, user, clientId, () -> new Claim(false, List.of(), assessments, sections,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
    }

    private boolean allowed(String route, CustomUserDetails user, String clientId, Supplier<Claim> claim) {
        String reason;
        try {
            reason = refusal(user, clientId, claim);
        } catch (RuntimeException e) {
            log.warn("Institute check of {} could not be made: {}", route, e.getClass().getSimpleName());
            reason = "check_failed";
        }
        if (reason == null) {
            return true;
        }
        boolean enforce = "enforce".equals(mode);
        log.warn("ASSESSMENT_INSTITUTE_GUARD_WOULD_REFUSE route={} user={} institute={} reason={} mode={}",
                route, safe(user == null ? null : user.getUserId()), safe(clientId), reason, mode);
        return !enforce;
    }

    /** Null = allowed. */
    private String refusal(CustomUserDetails user, String clientId, Supplier<Claim> named) {
        if (user == null || user.getUserId() == null) {
            return "no_user";
        }
        if (isSuperAdmin(user)) {
            return null;
        }
        Claim claim = named.get();
        if (clientId == null || clientId.isBlank()) {
            return "no_institute_context";
        }
        if (claim.openToParticipants()) {
            boolean member = !authorities(user).isEmpty();
            return records.participantRefusal(user.getUserId(), member ? clientId : null, claim.assessments());
        }
        if (!claim.institutes().stream().allMatch(clientId::equals)) {
            return "other_institute_named";
        }
        String notStaff = notStaffReason(user, clientId);
        return notStaff != null ? notStaff : records.refusal(clientId, user.getUserId(), claim);
    }

    /** Null = staff of {@code clientId}; the authorities were minted for that institute. */
    private String notStaffReason(CustomUserDetails user, String clientId) {
        Set<String> names = authorities(user);
        if (names.isEmpty()) {
            return "no_role_in_institute";
        }
        boolean learner = names.stream().anyMatch(LEARNER::contains);
        boolean commerce = names.removeAll(COMMERCE);
        Set<String> rest = new HashSet<>(names);
        rest.removeAll(LEARNER);
        if (rest.isEmpty()) {
            return commerce && !learner ? "commerce_only" : "learner_only";
        }
        if (!learner || rest.stream().anyMatch(OVERRIDES_LEARNER::contains)) {
            return null;
        }
        return staffRoleAssigned(user, clientId, rest) ? null : "learner_with_other_authority";
    }

    /** Authorities mix role and permission names; only a role the institute assigned outweighs a learner role. */
    private boolean staffRoleAssigned(CustomUserDetails user, String clientId, Set<String> rest) {
        if (!ID.matcher(clientId).matches() || !ID.matcher(user.getUserId()).matches()) {
            return false;
        }
        try {
            Set<String> assigned = new HashSet<>();
            roleLookup.activeRoles(clientId, user.getUserId()).forEach(r -> assigned.add(upper(r)));
            assigned.retainAll(rest);
            if (assigned.isEmpty()) {
                return false;
            }
            assigned.remove("TEACHER");
            return !assigned.isEmpty() || !roleLookup.learnersMayCreateCourses(clientId);
        } catch (RuntimeException e) {
            log.warn("Roles at institute {} could not be read: {}", safe(clientId), e.getClass().getSimpleName());
            return false;
        }
    }

    private static Set<String> authorities(CustomUserDetails user) {
        Set<String> names = new HashSet<>();
        if (user.getAuthorities() != null) {
            for (GrantedAuthority authority : user.getAuthorities()) {
                if (authority != null && authority.getAuthority() != null && !authority.getAuthority().isBlank()) {
                    names.add(upper(authority.getAuthority()));
                }
            }
        }
        return names;
    }

    private static String upper(String name) {
        return name == null ? "" : name.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean isSuperAdmin(CustomUserDetails user) {
        if (!SuperAdminAuthUtil.isSuperAdminUserId(user.getUserId())) {
            return false;
        }
        try {
            SuperAdminAuthUtil.requireSuperAdmin(user);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String safe(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return ID.matcher(id).matches() ? id : "invalid";
    }
}
