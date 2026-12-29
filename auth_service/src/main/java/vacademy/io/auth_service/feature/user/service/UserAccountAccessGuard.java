package vacademy.io.auth_service.feature.user.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.admin_core_service.service.UserInstituteLinkClient;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.auth.service.LoginCodeCarriers;
import vacademy.io.auth_service.feature.auth.service.PublicSignupRoles;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.InstituteRoleRow;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.RoleRowTime;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.UserRoleRow;
import vacademy.io.auth_service.feature.user.service.LearnerLoginRights.Right;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.LoginUse;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.TeamRoute;
import vacademy.io.common.auth.dto.organization.OrgTeamDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.enums.UserRoleStatus;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.UserRoleService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Who may touch another user's account (credentials, email, profile) through the public
 * user endpoints, which take the target user id from the request.
 *
 * <p>Always allowed: the user themselves, and a platform super-admin
 * ({@link SuperAdminAuthUtil}). Otherwise the decision is made from both users' user_role
 * rows in the DB, never from the token's root flag or authorities.
 *
 * <p>Vocabulary, per institute:
 * <ul>
 *   <li>caller is ADMIN: holds an ACTIVE/INVITED "ADMIN" (or legacy "Admin") row there;</li>
 *   <li>caller is staff: ADMIN, or holds ACTIVE/INVITED rows there none of which is a learner
 *       role (STUDENT/PARENT/GUARDIAN). A self-signed-up learner given [STUDENT, TEACHER] is
 *       therefore not staff — same rule as admin_core's {@code InstituteAccessValidator}.
 *       A caller whose only rows there are commerce roles (shop staff) is not staff either:
 *       a cashier does not invite users, add roles or read learner logins;</li>
 *   <li>target belongs: has a role row there that is not DELETED;</li>
 *   <li>target is ADMIN / staff: holds an ADMIN / non-learner row there that is not DELETED;</li>
 *   <li>target is shop staff: holds a commerce role row there that is not DELETED. Their
 *       invitation, role rows and access are changed by an ADMIN only, because each of those
 *       routes can take a commerce role away.</li>
 * </ul>
 *
 * <p>A login (username + password, or the email / mobile number used for OTP login) may be
 * managed by staff of an institute the target belongs to, but only by an ADMIN wherever the
 * target is staff: non-ADMIN staff reach learner-only accounts, never a colleague's.
 *
 * <p>A platform super-admin's account is outside all of that: only that person and other platform
 * super-admins see its login or change it, whatever institute it also belongs to.
 *
 * <p>Five staged rules ({@link MembershipRuleModes}) sit on top, each after the rules above have
 * let a request through, so in {@code log} they change no answer and in {@code enforce} they only
 * ever refuse more:
 * <ul>
 *   <li>{@code security.login-membership.live-rows.mode}: where belonging to an institute is what
 *       opens a person's login or account to its staff, it takes a live role row there (ACTIVE,
 *       INVITED, DISABLED or INACTIVE, {@link InviteUserService#LIVE_STATUSES}). For a person who
 *       holds no live row in any institute, a row there that is not DELETED is enough, as without
 *       the rule ({@link #belongsElsewhere}). The sets that hold a caller back (target is ADMIN /
 *       staff / commerce somewhere, and every institute named by {@link #mayChangeLoginIdentity})
 *       keep counting every row that is not DELETED;</li>
 *   <li>{@code security.login-membership.shared-accounts.mode}: the login of a person with live
 *       rows in more than one institute is managed by an ADMIN of all of them, or by staff of the
 *       institute the person joined first ({@link #firstInstitutes}). The same goes for a login our
 *       own services work with for an institute: {@link #loginsKeptFrom}, {@link #codeCarriers};</li>
 *   <li>{@code security.role-grants.mode}: {@link #requireCanAddRoles},
 *       {@link #requireRoleStatusInUse}, {@link #requireNoOwnRoleChange}, and three places that
 *       only write a line: {@link #noteRoleChangeOfColleague}, {@link #noteInviteOfExistingAccount}
 *       and the end of {@link #requireCanChangeRoleStatus};</li>
 *   <li>{@code security.team-writes.mode}: {@link #requireTeamAdmin}, {@link #requireCanJoinTeam} and
 *       {@link #requireDeviceLimitInRange};</li>
 *   <li>{@code security.account-edit.mode}: {@link #requireCanChangeLoginIdentity}.</li>
 * </ul>
 */
@Component
public class UserAccountAccessGuard {

    private static final Set<String> ADMIN_ROLE_ROWS = Set.of("ADMIN", "Admin");
    private static final Set<String> LEARNER_ROLES = Set.of("STUDENT", "PARENT", "GUARDIAN");

    /**
     * What PUT /user-roles/update-role-status is sent: enable, disable, delete (the apps send both
     * spellings) and cancel an invitation.
     */
    private static final Set<String> ROLE_STATUSES_IN_USE = Set.of(UserRoleStatus.ACTIVE.name(),
            UserRoleStatus.DISABLED.name(), UserRoleStatus.DELETED.name(), "DELETE", "CANCEL");

    /** The words {@code LOGIN_MEMBERSHIP_WOULD_REFUSE} names its routes by. */
    private static final String VIEW_LOGIN = "credentialsView";
    private static final String LIST_LOGINS = "credentialsList";
    private static final String CHANGE_LOGIN = "updatePassword";
    private static final String END_LOGINS = "endLogins";
    private static final String SEND_LOGINS = "sendPasswords";
    private static final String OTHER_ROUTE = "other";
    private static final String OPEN_PORTAL = "openPortal";
    private static final String UPDATE_DETAILS = "updateDetails";
    private static final String UPDATE_INVITATION = "updateInvitation";

    /** The status of an organization team until it is deleted. */
    private static final String TEAM_IN_USE = "ACTIVE";

    private static final Logger log = LoggerFactory.getLogger(UserAccountAccessGuard.class);

    private final UserInstituteRoleRepository userInstituteRoleRepository;

    /**
     * Governs only the institute comparison of {@link #requireCanSearchUsers} and
     * {@link #requireCanReadUser}. Off: a staff caller outside the institute is logged as
     * {@code USER_READ_WOULD_REFUSE} and let through. On (default): refused.
     */
    @Value("${security.user-reads.same-institute.enforce:true}")
    private boolean sameInstituteReadsEnforced = true;

    private final UserInstituteLinkClient userInstituteLinkClient;

    /**
     * {@code security.signup-teacher.mode} (env SECURITY_SIGNUP_TEACHER_MODE): where an institute
     * lets learners create courses, public sign-up gives a learner TEACHER besides STUDENT. Such a
     * person is a learner, also for the member list, the user search and other users' details
     * ({@link Memberships#signupTeacherIn}). {@code log} (default) answers as before and writes
     * {@code SIGNUP_TEACHER_NOT_STAFF} when the rule would have refused; {@code enforce} applies it.
     */
    @Value("${security.signup-teacher.mode:log}")
    private String signupTeacherMode = "log";

    private final InstitutePolicyService institutePolicyService;

    private final MembershipRuleModes modes;

    /** Which roles may work with learners' logins. Optional: a guard built by hand is without the rule. */
    @Autowired(required = false)
    private LearnerLoginRights loginRights;

    @Autowired
    public UserAccountAccessGuard(UserInstituteRoleRepository userInstituteRoleRepository,
                                  UserInstituteLinkClient userInstituteLinkClient,
                                  InstitutePolicyService institutePolicyService,
                                  MembershipRuleModes modes) {
        this.userInstituteRoleRepository = userInstituteRoleRepository;
        this.userInstituteLinkClient = userInstituteLinkClient;
        this.institutePolicyService = institutePolicyService;
        this.modes = modes;
    }

    /** With every staged rule in {@code log}, as when no property is set. */
    public UserAccountAccessGuard(UserInstituteRoleRepository userInstituteRoleRepository,
                                  UserInstituteLinkClient userInstituteLinkClient,
                                  InstitutePolicyService institutePolicyService) {
        this(userInstituteRoleRepository, userInstituteLinkClient, institutePolicyService,
                MembershipRuleModes.allLog());
    }

    /**
     * PUT /user-details/update-user (username, password, profile). Besides self / super-admin:
     * an ADMIN of an institute the target belongs to, who is also ADMIN of every institute
     * where the target is staff — so no admin can take over another institute's staff account.
     */
    public void requireCanEditAccount(CustomUserDetails caller, String targetUserId) {
        if (isSelfOrSuperAdmin(caller, targetUserId)) {
            return;
        }
        refusePlatformAccount(targetUserId, "You can only change your own account, or that of a member of an institute you administer");
        Memberships callerRoles = callerMemberships(caller);
        Memberships target = targetMemberships(rows(targetUserId));
        boolean sharedAdmin = target.belongs.stream().anyMatch(callerRoles::isAdmin);
        boolean staffElsewhere = target.staff.stream().anyMatch(i -> !callerRoles.isAdmin(i));
        if (!sharedAdmin || staffElsewhere) {
            throw forbidden("You can only change your own account, or that of a member of an institute you administer");
        }
        if (!withheldByLoginSwitches(OTHER_ROUTE, caller.getUserId(), callerRoles, Map.of(targetUserId, target),
                callerRoles::isAdmin, false).isEmpty()) {
            throw forbidden("You can only change your own account, or that of a member of an institute you administer");
        }
    }

    /**
     * PUT /user-details/update-user, after {@link #requireCanEditAccount}
     * ({@code security.account-edit.mode}, reason {@code login_identity}): the username, email or
     * mobile number of another person changes only as {@link #mayChangeLoginIdentity} allows. The
     * request names no institute, so that is an ADMIN of every institute the person belongs to.
     *
     * @param loginIdentityChanges compares the request with the stored account; asked only when the
     *                             caller is not such an ADMIN
     */
    public void requireCanChangeLoginIdentity(CustomUserDetails caller, String targetUserId,
                                              BooleanSupplier loginIdentityChanges) {
        Mode mode = modes.accountEdit();
        if (mode == Mode.OFF || isSelfOrSuperAdmin(caller, targetUserId)) {
            return;
        }
        boolean allowed;
        try {
            allowed = mayChangeLoginIdentity(callerMemberships(caller), targetMemberships(rows(targetUserId)), null)
                    || !loginIdentityChanges.getAsBoolean();
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            modes.accountEditCheckFailed(caller.getUserId(), e);
            return;
        }
        if (allowed) {
            return;
        }
        modes.loginIdentity(caller.getUserId(), targetUserId);
        if (mode == Mode.ENFORCE) {
            throw forbidden("Only an admin of every institute this user belongs to can change their username, "
                    + "email or mobile number");
        }
    }

    /**
     * GET /user/user-credentials/{userId} (returns the stored password). Besides self /
     * super-admin: staff of an institute the target belongs to (the admin dashboard shows
     * learner and guardian logins to teachers and custom roles too), who is ADMIN wherever the
     * target is staff. The institute also allows their role to see learners' logins
     * ({@link LearnerLoginRights}).
     */
    public void requireCanViewCredentials(CustomUserDetails caller, String targetUserId) {
        requireCanManageLogin(VIEW_LOGIN, Right.VIEW, caller, targetUserId, "You cannot view this user's login details");
    }

    /**
     * POST /user-operation/update-password (sets username / password and mails them to the
     * user). Same rule as viewing them, with the right to change learners' logins.
     */
    public void requireCanChangeCredentials(CustomUserDetails caller, String targetUserId) {
        requireCanManageLogin(CHANGE_LOGIN, Right.EDIT, caller, targetUserId,
                "You cannot change this user's login details");
    }

    /**
     * POST /user-operation/end-logins: the rule of {@link #requireCanChangeCredentials} for each of
     * {@code targetUserIds} in turn, all or nothing. The two login-membership switches are asked once
     * for the whole request, so they write one line each however many people it names.
     */
    public void requireCanEndLogins(CustomUserDetails caller, List<String> targetUserIds) {
        String message = "You cannot change this user's login details";
        Map<String, Memberships> given = new LinkedHashMap<>();
        Memberships callerRoles = null;
        for (String targetUserId : targetUserIds) {
            if (isSelfOrSuperAdmin(caller, targetUserId)) {
                continue;
            }
            refusePlatformAccount(targetUserId, message);
            if (callerRoles == null) {
                callerRoles = callerMemberships(caller);
            }
            Memberships target = targetMemberships(rows(targetUserId));
            if (!canManageLogin(callerRoles, target)) {
                throw forbidden(message);
            }
            given.put(targetUserId, target);
        }
        if (callerRoles != null && !withheldByLoginSwitches(END_LOGINS, caller.getUserId(), callerRoles, given,
                callerRoles::isStaff, targetUserIds.size() > 1).isEmpty()) {
            throw forbidden(message);
        }
    }

    private void requireCanManageLogin(String route, Right right, CustomUserDetails caller, String targetUserId,
                                       String message) {
        if (isSelfOrSuperAdmin(caller, targetUserId)) {
            return;
        }
        refusePlatformAccount(targetUserId, message);
        Memberships callerRoles = callerMemberships(caller);
        Memberships target = targetMemberships(rows(targetUserId));
        if (!canManageLogin(callerRoles, target)) {
            throw forbidden(message);
        }
        if (!withheldByLoginSwitches(route, caller.getUserId(), callerRoles, Map.of(targetUserId, target),
                callerRoles::isStaff, false).isEmpty()) {
            throw forbidden(message);
        }
        if (!withheldByLoginRights(right, route, caller.getUserId(), callerRoles, Map.of(targetUserId, target))
                .isEmpty()) {
            throw forbidden(right.refusal());
        }
    }

    /**
     * A member of staff opens a learner's portal in the name of {@code instituteId}: an admin of it,
     * or staff of it whose role was allowed that ({@link LearnerLoginRights}).
     */
    public void requireCanOpenPortal(String instituteId, String staffUserId, String learnerId) {
        if (loginRights == null || loginRights.mode() == Mode.OFF || SuperAdminAuthUtil.isSuperAdminUserId(staffUserId)) {
            return;
        }
        boolean enforce = loginRights.mode() == Mode.ENFORCE;
        try {
            if (mayUseLogins(callerMemberships(staffUserId), loginRights.allowedTo(staffUserId, Right.PORTAL))
                    .test(instituteId)) {
                return;
            }
        } catch (RuntimeException e) {
            if (enforce) {
                throw e;
            }
            loginRights.checkFailed(Right.PORTAL, OPEN_PORTAL, staffUserId, e);
            return;
        }
        loginRights.refused(Right.PORTAL, OPEN_PORTAL, staffUserId, instituteId, learnerId, 1, 1);
        if (enforce) {
            throw forbidden(Right.PORTAL.refusal());
        }
    }

    /**
     * What the caller may do with learners' logins of an institute, for the screens to follow.
     *
     * @param enforced whether the rule is on; when it is not, the screens keep to their own settings
     */
    public record LoginRightsOfCaller(boolean enforced, boolean view, boolean edit, boolean portal) {
    }

    public LoginRightsOfCaller loginRightsOf(CustomUserDetails caller, String instituteId) {
        boolean enforced = loginRights != null && loginRights.mode() == Mode.ENFORCE;
        if (!enforced || isSuperAdmin(caller)) {
            return new LoginRightsOfCaller(enforced, true, true, true);
        }
        Memberships callerRoles = callerMemberships(caller);
        Predicate<Right> may = right -> mayUseLogins(callerRoles, loginRights.allowedTo(caller.getUserId(), right))
                .test(instituteId);
        return new LoginRightsOfCaller(true, may.test(Right.VIEW), may.test(Right.EDIT), may.test(Right.PORTAL));
    }

    /** The institutes whose learners' logins this member of staff may use: as an admin, or by their role. */
    private static Predicate<String> mayUseLogins(Memberships callerRoles, Predicate<String> allowedByRole) {
        return institute -> callerRoles.isAdmin(institute)
                || callerRoles.isStaff(institute) && allowedByRole.test(institute);
    }

    /**
     * {@link LearnerLoginRights}, for the logins every rule before it gives the viewer ({@code given},
     * never the viewer's own). Writes its line and returns the people it takes away again: nobody
     * unless it is enforced. A person counts in the institutes where they hold a live row, or, holding
     * none, where a row is not DELETED, as in {@link #belongsElsewhere}.
     */
    private Set<String> withheldByLoginRights(Right right, String route, String viewerUserId, Memberships callerRoles,
                                              Map<String, Memberships> given) {
        if (loginRights == null || loginRights.mode() == Mode.OFF || given.isEmpty()) {
            return Set.of();
        }
        boolean enforce = loginRights.mode() == Mode.ENFORCE;
        Set<String> withheld = new LinkedHashSet<>();
        try {
            Predicate<String> opens = mayUseLogins(callerRoles, loginRights.allowedTo(viewerUserId, right));
            given.forEach((id, person) -> {
                // An admin of an institute the person belongs to is not asked: the rules before decided.
                if (person.belongs.stream().noneMatch(callerRoles::isAdmin) && belongsElsewhere(person, opens)) {
                    withheld.add(id);
                }
            });
        } catch (RuntimeException e) {
            if (enforce) {
                throw e;
            }
            loginRights.checkFailed(right, route, viewerUserId, e);
            return Set.of();
        }
        if (withheld.isEmpty()) {
            return Set.of();
        }
        Set<String> workedIn = new java.util.TreeSet<>();
        withheld.forEach(id -> given.get(id).belongs.stream().filter(callerRoles::isStaff).forEach(workedIn::add));
        loginRights.refused(right, route, viewerUserId, workedIn.stream().findFirst().orElse(null),
                given.size() == 1 ? withheld.iterator().next() : null, withheld.size(), given.size());
        return enforce ? withheld : Set.of();
    }

    /**
     * Of {@code targetUserIds}, the ones whose stored password the caller may see (same rule
     * as {@link #requireCanViewCredentials}). Two queries, and one more when the shared-accounts
     * switch is not off and someone in the list holds live rows in several institutes, whatever the
     * list size. Used by the Teams listing to leave out the rest.
     */
    public Set<String> loginsCallerMayView(CustomUserDetails caller, Collection<String> targetUserIds) {
        return loginsViewerMayView(OTHER_ROUTE, caller == null ? null : caller.getUserId(), () -> isSuperAdmin(caller),
                targetUserIds, true);
    }

    /**
     * {@link #loginsCallerMayView} for POST /user/users-credential, which the login-membership lines
     * name {@code credentialsList}.
     */
    public Set<String> loginsCallerMayList(CustomUserDetails caller, Collection<String> targetUserIds) {
        return loginsViewerMayView(LIST_LOGINS, caller == null ? null : caller.getUserId(), () -> isSuperAdmin(caller),
                targetUserIds, true);
    }

    /**
     * {@link #loginsCallerMayView} for a viewer known by user id: one of our services asks for
     * the signed-in person who will see the answer (the learner list and its exports). A
     * platform super-admin is recognised by id.
     */
    public Set<String> loginsShownTo(String viewerUserId, Collection<String> targetUserIds) {
        return loginsViewerMayView(OTHER_ROUTE, viewerUserId, () -> SuperAdminAuthUtil.isSuperAdminUserId(viewerUserId),
                targetUserIds, true);
    }

    /**
     * {@link #loginsShownTo} for a message this person has sent to the logins' owners: they do not read
     * the logins themselves, so {@link LearnerLoginRights} is not asked.
     */
    public Set<String> loginsUserMayView(String viewerUserId, Collection<String> targetUserIds) {
        return loginsViewerMayView(OTHER_ROUTE, viewerUserId, () -> SuperAdminAuthUtil.isSuperAdminUserId(viewerUserId),
                targetUserIds, false);
    }

    private Set<String> loginsViewerMayView(String route, String viewerUserId, BooleanSupplier viewerIsSuperAdmin,
                                            Collection<String> targetUserIds, boolean shown) {
        if (targetUserIds == null || targetUserIds.isEmpty() || viewerUserId == null) {
            return Set.of();
        }
        Set<String> ids = targetUserIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (ids.isEmpty()) {
            return Set.of();
        }
        if (viewerIsSuperAdmin.getAsBoolean()) {
            return ids;
        }
        Memberships callerRoles = callerMemberships(viewerUserId);
        Map<String, List<InstituteRoleRow>> byUser = rowsByUser(ids);
        Set<String> allowed = new HashSet<>();
        // The other people whose login the rule above gives the viewer: what the two switches look at.
        Map<String, Memberships> given = new LinkedHashMap<>();
        for (String id : ids) {
            if (id.equals(viewerUserId)) {
                allowed.add(id);
                continue;
            }
            if (SuperAdminAuthUtil.isSuperAdminUserId(id)) {
                continue;
            }
            Memberships target = targetMemberships(byUser.getOrDefault(id, List.of()));
            if (canManageLogin(callerRoles, target)) {
                allowed.add(id);
                given.put(id, target);
            }
        }
        Set<String> withheld = withheldByLoginSwitches(route, viewerUserId, callerRoles, given, callerRoles::isStaff, true);
        allowed.removeAll(withheld);
        if (shown) {
            given.keySet().removeAll(withheld);
            allowed.removeAll(withheldByLoginRights(Right.VIEW, route, viewerUserId, callerRoles, given));
        }
        return allowed;
    }

    /**
     * Of {@code userIds}, the people whose login {@code instituteId} does not get
     * ({@code security.login-membership.shared-accounts.mode}), for what one of our services does with
     * a login in the name of an institute. A login opens every institute its owner belongs to, so
     * someone with live rows in several is given to the one they joined first
     * ({@link #firstInstitutes}), and to a viewer who is staff of that one or ADMIN of all of them.
     * Whoever works in another institute is kept back also from the one they joined first, unless the
     * viewer is ADMIN wherever they work: as with {@link #requireCanViewCredentials}, a login that
     * opens an institute's staff screens is not another institute's to give away. Someone whose only
     * live row is in {@code instituteId}, or who has none anywhere, is not kept back.
     *
     * <p>Nobody is kept back in {@code off} and {@code log}; {@code log} writes the line. At most
     * three queries, however many people are named.
     *
     * @param instituteId  the institute the login is for; when null, everyone who belongs to several
     *                     is decided by the viewer alone
     * @param viewerUserId the signed-in person who gets it; null when nobody does, as in an automation
     */
    public Set<String> loginsKeptFrom(LoginUse use, String instituteId, String viewerUserId,
                                      Collection<String> userIds) {
        Mode mode = modes.sharedAccounts();
        if (mode == Mode.OFF || userIds == null || SuperAdminAuthUtil.isSuperAdminUserId(viewerUserId)) {
            return Set.of();
        }
        Set<String> ids = userIds.stream().filter(id -> !isBlank(id) && !id.equals(viewerUserId))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (ids.isEmpty()) {
            return Set.of();
        }
        Map<String, KeptBack> kept;
        try {
            kept = keptBack(instituteId, viewerUserId, ids);
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            modes.sharedAccountsCheckFailed(use.word(), viewerUserId, e);
            return Set.of();
        }
        if (kept.isEmpty()) {
            return Set.of();
        }
        if (ids.size() == 1) {
            Map.Entry<String, KeptBack> one = kept.entrySet().iterator().next();
            modes.loginKept(use, instituteId, viewerUserId, one.getKey(), one.getValue().reason(),
                    one.getValue().institutes());
        } else {
            modes.loginsKept(use, instituteId, viewerUserId, kept.size(), ids.size(),
                    kept.values().stream().map(KeptBack::reason).distinct().sorted().collect(Collectors.joining(",")));
        }
        return mode == Mode.ENFORCE ? kept.keySet() : Set.of();
    }

    /** {@link #loginsKeptFrom} for one person. */
    public boolean isLoginKeptFrom(LoginUse use, String instituteId, String viewerUserId, String userId) {
        return !isBlank(userId) && loginsKeptFrom(use, instituteId, viewerUserId, List.of(userId)).contains(userId);
    }

    /** Why {@link #loginsKeptFrom} names a person, and the number of institutes they belong to. */
    private record KeptBack(String reason, int institutes) {
    }

    /** The people {@link #loginsKeptFrom} names. */
    private Map<String, KeptBack> keptBack(String instituteId, String viewerUserId, Set<String> ids) {
        Map<String, List<InstituteRoleRow>> byUser = rowsByUser(ids);
        Map<String, Memberships> toDecide = new LinkedHashMap<>();
        for (String id : ids) {
            Memberships person = targetMemberships(byUser.getOrDefault(id, List.of()));
            Set<String> live = liveInstitutes(person);
            boolean only = live.size() == 1 && (isBlank(instituteId) || live.contains(instituteId));
            if (!live.isEmpty() && !only) {
                toDecide.put(id, person);
            }
        }
        if (toDecide.isEmpty()) {
            return Map.of();
        }
        Map<String, Set<String>> first = firstInstitutes(toDecide.keySet(), toDecide);
        Memberships viewer = isBlank(viewerUserId) ? new Memberships() : callerMemberships(viewerUserId);
        Map<String, KeptBack> kept = new LinkedHashMap<>();
        toDecide.forEach((id, person) -> {
            Set<String> live = liveInstitutes(person);
            Set<String> joinedFirst = first.getOrDefault(id, Set.of());
            if ((isBlank(instituteId) || !joinedFirst.contains(instituteId))
                    && joinedFirst.stream().noneMatch(viewer::isStaff) && !live.stream().allMatch(viewer::isAdmin)) {
                kept.put(id, new KeptBack("later_institute", live.size()));
            } else if (worksOutside(person, instituteId, viewer)) {
                kept.put(id, new KeptBack("staff_elsewhere", live.size()));
            }
        });
        return kept;
    }

    /** Whether the person works in an institute other than {@code instituteId} the viewer is not ADMIN of. */
    private static boolean worksOutside(Memberships person, String instituteId, Memberships viewer) {
        return person.liveStaff.stream().anyMatch(i -> i != null && !i.equals(instituteId) && !viewer.isAdmin(i));
    }

    /**
     * The institutes whose own WhatsApp account may carry a sign-in code for this person
     * ({@link LoginCodeCarriers#of}); for someone who belongs to several, the one they joined first, and
     * not that one either when they work in another, by the switch {@link #loginsKeptFrom} follows.
     * Which codes are not accepted is written where they are checked.
     */
    public List<String> codeCarriers(User user) {
        List<String> all = LoginCodeCarriers.of(user);
        if (modes.sharedAccounts() != Mode.ENFORCE || all == null || all.size() < 2) {
            return all;
        }
        String userId = user.getId();
        Memberships person = targetMemberships(rows(userId));
        if (liveInstitutes(person).size() < 2) {
            return all;
        }
        Set<String> first = firstInstitutes(List.of(userId), Map.of(userId, person)).getOrDefault(userId, Set.of());
        Memberships nobody = new Memberships();
        return all.stream().filter(i -> first.contains(i) && !worksOutside(person, i, nobody)).toList();
    }

    /**
     * The institute a WhatsApp code goes out from when this person signs in at {@code instituteId}:
     * that one, or the one they joined first where a code of the other would not be accepted
     * ({@link #codeCarriers}). Empty when no institute's code would be: then none is sent.
     */
    public Optional<String> codeSender(User user, String instituteId) {
        List<String> all = LoginCodeCarriers.of(user);
        List<String> carriers = codeCarriers(user);
        boolean leftOut = all != null && all.contains(instituteId) && !carriers.contains(instituteId);
        return leftOut ? carriers.stream().findFirst() : Optional.of(instituteId);
    }

    /**
     * Of {@code targetUserIds}, the ones whose name and photo the caller may see: the caller
     * themself, and anyone holding a role in an institute where the caller holds an active role
     * (learners see their teachers and classmates). Users with no institute role at all are
     * kept, because nothing ties them to another institute. Super-admins see everyone. Two
     * queries whatever the list size.
     */
    public Set<String> namesCallerMayView(CustomUserDetails caller, Collection<String> targetUserIds) {
        if (targetUserIds == null || targetUserIds.isEmpty() || caller == null || caller.getUserId() == null) {
            return Set.of();
        }
        Set<String> ids = targetUserIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (ids.isEmpty() || isSuperAdmin(caller)) {
            return ids;
        }
        Set<String> callerInstitutes = callerMemberships(caller).callerRoleNames.keySet();
        List<UserRoleRow> all = userInstituteRoleRepository.findInstituteRolesByUserIds(ids);
        Map<String, Set<String>> belongs = new HashMap<>();
        if (all != null) {
            for (UserRoleRow row : all) {
                if (row.getRoleName() == null || UserRoleStatus.DELETED.name().equals(row.getStatus())) {
                    continue;
                }
                belongs.computeIfAbsent(row.getUserId(), k -> new HashSet<>()).add(row.getInstituteId());
            }
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (String id : ids) {
            Set<String> in = belongs.get(id);
            if (id.equals(caller.getUserId()) || in == null || in.stream().anyMatch(callerInstitutes::contains)) {
                allowed.add(id);
            }
        }
        return allowed;
    }

    /**
     * PUT /user-invitation/update (name, email, roles in {@code instituteId}; then mails the
     * user's username and password to the — possibly new — email). Besides super-admin: staff
     * of {@code instituteId} that the target belongs to; ADMIN of it when the target is ADMIN
     * there; and an email change only as {@link #mayChangeLoginIdentity} allows, because the
     * email is the account's global identity and the reminder carries its password.
     * {@code emailChanges} is evaluated only after the membership checks, so an outsider cannot
     * use the endpoint to learn which user ids exist.
     */
    public void requireCanUpdateInvitation(CustomUserDetails caller, String instituteId, String targetUserId,
                                           BooleanSupplier emailChanges) {
        if (isSuperAdmin(caller)) {
            return;
        }
        Memberships callerRoles = callerMemberships(requireCaller(caller, "Only staff of this institute can update an invitation"));
        if (isBlank(instituteId) || isBlank(targetUserId)) {
            throw forbidden("Only staff of this institute can update an invitation");
        }
        refusePlatformAccount(targetUserId, "Only staff of this institute can update an invitation");
        Memberships target = targetMemberships(rows(targetUserId));
        if (!callerRoles.isStaff(instituteId) || !target.belongs.contains(instituteId)) {
            throw forbidden("Only staff of this institute can update an invitation");
        }
        if (target.admin.contains(instituteId) && !callerRoles.isAdmin(instituteId)) {
            throw forbidden("Only an admin of this institute can update an admin's invitation");
        }
        if (target.commerce.contains(instituteId) && !callerRoles.isAdmin(instituteId)) {
            throw forbidden("Only an admin of this institute can update a commerce staff member's invitation");
        }
        if (!mayChangeLoginIdentity(callerRoles, target, instituteId)) {
            if (emailChanges.getAsBoolean()) {
                throw forbidden("Only an admin of every institute this user belongs to can change their email");
            }
        } else {
            requireLoginIdentityRight(UPDATE_INVITATION, caller, callerRoles, targetUserId, target, emailChanges);
        }
        requireLiveRowIn(instituteId, caller, targetUserId, target, "Only staff of this institute can update an invitation");
    }

    /**
     * POST /user-invitation/resend-invitation (emails the member their login details, branded
     * as {@code instituteId}). Besides super-admin: staff of {@code instituteId} that the target
     * belongs to, and ADMIN of it when the target is ADMIN there — the same rule as updating an
     * invitation, minus the email change. The mail only ever goes to the member's own address.
     */
    public void requireCanResendLogin(CustomUserDetails caller, String instituteId, String targetUserId) {
        if (isSuperAdmin(caller)) {
            return;
        }
        Memberships callerRoles = callerMemberships(requireCaller(caller, "Only staff of this institute can resend login details"));
        if (isBlank(instituteId) || isBlank(targetUserId)) {
            throw forbidden("Only staff of this institute can resend login details");
        }
        refusePlatformAccount(targetUserId, "Only staff of this institute can resend login details");
        Memberships target = targetMemberships(rows(targetUserId));
        if (!callerRoles.isStaff(instituteId) || !target.belongs.contains(instituteId)) {
            throw forbidden("Only staff of this institute can resend login details");
        }
        if (target.admin.contains(instituteId) && !callerRoles.isAdmin(instituteId)) {
            throw forbidden("Only an admin of this institute can resend an admin's login details");
        }
        requireLiveRowIn(instituteId, caller, targetUserId, target, "Only staff of this institute can resend login details");
    }

    /**
     * GET /login-sessions (a member's logins in {@code instituteId}: IP, device, place). Besides
     * self / super-admin: staff of {@code instituteId} (not a learner there, not commerce-only);
     * ADMIN of it when the target works there too, so a teacher cannot see where an admin or a
     * colleague logs in from; and never a platform account. Only rows of {@code instituteId} are
     * ever read, so no other institute's logins show.
     */
    public void requireCanViewLoginSessions(CustomUserDetails caller, String instituteId, String targetUserId) {
        if (isBlank(instituteId)) {
            throw forbidden("Only staff of this institute can see login sessions");
        }
        if (isSelfOrSuperAdmin(caller, targetUserId)) {
            return;
        }
        refusePlatformAccount(targetUserId, "Only staff of this institute can see login sessions");
        Memberships callerRoles = callerMemberships(caller);
        if (!callerRoles.isStaff(instituteId)) {
            throw forbidden("Only staff of this institute can see login sessions");
        }
        if (!callerRoles.isAdmin(instituteId) && targetMemberships(rows(targetUserId)).staff.contains(instituteId)) {
            throw forbidden("Only an admin of this institute can see a staff member's login sessions");
        }
    }

    /**
     * POST /user-details/update?userId=&instituteId= (profile incl. email and mobile number,
     * plus role rows added / marked DELETED in {@code instituteId}).
     * <ul>
     *   <li>super-admin: anything;</li>
     *   <li>the user themselves: their own profile; adding roles needs staff of
     *       {@code instituteId} (no joining an institute as staff by editing yourself), and only
     *       their own rows of {@code instituteId} may be deleted;</li>
     *   <li>anyone else: staff of {@code instituteId} that the target belongs to, ADMIN of it
     *       when the target is ADMIN there, only the target's rows of {@code instituteId} may be
     *       deleted, and an email / mobile change only as {@link #mayChangeLoginIdentity} allows.</li>
     * </ul>
     * Granting ADMIN is checked separately by {@link AdminRoleGrantGuard}.
     */
    public void requireCanUpdateDetails(CustomUserDetails caller, String instituteId, String targetUserId,
                                        BooleanSupplier loginIdentityChanges, Collection<String> addRoleNames,
                                        Collection<String> deleteUserRoleIds) {
        if (isSuperAdmin(caller)) {
            return;
        }
        Memberships callerRoles = callerMemberships(requireCaller(caller, "You cannot update this user"));
        if (isBlank(instituteId) || isBlank(targetUserId)) {
            throw forbidden("You cannot update this user");
        }
        boolean self = caller.getUserId().equals(targetUserId);
        Memberships target = null;
        if (self) {
            if (addRoleNames != null && !addRoleNames.isEmpty() && !callerRoles.isStaff(instituteId)) {
                throw forbidden("Only staff of this institute can add roles");
            }
        } else {
            refusePlatformAccount(targetUserId, "Only staff of this institute can update its members");
            target = targetMemberships(rows(targetUserId));
            switch (memberChange(callerRoles, target, target.belongs, instituteId)) {
                case NOT_STAFF, NOT_MEMBER -> throw forbidden("Only staff of this institute can update its members");
                case ADMIN_TARGET -> throw forbidden("Only an admin of this institute can update an admin");
                case COMMERCE_TARGET -> throw forbidden("Only an admin of this institute can update a commerce staff member");
                case ALLOWED -> { }
            }
            if (!mayChangeLoginIdentity(callerRoles, target, instituteId)) {
                if (loginIdentityChanges.getAsBoolean()) {
                    throw forbidden("Only an admin of every institute this user belongs to can change their email or mobile number");
                }
            } else {
                requireLoginIdentityRight(UPDATE_DETAILS, caller, callerRoles, targetUserId, target, loginIdentityChanges);
            }
        }
        if (deleteUserRoleIds != null && !deleteUserRoleIds.isEmpty()) {
            Set<String> ids = deleteUserRoleIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
            List<UserRoleRow> found = ids.isEmpty() ? List.of() : userInstituteRoleRepository.findRowsByIds(ids);
            boolean foreign = found == null || found.size() != ids.size() || found.stream().anyMatch(r ->
                    !targetUserId.equals(r.getUserId()) || !instituteId.equals(r.getInstituteId()));
            if (foreign) {
                throw forbidden("Only this user's roles in this institute can be removed");
            }
        }
        if (target != null) {
            requireLiveRowIn(instituteId, caller, targetUserId, target, "Only staff of this institute can update its members");
        }
    }

    /**
     * The role rows of one's own account in {@code instituteId} are added to or removed by an ADMIN of
     * it, not by oneself ({@code security.role-grants.mode}, reason {@code own_roles}). After the other
     * checks of POST /user-details/update, POST /user-roles/add-user-roles (from
     * {@link #requireCanAddRoles}), PUT /user-invitation/update and POST /user-invitation/invite, where
     * the target is the account the address belongs to. Naming roles one holds there already is no
     * change and passes, as do a request that names none, an ADMIN there and a platform super-admin.
     *
     * @param roleNames         the roles to add; for an invitation update the whole list to hold
     * @param deleteUserRoleIds user-details/update: the role rows to remove. Null on the other routes
     */
    public void requireNoOwnRoleChange(GrantRoute route, CustomUserDetails caller, String instituteId,
                                       String targetUserId, Collection<String> roleNames,
                                       Collection<String> deleteUserRoleIds) {
        Mode mode = modes.roleGrants();
        Set<String> named = namesIn(roleNames);
        boolean removesRows = deleteUserRoleIds != null && !deleteUserRoleIds.isEmpty();
        if (mode == Mode.OFF || (named.isEmpty() && !removesRows) || caller == null || caller.getUserId() == null
                || !caller.getUserId().equals(targetUserId) || isSuperAdmin(caller)) {
            return;
        }
        Set<String> changed;
        try {
            List<InstituteRoleRow> own = rows(caller.getUserId());
            if (callerMemberships(own).isAdmin(instituteId)) {
                return;
            }
            changed = changedRoleNames(route, own, instituteId, named);
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            modes.roleGrantCheckFailed(route, caller.getUserId(), e);
            return;
        }
        if (changed.isEmpty() && !removesRows) {
            return;
        }
        modes.roleGrant(route, caller.getUserId(), instituteId, targetUserId, changed, "own_roles");
        if (mode == Mode.ENFORCE) {
            throw forbidden("Only an admin of this institute can change their own roles");
        }
    }

    /**
     * POST /user-roles/add-user-roles, after {@link #requireStaffOf} and
     * {@link #requireNotPlatformAccount} ({@code security.role-grants.mode}): roles are added to a
     * person of the institute, by the rule {@link #requireCanUpdateDetails} puts to a change of
     * someone else's roles ({@link #memberChange}). The target holds a live role row in
     * {@code instituteId} (reason {@code target_not_member}), and the caller is ADMIN of it when the
     * target is ADMIN or commerce staff there ({@code staff_target_needs_admin}). One's own account is
     * {@link #requireNoOwnRoleChange}'s; a platform super-admin passes.
     */
    public void requireCanAddRoles(CustomUserDetails caller, String instituteId, String targetUserId,
                                   Collection<String> roleNames) {
        Mode mode = modes.roleGrants();
        if (mode == Mode.OFF || caller == null || caller.getUserId() == null || isSuperAdmin(caller)) {
            return;
        }
        if (caller.getUserId().equals(targetUserId)) {
            requireNoOwnRoleChange(GrantRoute.ADD_USER_ROLES, caller, instituteId, targetUserId, roleNames, null);
            return;
        }
        MemberChange outcome;
        try {
            Memberships target = targetMemberships(rows(targetUserId));
            outcome = memberChange(callerMemberships(caller), target, target.live, instituteId);
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            modes.roleGrantCheckFailed(GrantRoute.ADD_USER_ROLES, caller.getUserId(), e);
            return;
        }
        String reason;
        String message;
        switch (outcome) {
            case NOT_MEMBER -> {
                reason = "target_not_member";
                message = "Roles can be added only to a member of this institute";
            }
            case ADMIN_TARGET -> {
                reason = "staff_target_needs_admin";
                message = "Only an admin of this institute can add roles to an admin";
            }
            case COMMERCE_TARGET -> {
                reason = "staff_target_needs_admin";
                message = "Only an admin of this institute can add roles to a commerce staff member";
            }
            default -> {
                // ALLOWED, or NOT_STAFF: whether the caller is staff here is requireStaffOf's to say.
                return;
            }
        }
        modes.roleGrant(GrantRoute.ADD_USER_ROLES, caller.getUserId(), instituteId, targetUserId, roleNames, reason);
        if (mode == Mode.ENFORCE) {
            throw forbidden(message);
        }
    }

    /**
     * DELETE /user-roles/remove-user-roles and PUT /user-invitation/update, after their checks
     * ({@code security.role-grants.mode}, reason {@code staff_changes_staff}). Never refuses: it
     * writes the line when a caller who is not ADMIN of {@code instituteId} changes the roles of
     * another person who works there (holds a live role row that is not a learner role).
     *
     * @param roleNames remove-user-roles: the roles to take away. Invitation update: the whole list
     *                  the person is to hold, null when the request sends none.
     */
    public void noteRoleChangeOfColleague(GrantRoute route, CustomUserDetails caller, String instituteId,
                                          String targetUserId, Collection<String> roleNames) {
        if (modes.roleGrants() == Mode.OFF || roleNames == null || caller == null || caller.getUserId() == null
                || isBlank(instituteId) || isBlank(targetUserId) || caller.getUserId().equals(targetUserId)
                || isSuperAdmin(caller)) {
            return;
        }
        try {
            Set<String> named = namesIn(roleNames);
            if (named.isEmpty() || callerMemberships(caller).isAdmin(instituteId)) {
                return;
            }
            List<InstituteRoleRow> targetRows = rows(targetUserId);
            if (!targetMemberships(targetRows).liveStaff.contains(instituteId)) {
                return;
            }
            Set<String> changed = changedRoleNames(route, targetRows, instituteId, named);
            if (!changed.isEmpty()) {
                modes.roleGrant(route, caller.getUserId(), instituteId, targetUserId, changed, "staff_changes_staff");
            }
        } catch (RuntimeException e) {
            modes.roleGrantCheckFailed(route, caller.getUserId(), e);
        }
    }

    /**
     * POST /user-invitation/invite: whose roles the invite changes, for the rules of
     * {@code security.role-grants.mode} that ask it ({@link #requireNoOwnRoleChange},
     * {@link AdminRoleGrantGuard#requireMayGive}).
     *
     * @param existingAccountId looks the address up; asked only when the switch is not off
     * @return the id of the account the address already has; null when it has none, when the switch
     *         is off, for a platform super-admin and, in {@code log}, when the lookup failed
     */
    public String accountInvited(CustomUserDetails caller, Supplier<String> existingAccountId) {
        if (modes.roleGrants() == Mode.OFF || caller == null || caller.getUserId() == null || isSuperAdmin(caller)) {
            return null;
        }
        try {
            return existingAccountId.get();
        } catch (RuntimeException e) {
            if (modes.roleGrants() == Mode.ENFORCE) {
                throw e;
            }
            modes.roleGrantCheckFailed(GrantRoute.INVITE, caller.getUserId(), e);
            return null;
        }
    }

    /**
     * An invite has just given roles in {@code instituteId} to an account that existed already and
     * held no live role row there ({@code security.role-grants.mode}, reason {@code existing_account}).
     * Only written, in {@code log} and {@code enforce}; not for a platform super-admin.
     *
     * @param invitedBy the signed-in person; on the signed invite the client name of the calling service
     */
    public void noteInviteOfExistingAccount(GrantRoute route, String invitedBy, String instituteId,
                                            String existingAccountId, Collection<String> roleNames) {
        if (modes.roleGrants() != Mode.OFF && !SuperAdminAuthUtil.isSuperAdminUserId(invitedBy)) {
            modes.roleGrant(route, invitedBy, instituteId, existingAccountId, roleNames, "existing_account");
        }
    }

    /**
     * POST /user-roles/add-user-roles and DELETE /user-roles/remove-user-roles, besides
     * {@link #requireStaffOf}: a platform super-admin's roles are not an institute's to change.
     */
    public void requireNotPlatformAccount(CustomUserDetails caller, String targetUserId) {
        if (!isSuperAdmin(caller)) {
            refusePlatformAccount(targetUserId, "Only staff of this institute can do this");
        }
    }

    /** POST /user-roles/add-user-roles and /user-invitation/invite: staff of {@code instituteId} (or super-admin). */
    public void requireStaffOf(CustomUserDetails caller, String instituteId) {
        if (isSuperAdmin(caller)) {
            return;
        }
        Memberships callerRoles = callerMemberships(requireCaller(caller, "Only staff of this institute can do this"));
        if (isBlank(instituteId) || !callerRoles.isStaff(instituteId)) {
            throw forbidden("Only staff of this institute can do this");
        }
    }

    /**
     * POST /user-roles/users-of-status and GET /user-roles/user-roles-count: the institute's member
     * list, for someone who works there. Being a learner there as well does not take it away, with
     * one exception when {@code security.signup-teacher.mode} is {@code enforce}: a learner whose
     * only other role there is TEACHER, where the institute lets learners create courses, is a
     * learner ({@link Memberships#signupTeacherIn}).
     */
    public void requireWorksIn(CustomUserDetails caller, String instituteId) {
        if (isSuperAdmin(caller)) {
            return;
        }
        Memberships callerRoles = callerMemberships(requireCaller(caller, "Only staff can list members"));
        if (isBlank(instituteId) || !callerRoles.worksIn(instituteId)) {
            log.warn("MEMBER_LIST_REFUSED user={} institute={} worksElsewhere={}", caller.getUserId(), instituteId,
                    callerRoles.worksAnywhere());
            throw forbidden("Only staff of this institute can list its members");
        }
        noteSignupTeacher("listMembers", caller, callerRoles, byRule -> byRule.worksIn(instituteId));
    }

    /**
     * PUT /user-roles/update-role-status (enable / disable / delete members of {@code instituteId}).
     * Besides super-admin: a member DELETING only their own rows (the learner app's "delete my
     * account" sends the caller's own id with status DELETED) — any other self change, e.g. a
     * member disabled here re-activating themselves, is not allowed; otherwise staff of
     * {@code instituteId}, and ADMIN of it when any target is ADMIN there (same rule as
     * {@link #requireCanUpdateDetails}). For staff who are not ADMIN and pass, the note
     * {@code staff_changes_staff} of {@link #noteRoleChangeOfColleague} is written when another
     * person who works there is among them.
     */
    public void requireCanChangeRoleStatus(CustomUserDetails caller, String instituteId, Collection<String> userIds,
                                           String newStatus) {
        if (isSuperAdmin(caller)) {
            return;
        }
        CustomUserDetails who = requireCaller(caller, "Only staff of this institute can change a member's access");
        if (isBlank(instituteId) || userIds == null || userIds.isEmpty()) {
            throw forbidden("Only staff of this institute can change a member's access");
        }
        if (UserRoleStatus.DELETED.name().equals(newStatus) && userIds.stream().allMatch(who.getUserId()::equals)) {
            return;
        }
        userIds.forEach(id -> refusePlatformAccount(id, "Only staff of this institute can change a member's access"));
        Memberships callerRoles = callerMemberships(who);
        if (!callerRoles.isStaff(instituteId)) {
            throw forbidden("Only staff of this institute can change a member's access");
        }
        if (callerRoles.isAdmin(instituteId)) {
            return;
        }
        List<String> colleagues = new ArrayList<>();
        Set<String> targets = new LinkedHashSet<>(userIds);
        targets.remove(null);
        for (String target : targets) {
            Memberships targetRoles = targetMemberships(rows(target));
            if (targetRoles.admin.contains(instituteId)) {
                throw forbidden("Only an admin of this institute can change an admin's access");
            }
            if (targetRoles.commerce.contains(instituteId)) {
                throw forbidden("Only an admin of this institute can change a commerce staff member's access");
            }
            if (targetRoles.liveStaff.contains(instituteId) && !target.equals(who.getUserId())) {
                colleagues.add(target);
            }
        }
        if (colleagues.isEmpty() || modes.roleGrants() == Mode.OFF) {
            return;
        }
        if (targets.size() == 1) {
            modes.roleGrant(GrantRoute.UPDATE_ROLE_STATUS, who.getUserId(), instituteId, colleagues.get(0), null,
                    "staff_changes_staff");
        } else {
            modes.roleGrantOfMany(GrantRoute.UPDATE_ROLE_STATUS, who.getUserId(), instituteId, colleagues.size(),
                    targets.size(), "staff_changes_staff");
        }
    }

    /**
     * PUT /user-roles/update-role-status, after {@link #requireCanChangeRoleStatus}
     * ({@code security.role-grants.mode}, reason {@code status_not_allowed}): the status is one of
     * ACTIVE, DISABLED, DELETED, DELETE and CANCEL, spelt exactly so. A platform super-admin passes.
     */
    public void requireRoleStatusInUse(CustomUserDetails caller, String instituteId, Collection<String> userIds,
                                       String newStatus) {
        Mode mode = modes.roleGrants();
        if (mode == Mode.OFF || (newStatus != null && ROLE_STATUSES_IN_USE.contains(newStatus)) || isSuperAdmin(caller)) {
            return;
        }
        String onlyTarget = userIds != null && userIds.size() == 1 ? userIds.iterator().next() : null;
        modes.roleGrant(GrantRoute.UPDATE_ROLE_STATUS, caller == null ? null : caller.getUserId(), instituteId,
                onlyTarget, null, "status_not_allowed");
        if (mode == Mode.ENFORCE) {
            throw forbidden("A member's access can only be enabled, disabled, deleted or cancelled");
        }
    }

    /**
     * ADMIN of {@code instituteId} (or super-admin): an ACTIVE/INVITED "ADMIN" (or legacy "Admin")
     * row there. For changes that shape what other members may do, e.g. a custom role's permissions.
     */
    public void requireAdminOf(CustomUserDetails caller, String instituteId) {
        if (!isAdminOf(caller, instituteId)) {
            throw forbidden("Only an admin of this institute can do this");
        }
    }

    /** Non-throwing form of {@link #requireAdminOf}. */
    public boolean isAdminOf(CustomUserDetails caller, String instituteId) {
        if (isSuperAdmin(caller)) {
            return true;
        }
        if (caller == null || caller.getUserId() == null || isBlank(instituteId)) {
            return false;
        }
        return callerMemberships(caller).isAdmin(instituteId);
    }

    /**
     * The rule of {@link #requireAdminOf} for an institute's teams, its device limit and DELETE
     * /user-roles/remove-user-roles ({@code security.team-writes.mode}, reason {@code admin_needed}),
     * after the staff check each of these routes makes in every mode.
     */
    public void requireTeamAdmin(TeamRoute route, CustomUserDetails caller, String instituteId) {
        Mode mode = modes.teamWrites();
        if (mode == Mode.OFF) {
            return;
        }
        boolean admin;
        try {
            admin = isAdminOf(caller, instituteId);
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            modes.teamWriteCheckFailed(route, userId(caller), e);
            return;
        }
        if (!admin) {
            refuseTeamWrite(route, caller, instituteId, "admin_needed", "Only an admin of this institute can do this");
        }
    }

    /**
     * A person is added to a team ({@code security.team-writes.mode}): the team is not deleted
     * (reason {@code team_deleted}), and the person holds a live role row in its institute
     * ({@code member_not_here}). A platform super-admin passes.
     *
     * @param caller null on the signed route, which has no signed-in person
     * @param team   looks the team up; asked only when the switch is not off
     */
    public void requireCanJoinTeam(TeamRoute route, CustomUserDetails caller, String memberUserId,
                                   Supplier<OrgTeamDTO> team) {
        Mode mode = modes.teamWrites();
        if (mode == Mode.OFF || isBlank(memberUserId) || isSuperAdmin(caller)) {
            return;
        }
        OrgTeamDTO joined;
        boolean here;
        try {
            joined = team.get();
            here = targetMemberships(rows(memberUserId)).live.contains(joined.getInstituteId());
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            modes.teamWriteCheckFailed(route, userId(caller), e);
            return;
        }
        if (!TEAM_IN_USE.equals(joined.getStatus())) {
            refuseTeamWrite(route, caller, joined.getInstituteId(), "team_deleted", "This team has been deleted");
        }
        if (!here) {
            refuseTeamWrite(route, caller, joined.getInstituteId(), "member_not_here",
                    "Only a member of this institute can be added to its teams");
        }
    }

    /**
     * On how many devices a person may be signed in at once ({@code security.team-writes.mode}, reason
     * {@code range}): a whole number from 0, which means no limit. A platform super-admin passes.
     */
    public void requireDeviceLimitInRange(TeamRoute route, CustomUserDetails caller, String instituteId,
                                          Object maxSessions) {
        if (modes.teamWrites() == Mode.OFF || isWholeNumberFromZero(maxSessions) || isSuperAdmin(caller)) {
            return;
        }
        refuseTeamWrite(route, caller, instituteId, "range", "The device limit must be a whole number, 0 or more");
    }

    /** Whether DELETE /user-roles/remove-user-roles keeps the rows, marked DELETED. */
    public boolean teamWritesEnforced() {
        return modes.teamWrites() == Mode.ENFORCE;
    }

    /** Writes the line, and refuses when the rule is enforced. */
    private void refuseTeamWrite(TeamRoute route, CustomUserDetails caller, String instituteId, String reason,
                                 String message) {
        modes.teamWrite(route, userId(caller), instituteId, reason);
        if (teamWritesEnforced()) {
            throw forbidden(message);
        }
    }

    private static boolean isWholeNumberFromZero(Object value) {
        try {
            return value != null && Integer.parseInt(value.toString()) >= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String userId(CustomUserDetails caller) {
        return caller == null ? null : caller.getUserId();
    }

    /**
     * Any ACTIVE/INVITED role in {@code instituteId}, learner roles included (or super-admin).
     * For reads that only need to keep one institute's data away from outsiders.
     */
    public void requireMemberOf(CustomUserDetails caller, String instituteId) {
        if (isSuperAdmin(caller)) {
            return;
        }
        Memberships callerRoles = callerMemberships(requireCaller(caller, "You do not belong to this institute"));
        if (isBlank(instituteId) || !callerRoles.callerRoleNames.containsKey(instituteId)) {
            throw forbidden("You do not belong to this institute");
        }
    }

    /**
     * GET /user/autosuggest-users: someone who works in an institute, not a learner-only account.
     * Holding a learner role as well does not take the search away, with one exception when
     * {@code security.signup-teacher.mode} is {@code enforce}: a learner whose only other role is
     * TEACHER, where the institute lets learners create courses, is a learner
     * ({@link Memberships#signupTeacherIn}). That they work in {@code instituteId} itself is the
     * staged part.
     */
    public void requireCanSearchUsers(CustomUserDetails caller, String instituteId) {
        if (isSuperAdmin(caller)) {
            return;
        }
        Memberships callerRoles = callerMemberships(requireCaller(caller, "Only staff can search users"));
        if (!callerRoles.worksAnywhere()) {
            throw forbidden("Only staff can search users");
        }
        if (!callerRoles.worksIn(instituteId)) {
            refuseOrLog("searchUsers", caller, instituteId, "You do not work in this institute");
        }
        noteSignupTeacher("searchUsers", caller, callerRoles, byRule -> byRule.worksAnywhere()
                && (!sameInstituteReadsEnforced || byRule.worksIn(instituteId)));
    }

    /**
     * GET /user-details/by-user-id and /user-details/get: the user themselves, or someone who
     * works in an institute. A target with no role row (a lead) can be read by any of them;
     * that the two share an institute otherwise is the staged part. A lead or learner of an
     * institute the caller works in shares it even when all their role rows are elsewhere (they
     * signed up at another institute later); admin-core holds that link.
     */
    public void requireCanReadUser(CustomUserDetails caller, String targetUserId) {
        if (isSelfOrSuperAdmin(caller, targetUserId)) {
            return;
        }
        Memberships callerRoles = callerMemberships(caller);
        if (!callerRoles.worksAnywhere()) {
            throw forbidden("You can only view your own details");
        }
        Memberships target = targetMemberships(rows(targetUserId));
        if (!sharesInstitute(callerRoles, target, targetUserId)) {
            refuseOrLog("readUser", caller, String.join(",", target.belongs), "This user is not in your institute");
        }
        noteSignupTeacher("readUser", caller, callerRoles, byRule -> byRule.worksAnywhere()
                && (!sameInstituteReadsEnforced || sharesInstitute(byRule, target, targetUserId)));
    }

    /**
     * POST /user-operation/send-passwords (each person is mailed their own login): of
     * {@code targetUserIds}, the ones {@link #requireCanReadUser} lets the caller read, less the
     * people an enforcing login-membership switch takes away, each once and in order. The switches
     * are asked about other people who have a role row in some institute, and count the institutes
     * the caller works in, so a learner role held there as well takes nothing from staff.
     */
    public List<String> loginsCallerMaySend(CustomUserDetails caller, Collection<String> targetUserIds) {
        if (targetUserIds == null || caller == null || caller.getUserId() == null) {
            return List.of();
        }
        List<String> ids = targetUserIds.stream().filter(id -> !isBlank(id)).distinct().toList();
        if (isSuperAdmin(caller)) {
            return ids;
        }
        Memberships callerRoles = callerMemberships(caller);
        Map<String, Memberships> targets = new HashMap<>();
        List<String> readable = ids.stream().filter(id -> mayRead(caller, callerRoles, id, targets)).toList();
        noteSignupTeacher("readUsers", caller, callerRoles,
                byRule -> readable.stream().allMatch(id -> mayRead(caller, byRule, id, targets)));
        Map<String, Memberships> given = new LinkedHashMap<>();
        for (String id : readable) {
            Memberships target = targets.get(id);
            if (target != null && target.anyRow) {
                given.put(id, target);
            }
        }
        Set<String> withheld = withheldByLoginSwitches(SEND_LOGINS, caller.getUserId(), callerRoles, given,
                callerRoles::worksIn, ids.size() > 1);
        return readable.stream().filter(id -> !withheld.contains(id)).toList();
    }

    /** {@code targets} keeps each target's roles, so they are read once however often this is asked. */
    private boolean mayRead(CustomUserDetails caller, Memberships callerRoles, String id,
                            Map<String, Memberships> targets) {
        return id.equals(caller.getUserId()) || (callerRoles.worksAnywhere()
                && sharesInstitute(callerRoles, targets.computeIfAbsent(id, i -> targetMemberships(rows(i))), id));
    }

    /** Someone with no role row (a lead) is shared by everyone. */
    private boolean sharesInstitute(Memberships callerRoles, Memberships target, String targetUserId) {
        return target.belongs.isEmpty() || callerRoles.worksInAny(target.belongs)
                || userInstituteLinkClient.isHeldByAny(targetUserId, callerRoles.institutesWorkedIn());
    }

    private void refuseOrLog(String route, CustomUserDetails caller, String institute, String message) {
        if (sameInstituteReadsEnforced) {
            throw forbidden(message);
        }
        log.warn("USER_READ_WOULD_REFUSE route={} user={} institute={}", route, caller.getUserId(), institute);
    }

    /**
     * {@code security.signup-teacher.mode=log}, after the guard has let a request through as
     * before and before the route does its work: writes {@code SIGNUP_TEACHER_NOT_STAFF} when
     * {@code allowed} says no for the caller as {@link Memberships#signupTeacherIn} sees them.
     * {@code institute} names the institutes this request depended on where the caller is such a
     * learner. A caller who holds a learner role plus TEACHER and nothing else in no institute is
     * not looked at at all, and for the others an institute is asked only when the request's
     * answer depends on it; that question is put before the answer is sent. The answer stays as
     * the guard gave it whatever happens here. With {@code enforce} the rule has already decided.
     */
    private void noteSignupTeacher(String route, CustomUserDetails caller, Memberships callerRoles,
                                   Predicate<Memberships> allowed) {
        if (callerRoles.signupTeacherIsLearner || !callerRoles.holdsLearnerRoleAndTeacherOnlySomewhere()) {
            return;
        }
        try {
            Memberships byRule = callerRoles.withSignupTeacherAsLearner();
            if (allowed.test(byRule)) {
                return;
            }
            List<String> institutes = byRule.signupTeacher.entrySet().stream()
                    .filter(Map.Entry::getValue).map(Map.Entry::getKey).sorted().toList();
            if (!institutes.isEmpty()) {
                log.warn("SIGNUP_TEACHER_NOT_STAFF route={} user={} institute={}", route, caller.getUserId(),
                        String.join(",", institutes));
            }
        } catch (RuntimeException e) {
            log.warn("Could not tell whether user {} is a learner who also holds TEACHER: {}", caller.getUserId(),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Whether the institute lets learners create courses, which is when public sign-up gives a
     * learner TEACHER as well. When admin-core cannot say, the answer is no: the person keeps what
     * a teacher has.
     */
    private boolean learnersMayCreateCourses(String instituteId) {
        String reason = "no answer";
        try {
            InstitutePolicyService.SignupPolicyAnswer answer =
                    institutePolicyService.fetchSignupPolicyAnswerCached(instituteId);
            if (answer != null && answer.answered()) {
                return answer.policy() != null && answer.policy().isAllowLearnersToCreateCourses();
            }
        } catch (RuntimeException e) {
            reason = e.getClass().getSimpleName();
        }
        log.warn("Course settings of institute {} could not be read ({}): a learner who also holds TEACHER "
                + "there counts as working there", instituteId, reason);
        return false;
    }

    /** Staff of an institute the target belongs to, and ADMIN wherever the target is staff. */
    private static boolean canManageLogin(Memberships callerRoles, Memberships target) {
        return target.belongs.stream().anyMatch(callerRoles::isStaff)
                && target.staff.stream().allMatch(callerRoles::isAdmin);
    }

    /** What stands between a caller and a change to another person's roles or profile in one institute. */
    private enum MemberChange { ALLOWED, NOT_STAFF, NOT_MEMBER, ADMIN_TARGET, COMMERCE_TARGET }

    /**
     * Changing another person's roles or profile in {@code instituteId}: staff of it, for a person
     * who belongs to it ({@code targetInstitutes}: {@link Memberships#belongs} or
     * {@link Memberships#live}), and ADMIN of it when that person is ADMIN or commerce staff there.
     */
    private static MemberChange memberChange(Memberships callerRoles, Memberships target, Set<String> targetInstitutes,
                                             String instituteId) {
        if (!callerRoles.isStaff(instituteId)) {
            return MemberChange.NOT_STAFF;
        }
        if (!targetInstitutes.contains(instituteId)) {
            return MemberChange.NOT_MEMBER;
        }
        if (target.admin.contains(instituteId) && !callerRoles.isAdmin(instituteId)) {
            return MemberChange.ADMIN_TARGET;
        }
        if (target.commerce.contains(instituteId) && !callerRoles.isAdmin(instituteId)) {
            return MemberChange.COMMERCE_TARGET;
        }
        return MemberChange.ALLOWED;
    }

    /**
     * Whether {@code opens} accepts none of the institutes the person belongs to: those where they
     * hold a live role row. For someone who holds none in any institute, those where a row is not
     * DELETED: their login opens no institute, and one that still has them enrolled after their roles
     * there were taken away looks after their account as without the rule.
     */
    private static boolean belongsElsewhere(Memberships person, Predicate<String> opens) {
        return (person.live.isEmpty() ? person.belongs : person.live).stream().noneMatch(opens);
    }

    /**
     * {@code security.login-membership.live-rows.mode}, for a rule that has just found the target to
     * belong to {@code instituteId}: with the switch enforcing, someone with live role rows needs one
     * there ({@link #belongsElsewhere}).
     */
    private void requireLiveRowIn(String instituteId, CustomUserDetails caller, String targetUserId, Memberships target,
                                  String message) {
        Mode mode = modes.liveRows();
        if (mode == Mode.OFF || !belongsElsewhere(target, instituteId::equals)) {
            return;
        }
        modes.rowNotLive(OTHER_ROUTE, caller.getUserId(), targetUserId);
        if (mode == Mode.ENFORCE) {
            throw forbidden(message);
        }
    }

    /**
     * The two login-membership switches, for the logins the rule before them gives the viewer
     * ({@code given}, never the viewer's own). Writes their lines and returns the people an enforcing
     * switch takes away again: nobody while both are {@code log} or {@code off}.
     * <ul>
     *   <li>live rows: the viewer passes {@code opens} (staff of it, ADMIN of it, or working there,
     *       as the rule before asks) in an institute where the person holds a live row, or, when they
     *       hold none anywhere, one that is not DELETED ({@link #belongsElsewhere}). Worked out from
     *       the rows already loaded;</li>
     *   <li>shared accounts: {@link #inLaterInstitutesOnly}. At most one more query for the whole
     *       request, and only when someone in it belongs to several institutes.</li>
     * </ul>
     *
     * @param manyPeople the request names a list: one line per switch with counts, not one per person
     */
    private Set<String> withheldByLoginSwitches(String route, String viewerUserId, Memberships callerRoles,
                                                Map<String, Memberships> given, Predicate<String> opens,
                                                boolean manyPeople) {
        Mode liveMode = modes.liveRows();
        Mode sharedMode = modes.sharedAccounts();
        Set<String> withheld = new LinkedHashSet<>();
        if (given.isEmpty()) {
            return withheld;
        }
        if (liveMode != Mode.OFF) {
            List<String> notLive = given.entrySet().stream()
                    .filter(e -> belongsElsewhere(e.getValue(), opens))
                    .map(Map.Entry::getKey).toList();
            if (!notLive.isEmpty()) {
                if (manyPeople) {
                    modes.rowsNotLive(route, viewerUserId, notLive.size(), given.size());
                } else {
                    modes.rowNotLive(route, viewerUserId, notLive.get(0));
                }
                if (liveMode == Mode.ENFORCE) {
                    withheld.addAll(notLive);
                }
            }
        }
        if (sharedMode != Mode.OFF) {
            List<String> later;
            try {
                later = inLaterInstitutesOnly(callerRoles, given, opens, withheld);
            } catch (RuntimeException e) {
                if (sharedMode == Mode.ENFORCE) {
                    throw e;
                }
                modes.sharedAccountsCheckFailed(route, viewerUserId, e);
                later = List.of();
            }
            if (!later.isEmpty()) {
                if (manyPeople) {
                    modes.laterInstitutes(route, viewerUserId, later.size(), given.size());
                } else {
                    modes.laterInstitute(route, viewerUserId, later.get(0),
                            liveInstitutes(given.get(later.get(0))).size());
                }
                if (sharedMode == Mode.ENFORCE) {
                    withheld.addAll(later);
                }
            }
        }
        return withheld;
    }

    /**
     * Of {@code given}, the people with live rows in more than one institute whose login the viewer
     * reaches from a later institute only: the viewer is neither ADMIN of every institute where the
     * person holds a live row, nor staff of the one the person joined first
     * ({@link #firstInstitutes}), an institute {@code opens} accepts included. People in
     * {@code alreadyWithheld} are left out.
     */
    private List<String> inLaterInstitutesOnly(Memberships callerRoles, Map<String, Memberships> given,
                                               Predicate<String> opens, Set<String> alreadyWithheld) {
        Set<String> later = new LinkedHashSet<>();
        // Person -> the institutes, among those where they hold a live row, the viewer is staff of.
        Map<String, Set<String>> toDecide = new LinkedHashMap<>();
        for (Map.Entry<String, Memberships> person : given.entrySet()) {
            Set<String> live = liveInstitutes(person.getValue());
            if (alreadyWithheld.contains(person.getKey()) || live.size() < 2
                    || live.stream().allMatch(callerRoles::isAdmin)) {
                continue;
            }
            Set<String> staffOf = live.stream().filter(i -> callerRoles.isStaff(i) || opens.test(i))
                    .collect(Collectors.toSet());
            if (staffOf.isEmpty()) {
                later.add(person.getKey());
            } else {
                toDecide.put(person.getKey(), staffOf);
            }
        }
        if (!toDecide.isEmpty()) {
            Map<String, Set<String>> first = firstInstitutes(toDecide.keySet(), given);
            toDecide.forEach((id, staffOf) -> {
                if (Collections.disjoint(staffOf, first.getOrDefault(id, Set.of()))) {
                    later.add(id);
                }
            });
        }
        return given.keySet().stream().filter(later::contains).toList();
    }

    /**
     * For each of these people, the institute they joined first among those where they hold a live
     * row: the one they have been in, without a gap, since the earliest time ({@link #inSince}).
     * Institutes with the same time (rows inserted in one transaction have it) all count as first.
     * An institute for which no live row comes back is not first. One query for all of them.
     */
    private Map<String, Set<String>> firstInstitutes(Collection<String> userIds, Map<String, Memberships> people) {
        List<RoleRowTime> times = userInstituteRoleRepository.findRoleRowTimesByUserIds(userIds);
        Map<String, Map<String, List<RoleRowTime>>> rows = new HashMap<>();
        if (times != null) {
            for (RoleRowTime row : times) {
                if (row.getUserId() != null && row.getInstituteId() != null) {
                    rows.computeIfAbsent(row.getUserId(), k -> new HashMap<>())
                            .computeIfAbsent(row.getInstituteId(), k -> new ArrayList<>()).add(row);
                }
            }
        }
        Map<String, Map<String, LocalDateTime>> joined = new HashMap<>();
        rows.forEach((userId, byInstitute) -> byInstitute.forEach((instituteId, held) -> {
            LocalDateTime since = inSince(held);
            if (since != null) {
                joined.computeIfAbsent(userId, k -> new HashMap<>()).put(instituteId, since);
            }
        }));
        Map<String, Set<String>> first = new HashMap<>();
        for (String userId : userIds) {
            Map<String, LocalDateTime> byInstitute = joined.getOrDefault(userId, Map.of());
            Set<String> live = liveInstitutes(people.get(userId));
            LocalDateTime earliest = live.stream().map(byInstitute::get).filter(Objects::nonNull)
                    .min(LocalDateTime::compareTo).orElse(null);
            first.put(userId, earliest == null ? Set.of() : live.stream()
                    .filter(institute -> earliest.equals(byInstitute.get(institute))).collect(Collectors.toSet()));
        }
        return first;
    }

    /**
     * Since when a person has been in an institute without a gap, from their role rows there; null
     * when none of them is live. The earliest live row says so, and a removed row carries it further
     * back when it was removed no earlier than the time reached so far: a save on
     * user-details/update removes a role and adds another in one transaction, and the person was
     * there all along. A removed row that ended before that time leaves a gap, so an institute that
     * took the person back later counts from the row it added then.
     *
     * <p>Both times are the database's: created_at when the row is inserted, updated_at at every
     * change of the row. An invitation update that replaces every role keeps the oldest row and its
     * time ({@link RoleService#changeRoleInPlace}); remove-user-roles deletes the row, which leaves
     * nothing to read here. A row without a creation time counts as the earliest.
     */
    private static LocalDateTime inSince(List<RoleRowTime> rows) {
        LocalDateTime since = null;
        for (RoleRowTime row : rows) {
            if (isLive(row.getStatus()) && (since == null || createdAt(row).isBefore(since))) {
                since = createdAt(row);
            }
        }
        boolean further = since != null;
        while (further) {
            further = false;
            for (RoleRowTime row : rows) {
                if (!isLive(row.getStatus()) && row.getUpdatedAt() != null && !row.getUpdatedAt().isBefore(since)
                        && createdAt(row).isBefore(since)) {
                    since = createdAt(row);
                    further = true;
                }
            }
        }
        return since;
    }

    private static LocalDateTime createdAt(RoleRowTime row) {
        return row.getCreatedAt() == null ? LocalDateTime.MIN : row.getCreatedAt();
    }

    /** The institutes where a person holds a live row. A row that names no institute is not one. */
    private static Set<String> liveInstitutes(Memberships person) {
        return person.live.contains(null)
                ? person.live.stream().filter(Objects::nonNull).collect(Collectors.toSet()) : person.live;
    }

    /** The names in a request's role list, each once and in order. */
    private static Set<String> namesIn(Collection<String> roleNames) {
        return roleNames == null ? Set.of() : roleNames.stream().filter(n -> n != null && !n.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Of the role names in a request, the ones its route changes for the person with these rows. A
     * role is added unless the person holds it: ACTIVE for add-user-roles and user-details/update,
     * live for the invitation routes. Invitation update also removes what is no longer listed, and
     * remove-user-roles removes what the person has a row of.
     */
    private static Set<String> changedRoleNames(GrantRoute route, List<InstituteRoleRow> rows, String instituteId,
                                                Set<String> named) {
        Set<String> changed = new LinkedHashSet<>();
        if (route == GrantRoute.REMOVE_USER_ROLES) {
            Set<String> held = roleNamesIn(rows, instituteId, row -> true);
            named.stream().filter(held::contains).forEach(changed::add);
            return changed;
        }
        boolean invitation = route == GrantRoute.INVITE || route == GrantRoute.INVITATION_UPDATE;
        Set<String> held = roleNamesIn(rows, instituteId,
                row -> invitation ? isLive(row.getStatus()) : UserRoleStatus.ACTIVE.name().equals(row.getStatus()));
        if (route == GrantRoute.INVITATION_UPDATE) {
            held.stream().filter(n -> !named.contains(n)).forEach(changed::add);
        }
        named.stream().filter(n -> !held.contains(n)).forEach(changed::add);
        return changed;
    }

    /** Role names a person has in {@code instituteId} through the rows {@code counts} lets count. */
    private static Set<String> roleNamesIn(List<InstituteRoleRow> rows, String instituteId,
                                           Predicate<InstituteRoleRow> counts) {
        Set<String> names = new LinkedHashSet<>();
        for (InstituteRoleRow row : rows) {
            if (row.getRoleName() != null && instituteId.equals(row.getInstituteId()) && counts.test(row)) {
                names.add(row.getRoleName());
            }
        }
        return names;
    }

    private static boolean isLive(String status) {
        return status != null && InviteUserService.LIVE_STATUSES.contains(status);
    }

    /**
     * Moving the email / mobile number that logs the target in: ADMIN of every institute the
     * target belongs to, except that staff of {@code instituteId} (already checked by the
     * caller) suffice there when the target is a learner only there.
     */
    private static boolean mayChangeLoginIdentity(Memberships callerRoles, Memberships target, String instituteId) {
        return target.belongs.stream().allMatch(i ->
                (i.equals(instituteId) && !target.staff.contains(i)) || callerRoles.isAdmin(i));
    }

    /**
     * The email and mobile number a learner signs in with count as their login: staff change them with
     * the right to change learners' logins ({@link LearnerLoginRights}). Asked after
     * {@link #mayChangeLoginIdentity}, which leaves only learners to anyone who is not an admin.
     */
    private void requireLoginIdentityRight(String route, CustomUserDetails caller, Memberships callerRoles,
                                           String targetUserId, Memberships target, BooleanSupplier changes) {
        if (loginRights == null || loginRights.mode() == Mode.OFF || caller.getUserId().equals(targetUserId)
                || target.belongs.stream().anyMatch(callerRoles::isAdmin) || !changes.getAsBoolean()) {
            return;
        }
        if (!withheldByLoginRights(Right.EDIT, route, caller.getUserId(), callerRoles, Map.of(targetUserId, target))
                .isEmpty()) {
            throw forbidden(Right.EDIT.refusal());
        }
    }

    private static CustomUserDetails requireCaller(CustomUserDetails caller, String message) {
        if (caller == null || caller.getUserId() == null) {
            throw forbidden(message);
        }
        return caller;
    }

    /** Answers like any other refusal of the same route, so it does not tell which accounts these are. */
    private static void refusePlatformAccount(String targetUserId, String message) {
        if (SuperAdminAuthUtil.isSuperAdminUserId(targetUserId)) {
            throw forbidden(message);
        }
    }

    private boolean isSelfOrSuperAdmin(CustomUserDetails caller, String targetUserId) {
        if (caller == null || caller.getUserId() == null || isBlank(targetUserId)) {
            throw forbidden("Access denied");
        }
        return caller.getUserId().equals(targetUserId) || isSuperAdmin(caller);
    }

    private static boolean isSuperAdmin(CustomUserDetails caller) {
        try {
            SuperAdminAuthUtil.requireSuperAdmin(caller);
            return true;
        } catch (VacademyException e) {
            return false;
        }
    }

    private Memberships callerMemberships(CustomUserDetails caller) {
        return callerMemberships(caller.getUserId());
    }

    private Memberships callerMemberships(String callerUserId) {
        return callerMemberships(rows(callerUserId));
    }

    private Memberships callerMemberships(List<InstituteRoleRow> callerRows) {
        Memberships m = new Memberships();
        for (InstituteRoleRow row : callerRows) {
            if (row.getRoleName() == null || row.getStatus() == null
                    || !UserRoleService.ACCESS_GRANTING_STATUSES.contains(row.getStatus())) {
                continue;
            }
            m.callerRoleNames.computeIfAbsent(row.getInstituteId(), k -> new HashSet<>()).add(row.getRoleName());
        }
        m.learnersMayCreateCourses = this::learnersMayCreateCourses;
        m.signupTeacherIsLearner = "enforce".equalsIgnoreCase(signupTeacherMode == null ? "" : signupTeacherMode.trim());
        return m;
    }

    private static Memberships targetMemberships(List<? extends InstituteRoleRow> targetRows) {
        Memberships m = new Memberships();
        m.anyRow = !targetRows.isEmpty();
        for (InstituteRoleRow row : targetRows) {
            String institute = row.getInstituteId();
            if (row.getRoleName() == null || UserRoleStatus.DELETED.name().equals(row.getStatus())) {
                continue;
            }
            m.belongs.add(institute);
            boolean live = isLive(row.getStatus());
            if (live) {
                m.live.add(institute);
            }
            if (ADMIN_ROLE_ROWS.contains(row.getRoleName())) {
                m.admin.add(institute);
            }
            if (!LEARNER_ROLES.contains(row.getRoleName().toUpperCase(Locale.ROOT))) {
                m.staff.add(institute);
                if (live) {
                    m.liveStaff.add(institute);
                }
            }
            if (AuthConstants.isCommerceRole(row.getRoleName())) {
                m.commerce.add(institute);
            }
        }
        return m;
    }

    /** The role rows of many people, by user id; nobody without a row is in it. One query. */
    private Map<String, List<InstituteRoleRow>> rowsByUser(Collection<String> userIds) {
        List<UserRoleRow> all = userInstituteRoleRepository.findInstituteRolesByUserIds(userIds);
        Map<String, List<InstituteRoleRow>> byUser = new HashMap<>();
        if (all != null) {
            for (UserRoleRow row : all) {
                byUser.computeIfAbsent(row.getUserId(), k -> new ArrayList<>()).add(row);
            }
        }
        return byUser;
    }

    private List<InstituteRoleRow> rows(String userId) {
        List<InstituteRoleRow> rows = userInstituteRoleRepository.findInstituteRolesByUserId(userId);
        return rows == null ? List.of() : rows;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static VacademyException forbidden(String message) {
        return new VacademyException(HttpStatus.FORBIDDEN, message);
    }

    /**
     * Caller side: access-granting role names per institute. Target side: the sets of institutes.
     * {@code belongs}, {@code admin}, {@code staff} and {@code commerce} count every row that is not
     * DELETED; {@code live} and {@code liveStaff} count live rows only; {@code anyRow} counts every row.
     */
    private static final class Memberships {
        final Map<String, Set<String>> callerRoleNames = new HashMap<>();
        final Set<String> belongs = new HashSet<>();
        final Set<String> live = new HashSet<>();
        final Set<String> liveStaff = new HashSet<>();
        final Set<String> admin = new HashSet<>();
        final Set<String> staff = new HashSet<>();
        final Set<String> commerce = new HashSet<>();
        boolean anyRow;
        /** Caller side: asks whether an institute lets learners create courses. */
        Predicate<String> learnersMayCreateCourses = instituteId -> false;
        /** Caller side: the answers of {@link #signupTeacherIn}, so each institute is asked once. */
        final Map<String, Boolean> signupTeacher = new HashMap<>();
        /** Caller side: whether {@link #worksIn} follows {@link #signupTeacherIn}. */
        boolean signupTeacherIsLearner;

        boolean isAdmin(String instituteId) {
            Set<String> names = callerRoleNames.get(instituteId);
            return names != null && names.stream().anyMatch(ADMIN_ROLE_ROWS::contains);
        }

        /**
         * Holds a role in this institute that is not a learner role; learner roles held besides it are
         * ignored. With {@link #signupTeacherIsLearner}, a learner {@link #signupTeacherIn} describes
         * does not work there.
         */
        boolean worksIn(String instituteId) {
            return callerRoleNames.getOrDefault(instituteId, Set.of()).stream()
                    .anyMatch(n -> !LEARNER_ROLES.contains(n.toUpperCase(Locale.ROOT)))
                    && !(signupTeacherIsLearner && signupTeacherIn(instituteId));
        }

        /**
         * A learner of this institute whose only other role is TEACHER, where the institute lets
         * learners create courses: public sign-up gives that pair, so the person is a learner there
         * (same rule as admin_core's {@code InstituteAccessValidator}). Not someone who also holds
         * ADMIN, COUNSELLOR or any other role, and not where the institute has no such setting:
         * that is a teacher who is also enrolled. The institute is asked only for that pair of roles.
         */
        boolean signupTeacherIn(String instituteId) {
            return signupTeacher.computeIfAbsent(instituteId,
                    institute -> holdsLearnerRoleAndTeacherOnly(institute) && learnersMayCreateCourses.test(institute));
        }

        /** A learner role plus TEACHER and no other role there. The institute is not asked. */
        boolean holdsLearnerRoleAndTeacherOnly(String instituteId) {
            Set<String> names = callerRoleNames.getOrDefault(instituteId, Set.of()).stream()
                    .map(n -> n.toUpperCase(Locale.ROOT)).collect(Collectors.toCollection(HashSet::new));
            return names.remove(PublicSignupRoles.TEACHER) && !names.isEmpty() && LEARNER_ROLES.containsAll(names);
        }

        boolean holdsLearnerRoleAndTeacherOnlySomewhere() {
            return callerRoleNames.keySet().stream().anyMatch(this::holdsLearnerRoleAndTeacherOnly);
        }

        /** The same caller with {@link #worksIn} following {@link #signupTeacherIn}, whatever the mode. */
        Memberships withSignupTeacherAsLearner() {
            Memberships m = new Memberships();
            m.callerRoleNames.putAll(callerRoleNames);
            m.learnersMayCreateCourses = learnersMayCreateCourses;
            m.signupTeacherIsLearner = true;
            return m;
        }

        List<String> institutesWorkedIn() {
            return callerRoleNames.keySet().stream().filter(this::worksIn).toList();
        }

        boolean worksAnywhere() {
            return worksInAny(callerRoleNames.keySet());
        }

        /**
         * Works in one of {@code institutes}. Those that need no question are looked at first, so
         * an institute is asked whether it lets learners create courses only when the answer
         * depends on it.
         */
        boolean worksInAny(Collection<String> institutes) {
            return institutes.stream().anyMatch(i -> !holdsLearnerRoleAndTeacherOnly(i) && worksIn(i))
                    || institutes.stream().anyMatch(i -> holdsLearnerRoleAndTeacherOnly(i) && worksIn(i));
        }

        boolean isStaff(String instituteId) {
            if (isAdmin(instituteId)) {
                return true;
            }
            Set<String> names = callerRoleNames.get(instituteId);
            return names != null && !names.isEmpty()
                    && names.stream().noneMatch(n -> LEARNER_ROLES.contains(n.toUpperCase(Locale.ROOT)))
                    && !names.stream().allMatch(AuthConstants::isCommerceRole);
        }
    }
}
