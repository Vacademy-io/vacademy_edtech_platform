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
import java.util.Map;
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
 * <p>When the header is missing or is no institute id at all (a script sending a placeholder) and
 * the caller is active staff of exactly one institute by auth-service's role rows, that institute
 * is taken as theirs and checked the same way, with an {@code ASSESSMENT_INSTITUTE_GUARD_FALLBACK}
 * line. Only this check uses it: the route still sees the request as it was sent. The id of an
 * institute they do not work in is refused, never replaced.
 *
 * <p>{@code assessment.institute-guard.mode} (env ASSESSMENT_INSTITUTE_GUARD_MODE): {@code off} =
 * no check; {@code log} (and any unknown value) = write
 * {@code ASSESSMENT_INSTITUTE_GUARD_WOULD_REFUSE} and go on; {@code enforce} (default) = 403. In log
 * mode no error of the check reaches the caller. The line carries ids only.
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

    /** What {@link #staffOf} answers. */
    public enum Staff { YES, NO, UNKNOWN }

    /** Never written: only the roles the institute assigned can tell, and they are not known. */
    private static final String ROLES_NOT_KNOWN = "roles_not_known";

    private static final Set<String> LEARNER = Set.of("STUDENT", "PARENT", "GUARDIAN");
    private static final Set<String> COMMERCE = Set.of("COMMERCE_STORE_MANAGER",
            "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_POS_CASHIER", "COMMERCE_ACCOUNTANT");
    private static final Set<String> OVERRIDES_LEARNER = Set.of("ADMIN", "COUNSELLOR");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private static final Pattern INSTITUTE_ID =
            Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private final String mode;
    private final InstituteRoleLookup roleLookup;
    private final RecordInstituteChecks records;

    public AssessmentInstituteGuard(@Value("${assessment.institute-guard.mode:enforce}") String mode,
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

    /**
     * Whether the caller is staff of {@code clientId} by the rule above. Decides only: writes no
     * line, refuses nothing and is the same in every mode.
     */
    public boolean isStaffOf(CustomUserDetails user, String clientId) {
        return user != null && user.getUserId() != null && clientId != null && !clientId.isBlank()
                && notStaffReason(user, clientId) == null;
    }

    /**
     * {@link #isStaffOf} for a caller given by id and {@link #authorities}, with a third answer:
     * {@code UNKNOWN} when only the roles the institute assigned can tell and {@code reader} could
     * not read them. Without a reader (null) nothing is read.
     */
    public Staff staffOf(String userId, Set<String> authorities, String clientId, InstituteRoleLookup.Reader reader) {
        if (userId == null || clientId == null || clientId.isBlank()) {
            return Staff.NO;
        }
        String reason = notStaffReason(userId, new HashSet<>(authorities), clientId,
                reader == null ? null : roleLookup.through(reader));
        return reason == null ? Staff.YES : ROLES_NOT_KNOWN.equals(reason) ? Staff.UNKNOWN : Staff.NO;
    }

    /**
     * {@link #isStaffOf} with a third answer, for the caller of a request. With {@code readRoles} the
     * roles the institute assigned are read as {@link #isStaffOf} reads them; without it nothing is
     * read, and {@code UNKNOWN} is the answer whenever only those roles can tell.
     */
    public Staff staffOf(CustomUserDetails user, String clientId, boolean readRoles) {
        String userId = user == null ? null : user.getUserId();
        if (userId == null || clientId == null || clientId.isBlank()) {
            return Staff.NO;
        }
        String reason = notStaffReason(userId, authorities(user), clientId, readRoles ? roleLookup : null);
        return reason == null ? Staff.YES : ROLES_NOT_KNOWN.equals(reason) ? Staff.UNKNOWN : Staff.NO;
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
    private String refusal(CustomUserDetails user, String header, Supplier<Claim> named) {
        if (user == null || user.getUserId() == null) {
            return "no_user";
        }
        if (isSuperAdmin(user)) {
            return null;
        }
        Claim claim = named.get();
        String only = onlyStaffInstitute(user, header);
        String clientId = only != null ? only : header;
        if (clientId == null || clientId.isBlank()) {
            return "no_institute_context";
        }
        if (claim.openToParticipants()) {
            boolean member = only != null || !authorities(user).isEmpty();
            return records.participantRefusal(user.getUserId(), member ? clientId : null, claim.assessments());
        }
        if (!claim.institutes().stream().allMatch(clientId::equals)) {
            return "other_institute_named";
        }
        String notStaff = only != null ? null : notStaffReason(user, clientId);
        return notStaff != null ? notStaff : records.refusal(clientId, user.getUserId(), claim);
    }

    /** The one institute the caller is staff of when the header names none; null = go by the header. */
    private String onlyStaffInstitute(CustomUserDetails user, String header) {
        if (header != null && INSTITUTE_ID.matcher(header.trim()).matches()
                || !ID.matcher(user.getUserId()).matches()) {
            return null;
        }
        try {
            String only = null;
            for (Map.Entry<String, Set<String>> at : roleLookup.activeRolesByInstitute(user.getUserId()).entrySet()) {
                if (!ID.matcher(at.getKey()).matches() || !isStaff(at.getKey(), at.getValue())) {
                    continue;
                }
                if (only != null) {
                    return null;
                }
                only = at.getKey();
            }
            if (only != null) {
                log.info("ASSESSMENT_INSTITUTE_GUARD_FALLBACK user={} institute={}", safe(user.getUserId()), safe(only));
            }
            return only;
        } catch (RuntimeException e) {
            log.warn("Institutes of user {} could not be read: {}", safe(user.getUserId()), e.getClass().getSimpleName());
            return null;
        }
    }

    /** Same rule as {@link #notStaffReason}, for role rows instead of authorities. */
    private boolean isStaff(String instituteId, Set<String> roles) {
        Set<String> rest = new HashSet<>();
        roles.forEach(role -> rest.add(upper(role)));
        boolean learner = rest.removeAll(LEARNER);
        rest.removeAll(COMMERCE);
        rest.remove("");
        return !rest.isEmpty() && (!learner || rest.stream().anyMatch(OVERRIDES_LEARNER::contains)
                || outweighsLearner(rest, instituteId, roleLookup));
    }

    /** Sign-up grants TEACHER where learners may create courses, so there it says nothing. */
    private static boolean outweighsLearner(Set<String> assigned, String instituteId, InstituteRoleLookup lookup) {
        return assigned.stream().anyMatch(role -> !"TEACHER".equals(role))
                || !lookup.learnersMayCreateCourses(instituteId);
    }

    /** Null = staff of {@code clientId}; the authorities were minted for that institute. */
    private String notStaffReason(CustomUserDetails user, String clientId) {
        String reason = notStaffReason(user.getUserId(), authorities(user), clientId, roleLookup);
        // Assigned roles that cannot be read make nobody staff.
        return ROLES_NOT_KNOWN.equals(reason) ? "learner_with_other_authority" : reason;
    }

    /** As above; {@link #ROLES_NOT_KNOWN} when the assigned roles decide and {@code lookup} is null or cannot read them. */
    private static String notStaffReason(String userId, Set<String> names, String clientId, InstituteRoleLookup lookup) {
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
        return switch (staffRoleAssigned(userId, clientId, rest, lookup)) {
            case YES -> null;
            case NO -> "learner_with_other_authority";
            case UNKNOWN -> ROLES_NOT_KNOWN;
        };
    }

    /** Authorities mix role and permission names; only a role the institute assigned outweighs a learner role. */
    private static Staff staffRoleAssigned(String userId, String clientId, Set<String> rest, InstituteRoleLookup lookup) {
        if (!ID.matcher(clientId).matches() || !ID.matcher(userId).matches()) {
            return Staff.NO;
        }
        if (lookup == null) {
            return Staff.UNKNOWN;
        }
        try {
            Set<String> assigned = new HashSet<>();
            lookup.activeRoles(clientId, userId).forEach(r -> assigned.add(upper(r)));
            assigned.retainAll(rest);
            return !assigned.isEmpty() && outweighsLearner(assigned, clientId, lookup) ? Staff.YES : Staff.NO;
        } catch (RuntimeException e) {
            log.warn("Roles at institute {} could not be read: {}", safe(clientId), e.getClass().getSimpleName());
            return Staff.UNKNOWN;
        }
    }

    /** The names of the caller's authorities as the rule compares them: trimmed, in upper case. */
    public static Set<String> authorities(CustomUserDetails user) {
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

    /** A platform super admin on the allowlist. */
    public static boolean isSuperAdmin(CustomUserDetails user) {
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
