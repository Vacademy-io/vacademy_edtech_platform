package vacademy.io.auth_service.feature.user.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.UserCredentialUpdateService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * PUT /user-details/update-user with security.account-edit.mode, through the controller with the
 * real guard: the username, email and mobile number of a person of two institutes are changed by an
 * ADMIN of both. Everything else, and one's own account, is answered as without the switch.
 */
class UpdateUserLoginIdentityTest {

    private static final String REFUSAL = "Only an admin of every institute this user belongs to can change their "
            + "username, email or mobile number";

    private final UserService userService = mock(UserService.class);
    private final UserCredentialUpdateService credentials = mock(UserCredentialUpdateService.class);
    private final InstitutePolicyService otherServices = mock(InstitutePolicyService.class);
    private final UserDTO saved = new UserDTO();
    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.role("admin-a", A, "ADMIN");
        people.role("admin-both", A, "ADMIN");
        people.role("admin-both", B, "ADMIN");
        people.role("shared", A, "STUDENT");
        people.role("shared", B, "STUDENT");
        people.role("only-here", A, "STUDENT");
        account("shared");
        account("only-here");
        when(userService.updateUserDetails(any(UserDTO.class), any())).thenReturn(saved);
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private void account(String userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername("asha.v");
        user.setEmail("asha@example.com");
        user.setMobileNumber("919000000001");
        when(userService.getOptionalUserById(userId)).thenReturn(Optional.of(user));
    }

    private UserDTO save(Mode mode, String callerId, String userId, Consumer<UserDTO> change) {
        UserDetailController controller = new UserDetailController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "userCredentialUpdateService", credentials);
        ReflectionTestUtils.setField(controller, "institutePolicyService", otherServices);
        ReflectionTestUtils.setField(controller, "userAccountAccessGuard", people.accessGuard(
                MembershipRuleModes.of(Mode.LOG, Mode.LOG, Mode.LOG, Mode.LOG, mode)));
        UserDTO body = new UserDTO();
        change.accept(body);
        return controller.updateUser(body, userId, InstitutePeople.caller(callerId)).getBody();
    }

    /** The answer is the saved account, and the save was made once. */
    private void isSaved(Mode mode, String callerId, String userId, Consumer<UserDTO> change) {
        clearInvocations(userService);
        assertSame(saved, save(mode, callerId, userId, change));
        verify(userService).updateUserDetails(any(UserDTO.class), eq(userId));
    }

    private static String line(Mode mode) {
        return "ACCOUNT_EDIT_WOULD_REFUSE route=update_user user=admin-a target=shared reason=login_identity mode="
                + mode.word();
    }

    @Test
    void howAPersonOfTwoInstitutesLogsInIsChangedByAnAdminOfBoth() {
        List<Consumer<UserDTO>> changes = List.of(
                body -> body.setUsername("other.name"),
                body -> body.setUsername("Asha.V"),
                body -> body.setEmail("other@example.com"),
                body -> body.setMobileNumber("919000000002"),
                body -> {
                    body.setUsername("asha.v");
                    body.setFullName("Asha Verma");
                    body.setEmail("other@example.com");
                });
        for (Consumer<UserDTO> change : changes) {
            people.forgetLines();
            clearInvocations(userService, credentials, otherServices);
            VacademyException refusal = assertThrows(VacademyException.class,
                    () -> save(Mode.ENFORCE, "admin-a", "shared", change));
            assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
            assertEquals(REFUSAL, refusal.getMessage());
            verifyNoInteractions(credentials, otherServices);
            verify(userService, never()).updateUserDetails(any(UserDTO.class), any());
            assertEquals(List.of(line(Mode.ENFORCE)), people.writeLines());

            people.forgetLines();
            isSaved(Mode.LOG, "admin-a", "shared", change);
            verify(otherServices).updateLearnerDetails(any());
            assertEquals(List.of(line(Mode.LOG)), people.writeLines());

            people.forgetLines();
            isSaved(Mode.OFF, "admin-a", "shared", change);
            for (Mode mode : Mode.values()) {
                isSaved(mode, "admin-both", "shared", change);
                isSaved(mode, "admin-a", "only-here", change);
            }
            assertEquals(List.of(), people.writeLines());
        }
    }

    @Test
    void valuesThatAreAlreadyStoredAndOtherFieldsAreNotLookedInto() {
        List<Consumer<UserDTO>> unchanged = List.of(
                body -> {
                    body.setUsername(" asha.v ");
                    body.setEmail("Asha@Example.com ");
                    body.setMobileNumber(" 919000000001");
                    body.setFullName("Asha Verma");
                    body.setCity("Pune");
                },
                body -> {
                    // An empty value is not written, so it is no change.
                    body.setUsername(" ");
                    body.setEmail("");
                    body.setMobileNumber("");
                    body.setPassword("another-one");
                },
                body -> body.setFullName("Asha Verma"));
        for (Consumer<UserDTO> body : unchanged) {
            for (Mode mode : Mode.values()) {
                isSaved(mode, "admin-a", "shared", body);
            }
        }
        assertEquals(List.of(), people.writeLines());
    }

    @Test
    void onesOwnAccountIsNotLookedAt() {
        // What the profile screens of both apps send: the person's own id, a username and a password.
        Consumer<UserDTO> profile = body -> {
            body.setUsername("new.name");
            body.setPassword("another-one");
        };
        for (Mode mode : Mode.values()) {
            clearInvocations(people.roleRows);
            isSaved(mode, "shared", "shared", profile);
            verify(userService, never()).getOptionalUserById(any());
            verifyNoInteractions(people.roleRows);
        }
        verify(credentials, times(3)).updateCredentials("shared", "new.name", "another-one");
        assertEquals(List.of(), people.writeLines());
    }

    @Test
    void aPlatformSuperAdminChangesThemInEveryMode() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            for (Mode mode : Mode.values()) {
                isSaved(mode, "platform", "shared", body -> body.setEmail("other@example.com"));
            }
            assertEquals(List.of(), people.writeLines());
        });
    }

    @Test
    void aFailedReadOfTheAccountLeavesTheSaveToTheRouteInLog() {
        when(userService.getOptionalUserById("shared")).thenThrow(new IllegalStateException("unavailable"));
        isSaved(Mode.LOG, "admin-a", "shared", body -> body.setEmail("other@example.com"));
        assertEquals(List.of("ACCOUNT_EDIT_CHECK_FAILED route=update_user user=admin-a error=IllegalStateException"
                + " mode=log"), people.writeLines());

        clearInvocations(userService);
        assertThrows(IllegalStateException.class,
                () -> save(Mode.ENFORCE, "admin-a", "shared", body -> body.setEmail("other@example.com")));
        verify(userService, never()).updateUserDetails(any(UserDTO.class), any());
    }
}
