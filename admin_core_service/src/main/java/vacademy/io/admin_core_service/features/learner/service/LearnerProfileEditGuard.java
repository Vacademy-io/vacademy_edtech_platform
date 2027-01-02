package vacademy.io.admin_core_service.features.learner.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.content_scope.service.TeacherEditPolicy;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Who may edit a learner's profile through the learner-info routes (PUT /learner/info/v1/profile
 * and /edit), which take the target user id from the request.
 *
 * <p>Same rule as auth-service's {@code UserAccountAccessGuard}, decided from both users' role
 * rows as auth-service holds them (never from the token's root flag):
 * <ul>
 *   <li>the user themselves, or a platform super-admin: allowed;</li>
 *   <li>anyone else must be staff of an institute the target belongs to, and ADMIN of every
 *       institute where the target is staff. Staff means ADMIN, or COUNSELLOR, or holding only
 *       non-learner roles there: an admin or counsellor who is also enrolled as a learner stays
 *       staff (same as {@code InstituteAccessValidator}), while a learner given TEACHER by
 *       self-signup does not;</li>
 *   <li>changing the e-mail, mobile number or username that signs the target in additionally
 *       needs ADMIN of every institute the target belongs to, except one where the caller is
 *       staff and the target is a learner only;</li>
 *   <li>that same change, for a learner, also takes the right to change learners' logins
 *       ({@link LearnerContactRule}): an admin's, or that of a role an admin allowed it;</li>
 *   <li>a password is only set here by the user themselves; staff use the existing reset
 *       password flow.</li>
 * </ul>
 */
@Component
public class LearnerProfileEditGuard {

    private static final Set<String> ADMIN_ROLE_ROWS = Set.of("ADMIN", "Admin");
    private static final Set<String> LEARNER_ROLES = Set.of("STUDENT", "PARENT", "GUARDIAN");
    /** Roles only an admin hands out, which keep a caller staff when they are also enrolled as a learner. */
    private static final Set<String> LEARNER_OVERRIDING_ROLES = Set.of("ADMIN", "COUNSELLOR");
    private static final Set<String> ACCESS_GRANTING_STATUSES = Set.of("ACTIVE", "INVITED");

    private final AuthService authService;

    /**
     * The per-role Display Settings rule for teachers; see {@link TeacherEditPolicy}. Optional so a
     * guard built by hand (tests, tooling) behaves exactly as before.
     */
    @Autowired(required = false)
    private TeacherEditPolicy teacherEditPolicy;

    /** Who may change what a learner signs in with. Optional for the same reason. */
    @Autowired(required = false)
    private LearnerContactRule learnerContactRule;

    /** Who may link a guardian to a learner. Optional for the same reason. */
    @Autowired(required = false)
    private GuardianLinkRule guardianLinkRule;

    public LearnerProfileEditGuard(AuthService authService) {
        this.authService = authService;
    }

    /**
     * @param requested the user details sent with the edit (may be null): its e-mail, mobile
     *                  number, username and password are compared with what the account holds
     */
    public void requireCanEdit(CustomUserDetails caller, String targetUserId, UserDTO requested) {
        if (caller == null || !StringUtils.hasText(caller.getUserId()) || !StringUtils.hasText(targetUserId)) {
            throw forbidden("You can only edit your own profile");
        }
        if (caller.getUserId().equals(targetUserId) || isSuperAdmin(caller)) {
            return;
        }
        if (SuperAdminAuthUtil.isSuperAdminUserId(targetUserId)) { // a platform account is its owner's to change
            throw forbidden("You can only edit your own profile, or that of a learner of an institute you are staff of");
        }
        if (requested != null && StringUtils.hasText(requested.getPassword())) {
            throw forbidden("A learner's password is changed with Reset password, not with a profile edit");
        }
        Memberships callerRoles = memberships(caller.getUserId());
        Memberships target = memberships(targetUserId);
        boolean staffWhereTargetBelongs = target.belongs.stream().anyMatch(callerRoles::isStaff);
        boolean adminWhereTargetIsStaff = target.staff.stream().allMatch(callerRoles::isAdmin);
        if (!staffWhereTargetBelongs || !adminWhereTargetIsStaff) {
            throw forbidden("You can only edit your own profile, or that of a learner of an institute you are staff of");
        }
        if (teacherEditPolicy != null) {
            // An admin can switch "Allow editing learner details" off for a role in Display Settings.
            // Nothing changes until they do: an absent switch means allowed.
            boolean roleAllows = target.belongs.stream().anyMatch(i -> callerRoles.isStaff(i)
                    && teacherEditPolicy.mayEditLearnerDetails(caller, i,
                            callerRoles.activeRoleNames.getOrDefault(i, Set.of())));
            if (!roleAllows) {
                throw forbidden(TeacherEditPolicy.LEARNER_EDIT_REFUSED);
            }
        }
        if (changesLoginIdentity(targetUserId, requested)) {
            boolean allowed = target.belongs.stream()
                    .filter(callerRoles::isStaff)
                    .anyMatch(here -> mayChangeLoginIdentity(callerRoles, target, here));
            if (!allowed) {
                throw forbidden("Only an admin of every institute this learner belongs to can change their email, mobile number or username");
            }
            requireContactRight("learnerProfile", caller, callerRoles, targetUserId, target,
                    () -> changesContact(targetUserId, requested));
        }
    }

    /**
     * The e-mail or mobile number of a lead is about to change, after
     * {@link #requireCanChangeAccountFrom}. A lead who is a learner too signs in with them, so the
     * change takes what {@link LearnerContactRule} asks for; one who never enrolled holds no role and
     * stays with whoever works on the lead.
     */
    public void requireCanChangeContactOfLead(CustomUserDetails caller, String targetUserId) {
        if (learnerContactRule == null || learnerContactRule.isOff() || caller == null
                || targetUserId == null || targetUserId.equals(caller.getUserId()) || isSuperAdmin(caller)) {
            return;
        }
        Memberships target = memberships(targetUserId);
        if (target.belongs.isEmpty()) {
            return;
        }
        requireContactRight("leadProfile", caller, memberships(caller.getUserId()), targetUserId, target, () -> true);
    }

    private void requireContactRight(String route, CustomUserDetails caller, Memberships callerRoles,
                                     String targetUserId, Memberships target, BooleanSupplier changes) {
        if (learnerContactRule == null || learnerContactRule.isOff()
                || target.belongs.stream().anyMatch(callerRoles::isAdmin) || !changes.getAsBoolean()) {
            return;
        }
        Map<String, Set<String>> staffRoleIds = new HashMap<>();
        target.belongs.stream().filter(callerRoles::isStaff).forEach(i ->
                staffRoleIds.put(i, callerRoles.staffRoleIds.getOrDefault(i, Set.of())));
        learnerContactRule.requireAllowed(route, caller.getUserId(), targetUserId, staffRoleIds);
    }

    /**
     * The per-role Display Settings switch "Allow editing lead profile". The caller is already known
     * to be staff of {@code instituteId}; this only refuses when an admin switched the edit off for
     * their role. Nothing changes until an admin does: an absent switch means allowed, and a failed
     * role lookup also allows (an opt-in restriction must not stop counsellors during an outage).
     */
    public void requireCanEditLead(CustomUserDetails caller, String instituteId) {
        if (teacherEditPolicy == null || caller == null || !StringUtils.hasText(caller.getUserId())
                || !StringUtils.hasText(instituteId) || isSuperAdmin(caller)) {
            return;
        }
        Set<String> roles;
        try {
            roles = memberships(caller.getUserId()).activeRoleNames.getOrDefault(instituteId, Set.of());
        } catch (VacademyException e) {
            return;
        }
        if (!teacherEditPolicy.mayEditLeadProfile(caller, instituteId, roles)) {
            throw forbidden(TeacherEditPolicy.LEAD_EDIT_REFUSED);
        }
    }

    /**
     * For a change made from one institute that applies to the whole account, wherever it is
     * used: its sign-in e-mail or mobile number, or its guardian link. Besides the user
     * themselves and a platform super-admin, the caller must be ADMIN of every institute the
     * account belongs to, except {@code instituteId} when the caller is staff there and the
     * account is a learner only there. An account with no institute role at all (a lead that
     * never enrolled) is only this institute's to change.
     *
     * @param refusal the message of the 403 when the change is not allowed
     */
    public void requireCanChangeAccountFrom(CustomUserDetails caller, String targetUserId, String instituteId,
                                            String refusal) {
        if (caller == null || !StringUtils.hasText(caller.getUserId()) || !StringUtils.hasText(targetUserId)
                || !StringUtils.hasText(instituteId)) {
            throw forbidden(refusal);
        }
        if (caller.getUserId().equals(targetUserId) || isSuperAdmin(caller)) {
            return;
        }
        if (SuperAdminAuthUtil.isSuperAdminUserId(targetUserId)) {
            throw forbidden(refusal);
        }
        Memberships callerRoles = memberships(caller.getUserId());
        Memberships target = memberships(targetUserId);
        boolean allowed = target.belongs.stream().allMatch(i ->
                (i.equals(instituteId) && !target.staff.contains(i) && callerRoles.isStaff(i))
                        || callerRoles.isAdmin(i));
        if (!allowed) {
            throw forbidden(refusal);
        }
    }

    /**
     * The guardian screens of {@code instituteId}: linking a guardian and a learner is for its admins,
     * and for a role an admin allowed it ({@link GuardianLinkRule}). The caller is already known to be
     * staff there.
     */
    public void requireCanLinkGuardian(String route, CustomUserDetails caller, String instituteId) {
        if (guardianLinkRule == null || guardianLinkRule.isOff() || isSuperAdmin(caller)) {
            return;
        }
        guardianLinkRule.requireAllowed(route, caller.getUserId(), instituteId, () -> {
            Memberships roles = memberships(caller.getUserId());
            return roles.isAdmin(instituteId) ? null : roles.staffRoleIds.getOrDefault(instituteId, Set.of());
        });
    }

    /** Whether the user holds a role row (not DELETED) in {@code instituteId}. */
    public boolean belongsTo(String userId, String instituteId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(instituteId)) {
            return false;
        }
        return memberships(userId).belongs.contains(instituteId);
    }

    /** A non-blank e-mail, mobile number or username in the request that differs from the stored one. */
    private boolean changesLoginIdentity(String targetUserId, UserDTO requested) {
        if (requested == null) {
            return false;
        }
        boolean emailSent = StringUtils.hasText(requested.getEmail());
        boolean mobileSent = StringUtils.hasText(requested.getMobileNumber());
        boolean usernameSent = StringUtils.hasText(requested.getUsername());
        if (!emailSent && !mobileSent && !usernameSent) {
            return false;
        }
        UserDTO stored = null;
        try {
            List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(List.of(targetUserId));
            stored = users == null || users.isEmpty() ? null : users.get(0);
        } catch (Exception e) {
            // Unknown stored values: treat a sent value as a change.
        }
        if (stored == null) {
            return true;
        }
        boolean emailChanges = emailSent && !requested.getEmail().trim()
                .equalsIgnoreCase(stored.getEmail() == null ? "" : stored.getEmail().trim());
        boolean mobileChanges = mobileSent && !digits(requested.getMobileNumber()).equals(digits(stored.getMobileNumber()));
        boolean usernameChanges = usernameSent && !requested.getUsername().trim()
                .equalsIgnoreCase(stored.getUsername() == null ? "" : stored.getUsername().trim());
        return emailChanges || mobileChanges || usernameChanges;
    }

    /**
     * {@link #changesLoginIdentity} for {@link LearnerContactRule}: the edit form sends the whole
     * profile, and a mobile number that only gained or lost its country code is the same number.
     */
    private boolean changesContact(String targetUserId, UserDTO requested) {
        UserDTO stored;
        try {
            List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(List.of(targetUserId));
            stored = users == null || users.isEmpty() ? null : users.get(0);
        } catch (Exception e) {
            stored = null; // unknown stored values: a sent value counts as a change
        }
        if (stored == null) {
            return true;
        }
        return differs(requested.getEmail(), stored.getEmail())
                || differs(requested.getUsername(), stored.getUsername())
                || (StringUtils.hasText(requested.getMobileNumber())
                        && !lastTen(requested.getMobileNumber()).equals(lastTen(stored.getMobileNumber())));
    }

    private static boolean differs(String sent, String stored) {
        return StringUtils.hasText(sent) && !sent.trim().equalsIgnoreCase(stored == null ? "" : stored.trim());
    }

    private static String lastTen(String number) {
        String all = digits(number);
        return all.length() <= 10 ? all : all.substring(all.length() - 10);
    }

    private static String digits(String number) {
        return number == null ? "" : number.replaceAll("[^0-9]", "");
    }

    private static boolean mayChangeLoginIdentity(Memberships callerRoles, Memberships target, String instituteId) {
        return target.belongs.stream().allMatch(i ->
                (i.equals(instituteId) && !target.staff.contains(i)) || callerRoles.isAdmin(i));
    }

    private static boolean isSuperAdmin(CustomUserDetails caller) {
        try {
            SuperAdminAuthUtil.requireSuperAdmin(caller);
            return true;
        } catch (VacademyException e) {
            return false;
        }
    }

    /** Role rows from auth-service; a failed lookup refuses the edit rather than allowing it. */
    private Memberships memberships(String userId) {
        List<Map<String, String>> rows;
        try {
            rows = authService.getRoleMembershipsStrict(userId);
        } catch (Exception e) {
            throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Could not check access to this profile, please try again");
        }
        Memberships m = new Memberships();
        for (Map<String, String> row : rows == null ? List.<Map<String, String>>of() : rows) {
            if (row == null) {
                continue;
            }
            String institute = row.get("institute_id");
            String role = row.get("role_name");
            String status = row.get("status") == null ? "" : row.get("status").toUpperCase(Locale.ROOT);
            if (institute == null || role == null) {
                continue;
            }
            if (ACCESS_GRANTING_STATUSES.contains(status)) {
                m.activeRoleNames.computeIfAbsent(institute, k -> new HashSet<>()).add(role);
                if (row.get("role_id") != null && !LEARNER_ROLES.contains(role.toUpperCase(Locale.ROOT))
                        && !InstituteAccessValidator.isCommerceRoleName(role)) {
                    m.staffRoleIds.computeIfAbsent(institute, k -> new HashSet<>()).add(row.get("role_id"));
                }
            }
            if (!"DELETED".equals(status)) {
                m.belongs.add(institute);
                if (!LEARNER_ROLES.contains(role.toUpperCase(Locale.ROOT))) {
                    m.staff.add(institute);
                }
            }
        }
        return m;
    }

    private static VacademyException forbidden(String message) {
        return new VacademyException(HttpStatus.FORBIDDEN, message);
    }

    /** Caller side: active role names per institute. Target side: where it belongs / is staff. */
    private static final class Memberships {
        final Map<String, Set<String>> activeRoleNames = new HashMap<>();
        /** The ids of the active roles that are staff roles. */
        final Map<String, Set<String>> staffRoleIds = new HashMap<>();
        final Set<String> belongs = new HashSet<>();
        final Set<String> staff = new HashSet<>();

        boolean isAdmin(String instituteId) {
            Set<String> names = activeRoleNames.get(instituteId);
            return names != null && names.stream().anyMatch(ADMIN_ROLE_ROWS::contains);
        }

        boolean isStaff(String instituteId) {
            if (isAdmin(instituteId)) {
                return true;
            }
            Set<String> names = activeRoleNames.get(instituteId);
            if (names == null || names.isEmpty()
                    || names.stream().allMatch(InstituteAccessValidator::isCommerceRoleName)) {
                return false;
            }
            boolean learner = names.stream().anyMatch(n -> LEARNER_ROLES.contains(n.toUpperCase(Locale.ROOT)));
            return !learner
                    || names.stream().anyMatch(n -> LEARNER_OVERRIDING_ROLES.contains(n.toUpperCase(Locale.ROOT)));
        }
    }
}
