package vacademy.io.auth_service.feature.user.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.user.dto.InvitedUserDTO;
import vacademy.io.auth_service.feature.user.dto.ModifyUserRolesDTO;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.InstituteRoleRow;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.InviteUserService;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.ProductSeatGuard;
import vacademy.io.auth_service.feature.user.service.RoleService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserTopLevelDto;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * The role, invitation and user-details routes with security.role-grants.mode, through their
 * controllers with the real guards: enforced a rule answers 403 before anything is stored or
 * sent, in log the route does what it does without the rule and the line is written, off there is
 * neither. The three notes are written in log and enforce and never refuse.
 */
class RoleGrantRoutesTest {

    private static final String PLATFORM_ONLY = "Only a platform super admin can grant this role";
    private static final String ADMIN_FOR_HR = "Only an admin of this institute can grant HR roles";
    private static final String ANOTHER_INSTITUTES = "A role of another institute cannot be granted here";
    private static final String OWN_ROLES = "Only an admin of this institute can change their own roles";
    private static final String STATUS_VALUES = "A member's access can only be enabled, disabled, deleted or cancelled";

    private final RoleService roleService = mock(RoleService.class);
    private final InviteUserService inviteService = mock(InviteUserService.class);
    private final UserService userService = mock(UserService.class);
    private final InvitedUserDTO invited = new InvitedUserDTO();
    private InstitutePeople people;
    private String teachersOwnRow;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.customRole(A, "FRONT DESK");
        people.customRole(B, "LAB HEAD");
        people.role("admin", A, "ADMIN");
        teachersOwnRow = people.role("teacher", A, "TEACHER");
        people.role("front-desk", A, "FRONT DESK");
        people.role("member", A, "STUDENT");
        people.role("learner-elsewhere", B, "STUDENT");
        when(inviteService.inviteUser(any(), any(), any(), any())).thenReturn(invited);
        when(userService.findExistingUserByEmail(any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private RoleController roles(Mode mode) {
        return new RoleController(roleService, people.grantGuard(mode), people.accessGuard(mode, Mode.LOG, Mode.LOG),
                mock(ClientAuthenticationService.class));
    }

    private InviteUserController invitations(Mode mode) {
        return new InviteUserController(inviteService, people.grantGuard(mode),
                people.accessGuard(mode, Mode.LOG, Mode.LOG), userService, mock(ProductSeatGuard.class));
    }

    private UserDetailController details(Mode mode) {
        UserDetailController controller = new UserDetailController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "userAccountAccessGuard", people.accessGuard(mode, Mode.LOG, Mode.LOG));
        ReflectionTestUtils.setField(controller, "adminRoleGrantGuard", people.grantGuard(mode));
        return controller;
    }

    private static ModifyUserRolesDTO rolesBody(String targetUserId, String... roles) {
        ModifyUserRolesDTO body = new ModifyUserRolesDTO();
        body.setUserId(targetUserId);
        body.setInstituteId(A);
        body.setRoles(List.of(roles));
        return body;
    }

    private static UserDTO invitation(String userId, String email, String... roles) {
        UserDTO body = new UserDTO();
        body.setId(userId);
        body.setEmail(email);
        body.setRoles(roles == null ? null : List.of(roles));
        return body;
    }

    private void accountOf(String userId, String email) {
        User account = new User();
        account.setId(userId);
        when(userService.findExistingUserByEmail(email)).thenReturn(Optional.of(account));
    }

    private static UserTopLevelDto detailsBody(List<String> add, List<String> delete) {
        UserTopLevelDto body = new UserTopLevelDto();
        body.setFullName("A Name");
        body.setAddUserRoleRequest(add);
        body.setDeleteUserRoleRequest(delete);
        return body;
    }

    private static void refused(String sentence, Executable call) {
        VacademyException refusal = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
        assertEquals(sentence, refusal.getMessage());
    }

    private static String line(String route, String callerId, String targetId, String roles, String reason, Mode mode) {
        return "ROLE_GRANT_WOULD_REFUSE route=" + route + " user=" + callerId + " institute=inst-a target=" + targetId
                + " roles=" + roles + " reason=" + reason + " mode=" + mode.word();
    }

    // ---- add-user-roles ---------------------------------------------------------------

    @Test
    void addUserRolesAsksWhichRolesTheCallerMayGive() {
        CustomUserDetails admin = InstitutePeople.caller("admin");
        ModifyUserRolesDTO body = rolesBody("member", "DEMO_READ_ONLY");

        refused(PLATFORM_ONLY, () -> roles(Mode.ENFORCE).addRolesToUser(body, admin));
        verifyNoInteractions(roleService);
        assertEquals(List.of(line("addUserRoles", "admin", "member", "DEMO_READ_ONLY", "platform_role", Mode.ENFORCE)),
                people.lines());

        people.forgetLines();
        roles(Mode.LOG).addRolesToUser(body, admin);
        verify(roleService, times(1)).addRolesToUser(same(body), eq(Optional.of("ACTIVE")), same(admin));
        assertEquals(List.of(line("addUserRoles", "admin", "member", "DEMO_READ_ONLY", "platform_role", Mode.LOG)),
                people.lines());

        people.forgetLines();
        roles(Mode.OFF).addRolesToUser(body, admin);
        verify(roleService, times(2)).addRolesToUser(same(body), eq(Optional.of("ACTIVE")), same(admin));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aPlatformSuperAdminGivesTheDemoRoleThroughAddUserRolesInEveryMode() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            CustomUserDetails platform = InstitutePeople.caller("platform");
            ModifyUserRolesDTO body = rolesBody("member", "DEMO_READ_ONLY");
            int given = 0;
            for (Mode mode : Mode.values()) {
                roles(mode).addRolesToUser(body, platform);
                verify(roleService, times(++given)).addRolesToUser(same(body), eq(Optional.of("ACTIVE")), same(platform));
            }
            assertEquals(List.of(), people.lines());
        });
    }

    // ---- invite -----------------------------------------------------------------------

    @Test
    void inviteAsksWhichRolesTheCallerMayGive() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        UserDTO body = invitation(null, "new.person@example.com", "HR_MANAGER");

        refused(ADMIN_FOR_HR, () -> invitations(Mode.ENFORCE).inviteUser(body, A, teacher));
        verifyNoInteractions(inviteService);
        assertEquals(List.of(line("invite", "teacher", "-", "HR_MANAGER", "role_needs_admin", Mode.ENFORCE)),
                people.lines());

        people.forgetLines();
        assertSame(invited, invitations(Mode.LOG).inviteUser(body, A, teacher).getBody());
        verify(inviteService, times(1)).inviteUser(same(body), eq(A), eq(GrantRoute.INVITE), eq("teacher"));
        assertEquals(List.of(line("invite", "teacher", "-", "HR_MANAGER", "role_needs_admin", Mode.LOG)),
                people.lines());

        people.forgetLines();
        assertSame(invited, invitations(Mode.OFF).inviteUser(body, A, teacher).getBody());
        verify(inviteService, times(2)).inviteUser(same(body), eq(A), eq(GrantRoute.INVITE), eq("teacher"));
        assertEquals(List.of(), people.lines());

        // The institute's admin gives the same role in every mode.
        for (Mode mode : Mode.values()) {
            assertSame(invited, invitations(mode).inviteUser(body, A, InstitutePeople.caller("admin")).getBody());
        }
        assertEquals(List.of(), people.lines());
    }

    @Test
    void anInviteOfOnesOwnAddressIsAnAdminsToSend() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        accountOf("teacher", "teacher@example.com");
        UserDTO body = invitation(null, "teacher@example.com", "TEACHER", "EVALUATOR");

        refused(OWN_ROLES, () -> invitations(Mode.ENFORCE).inviteUser(body, A, teacher));
        verifyNoInteractions(inviteService);
        // TEACHER is held already; the line names what the invite would add.
        assertEquals(List.of(line("invite", "teacher", "teacher", "EVALUATOR", "own_roles", Mode.ENFORCE)),
                people.lines());

        people.forgetLines();
        assertSame(invited, invitations(Mode.LOG).inviteUser(body, A, teacher).getBody());
        verify(inviteService, times(1)).inviteUser(same(body), eq(A), eq(GrantRoute.INVITE), eq("teacher"));
        assertEquals(List.of(line("invite", "teacher", "teacher", "EVALUATOR", "own_roles", Mode.LOG)), people.lines());

        // Off: no line, and the address is not looked up before the route does its own work.
        people.forgetLines();
        clearInvocations(userService);
        assertSame(invited, invitations(Mode.OFF).inviteUser(body, A, teacher).getBody());
        verify(inviteService, times(2)).inviteUser(same(body), eq(A), eq(GrantRoute.INVITE), eq("teacher"));
        verify(userService, never()).findExistingUserByEmail(any());
        assertEquals(List.of(), people.lines());
    }

    @Test
    void anInviteOfOnesOwnAddressThatChangesNothingOrIsAnAdminsPassesInEveryMode() {
        accountOf("teacher", "teacher@example.com");
        accountOf("admin", "admin@example.com");
        people.role("teacher", A, "MENTOR", "INVITED");
        for (Mode mode : Mode.values()) {
            invitations(mode).inviteUser(invitation(null, "teacher@example.com", "TEACHER", "MENTOR"), A,
                    InstitutePeople.caller("teacher"));
            invitations(mode).inviteUser(invitation(null, "admin@example.com", "TEACHER"), A,
                    InstitutePeople.caller("admin"));
            // Another person's address, by the same teacher.
            invitations(mode).inviteUser(invitation(null, "new.person@example.com", "EVALUATOR"), A,
                    InstitutePeople.caller("teacher"));
        }
        verify(inviteService, times(9)).inviteUser(any(), eq(A), eq(GrantRoute.INVITE), any());
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aLookupThatFailsLeavesTheInviteToTheRouteInLog() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        when(userService.findExistingUserByEmail("known@example.com")).thenThrow(new IllegalStateException("lookup failed"));
        UserDTO body = invitation(null, "known@example.com", "TEACHER");

        assertSame(invited, invitations(Mode.LOG).inviteUser(body, A, teacher).getBody());
        assertEquals(List.of("ROLE_GRANT_CHECK_FAILED route=invite user=teacher error=IllegalStateException mode=log"),
                people.lines());

        assertThrows(IllegalStateException.class, () -> invitations(Mode.ENFORCE).inviteUser(body, A, teacher));
        verify(inviteService, times(1)).inviteUser(any(), any(), any(), any());
    }

    @Test
    void whatNonAdminStaffHandOutWithAnInviteIsWrittenDownAndNeverRefused() {
        CustomUserDetails frontDesk = InstitutePeople.caller("front-desk");
        UserDTO body = invitation(null, "new.person@example.com", "COUNSELLOR");
        int answered = 0;
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            people.forgetLines();
            assertSame(invited, invitations(mode).inviteUser(body, A, frontDesk).getBody());
            verify(inviteService, times(++answered)).inviteUser(same(body), eq(A), eq(GrantRoute.INVITE),
                    eq("front-desk"));
            assertEquals(List.of(line("invite", "front-desk", "-", "COUNSELLOR", "role_outside_usual_set", mode)),
                    people.lines());
        }
        people.forgetLines();
        assertSame(invited, invitations(Mode.OFF).inviteUser(body, A, frontDesk).getBody());
        assertEquals(List.of(), people.lines());
    }

    // ---- invitation update --------------------------------------------------------------

    @Test
    void invitationUpdateAsksWhichRolesTheCallerMayGive() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        UserDTO body = invitation("member", null, "STUDENT", "HR_ADMIN");

        refused(ADMIN_FOR_HR, () -> invitations(Mode.ENFORCE).updateInvitationUser(body, A, teacher));
        verifyNoInteractions(inviteService);
        assertEquals(List.of(line("invitationUpdate", "teacher", "member", "HR_ADMIN", "role_needs_admin", Mode.ENFORCE)),
                people.lines());

        people.forgetLines();
        invitations(Mode.LOG).updateInvitationUser(body, A, teacher);
        verify(inviteService, times(1)).updateInvitationUser(same(body), eq(A), same(teacher));
        assertEquals(List.of(line("invitationUpdate", "teacher", "member", "HR_ADMIN", "role_needs_admin", Mode.LOG)),
                people.lines());

        people.forgetLines();
        invitations(Mode.OFF).updateInvitationUser(body, A, teacher);
        verify(inviteService, times(2)).updateInvitationUser(same(body), eq(A), same(teacher));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void anInvitationUpdateOfOnesOwnRolesIsAnAdminsToMake() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        // The list is what the person is to hold: MENTOR and EVALUATOR are added, TEACHER goes.
        UserDTO body = invitation("teacher", null, "EVALUATOR", "MENTOR");

        refused(OWN_ROLES, () -> invitations(Mode.ENFORCE).updateInvitationUser(body, A, teacher));
        verifyNoInteractions(inviteService);
        assertEquals(List.of(line("invitationUpdate", "teacher", "teacher", "TEACHER,EVALUATOR,MENTOR", "own_roles",
                Mode.ENFORCE)), people.lines());

        people.forgetLines();
        invitations(Mode.LOG).updateInvitationUser(body, A, teacher);
        verify(inviteService, times(1)).updateInvitationUser(same(body), eq(A), same(teacher));
        assertEquals(List.of(line("invitationUpdate", "teacher", "teacher", "TEACHER,EVALUATOR,MENTOR", "own_roles",
                Mode.LOG)), people.lines());

        people.forgetLines();
        invitations(Mode.OFF).updateInvitationUser(body, A, teacher);
        verify(inviteService, times(2)).updateInvitationUser(same(body), eq(A), same(teacher));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void anInvitationUpdateOfOneselfThatKeepsTheRolesOrIsAnAdminsPassesInEveryMode() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        CustomUserDetails admin = InstitutePeople.caller("admin");
        people.role("teacher", A, "PARENT", "DISABLED");
        for (Mode mode : Mode.values()) {
            // The roles held already, a paused one among them; the name alone; an admin's own roles.
            invitations(mode).updateInvitationUser(invitation("teacher", null, "PARENT", "TEACHER"), A, teacher);
            invitations(mode).updateInvitationUser(invitation("teacher", null, (String[]) null), A, teacher);
            invitations(mode).updateInvitationUser(invitation("admin", null, "ADMIN", "TEACHER"), A, admin);
        }
        verify(inviteService, times(9)).updateInvitationUser(any(), eq(A), any());
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aRoleChangeOfAColleagueByNonAdminStaffIsWrittenDownAndNeverRefused() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        // "front-desk" holds FRONT DESK; the new list drops it and adds EVALUATOR.
        UserDTO update = invitation("front-desk", null, "EVALUATOR");
        ModifyUserRolesDTO removal = rolesBody("front-desk", "FRONT DESK", "MENTOR");

        int updated = 0;
        int removed = 0;
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            people.forgetLines();
            invitations(mode).updateInvitationUser(update, A, teacher);
            verify(inviteService, times(++updated)).updateInvitationUser(same(update), eq(A), same(teacher));
            assertEquals(List.of(line("invitationUpdate", "teacher", "front-desk", "FRONT DESK,EVALUATOR",
                    "staff_changes_staff", mode)), people.lines());

            people.forgetLines();
            roles(mode).removeUserRoles(removal, teacher);
            verify(roleService, times(++removed)).removeRolesFromUser(same(removal), same(teacher));
            // Only the roles the colleague holds are taken away.
            assertEquals(List.of(line("removeUserRoles", "teacher", "front-desk", "FRONT DESK", "staff_changes_staff",
                    mode)), people.lines());
        }

        people.forgetLines();
        invitations(Mode.OFF).updateInvitationUser(update, A, teacher);
        roles(Mode.OFF).removeUserRoles(removal, teacher);
        verify(inviteService, times(++updated)).updateInvitationUser(same(update), eq(A), same(teacher));
        verify(roleService, times(++removed)).removeRolesFromUser(same(removal), same(teacher));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aFailedReadOfTheColleaguesRolesLeavesTheRemovalToTheRoute() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        ModifyUserRolesDTO removal = rolesBody("front-desk", "FRONT DESK");
        when(people.roleRows.findInstituteRolesByUserId("front-desk"))
                .thenThrow(new IllegalStateException("rows unavailable"));
        int removed = 0;
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            people.forgetLines();
            roles(mode).removeUserRoles(removal, teacher);
            verify(roleService, times(++removed)).removeRolesFromUser(same(removal), same(teacher));
            assertEquals(List.of("ROLE_GRANT_CHECK_FAILED route=removeUserRoles user=teacher error=IllegalStateException"
                    + " mode=" + mode.word()), people.lines());
        }
    }

    @Test
    void aRoleChangeThatIsNotOfAColleagueOrNotByNonAdminStaffIsNotWrittenDown() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        CustomUserDetails admin = InstitutePeople.caller("admin");
        for (Mode mode : Mode.values()) {
            // An admin changes a colleague.
            invitations(mode).updateInvitationUser(invitation("front-desk", null, "EVALUATOR"), A, admin);
            roles(mode).removeUserRoles(rolesBody("front-desk", "FRONT DESK"), admin);
            // A learner's roles.
            invitations(mode).updateInvitationUser(invitation("member", null, "STUDENT", "PARENT"), A, teacher);
            roles(mode).removeUserRoles(rolesBody("member", "STUDENT"), teacher);
            // A colleague whose roles stay as they are, or whose name alone changes.
            invitations(mode).updateInvitationUser(invitation("front-desk", null, "FRONT DESK"), A, teacher);
            invitations(mode).updateInvitationUser(invitation("front-desk", null, (String[]) null), A, teacher);
            roles(mode).removeUserRoles(rolesBody("front-desk", "MENTOR"), teacher);
            // One's own roles.
            roles(mode).removeUserRoles(rolesBody("teacher", "TEACHER"), teacher);
        }
        assertEquals(List.of(), people.lines());
    }

    // ---- user-details/update ------------------------------------------------------------

    @Test
    void onesOwnRolesAreAnAdminsToChange() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        List<UserTopLevelDto> changes = List.of(detailsBody(List.of("EVALUATOR"), List.of()),
                detailsBody(List.of(), List.of(teachersOwnRow)),
                detailsBody(List.of("EVALUATOR"), List.of(teachersOwnRow)));
        List<String> written = List.of("EVALUATOR", "-", "EVALUATOR");
        int saved = 0;
        for (int i = 0; i < changes.size(); i++) {
            UserTopLevelDto body = changes.get(i);

            people.forgetLines();
            refused(OWN_ROLES, () -> details(Mode.ENFORCE).updateUserDetails(teacher, body, "teacher", A));
            verify(userService, never()).updateUserDetails(same(teacher), same(body), any(), any());
            assertEquals(List.of(line("userDetailsUpdate", "teacher", "teacher", written.get(i), "own_roles",
                    Mode.ENFORCE)), people.lines());

            people.forgetLines();
            details(Mode.LOG).updateUserDetails(teacher, body, "teacher", A);
            verify(userService, times(1)).updateUserDetails(same(teacher), same(body), eq("teacher"), eq(A));
            assertEquals(List.of(line("userDetailsUpdate", "teacher", "teacher", written.get(i), "own_roles", Mode.LOG)),
                    people.lines());

            people.forgetLines();
            details(Mode.OFF).updateUserDetails(teacher, body, "teacher", A);
            verify(userService, times(2)).updateUserDetails(same(teacher), same(body), eq("teacher"), eq(A));
            assertEquals(List.of(), people.lines());
            saved += 2;
        }
        assertEquals(6, saved);
    }

    @Test
    void aFailedReadOfOnesOwnRolesLeavesTheSaveToTheRouteInLog() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        UserTopLevelDto body = detailsBody(List.of("EVALUATOR"), List.of());
        // The route's own check reads the rows first; the second read is the rule's.
        List<InstituteRoleRow> own = people.roleRows.findInstituteRolesByUserId("teacher");
        when(people.roleRows.findInstituteRolesByUserId("teacher")).thenReturn(own)
                .thenThrow(new IllegalStateException("rows unavailable"));

        details(Mode.LOG).updateUserDetails(teacher, body, "teacher", A);
        verify(userService, times(1)).updateUserDetails(same(teacher), same(body), eq("teacher"), eq(A));
        assertEquals(List.of("ROLE_GRANT_CHECK_FAILED route=userDetailsUpdate user=teacher error=IllegalStateException"
                + " mode=log"), people.lines());

        doReturn(own).doThrow(new IllegalStateException("rows unavailable"))
                .when(people.roleRows).findInstituteRolesByUserId("teacher");
        assertThrows(IllegalStateException.class,
                () -> details(Mode.ENFORCE).updateUserDetails(teacher, body, "teacher", A));
        verify(userService, times(1)).updateUserDetails(any(CustomUserDetails.class), any(), any(), any());
    }

    @Test
    void aProfileSaveAndAnAdminsOwnRolesPassInEveryMode() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        CustomUserDetails admin = InstitutePeople.caller("admin");
        CustomUserDetails learner = InstitutePeople.caller("member");
        int saved = 0;
        for (Mode mode : Mode.values()) {
            // Name and other fields only: the role lists are empty, or not sent.
            details(mode).updateUserDetails(teacher, detailsBody(List.of(), List.of()), "teacher", A);
            details(mode).updateUserDetails(teacher, detailsBody(null, null), "teacher", A);
            details(mode).updateUserDetails(learner, detailsBody(List.of(), List.of()), "member", A);
            // An admin adds a role to their own account.
            details(mode).updateUserDetails(admin, detailsBody(List.of("TEACHER"), List.of()), "admin", A);
            // A teacher changes a learner's roles.
            details(mode).updateUserDetails(teacher, detailsBody(List.of("PARENT"), List.of()), "member", A);
            // A role the teacher holds already.
            details(mode).updateUserDetails(teacher, detailsBody(List.of("TEACHER"), List.of()), "teacher", A);
            saved += 6;
        }
        verify(userService, times(saved)).updateUserDetails(any(CustomUserDetails.class), any(), any(), any());
        assertEquals(List.of(), people.lines());
    }

    @Test
    void userDetailsUpdateDoesNotGiveARoleOfAnotherInstitute() {
        CustomUserDetails admin = InstitutePeople.caller("admin");
        UserTopLevelDto body = detailsBody(List.of("LAB HEAD"), List.of());

        refused(ANOTHER_INSTITUTES, () -> details(Mode.ENFORCE).updateUserDetails(admin, body, "member", A));
        verify(userService, never()).updateUserDetails(any(CustomUserDetails.class), any(), any(), any());
        assertEquals(List.of(line("userDetailsUpdate", "admin", "member", "LAB HEAD", "role_of_another_institute",
                Mode.ENFORCE)), people.lines());

        people.forgetLines();
        details(Mode.LOG).updateUserDetails(admin, body, "member", A);
        verify(userService, times(1)).updateUserDetails(same(admin), same(body), eq("member"), eq(A));
        assertEquals(List.of(line("userDetailsUpdate", "admin", "member", "LAB HEAD", "role_of_another_institute",
                Mode.LOG)), people.lines());

        people.forgetLines();
        details(Mode.OFF).updateUserDetails(admin, body, "member", A);
        verify(userService, times(2)).updateUserDetails(same(admin), same(body), eq("member"), eq(A));
        assertEquals(List.of(), people.lines());

        // The institute's own role is given in every mode.
        UserTopLevelDto own = detailsBody(List.of("FRONT DESK"), List.of());
        for (Mode mode : Mode.values()) {
            details(mode).updateUserDetails(admin, own, "member", A);
        }
        verify(userService, times(3)).updateUserDetails(same(admin), same(own), eq("member"), eq(A));
        assertEquals(List.of(), people.lines());
    }

    // ---- update-role-status ---------------------------------------------------------------

    @Test
    void aMembersAccessTakesTheStatusValuesTheAppsSend() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        List<String> ids = List.of("member");
        int changed = 0;
        for (String status : List.of("ACTIVE", "DISABLED", "DELETED", "DELETE", "CANCEL")) {
            for (Mode mode : Mode.values()) {
                roles(mode).updateUserRoleStatus(A, ids, status, teacher);
                verify(roleService, times(1)).updateUserRoleStatusByInstituteIdAndUserId(status, A, ids, teacher);
                clearInvocations(roleService);
                changed++;
            }
        }
        assertEquals(15, changed);
        assertEquals(List.of(), people.lines());
    }

    @Test
    void anyOtherStatusValueIsRefusedOnlyWhenEnforced() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        List<String> ids = List.of("member");
        for (String status : Arrays.asList("active", "Disabled", "deleted", " ACTIVE", "INACTIVE", "INVITED", "PENDING",
                "BLOCKED", "")) {
            clearInvocations(roleService);
            people.forgetLines();
            refused(STATUS_VALUES, () -> roles(Mode.ENFORCE).updateUserRoleStatus(A, ids, status, teacher));
            verifyNoInteractions(roleService);
            assertEquals(List.of(line("updateRoleStatus", "teacher", "member", "-", "status_not_allowed", Mode.ENFORCE)),
                    people.lines(), status);

            people.forgetLines();
            roles(Mode.LOG).updateUserRoleStatus(A, ids, status, teacher);
            verify(roleService, times(1)).updateUserRoleStatusByInstituteIdAndUserId(status, A, ids, teacher);
            assertEquals(List.of(line("updateRoleStatus", "teacher", "member", "-", "status_not_allowed", Mode.LOG)),
                    people.lines(), status);

            people.forgetLines();
            roles(Mode.OFF).updateUserRoleStatus(A, ids, status, teacher);
            verify(roleService, times(2)).updateUserRoleStatusByInstituteIdAndUserId(status, A, ids, teacher);
            assertEquals(List.of(), people.lines(), status);
        }
    }

    @Test
    void aRequestForSeveralPeopleIsOneLineWithoutATarget() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        people.role("member-2", A, "STUDENT");
        roles(Mode.LOG).updateUserRoleStatus(A, List.of("member", "member-2"), "PAUSED", teacher);
        assertEquals(List.of(line("updateRoleStatus", "teacher", "-", "-", "status_not_allowed", Mode.LOG)),
                people.lines());
    }

    @Test
    void aColleaguesAccessChangedByNonAdminStaffIsWrittenDownAndNeverRefused() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        List<String> colleague = List.of("front-desk");
        // Two colleagues, a learner and the caller: one line, with counts.
        people.role("evaluator", A, "EVALUATOR", "DISABLED");
        List<String> several = Arrays.asList("front-desk", "member", "evaluator", "teacher", "front-desk", null);
        int changed = 0;
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            people.forgetLines();
            roles(mode).updateUserRoleStatus(A, colleague, "DISABLED", teacher);
            assertEquals(List.of(line("updateRoleStatus", "teacher", "front-desk", "-", "staff_changes_staff", mode)),
                    people.lines());

            people.forgetLines();
            roles(mode).updateUserRoleStatus(A, several, "ACTIVE", teacher);
            assertEquals(List.of("ROLE_GRANT_WOULD_REFUSE route=updateRoleStatus user=teacher institute=inst-a target=-"
                    + " people=2 of=4 roles=- reason=staff_changes_staff mode=" + mode.word()), people.lines());
            changed++;
            verify(roleService, times(changed)).updateUserRoleStatusByInstituteIdAndUserId("DISABLED", A, colleague, teacher);
            verify(roleService, times(changed)).updateUserRoleStatusByInstituteIdAndUserId("ACTIVE", A, several, teacher);
        }
        people.forgetLines();
        roles(Mode.OFF).updateUserRoleStatus(A, colleague, "DISABLED", teacher);
        verify(roleService, times(3)).updateUserRoleStatusByInstituteIdAndUserId("DISABLED", A, colleague, teacher);
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aStatusChangeThatIsNotOfAColleagueOrIsAnAdminsOrRefusedIsNotWrittenDown() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        // Someone who worked here once, and someone who works elsewhere, are no colleagues.
        people.role("former", A, "EVALUATOR", "CANCEL");
        people.role("learner-elsewhere", B, "TEACHER");
        for (Mode mode : Mode.values()) {
            roles(mode).updateUserRoleStatus(A, List.of("member", "former", "learner-elsewhere"), "DISABLED", teacher);
            roles(mode).updateUserRoleStatus(A, List.of("teacher"), "ACTIVE", teacher);
            roles(mode).updateUserRoleStatus(A, List.of("front-desk", "teacher"), "DISABLED", InstitutePeople.caller("admin"));
            // An admin among them: the request is refused as without the rule, and nothing is written.
            refused("Only an admin of this institute can change an admin's access",
                    () -> roles(mode).updateUserRoleStatus(A, List.of("front-desk", "admin"), "DISABLED", teacher));
        }
        verify(roleService, times(9)).updateUserRoleStatusByInstituteIdAndUserId(any(), eq(A), any(), any());
        assertEquals(List.of(), people.lines());
    }

    @Test
    void aMemberDeletingTheirOwnAccessAndAPlatformSuperAdminPassInEveryMode() {
        CustomUserDetails learner = InstitutePeople.caller("member");
        for (Mode mode : Mode.values()) {
            roles(mode).updateUserRoleStatus(A, List.of("member"), "DELETED", learner);
        }
        verify(roleService, times(3)).updateUserRoleStatusByInstituteIdAndUserId("DELETED", A, List.of("member"), learner);
        // Any other value from a learner is answered by the staff check, as without the rule.
        refused("Only staff of this institute can change a member's access",
                () -> roles(Mode.ENFORCE).updateUserRoleStatus(A, List.of("member"), "PAUSED", learner));
        assertEquals(List.of(), people.lines());

        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            CustomUserDetails platform = InstitutePeople.caller("platform");
            for (Mode mode : Mode.values()) {
                roles(mode).updateUserRoleStatus(A, List.of("member"), "PAUSED", platform);
            }
            verify(roleService, times(3)).updateUserRoleStatusByInstituteIdAndUserId("PAUSED", A, List.of("member"),
                    platform);
        });
        assertEquals(List.of(), people.lines());
    }

    // ---- the routes one of our services calls ---------------------------------------------------

    private InviteUserInternalController signedInvitations(Mode mode) {
        return new InviteUserInternalController(inviteService, people.grantGuard(mode));
    }

    private RoleInternalController signedRoles(Mode mode) {
        RoleInternalController controller = new RoleInternalController();
        ReflectionTestUtils.setField(controller, "roleService", roleService);
        ReflectionTestUtils.setField(controller, "adminRoleGrantGuard", people.grantGuard(mode));
        return controller;
    }

    @Test
    void theDemoRoleIsNotGivenByTheSignedInvite() {
        UserDTO body = invitation(null, "new.person@example.com", "TEACHER", "demo-read only");
        String line = "ROLE_GRANT_WOULD_REFUSE route=signedInvite.admin_core_service user=- institute=inst-a target=-"
                + " roles=demo-read only reason=platform_role mode=";

        refused(PLATFORM_ONLY, () -> signedInvitations(Mode.ENFORCE).inviteUser(body, A, "admin_core_service"));
        verifyNoInteractions(inviteService);
        assertEquals(List.of(line + "enforce"), people.lines());

        people.forgetLines();
        assertSame(invited, signedInvitations(Mode.LOG).inviteUser(body, A, "admin_core_service").getBody());
        verify(inviteService, times(1)).inviteUser(same(body), eq(A), eq(GrantRoute.SIGNED_INVITE),
                eq("admin_core_service"));
        assertEquals(List.of(line + "log"), people.lines());

        people.forgetLines();
        assertSame(invited, signedInvitations(Mode.OFF).inviteUser(body, A, "admin_core_service").getBody());
        verify(inviteService, times(2)).inviteUser(same(body), eq(A), eq(GrantRoute.SIGNED_INVITE),
                eq("admin_core_service"));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void theDemoRoleIsNotAddedByTheSignedAddUserRoles() {
        // Whoever holds it already: the calling service is no platform super-admin.
        people.role("member", A, "DEMO_READ_ONLY");
        ModifyUserRolesDTO body = rolesBody("member", "STUDENT", "DEMO_READ_ONLY");
        String line = "ROLE_GRANT_WOULD_REFUSE route=signedAddUserRoles.admin_core_service user=- institute=inst-a"
                + " target=member roles=DEMO_READ_ONLY reason=platform_role mode=";

        refused(PLATFORM_ONLY, () -> signedRoles(Mode.ENFORCE).addUserRolesInternal(body, "admin_core_service"));
        verifyNoInteractions(roleService);
        assertEquals(List.of(line + "enforce"), people.lines());

        people.forgetLines();
        signedRoles(Mode.LOG).addUserRolesInternal(body, "admin_core_service");
        verify(roleService, times(1)).addRolesToUser(same(body), eq(Optional.of("ACTIVE")), eq(null));
        assertEquals(List.of(line + "log"), people.lines());

        people.forgetLines();
        signedRoles(Mode.OFF).addUserRolesInternal(body, "admin_core_service");
        verify(roleService, times(2)).addRolesToUser(same(body), eq(Optional.of("ACTIVE")), eq(null));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void theRolesOurServicesGivePassInEveryModeWithoutALine() {
        for (Mode mode : Mode.values()) {
            for (String role : List.of("ADMIN", "TEACHER", "HR_ADMIN", "HR_MANAGER", "FRONT DESK")) {
                signedInvitations(mode).inviteUser(invitation(null, "new.person@example.com", role), A, "admin_core_service");
            }
            signedInvitations(mode).inviteUser(invitation(null, "new.person@example.com", (String[]) null), A, null);
            for (String role : List.of("STUDENT", "MENTOR", "COUNSELLOR")) {
                signedRoles(mode).addUserRolesInternal(rolesBody("member", role), "admin_core_service");
            }
        }
        verify(inviteService, times(18)).inviteUser(any(), eq(A), eq(GrantRoute.SIGNED_INVITE), any());
        verify(roleService, times(9)).addRolesToUser(any(), any(), any());
        assertEquals(List.of(), people.lines());
    }
}
