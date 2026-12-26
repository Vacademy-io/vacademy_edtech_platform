package vacademy.io.auth_service.feature.user.service;

import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.MockedStatic;
import vacademy.io.auth_service.feature.admin_core_service.service.UserInstituteLinkClient;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.InstituteRoleRow;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.UserRoleRow;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.mockito.ArgumentMatchers.eq;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * update-user, user-credentials and user-invitation/update took the target user id from the
 * request and let any signed-in user change or read anyone's username, password and email.
 * Callers are non-root here, so nothing passes as a super-admin whichever SuperAdminAuthUtil
 * (root flag or allowlist) is on the classpath.
 */
class UserAccountAccessGuardTest {

    private static final String A = "inst-a";
    private static final String B = "inst-b";

    private final UserInstituteRoleRepository repo = mock(UserInstituteRoleRepository.class);
    private final UserInstituteLinkClient links = mock(UserInstituteLinkClient.class);
    private final UserAccountAccessGuard guard = new UserAccountAccessGuard(repo, links, null);
    private final Map<String, List<InstituteRoleRow>> rows = new HashMap<>();
    private final Map<String, UserRoleRow> rowsById = new HashMap<>();

    @SuppressWarnings("unchecked")
    UserAccountAccessGuardTest() {
        // Off until a test calls enforceSameInstitute(), so that each rule is tested by itself.
        org.springframework.test.util.ReflectionTestUtils.setField(guard, "sameInstituteReadsEnforced", false);
        when(repo.findInstituteRolesByUserId(anyString()))
                .thenAnswer(inv -> rows.getOrDefault(inv.getArgument(0, String.class), List.of()));
        when(repo.findInstituteRolesByUserIds(any())).thenAnswer(inv -> {
            List<UserRoleRow> out = new ArrayList<>();
            for (String id : (Collection<String>) inv.getArgument(0)) {
                rows.getOrDefault(id, List.of()).forEach(r -> out.add((UserRoleRow) r));
            }
            return out;
        });
        when(repo.findRowsByIds(any())).thenAnswer(inv -> ((Collection<String>) inv.getArgument(0)).stream()
                .filter(rowsById::containsKey).map(rowsById::get).toList());
    }

    /** Adds a role row and returns its user_role id. */
    private String role(String userId, String institute, String roleName, String status) {
        String rowId = "row-" + rowsById.size();
        UserRoleRow row = new UserRoleRow() {
            public String getId() { return rowId; }
            public String getUserId() { return userId; }
            public String getInstituteId() { return institute; }
            public String getRoleName() { return roleName; }
            public String getStatus() { return status; }
        };
        rows.computeIfAbsent(userId, k -> new ArrayList<>()).add(row);
        rowsById.put(rowId, row);
        return rowId;
    }

    private String role(String userId, String institute, String roleName) {
        return role(userId, institute, roleName, "ACTIVE");
    }

    private static CustomUserDetails caller(String userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername(userId);
        user.setRootUser(false);
        return new CustomUserDetails(user, A, List.of());
    }

    // ---- update-user --------------------------------------------------------------

    @Test
    void anyoneMayEditTheirOwnAccount() {
        assertDoesNotThrow(() -> guard.requireCanEditAccount(caller("learner"), "learner"));
    }

    @Test
    void learnerCannotEditAnotherUser() {
        role("learner", A, "STUDENT");
        role("victim", A, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanEditAccount(caller("learner"), "victim"));
    }

    @Test
    void teacherCannotEditAnotherUsersAccount() {
        role("teacher", A, "TEACHER");
        role("learner", A, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanEditAccount(caller("teacher"), "learner"));
    }

    @Test
    void adminMayEditALearnerOfTheirInstitute() {
        role("admin", A, "ADMIN");
        role("learner", A, "STUDENT");
        role("learner", B, "STUDENT");
        assertDoesNotThrow(() -> guard.requireCanEditAccount(caller("admin"), "learner"));
    }

    @Test
    void adminCannotEditAUserOfAnotherInstitute() {
        role("admin", A, "ADMIN");
        role("victim", B, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanEditAccount(caller("admin"), "victim"));
    }

    @Test
    void adminCannotEditSomeoneWhoIsAdminOfAnotherInstitute() {
        role("admin", A, "ADMIN");
        role("victim", A, "STUDENT");
        role("victim", B, "ADMIN");
        assertThrows(VacademyException.class, () -> guard.requireCanEditAccount(caller("admin"), "victim"));
    }

    @Test
    void disabledAdminRowGrantsNothing() {
        role("admin", A, "ADMIN", "DISABLED");
        role("learner", A, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanEditAccount(caller("admin"), "learner"));
    }

    @Test
    void deletedStaffRowElsewhereDoesNotBlock() {
        role("admin", A, "ADMIN");
        role("learner", A, "STUDENT");
        role("learner", B, "ADMIN", "DELETED");
        assertDoesNotThrow(() -> guard.requireCanEditAccount(caller("admin"), "learner"));
    }

    // ---- user-credentials ---------------------------------------------------------

    @Test
    void teacherAndCustomRoleMayViewALearnersLogin() {
        role("teacher", A, "TEACHER");
        role("counsellor", A, "Counsellor");
        role("learner", A, "STUDENT");
        role("guardian", A, "PARENT");
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("teacher"), "learner"));
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("counsellor"), "guardian"));
    }

    @Test
    void learnerWhoCanCreateCoursesIsNotStaff() {
        role("selfsignup", A, "STUDENT");
        role("selfsignup", A, "TEACHER");
        role("learner", A, "STUDENT");
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewCredentials(caller("selfsignup"), "learner"));
    }

    @Test
    void nobodyButAnAdminSeesAnAdminsPassword() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("admin2", A, "ADMIN");
        assertThrows(VacademyException.class, () -> guard.requireCanViewCredentials(caller("teacher"), "admin2"));
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("admin"), "admin2"));
    }

    @Test
    void staffCannotViewALoginThatIsStaffOfAnotherInstitute() {
        role("admin", A, "ADMIN");
        role("victim", A, "STUDENT");
        role("victim", B, "TEACHER");
        assertThrows(VacademyException.class, () -> guard.requireCanViewCredentials(caller("admin"), "victim"));
    }

    @Test
    void strangerCannotViewCredentials() {
        role("admin", B, "ADMIN");
        role("learner", A, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanViewCredentials(caller("admin"), "learner"));
    }

    // ---- user-invitation/update ---------------------------------------------------

    @Test
    void staffMayEditAnInviteButOnlyAnAdminMayMoveAColleaguesEmail() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("invitee", A, "TEACHER", "INVITED");
        assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("teacher"), A, "invitee", () -> false));
        // The reminder mails the colleague's password to the new address.
        assertThrows(VacademyException.class,
                () -> guard.requireCanUpdateInvitation(caller("teacher"), A, "invitee", () -> true));
        assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("admin"), A, "invitee", () -> true));
    }

    @Test
    void outsiderLearnsNothingAboutTheTargetsEmail() {
        role("learner", A, "STUDENT");
        role("invitee", A, "TEACHER", "INVITED");
        AtomicBoolean asked = new AtomicBoolean();
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateInvitation(caller("learner"), A, "invitee",
                () -> { asked.set(true); return true; }));
        assertFalse(asked.get());
    }

    @Test
    void learnerCannotUpdateAnInvitation() {
        role("learner", A, "STUDENT");
        role("invitee", A, "TEACHER", "INVITED");
        assertThrows(VacademyException.class,
                () -> guard.requireCanUpdateInvitation(caller("learner"), A, "invitee", () -> false));
    }

    @Test
    void invitationTargetMustBelongToTheInstitute() {
        role("admin", A, "ADMIN");
        role("victim", B, "ADMIN");
        assertThrows(VacademyException.class,
                () -> guard.requireCanUpdateInvitation(caller("admin"), A, "victim", () -> true));
    }

    @Test
    void onlyAnAdminMayEditAnAdminsInvitation() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("invitee", A, "ADMIN", "INVITED");
        assertThrows(VacademyException.class,
                () -> guard.requireCanUpdateInvitation(caller("teacher"), A, "invitee", () -> false));
        assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("admin"), A, "invitee", () -> false));
    }

    @Test
    void emailOfSomeoneInAnotherInstituteCannotBeMoved() {
        role("admin", A, "ADMIN");
        role("victim", A, "TEACHER", "INVITED");
        role("victim", B, "ADMIN");
        assertThrows(VacademyException.class,
                () -> guard.requireCanUpdateInvitation(caller("admin"), A, "victim", () -> true));
        // Name / roles only: the reminder still goes to the owner's own address.
        assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("admin"), A, "victim", () -> false));
    }

    // ---- credential reads / changes: colleagues and former institutes ---------------

    @Test
    void teacherCannotViewOrChangeAColleaguesLogin() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("billing", A, "Billing Manager");
        assertThrows(VacademyException.class, () -> guard.requireCanViewCredentials(caller("teacher"), "billing"));
        assertThrows(VacademyException.class, () -> guard.requireCanChangeCredentials(caller("teacher"), "billing"));
        assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller("admin"), "billing"));
        assertDoesNotThrow(() -> guard.requireCanChangeCredentials(caller("admin"), "billing"));
    }

    @Test
    void learnerCannotChangeAnotherUsersPassword() {
        role("learner", A, "STUDENT");
        role("victim", A, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanChangeCredentials(caller("learner"), "victim"));
        assertDoesNotThrow(() -> guard.requireCanChangeCredentials(caller("learner"), "learner"));
    }

    @Test
    void teacherMayChangeALearnersPasswordButNotAnotherInstitutesAdmin() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("learner", A, "STUDENT");
        role("victim", A, "STUDENT");
        role("victim", B, "ADMIN");
        assertDoesNotThrow(() -> guard.requireCanChangeCredentials(caller("teacher"), "learner"));
        assertThrows(VacademyException.class, () -> guard.requireCanChangeCredentials(caller("admin"), "victim"));
    }

    @Test
    void formerInstituteCannotReachALearnerWhoLeft() {
        role("admin", A, "ADMIN");
        role("learner", A, "STUDENT", "DELETED");
        role("learner", B, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanViewCredentials(caller("admin"), "learner"));
        assertThrows(VacademyException.class, () -> guard.requireCanEditAccount(caller("admin"), "learner"));
    }

    @Test
    void bulkReadKeepsOnlyTheLoginsTheCallerMaySee() {
        role("teacher", A, "TEACHER");
        role("learner", A, "STUDENT");
        role("colleague", A, "TEACHER");
        role("stranger", B, "STUDENT");
        Set<String> visible = guard.loginsCallerMayView(caller("teacher"),
                List.of("learner", "colleague", "stranger", "teacher", "unknown"));
        assertEquals(Set.of("learner", "teacher"), visible);
        assertEquals(Set.of(), guard.loginsCallerMayView(caller("stranger"), List.of("learner")));
    }

    @Test
    void aViewerKnownByUserIdGetsTheSameAnswerAsTheSignedInCaller() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("counsellor", A, "STUDENT");
        role("counsellor", A, "COUNSELLOR");
        role("learner", A, "STUDENT");
        role("colleague", A, "TEACHER");
        role("stranger", B, "STUDENT");
        List<String> listed = List.of("learner", "colleague", "counsellor", "stranger", "teacher", "unknown");
        assertEquals(Set.of("learner", "teacher"), guard.loginsUserMayView("teacher", listed));
        assertEquals(Set.of("learner", "colleague", "counsellor", "teacher"), guard.loginsUserMayView("admin", listed));
        for (String viewer : List.of("teacher", "admin", "counsellor", "learner", "stranger", "unknown")) {
            assertEquals(guard.loginsCallerMayView(caller(viewer), listed), guard.loginsUserMayView(viewer, listed));
        }
        assertEquals(Set.of(), guard.loginsUserMayView(null, listed));
        assertEquals(Set.of(), guard.loginsUserMayView("teacher", null));
    }

    // ---- user-details/update ---------------------------------------------------------

    @Test
    void nobodyJoinsAnInstituteAsStaffByEditingThemselves() {
        role("learner", A, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("learner"), B, "learner",
                () -> false, List.of("TEACHER"), List.of()));
        // Own profile, no roles: fine anywhere.
        assertDoesNotThrow(() -> guard.requireCanUpdateDetails(caller("learner"), A, "learner",
                () -> true, List.of(), List.of()));
    }

    @Test
    void adminMayEditOwnRolesButOnlyOwnRowsOfThisInstitute() {
        String own = role("admin", A, "TEACHER");
        String elsewhere = role("admin", B, "TEACHER");
        role("admin", A, "ADMIN");
        String someoneElses = role("other", A, "TEACHER");
        assertDoesNotThrow(() -> guard.requireCanUpdateDetails(caller("admin"), A, "admin",
                () -> false, List.of("ADMIN"), List.of(own)));
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("admin"), A, "admin",
                () -> false, List.of(), List.of(elsewhere)));
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("admin"), A, "admin",
                () -> false, List.of(), List.of(someoneElses)));
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("admin"), A, "admin",
                () -> false, List.of(), List.of("no-such-row")));
    }

    @Test
    void outsiderCannotUpdateAMember() {
        role("learner", B, "STUDENT");
        role("member", A, "TEACHER");
        AtomicBoolean asked = new AtomicBoolean();
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("learner"), A, "member",
                () -> { asked.set(true); return true; }, List.of(), List.of()));
        assertFalse(asked.get());
    }

    @Test
    void teacherMayEditAColleaguesProfileButNotTheirLoginIdentity() {
        role("teacher", A, "TEACHER");
        String colleagueRow = role("colleague", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("learner", A, "STUDENT");
        assertDoesNotThrow(() -> guard.requireCanUpdateDetails(caller("teacher"), A, "colleague",
                () -> false, List.of("Counsellor"), List.of(colleagueRow)));
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("teacher"), A, "colleague",
                () -> true, List.of(), List.of()));
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("teacher"), A, "admin",
                () -> false, List.of(), List.of()));
        assertDoesNotThrow(() -> guard.requireCanUpdateDetails(caller("teacher"), A, "learner",
                () -> true, List.of(), List.of()));
        assertDoesNotThrow(() -> guard.requireCanUpdateDetails(caller("admin"), A, "colleague",
                () -> true, List.of(), List.of()));
    }

    // ---- invite / add-user-roles -------------------------------------------------------

    @Test
    void onlyStaffOfTheInstituteMayInviteOrAddRoles() {
        role("teacher", A, "TEACHER");
        role("learner", A, "STUDENT");
        assertDoesNotThrow(() -> guard.requireStaffOf(caller("teacher"), A));
        assertThrows(VacademyException.class, () -> guard.requireStaffOf(caller("learner"), A));
        assertThrows(VacademyException.class, () -> guard.requireStaffOf(caller("teacher"), B));
        assertThrows(VacademyException.class, () -> guard.requireStaffOf(null, A));
    }

    // ---- resend login details -----------------------------------------------------------

    @Test
    void resendNeedsStaffOfTheInstituteTheMemberBelongsTo() {
        role("teacher", A, "TEACHER");
        role("learner", A, "STUDENT");
        role("member", A, "COUNSELLOR");
        role("elsewhere", B, "COUNSELLOR");
        assertDoesNotThrow(() -> guard.requireCanResendLogin(caller("teacher"), A, "member"));
        // A learner, an outsider and a member of another institute are all refused.
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(caller("learner"), A, "member"));
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(caller("stranger"), A, "member"));
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(caller("teacher"), A, "elsewhere"));
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(caller("teacher"), B, "elsewhere"));
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(caller("teacher"), null, "member"));
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(null, A, "member"));
    }

    @Test
    void onlyAnAdminMayResendAnAdminsLoginDetails() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("otherAdmin", A, "ADMIN", "INVITED");
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(caller("teacher"), A, "otherAdmin"));
        assertDoesNotThrow(() -> guard.requireCanResendLogin(caller("admin"), A, "otherAdmin"));
    }

    @Test
    void aRemovedMemberIsNotResentLoginDetails() {
        role("admin", A, "ADMIN");
        role("gone", A, "TEACHER", "DELETED");
        assertThrows(VacademyException.class, () -> guard.requireCanResendLogin(caller("admin"), A, "gone"));
    }

    // ---- commerce (shop staff) roles ------------------------------------------------------

    @Test
    void commerceOnlyUserIsNotGeneralStaff() {
        role("cashier", A, "COMMERCE_POS_CASHIER");
        role("shopTeam", A, "COMMERCE_STORE_MANAGER");
        role("shopTeam", A, "COMMERCE_ACCOUNTANT");
        role("learner", A, "STUDENT");
        // No inviting users or adding roles, and no reading or setting a learner's login.
        assertThrows(VacademyException.class, () -> guard.requireStaffOf(caller("cashier"), A));
        assertThrows(VacademyException.class, () -> guard.requireStaffOf(caller("shopTeam"), A));
        assertThrows(VacademyException.class, () -> guard.requireCanViewCredentials(caller("cashier"), "learner"));
        assertThrows(VacademyException.class, () -> guard.requireCanChangeCredentials(caller("shopTeam"), "learner"));
        assertEquals(Set.of(), guard.loginsCallerMayView(caller("cashier"), List.of("learner")));
        assertThrows(VacademyException.class,
                () -> guard.requireCanChangeRoleStatus(caller("cashier"), A, List.of("learner"), "INACTIVE"));
        // Still a member of the institute, and still free to manage their own account.
        assertDoesNotThrow(() -> guard.requireMemberOf(caller("cashier"), A));
        assertDoesNotThrow(() -> guard.requireCanEditAccount(caller("cashier"), "cashier"));
    }

    @Test
    void commerceRoleDoesNotTakeStaffAwayFromATeacherOrGiveItToALearner() {
        role("teacher", A, "TEACHER");
        role("teacher", A, "COMMERCE_WAREHOUSE_STAFF");
        role("learner", A, "STUDENT");
        role("learner", A, "COMMERCE_POS_CASHIER");
        role("mixedCase", A, "commerce_pos_cashier");
        assertDoesNotThrow(() -> guard.requireStaffOf(caller("teacher"), A));
        assertThrows(VacademyException.class, () -> guard.requireStaffOf(caller("learner"), A));
        assertThrows(VacademyException.class, () -> guard.requireStaffOf(caller("mixedCase"), A));
    }

    @Test
    void cashierCannotAddRolesToThemselves() {
        role("cashier", A, "COMMERCE_POS_CASHIER");
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("cashier"), A, "cashier",
                () -> false, List.of("COMMERCE_STORE_MANAGER"), null));
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("cashier"), A, "cashier",
                () -> false, List.of("TEACHER"), null));
    }

    @Test
    void onlyAnAdminChangesACommerceStaffMembersRolesOrAccess() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        String cashierRow = role("cashier", A, "COMMERCE_POS_CASHIER");
        // A teacher is staff, but each of these routes can take the commerce role away.
        assertThrows(VacademyException.class,
                () -> guard.requireCanUpdateInvitation(caller("teacher"), A, "cashier", () -> false));
        assertThrows(VacademyException.class, () -> guard.requireCanUpdateDetails(caller("teacher"), A, "cashier",
                () -> false, null, List.of(cashierRow)));
        assertThrows(VacademyException.class,
                () -> guard.requireCanChangeRoleStatus(caller("teacher"), A, List.of("cashier"), "DELETED"));
        assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("admin"), A, "cashier", () -> false));
        assertDoesNotThrow(() -> guard.requireCanUpdateDetails(caller("admin"), A, "cashier",
                () -> false, null, List.of(cashierRow)));
        assertDoesNotThrow(
                () -> guard.requireCanChangeRoleStatus(caller("admin"), A, List.of("cashier"), "DELETED"));
    }

    @Test
    void aRemovedCommerceRoleNoLongerNeedsAnAdmin() {
        role("teacher", A, "TEACHER");
        role("member", A, "COUNSELLOR");
        role("member", A, "COMMERCE_POS_CASHIER", "DELETED");
        assertDoesNotThrow(() -> guard.requireCanUpdateInvitation(caller("teacher"), A, "member", () -> false));
    }

    // ---- reading and searching users ----------------------------------------------

    private void enforceSameInstitute() {
        org.springframework.test.util.ReflectionTestUtils.setField(guard, "sameInstituteReadsEnforced", true);
    }

    @Test
    void learnerOnlyAndRolelessAccountsCannotSearchOrReadOthers() {
        role("learner", A, "STUDENT");
        role("learner", A, "PARENT");
        role("other", A, "STUDENT");
        for (String who : List.of("learner", "roleless")) {
            assertThrows(VacademyException.class, () -> guard.requireCanSearchUsers(caller(who), A));
            assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller(who), "other"));
            assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller(who), "lead-without-role"));
        }
        guard.requireCanReadUser(caller("learner"), "learner");
        guard.requireCanReadUser(caller("roleless"), "roleless");
    }

    @Test
    void onlyThoseWhoWorkInAnInstituteListItsMembers() {
        role("learner", A, "STUDENT");
        role("teacher", A, "TEACHER");
        role("both", A, "STUDENT");
        role("both", A, "COUNSELLOR");
        role("elsewhere", "another-institute", "ADMIN");
        role("elsewhere", A, "STUDENT");
        for (String who : List.of("learner", "roleless", "elsewhere")) {
            assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller(who), A), who);
        }
        guard.requireWorksIn(caller("teacher"), A);
        guard.requireWorksIn(caller("both"), A);
        assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller("teacher"), "another-institute"));
        assertThrows(VacademyException.class, () -> guard.requireWorksIn(caller("teacher"), null));
    }

    @Test
    void staffWhoAlsoLearnKeepSearchAndRead() {
        role("both", A, "STUDENT");
        role("both", A, "COUNSELLOR");
        role("other", A, "STUDENT");
        enforceSameInstitute();
        guard.requireCanSearchUsers(caller("both"), A);
        guard.requireCanReadUser(caller("both"), "other");
    }

    @Test
    void leadWithoutARoleRowCanBeReadByStaff() {
        role("teacher", A, "TEACHER");
        enforceSameInstitute();
        guard.requireCanReadUser(caller("teacher"), "lead-without-role");
    }

    @Test
    void anotherInstituteIsRefusedOnlyWhenEnforced() {
        role("teacher", A, "TEACHER");
        role("elsewhere", B, "STUDENT");
        guard.requireCanSearchUsers(caller("teacher"), B);
        guard.requireCanReadUser(caller("teacher"), "elsewhere");
        enforceSameInstitute();
        assertThrows(VacademyException.class, () -> guard.requireCanSearchUsers(caller("teacher"), B));
        assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller("teacher"), "elsewhere"));
    }

    @Test
    void aLeadOfTheCallersInstituteCanBeReadEvenWhenTheirRolesAreElsewhere() {
        role("counsellor", A, "COUNSELLOR");
        role("counsellor", B, "STUDENT");
        role("lead", "inst-c", "ADMIN");
        enforceSameInstitute();
        when(links.isHeldByAny("lead", List.of(A))).thenReturn(true);
        guard.requireCanReadUser(caller("counsellor"), "lead");
        // Only institutes the caller works in are asked about; being a learner at B gives nothing.
        when(links.isHeldByAny("lead", List.of(A))).thenReturn(false);
        assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller("counsellor"), "lead"));
    }

    @Test
    void aDisabledStaffRoleDoesNotCount() {
        role("former", A, "TEACHER", "DISABLED");
        role("other", A, "STUDENT");
        assertThrows(VacademyException.class, () -> guard.requireCanSearchUsers(caller("former"), A));
        assertThrows(VacademyException.class, () -> guard.requireCanReadUser(caller("former"), "other"));
    }

    // ---- user-details/get-basic-details ---------------------------------------------

    @Test
    void namesAreVisibleOnlyWithinTheCallersInstitutes() {
        role("learner", A, "STUDENT");
        role("teacher", A, "TEACHER");
        role("classmate", A, "STUDENT");
        role("stranger", B, "STUDENT");
        Set<String> visible = guard.namesCallerMayView(caller("learner"),
                List.of("teacher", "classmate", "stranger", "learner", "no-roles"));
        assertEquals(Set.of("teacher", "classmate", "learner", "no-roles"), visible);
    }

    @Test
    void aFormerMemberNoLongerSeesNames() {
        role("former", A, "STUDENT", "DELETED");
        role("teacher", A, "TEACHER");
        assertEquals(Set.of("former"), guard.namesCallerMayView(caller("former"), List.of("teacher", "former")));
    }

    @Test
    void aDeletedRoleDoesNotMakeAUserVisible() {
        role("teacher", A, "TEACHER");
        role("left", A, "STUDENT", "DELETED");
        role("left", B, "STUDENT");
        assertEquals(Set.of(), guard.namesCallerMayView(caller("teacher"), List.of("left")));
    }

    // ---- a platform super-admin's account -------------------------------------------

    /** "boss" and "boss-2" are on the platform list; "boss" is also an ADMIN row in institute A. */
    private void withPlatformAccounts(Runnable test) {
        role("admin", A, "ADMIN");
        role("boss", A, "ADMIN");
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("boss")).thenReturn(true);
            list.when(() -> SuperAdminAuthUtil.requireSuperAdmin(argThat(c -> c != null && "boss-2".equals(c.getUserId()))))
                    .thenAnswer(inv -> null);
            test.run();
        }
    }

    @Test
    void anAdminOfTheSameInstituteCannotSeeOrChangeAPlatformAccount() {
        withPlatformAccounts(() -> {
            CustomUserDetails admin = caller("admin");
            List<Executable> refused = List.of(
                    () -> guard.requireCanEditAccount(admin, "boss"),
                    () -> guard.requireCanViewCredentials(admin, "boss"),
                    () -> guard.requireCanChangeCredentials(admin, "boss"),
                    () -> guard.requireCanUpdateInvitation(admin, A, "boss", () -> false),
                    () -> guard.requireCanResendLogin(admin, A, "boss"),
                    () -> guard.requireCanUpdateDetails(admin, A, "boss", () -> false, List.of(), List.of()),
                    () -> guard.requireCanChangeRoleStatus(admin, A, List.of("other", "boss"), "DISABLED"),
                    () -> guard.requireNotPlatformAccount(admin, "boss"));
            for (Executable route : refused) {
                assertThrows(VacademyException.class, route);
            }
            assertEquals(Set.of(), guard.loginsCallerMayView(admin, List.of("boss")));
        });
    }

    @Test
    void aPlatformAccountIsManagedByItsOwnerAndOtherPlatformAdmins() {
        withPlatformAccounts(() -> {
            for (String who : List.of("boss", "boss-2")) {
                CustomUserDetails caller = caller(who);
                assertDoesNotThrow(() -> guard.requireCanEditAccount(caller, "boss"));
                assertDoesNotThrow(() -> guard.requireCanViewCredentials(caller, "boss"));
                assertDoesNotThrow(() -> guard.requireCanChangeCredentials(caller, "boss"));
                assertEquals(Set.of("boss"), guard.loginsCallerMayView(caller, List.of("boss")));
            }
            assertDoesNotThrow(() -> guard.requireNotPlatformAccount(caller("boss-2"), "boss"));
        });
    }

    @Test
    void aPlatformAccountIsRecognisedByUserIdToo() {
        withPlatformAccounts(() -> {
            role("teacher", A, "TEACHER");
            assertEquals(Set.of("teacher", "admin", "boss"),
                    guard.loginsUserMayView("boss", List.of("teacher", "admin", "boss")));
            assertEquals(Set.of("teacher", "admin"), guard.loginsUserMayView("admin", List.of("teacher", "admin", "boss")));
        });
    }

    @Test
    void anOrdinaryColleagueIsManagedAsBefore() {
        withPlatformAccounts(() -> {
            role("teacher", A, "TEACHER");
            CustomUserDetails admin = caller("admin");
            assertDoesNotThrow(() -> guard.requireCanEditAccount(admin, "teacher"));
            assertDoesNotThrow(() -> guard.requireCanViewCredentials(admin, "teacher"));
            assertDoesNotThrow(() -> guard.requireCanChangeRoleStatus(admin, A, List.of("teacher"), "DISABLED"));
            assertDoesNotThrow(() -> guard.requireNotPlatformAccount(admin, "teacher"));
            assertEquals(Set.of("teacher"), guard.loginsCallerMayView(admin, List.of("teacher")));
        });
    }

    @Test
    void loginDetailsAreMailedOnlyForPeopleTheCallerMayLookUp() {
        ReflectionTestUtils.setField(guard, "sameInstituteReadsEnforced", true);
        role("teacher", A, "TEACHER");
        role("learner", A, "STUDENT");
        role("elsewhere", B, "STUDENT");
        role("our-lead", B, "STUDENT");
        when(links.isHeldByAny(eq("our-lead"), any())).thenReturn(true);

        List<String> asked = List.of("learner", "elsewhere", "no-role", "our-lead", "learner", "teacher");
        assertEquals(List.of("learner", "no-role", "our-lead", "teacher"),
                guard.loginsCallerMaySend(caller("teacher"), asked));
        assertEquals(List.of("learner"), guard.loginsCallerMaySend(caller("learner"), asked));
        assertEquals(List.of(), guard.loginsCallerMaySend(caller("learner"), null));
    }

    // ---- login-sessions -----------------------------------------------------------

    @Test
    void staffOfTheInstituteMaySeeALearnersLoginSessions() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("learner", A, "STUDENT");
        assertDoesNotThrow(() -> guard.requireCanViewLoginSessions(caller("teacher"), A, "learner"));
        assertDoesNotThrow(() -> guard.requireCanViewLoginSessions(caller("admin"), A, "learner"));
    }

    @Test
    void aLearnerMaySeeOnlyTheirOwnLoginSessions() {
        role("learner", A, "STUDENT");
        role("other", A, "STUDENT");
        assertDoesNotThrow(() -> guard.requireCanViewLoginSessions(caller("learner"), A, "learner"));
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(caller("learner"), A, "other"));
    }

    @Test
    void staffOfAnotherInstituteCannotSeeLoginSessions() {
        role("admin", B, "ADMIN");
        role("learner", A, "STUDENT");
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(caller("admin"), A, "learner"));
    }

    @Test
    void onlyAnAdminMaySeeAStaffMembersLoginSessions() {
        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("colleague", A, "TEACHER");
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(caller("teacher"), A, "admin"));
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(caller("teacher"), A, "colleague"));
        assertDoesNotThrow(() -> guard.requireCanViewLoginSessions(caller("admin"), A, "colleague"));
    }

    @Test
    void aLearnerWhoIsAlsoATeacherOrShopStaffCannotSeeOtherLearnersLoginSessions() {
        role("both", A, "STUDENT");
        role("both", A, "TEACHER");
        role("cashier", A, "COMMERCE_POS_CASHIER");
        role("learner", A, "STUDENT");
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(caller("both"), A, "learner"));
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(caller("cashier"), A, "learner"));
    }

    @Test
    void loginSessionsNeedAnInstituteAndASignedInCaller() {
        role("admin", A, "ADMIN");
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(caller("admin"), " ", "learner"));
        assertThrows(VacademyException.class,
                () -> guard.requireCanViewLoginSessions(null, A, "learner"));
    }
}
