package vacademy.io.auth_service.feature.user.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.institute.InstituteInternalService;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.dto.InvitedUserDTO;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.InviteUserService;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.ProductSeatGuard;
import vacademy.io.auth_service.feature.user.service.RoleService;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * The two invite routes and the invitation update through their controllers, with the real guards
 * and services on stored role rows: the note for an account that existed before the invite, and the
 * institute a person joined first after an invitation update replaced their roles.
 */
class InviteRoutesOnStoredRowsTest {

    private final UserService userService = mock(UserService.class);
    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.role("teacher", A, "TEACHER");
        people.role("teacher-b", B, "TEACHER");
        people.role("elsewhere", B, "STUDENT");
        when(userService.getUserById(any())).thenAnswer(call -> account(call.getArgument(0)));
        // Every address at example.com is somebody's, except this one.
        when(userService.findExistingUserByEmail(any())).thenAnswer(call -> {
            String email = call.getArgument(0);
            return email == null || email.startsWith("new.person@") ? Optional.empty()
                    : Optional.of(account(email.substring(0, email.indexOf('@'))));
        });
        when(userService.createNewUserFromUserDto(any())).thenAnswer(call -> account("new.person"));
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private static User account(String userId) {
        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@example.com");
        user.setFullName("A Name");
        return user;
    }

    private InviteUserService inviteService(Mode roleGrants) {
        UserRepository users = mock(UserRepository.class);
        when(users.findById(any())).thenAnswer(call -> Optional.of(account(call.getArgument(0))));
        RoleService roleService = new RoleService(people.roleCatalogue, users, people.userRoles, userService,
                mock(UserOperationService.class));
        InviteUserService service = new InviteUserService(userService, roleService, mock(NotificationService.class),
                people.userRoles);
        ReflectionTestUtils.setField(service, "instituteInternalService", mock(InstituteInternalService.class));
        ReflectionTestUtils.setField(service, "userAccountAccessGuard",
                people.accessGuard(roleGrants, Mode.LOG, Mode.LOG));
        return service;
    }

    private InviteUserController browser(Mode mode) {
        return new InviteUserController(inviteService(mode), people.grantGuard(mode),
                people.accessGuard(mode, Mode.LOG, Mode.LOG), userService, mock(ProductSeatGuard.class));
    }

    private InviteUserInternalController service(Mode mode) {
        return new InviteUserInternalController(inviteService(mode), people.grantGuard(mode));
    }

    private static UserDTO invitation(String personId, String... roles) {
        UserDTO body = new UserDTO();
        body.setEmail(personId + "@example.com");
        body.setFullName("A Name");
        body.setRoles(List.of(roles));
        return body;
    }

    private static String note(String route, String user, String target, String roles, Mode mode) {
        return "ROLE_GRANT_WOULD_REFUSE route=" + route + " user=" + user + " institute=inst-a target=" + target
                + " roles=" + roles + " reason=existing_account mode=" + mode.word();
    }

    // ---- an account that exists already ----------------------------------------------------------

    @Test
    void attachingAnAccountFromElsewhereIsWrittenDownOnceForEachRouteAndNeverRefused() {
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE, Mode.OFF)) {
            people.forget("elsewhere");
            people.role("elsewhere", B, "STUDENT");
            people.forgetLines();
            InvitedUserDTO byBrowser = (InvitedUserDTO) browser(mode).inviteUser(invitation("elsewhere", "TEACHER"), A,
                    InstitutePeople.caller("teacher")).getBody();
            assertTrue(byBrowser.isExistingAccount());
            assertEquals(1, people.rowsHeldBy("elsewhere").stream().filter(r -> r.endsWith("inst-a TEACHER ACTIVE")).count());
            assertEquals(mode == Mode.OFF ? List.of() : List.of(note("invite", "teacher", "elsewhere", "TEACHER", mode)),
                    people.lines(), mode.word());

            people.forget("elsewhere");
            people.role("elsewhere", B, "STUDENT");
            people.forgetLines();
            InvitedUserDTO byService = (InvitedUserDTO) service(mode).inviteUser(invitation("elsewhere", "TEACHER"), A,
                    "admin_core_service").getBody();
            assertTrue(byService.isExistingAccount());
            assertEquals(1, people.rowsHeldBy("elsewhere").stream().filter(r -> r.endsWith("inst-a TEACHER ACTIVE")).count());
            assertEquals(mode == Mode.OFF ? List.of()
                            : List.of(note("signedInvite.admin_core_service", "-", "elsewhere", "TEACHER", mode)),
                    people.lines(), mode.word());
        }
    }

    @Test
    void onlyAnAccountThatGetsItsFirstRoleHereIsWrittenDown() {
        people.role("member", A, "STUDENT");
        people.role("paused", A, "STUDENT", "DISABLED");
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            people.forget("removed");
            people.role("removed", A, "STUDENT", "CANCEL");
            // A person who is here already; a new address; roles that are none here.
            browser(mode).inviteUser(invitation("member", "TEACHER"), A, InstitutePeople.caller("teacher"));
            browser(mode).inviteUser(invitation("new.person", "TEACHER"), A, InstitutePeople.caller("teacher"));
            service(mode).inviteUser(invitation("elsewhere", "NO SUCH ROLE"), A, "admin_core_service");
            // Someone whose access is paused here is not invited at all.
            assertEquals(HttpStatus.CONFLICT, assertThrows(VacademyException.class,
                    () -> service(mode).inviteUser(invitation("paused", "TEACHER"), A, "admin_core_service")).getStatus());
            assertEquals(List.of(), people.lines(), mode.word());

            // Someone who was removed here is added again.
            service(mode).inviteUser(invitation("removed", "TEACHER"), A, "admin_core_service");
            assertEquals(List.of(note("signedInvite.admin_core_service", "-", "removed", "TEACHER", mode)), people.lines());
            people.forgetLines();
        }
    }

    @Test
    void anInviteByAPlatformSuperAdminIsNotWrittenDown() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            browser(Mode.LOG).inviteUser(invitation("elsewhere", "TEACHER"), A, InstitutePeople.caller("platform"));
            assertEquals(2, people.rowsHeldBy("elsewhere").size());
        });
        assertEquals(List.of(), people.lines());
    }

    // ---- roles replaced by an invitation update ------------------------------------------------------

    private void replaceRoles(String userId, String... roles) {
        UserDTO body = new UserDTO();
        body.setId(userId);
        body.setRoles(List.of(roles));
        browser(Mode.LOG).updateInvitationUser(body, A, InstitutePeople.caller("teacher"));
    }

    @Test
    void theInstituteAPersonJoinedFirstStaysTheFirstAfterItReplacedEveryRole() {
        // In A since before B, with two roles there.
        String first = people.role("shared", A, "STUDENT");
        people.role("shared", A, "PARENT");
        String other = people.role("shared", B, "STUDENT");
        UserAccountAccessGuard enforced = people.accessGuard(Mode.OFF, Mode.OFF, Mode.ENFORCE);

        replaceRoles("shared", "GUARDIAN");
        assertEquals(List.of(first + " inst-a GUARDIAN ACTIVE", other + " inst-b STUDENT ACTIVE"), people.rowsHeldBy("shared"));
        // And once more, with a role on top.
        replaceRoles("shared", "PARENT", "STUDENT");
        List<String> rows = people.rowsHeldBy("shared");
        assertEquals(3, rows.size());
        assertTrue(rows.get(0).startsWith(first + " inst-a "));

        assertDoesNotThrow(() -> enforced.requireCanViewCredentials(InstitutePeople.caller("teacher"), "shared"));
        VacademyException later = assertThrows(VacademyException.class,
                () -> enforced.requireCanViewCredentials(InstitutePeople.caller("teacher-b"), "shared"));
        assertEquals(HttpStatus.FORBIDDEN, later.getStatus());
    }
}
