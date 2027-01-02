package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The account a password check compared and the account signed in are always the same one. */
class CheckedLoginTest {

    private static User user(String id, String username) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        return user;
    }

    private static Authentication checked(User user) {
        return new UsernamePasswordAuthenticationToken(new CustomUserDetails(user, "inst-1", List.of()), null, List.of());
    }

    @Test
    void theLoaderNameIsBuiltAsBefore() {
        assertEquals("inst-1@asha", CheckedLogin.request("inst-1", "asha", "pw").getPrincipal());
        assertEquals("inst-1@asha@example.com",
                CheckedLogin.request("inst-1", "asha@example.com", "pw").getPrincipal());
        assertEquals("null@asha", CheckedLogin.request(null, "asha", "pw").getPrincipal());
        assertEquals("@asha", CheckedLogin.request("", "asha", "pw").getPrincipal());
        assertEquals("pw", CheckedLogin.request("inst-1", "asha", "pw").getCredentials());
    }

    @Test
    void anInstituteIdMayNotHoldAnAtSign() {
        for (String id : List.of("inst-1@team", "@", "a@b@c")) {
            assertThrows(BadCredentialsException.class, () -> CheckedLogin.request(id, "asha", "pw"), id);
        }
    }

    @Test
    void onlyTheCheckedAccountIsAccepted() {
        assertDoesNotThrow(() -> CheckedLogin.requireSameAccount(checked(user("u-1", "asha")), user("u-1", "asha")));
        assertThrows(BadCredentialsException.class,
                () -> CheckedLogin.requireSameAccount(checked(user("u-2", "team@asha")), user("u-1", "asha")));
    }

    @Test
    void anAnswerThatNamesNoAccountIsRefused() {
        assertThrows(BadCredentialsException.class, () -> CheckedLogin.requireSameAccount(
                new UsernamePasswordAuthenticationToken("asha", null, List.of()), user("u-1", "asha")));
        assertThrows(BadCredentialsException.class,
                () -> CheckedLogin.requireSameAccount(checked(user(null, "asha")), user(null, "asha")));
    }
}
