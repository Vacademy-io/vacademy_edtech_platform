package vacademy.io.admin_core_service.features.institute_learner.manager;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import org.junit.jupiter.api.DisplayName;
import vacademy.io.common.auth.dto.UserDTO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The user an enrolment workflow (welcome message, LMS account set-up) receives is the account as
 * auth-service holds it, and carries a password only when the enrolment already held that
 * account's own login.
 */
class EnrollmentWorkflowUserTest {

    private static UserDTO stored(String id, String password) {
        return UserDTO.builder().id(id).username("asha01").email("asha@example.com")
                .mobileNumber("919812345678").fullName("Asha Verma").password(password).build();
    }

    @Test
    void anotherAccountsIdWithTypedContactsGetsTheAccountsOwnContactsAndNoPassword() {
        UserDTO request = UserDTO.builder().id("acc-1").username("typed").email("typed@example.com")
                .mobileNumber("919900011122").fullName("Typed Name").build();

        UserDTO result = StudentRegistrationManager.workflowUserFrom(request, stored("acc-1", "stored-login"));

        assertNull(result.getPassword());
        assertEquals("asha@example.com", result.getEmail());
        assertEquals("919812345678", result.getMobileNumber());
        assertEquals("asha01", result.getUsername());
        assertEquals("Asha Verma", result.getFullName());
        // The caller's own object is unchanged.
        assertEquals("typed@example.com", request.getEmail());
    }

    @Test
    void aTypedPasswordThatIsNotTheAccountsLoginIsDropped() {
        UserDTO request = UserDTO.builder().id("acc-1").email("typed@example.com").password("typed").build();

        assertNull(StudentRegistrationManager.workflowUserFrom(request, stored("acc-1", "stored-login")).getPassword());
    }

    @Test
    void aNewAccountsFirstTimePasswordIsKept() {
        UserDTO request = UserDTO.builder().id("acc-1").email("asha@example.com").password("first-time").build();

        UserDTO result = StudentRegistrationManager.workflowUserFrom(request, stored("acc-1", "first-time"));

        assertEquals("first-time", result.getPassword());
        assertEquals("asha@example.com", result.getEmail());
    }

    @Test
    void anAccountThatCouldNotBeReadGetsNoPassword() {
        UserDTO request = UserDTO.builder().id("acc-1").email("asha@example.com").password("first-time").build();

        UserDTO result = StudentRegistrationManager.workflowUserFrom(request, null);

        assertNull(result.getPassword());
        assertEquals("first-time", request.getPassword());
    }

    @Test
    void aStoredRecordOfAnotherIdIsNotUsed() {
        UserDTO request = UserDTO.builder().id("acc-1").email("typed@example.com").password("x").build();

        UserDTO result = StudentRegistrationManager.workflowUserFrom(request, stored("acc-2", "x"));

        assertNull(result.getPassword());
        assertEquals("typed@example.com", result.getEmail());
    }

    @Test
    @DisplayName("the account is read for the institute whose workflow it is; a login it is not given stays out")
    void readForTheInstituteOfTheWorkflow() {
        AuthService authService = mock(AuthService.class);
        StudentRegistrationManager manager = new StudentRegistrationManager(null);
        ReflectionTestUtils.setField(manager, "authService", authService);
        when(authService.getUsersFromAuthServiceWithPasswordByUserId("acc-1", "inst-a"))
                .thenReturn(stored("acc-1", "their-login"));
        when(authService.getUsersFromAuthServiceWithPasswordByUserId("acc-1", "inst-b"))
                .thenReturn(stored("acc-1", null));
        UserDTO held = stored("acc-1", "their-login");

        UserDTO forA = ReflectionTestUtils.invokeMethod(manager, "workflowUser", held, "inst-a");
        UserDTO forB = ReflectionTestUtils.invokeMethod(manager, "workflowUser", held, "inst-b");

        assertEquals("their-login", forA.getPassword());
        assertNull(forB.getPassword());
        assertEquals(held.getUsername(), forB.getUsername());
        // The caller's own user is not changed.
        assertEquals("their-login", held.getPassword());
    }
}
