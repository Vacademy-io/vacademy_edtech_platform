package vacademy.io.auth_service.feature.user.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.auth.demo.DemoReadOnlyGate;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.enums.UserRoleStatus;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.UserRoleService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Only an ADMIN of an institute may hand out the ADMIN role in that institute.
 *
 * <p>The role/invite endpoints take the target institute and the role names from the request
 * body. The check reads the caller's own user_role rows, not the token or the root flag
 * (same approach as {@code InstituteOAuthClientAccessGuard}).
 *
 * <p>The same rule covers the four commerce roles ({@link AuthConstants#COMMERCE_ROLES}): only
 * an ADMIN of the institute may grant or remove them.
 *
 * <p>Grants of every other role are unchanged, apart from the staged role-name rules of
 * {@link #requireMayGive} ({@code security.role-grants.mode}). Internal (HMAC) routes have no
 * caller to test, so they refuse a commerce role outright
 * ({@link #refuseCommerceRolesWithoutCaller}) and, staged by the same switch, the demo role
 * ({@link #refusePlatformRoleWithoutCaller}), and sign-up drops one from the request (AuthService).
 */
@Component
public class AdminRoleGrantGuard {

    private static final String ADMIN_ROLE = "ADMIN";
    private static final String PLATFORM_ROLE_MESSAGE = "Only a platform super admin can grant this role";

    /**
     * Role rows that make the caller an admin: the real ADMIN plus the legacy global "Admin"
     * row some admins were given (role_name is unique and case-sensitive). A custom role an
     * institute names "admin" is deliberately not one of them.
     */
    private static final List<String> ADMIN_ROLE_ROWS = List.of(ADMIN_ROLE, "Admin");

    /** Roles of the HR module: given by an ADMIN of the institute. Any case, with or without padding. */
    private static final Set<String> ADMIN_GIVEN_ROLES = Set.of("HR_ADMIN", "HR_MANAGER");

    /**
     * The built-in roles staff who are not ADMIN usually hand out through an invitation. The
     * institute's own custom roles count as usual too.
     */
    private static final Set<String> USUAL_ROLES = Set.of("TEACHER", "EVALUATOR", "CONTENT CREATOR",
            "ASSESSMENT CREATOR", "MENTOR", "STUDENT", "PARENT", "GUARDIAN");

    private static final List<String> ACTIVE_ONLY = List.of(UserRoleStatus.ACTIVE.name());

    private final UserRoleRepository userRoleRepository;
    private final RoleRepository roleRepository;
    private final MembershipRuleModes modes;

    @Autowired
    public AdminRoleGrantGuard(UserRoleRepository userRoleRepository, RoleRepository roleRepository,
                               MembershipRuleModes modes) {
        this.userRoleRepository = userRoleRepository;
        this.roleRepository = roleRepository;
        this.modes = modes;
    }

    /** For the ADMIN and commerce rule alone: the staged role-name rules, which read the role catalogue, are off. */
    public AdminRoleGrantGuard(UserRoleRepository userRoleRepository) {
        this(userRoleRepository, null, MembershipRuleModes.of(Mode.OFF, Mode.OFF, Mode.OFF));
    }

    /**
     * Throws 403 when {@code roleNames} grants ADMIN or a commerce role (any case) and the
     * caller is not ADMIN of {@code instituteId}.
     */
    public void requireAdminToGrantAdmin(CustomUserDetails caller, String instituteId, Collection<String> roleNames) {
        requireAdminFor(caller, instituteId, roleNames, "grant");
    }

    /** The same rule for taking those roles away (DELETE /user-roles/remove-user-roles). */
    public void requireAdminToRemoveAdmin(CustomUserDetails caller, String instituteId, Collection<String> roleNames) {
        requireAdminFor(caller, instituteId, roleNames, "remove");
    }

    /**
     * For the internal (HMAC) routes that write role rows. They carry no signed-in caller, so
     * nothing there can prove an admin made the grant: a commerce role is refused outright.
     * Shop staff are added from the Teams screen, which goes through the checks above.
     */
    public static void refuseCommerceRolesWithoutCaller(Collection<String> roleNames) {
        if (roleNames != null && roleNames.stream().anyMatch(AuthConstants::isCommerceRole)) {
            throw new VacademyException(HttpStatus.FORBIDDEN,
                    "Commerce roles can only be granted by an admin from the team screen");
        }
    }

    /**
     * The signed invite and the signed add-user-roles ({@code security.role-grants.mode}, reason
     * {@code platform_role}). The caller is one of our services and not a platform super-admin, so
     * the read-only demo role is not given there, whoever holds it already. HR_ADMIN and HR_MANAGER
     * pass: who asks for them is known to the calling service only. No lookup.
     */
    public void refusePlatformRoleWithoutCaller(GrantRoute route, String clientName, String instituteId,
                                                String targetUserId, Collection<String> roleNames) {
        if (modes.roleGrants() == Mode.OFF || roleNames == null) {
            return;
        }
        List<String> platform = roleNames.stream().filter(AdminRoleGrantGuard::isPlatformRoleName).toList();
        if (platform.isEmpty()) {
            return;
        }
        modes.roleGrant(route, clientName, instituteId, targetUserId, platform, "platform_role");
        if (modes.roleGrants() == Mode.ENFORCE) {
            throw new VacademyException(HttpStatus.FORBIDDEN, PLATFORM_ROLE_MESSAGE);
        }
    }

    /**
     * The role names a route gives, after the route's other checks
     * ({@code security.role-grants.mode}; line {@code ROLE_GRANT_WOULD_REFUSE}):
     * <ul>
     *   <li>{@code platform_role}: the read-only demo role ({@link DemoReadOnlyGate#ROLE}, in any
     *       spelling the gate reads as that role) is given by a platform super-admin only;</li>
     *   <li>{@code role_needs_admin}: HR_ADMIN and HR_MANAGER are given by an ADMIN of
     *       {@code instituteId} only;</li>
     *   <li>{@code role_of_another_institute}, on user-details/update: a name that exists only as
     *       another institute's custom role is not given ({@link RoleService#rolesUsableIn}, as
     *       add-user-roles resolves names). A name no role carries is left to the route, which
     *       ignores it;</li>
     *   <li>{@code role_outside_usual_set}, on invite, never refusing in any mode: a caller who is
     *       not ADMIN gives a built-in role outside {@link #USUAL_ROLES}.</li>
     * </ul>
     * A role the target already holds in the institute is not being given: ACTIVE for
     * add-user-roles and user-details/update, any live status for the invitation routes, which is
     * when each route adds no row for it. A platform super-admin passes.
     *
     * @param targetUserId the account the roles go to; null when the route is creating it
     */
    public void requireMayGive(GrantRoute route, CustomUserDetails caller, String instituteId, String targetUserId,
                               Collection<String> roleNames) {
        Mode mode = modes.roleGrants();
        if (mode == Mode.OFF || roleNames == null || roleNames.isEmpty() || isSuperAdmin(caller)) {
            return;
        }
        String callerId = caller == null ? null : caller.getUserId();
        List<String> names = roleNames.stream().filter(n -> n != null && !n.isBlank()).distinct().toList();
        Giving giving = new Giving(route, caller, instituteId, targetUserId);
        List<Refusal> refusals = new ArrayList<>();
        List<String> outsideUsualSet = List.of();
        try {
            List<String> platform = giving.notHeld(names.stream().filter(AdminRoleGrantGuard::isPlatformRoleName).toList());
            if (!platform.isEmpty()) {
                refusals.add(new Refusal("platform_role", platform, PLATFORM_ROLE_MESSAGE));
            }
            List<String> adminGiven = names.stream().filter(AdminRoleGrantGuard::isAdminGivenRoleName).toList();
            if (!adminGiven.isEmpty() && !giving.callerIsAdmin()) {
                adminGiven = giving.notHeld(adminGiven);
                if (!adminGiven.isEmpty()) {
                    refusals.add(new Refusal("role_needs_admin", adminGiven,
                            "Only an admin of this institute can grant HR roles"));
                }
            }
            if (route == GrantRoute.USER_DETAILS_UPDATE) {
                List<String> foreign = giving.notHeld(onlyOfAnotherInstitute(names, instituteId));
                if (!foreign.isEmpty()) {
                    refusals.add(new Refusal("role_of_another_institute", foreign,
                            "A role of another institute cannot be granted here"));
                }
            }
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            modes.roleGrantCheckFailed(route, callerId, e);
            return;
        }
        if (route == GrantRoute.INVITE && (refusals.isEmpty() || mode != Mode.ENFORCE)) {
            try {
                outsideUsualSet = outsideUsualSet(names, giving);
            } catch (RuntimeException e) {
                // A note that could not be worked out is left out; it decides nothing in any mode.
                modes.roleGrantCheckFailed(route, callerId, e);
            }
        }
        for (Refusal refusal : refusals) {
            modes.roleGrant(route, callerId, instituteId, targetUserId, refusal.names(), refusal.reason());
        }
        if (!outsideUsualSet.isEmpty()) {
            modes.roleGrant(route, callerId, instituteId, targetUserId, outsideUsualSet, "role_outside_usual_set");
        }
        if (mode == Mode.ENFORCE && !refusals.isEmpty()) {
            throw new VacademyException(HttpStatus.FORBIDDEN, refusals.get(0).message());
        }
    }

    private record Refusal(String reason, List<String> names, String message) {
    }

    /** One request's caller and target, read from the tables at most once each and only when a rule asks. */
    private final class Giving {
        private final GrantRoute route;
        private final CustomUserDetails caller;
        private final String instituteId;
        private final String targetUserId;
        private Boolean callerIsAdmin;

        Giving(GrantRoute route, CustomUserDetails caller, String instituteId, String targetUserId) {
            this.route = route;
            this.caller = caller;
            this.instituteId = instituteId;
            this.targetUserId = targetUserId;
        }

        boolean callerIsAdmin() {
            if (callerIsAdmin == null) {
                callerIsAdmin = isAdminOf(caller, instituteId);
            }
            return callerIsAdmin;
        }

        /** {@code names} without the roles the target already holds in the institute. */
        List<String> notHeld(List<String> names) {
            if (names.isEmpty() || targetUserId == null || targetUserId.isBlank() || instituteId == null) {
                return names;
            }
            boolean invitation = route == GrantRoute.INVITE || route == GrantRoute.INVITATION_UPDATE;
            List<UserRole> rows = userRoleRepository.findUserRolesByUserIdAndStatusesAndRoleNames(targetUserId,
                    invitation ? List.copyOf(InviteUserService.LIVE_STATUSES) : ACTIVE_ONLY, names);
            Set<String> held = new HashSet<>();
            if (rows != null) {
                for (UserRole row : rows) {
                    if (instituteId.equals(row.getInstituteId()) && row.getRole() != null) {
                        held.add(row.getRole().getName());
                    }
                }
            }
            return names.stream().filter(n -> !held.contains(n)).toList();
        }
    }

    /** Names that some role carries, none of them a built-in role or a custom role of {@code instituteId}. */
    private List<String> onlyOfAnotherInstitute(List<String> names, String instituteId) {
        if (names.isEmpty()) {
            return names;
        }
        List<Role> found = roleRepository.findByNameIn(names);
        Set<String> known = found == null ? Set.of() : found.stream().map(Role::getName).collect(Collectors.toSet());
        Set<String> usable = RoleService.rolesUsableIn(found, instituteId).stream().map(Role::getName)
                .collect(Collectors.toSet());
        return names.stream().filter(n -> known.contains(n) && !usable.contains(n)).toList();
    }

    /**
     * The built-in roles outside {@link #USUAL_ROLES} that a caller who is not ADMIN gives with this
     * invitation. Names under the two rules above are theirs to report, names no usable role
     * carries give nothing, and a custom role of the institute is usual.
     */
    private List<String> outsideUsualSet(List<String> names, Giving giving) {
        List<String> candidates = names.stream().filter(n -> !USUAL_ROLES.contains(n)
                && !isPlatformRoleName(n) && !isAdminGivenRoleName(n)).toList();
        if (candidates.isEmpty() || giving.callerIsAdmin()) {
            return List.of();
        }
        Set<String> builtIn = RoleService.rolesUsableIn(roleRepository.findByNameIn(candidates), giving.instituteId)
                .stream().filter(r -> r.getInstituteId() == null).map(Role::getName).collect(Collectors.toSet());
        return giving.notHeld(candidates.stream().filter(builtIn::contains).toList());
    }

    private static boolean isAdminRoleName(String name) {
        return name != null && ADMIN_ROLE.equalsIgnoreCase(name.strip());
    }

    /** The demo gate's own reading of a role name, so what it would act on is what is kept back here. */
    private static boolean isPlatformRoleName(String name) {
        return name != null && DemoReadOnlyGate.holdsRole(null, Map.of("", Map.of("roles", List.of(name))));
    }

    private static boolean isAdminGivenRoleName(String name) {
        return name != null && ADMIN_GIVEN_ROLES.contains(name.strip().toUpperCase(Locale.ROOT));
    }

    private static boolean isSuperAdmin(CustomUserDetails caller) {
        try {
            SuperAdminAuthUtil.requireSuperAdmin(caller);
            return true;
        } catch (VacademyException e) {
            return false;
        }
    }

    /** An ACTIVE/INVITED "ADMIN" (or legacy "Admin") row of the caller in {@code instituteId}. */
    private boolean isAdminOf(CustomUserDetails caller, String instituteId) {
        return caller != null && caller.getUserId() != null && instituteId != null && !instituteId.isBlank()
                && userRoleRepository.findFirstByUserIdAndInstituteIdAndRoleNamesAndStatuses(
                        caller.getUserId(), instituteId, ADMIN_ROLE_ROWS,
                        UserRoleService.ACCESS_GRANTING_STATUSES).isPresent();
    }

    private void requireAdminFor(CustomUserDetails caller, String instituteId, Collection<String> roleNames,
                                 String verb) {
        if (roleNames == null) {
            return;
        }
        boolean admin = roleNames.stream().anyMatch(AdminRoleGrantGuard::isAdminRoleName);
        if (!admin && roleNames.stream().noneMatch(AuthConstants::isCommerceRole)) {
            return;
        }
        String message = "Only an admin of this institute can " + verb
                + (admin ? " the ADMIN role" : " commerce roles");
        if (!isAdminOf(caller, instituteId)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, message);
        }
    }
}
