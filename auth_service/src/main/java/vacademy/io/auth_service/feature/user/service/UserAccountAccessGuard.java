package vacademy.io.auth_service.feature.user.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.admin_core_service.service.UserInstituteLinkClient;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.auth.service.PublicSignupRoles;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.InstituteRoleRow;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.UserRoleRow;
import vacademy.io.common.auth.enums.UserRoleStatus;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.UserRoleService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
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
 */
@Component
public class UserAccountAccessGuard {

    private static final Set<String> ADMIN_ROLE_ROWS = Set.of("ADMIN", "Admin");
    private static final Set<String> LEARNER_ROLES = Set.of("STUDENT", "PARENT", "GUARDIAN");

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

    public UserAccountAccessGuard(UserInstituteRoleRepository userInstituteRoleRepository,
                                  UserInstituteLinkClient userInstituteLinkClient,
                                  InstitutePolicyService institutePolicyService) {
        this.userInstituteRoleRepository = userInstituteRoleRepository;
        this.userInstituteLinkClient = userInstituteLinkClient;
        this.institutePolicyService = institutePolicyService;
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
    }

    /**
     * GET /user/user-credentials/{userId} (returns the stored password). Besides self /
     * super-admin: staff of an institute the target belongs to (the admin dashboard shows
     * learner and guardian logins to teachers and custom roles too), who is ADMIN wherever the
     * target is staff.
     */
    public void requireCanViewCredentials(CustomUserDetails caller, String targetUserId) {
        if (isSelfOrSuperAdmin(caller, targetUserId)) {
            return;
        }
        refusePlatformAccount(targetUserId, "You cannot view this user's login details");
        if (!canManageLogin(callerMemberships(caller), targetMemberships(rows(targetUserId)))) {
            throw forbidden("You cannot view this user's login details");
        }
    }

    /**
     * POST /user-operation/update-password (sets username / password and mails them to the
     * user). Same rule as viewing them.
     */
    public void requireCanChangeCredentials(CustomUserDetails caller, String targetUserId) {
        if (isSelfOrSuperAdmin(caller, targetUserId)) {
            return;
        }
        refusePlatformAccount(targetUserId, "You cannot change this user's login details");
        if (!canManageLogin(callerMemberships(caller), targetMemberships(rows(targetUserId)))) {
            throw forbidden("You cannot change this user's login details");
        }
    }

    /**
     * Of {@code targetUserIds}, the ones whose stored password the caller may see (same rule
     * as {@link #requireCanViewCredentials}), from two queries whatever the list size. Used by
     * the bulk credential read and the Teams listing to leave out the rest.
     */
    public Set<String> loginsCallerMayView(CustomUserDetails caller, Collection<String> targetUserIds) {
        return loginsViewerMayView(caller == null ? null : caller.getUserId(), () -> isSuperAdmin(caller), targetUserIds);
    }

    /**
     * {@link #loginsCallerMayView} for a viewer known by user id: one of our services asks for
     * the signed-in person who will see the answer (the learner list and its exports). A
     * platform super-admin is recognised by id.
     */
    public Set<String> loginsUserMayView(String viewerUserId, Collection<String> targetUserIds) {
        return loginsViewerMayView(viewerUserId, () -> SuperAdminAuthUtil.isSuperAdminUserId(viewerUserId), targetUserIds);
    }

    private Set<String> loginsViewerMayView(String viewerUserId, BooleanSupplier viewerIsSuperAdmin,
                                            Collection<String> targetUserIds) {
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
        List<UserRoleRow> all = userInstituteRoleRepository.findInstituteRolesByUserIds(ids);
        Map<String, List<InstituteRoleRow>> byUser = new HashMap<>();
        if (all != null) {
            for (UserRoleRow row : all) {
                byUser.computeIfAbsent(row.getUserId(), k -> new ArrayList<>()).add(row);
            }
        }
        Set<String> allowed = new HashSet<>();
        for (String id : ids) {
            if (id.equals(viewerUserId) || (!SuperAdminAuthUtil.isSuperAdminUserId(id)
                    && canManageLogin(callerRoles, targetMemberships(byUser.getOrDefault(id, List.of()))))) {
                allowed.add(id);
            }
        }
        return allowed;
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
        if (!mayChangeLoginIdentity(callerRoles, target, instituteId) && emailChanges.getAsBoolean()) {
            throw forbidden("Only an admin of every institute this user belongs to can change their email");
        }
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
        if (self) {
            if (addRoleNames != null && !addRoleNames.isEmpty() && !callerRoles.isStaff(instituteId)) {
                throw forbidden("Only staff of this institute can add roles");
            }
        } else {
            refusePlatformAccount(targetUserId, "Only staff of this institute can update its members");
            Memberships target = targetMemberships(rows(targetUserId));
            if (!callerRoles.isStaff(instituteId) || !target.belongs.contains(instituteId)) {
                throw forbidden("Only staff of this institute can update its members");
            }
            if (target.admin.contains(instituteId) && !callerRoles.isAdmin(instituteId)) {
                throw forbidden("Only an admin of this institute can update an admin");
            }
            if (target.commerce.contains(instituteId) && !callerRoles.isAdmin(instituteId)) {
                throw forbidden("Only an admin of this institute can update a commerce staff member");
            }
            if (!mayChangeLoginIdentity(callerRoles, target, instituteId) && loginIdentityChanges.getAsBoolean()) {
                throw forbidden("Only an admin of every institute this user belongs to can change their email or mobile number");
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
     * {@link #requireCanUpdateDetails}).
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
        for (String target : new LinkedHashSet<>(userIds)) {
            if (target == null) {
                continue;
            }
            Memberships targetRoles = targetMemberships(rows(target));
            if (targetRoles.admin.contains(instituteId)) {
                throw forbidden("Only an admin of this institute can change an admin's access");
            }
            if (targetRoles.commerce.contains(instituteId)) {
                throw forbidden("Only an admin of this institute can change a commerce staff member's access");
            }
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
     * Of {@code targetUserIds}, the ones {@link #requireCanReadUser} lets the caller read, each
     * once and in order.
     */
    public List<String> usersCallerMayRead(CustomUserDetails caller, Collection<String> targetUserIds) {
        if (targetUserIds == null || caller == null || caller.getUserId() == null) {
            return List.of();
        }
        List<String> ids = targetUserIds.stream().filter(id -> !isBlank(id)).distinct().toList();
        if (isSuperAdmin(caller)) {
            return ids;
        }
        Memberships callerRoles = callerMemberships(caller);
        Map<String, Memberships> targets = new HashMap<>();
        List<String> allowed = ids.stream().filter(id -> mayRead(caller, callerRoles, id, targets)).toList();
        noteSignupTeacher("readUsers", caller, callerRoles,
                byRule -> allowed.stream().allMatch(id -> mayRead(caller, byRule, id, targets)));
        return allowed;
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

    /**
     * Moving the email / mobile number that logs the target in: ADMIN of every institute the
     * target belongs to, except that staff of {@code instituteId} (already checked by the
     * caller) suffice there when the target is a learner only there.
     */
    private static boolean mayChangeLoginIdentity(Memberships callerRoles, Memberships target, String instituteId) {
        return target.belongs.stream().allMatch(i ->
                (i.equals(instituteId) && !target.staff.contains(i)) || callerRoles.isAdmin(i));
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
        Memberships m = new Memberships();
        for (InstituteRoleRow row : rows(callerUserId)) {
            if (row.getRoleName() == null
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
        for (InstituteRoleRow row : targetRows) {
            String institute = row.getInstituteId();
            if (row.getRoleName() == null || UserRoleStatus.DELETED.name().equals(row.getStatus())) {
                continue;
            }
            m.belongs.add(institute);
            if (ADMIN_ROLE_ROWS.contains(row.getRoleName())) {
                m.admin.add(institute);
            }
            if (!LEARNER_ROLES.contains(row.getRoleName().toUpperCase(Locale.ROOT))) {
                m.staff.add(institute);
            }
            if (AuthConstants.isCommerceRole(row.getRoleName())) {
                m.commerce.add(institute);
            }
        }
        return m;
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

    /** Caller side: access-granting role names per institute. Target side: the four sets. */
    private static final class Memberships {
        final Map<String, Set<String>> callerRoleNames = new HashMap<>();
        final Set<String> belongs = new HashSet<>();
        final Set<String> admin = new HashSet<>();
        final Set<String> staff = new HashSet<>();
        final Set<String> commerce = new HashSet<>();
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
