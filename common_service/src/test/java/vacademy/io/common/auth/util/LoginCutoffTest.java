package vacademy.io.common.auth.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginCutoffTest {

    private static final long CUTOFF = 1_796_900_000_500L;

    private static CustomUserDetails user(Long validAfter, String kept) {
        CustomUserDetails user = new CustomUserDetails();
        user.setLoginCutoff(validAfter, kept);
        return user;
    }

    @Test
    void withoutACutoffNothingEnds() {
        assertFalse(LoginCutoff.ended("t", new Date(0), user(null, null)));
        assertFalse(LoginCutoff.ended("t", new Date(0), null));
    }

    @Test
    void onlyOlderLoginsEnd() {
        assertTrue(LoginCutoff.ended("t", new Date(CUTOFF - 1500), user(CUTOFF, null)));
        assertFalse(LoginCutoff.ended("t", new Date(CUTOFF / 1000 * 1000), user(CUTOFF, null)));
        assertFalse(LoginCutoff.ended("t", new Date(CUTOFF + 60_000), user(CUTOFF, null)));
    }

    @Test
    void theKeptLoginStays() {
        CustomUserDetails user = user(CUTOFF, LoginCutoff.fingerprint("mine"));
        assertFalse(LoginCutoff.ended("mine", new Date(CUTOFF - 5000), user));
        assertTrue(LoginCutoff.ended("other", new Date(CUTOFF - 5000), user));
    }

    /** auth_service answers with CustomUserDetails as JSON; every other service reads it as UserServiceDTO. */
    @Test
    void theCutoffReachesOtherServices() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        UserServiceDTO received = mapper.readValue(mapper.writeValueAsString(user(CUTOFF, "abc")), UserServiceDTO.class);
        CustomUserDetails there = new CustomUserDetails(received);
        assertEquals(CUTOFF, there.getLoginsValidAfter());
        assertEquals("abc", there.getKeptLogin());
    }

    @Test
    void aLoggedOutLoginReachesOtherServicesAndLeavesTheRestAlone() throws Exception {
        CustomUserDetails user = user(null, null);
        user.setEndedLogins(java.util.List.of(LoginCutoff.key("mine")));
        ObjectMapper mapper = new ObjectMapper();
        CustomUserDetails there = new CustomUserDetails(mapper.readValue(mapper.writeValueAsString(user), UserServiceDTO.class));
        assertTrue(LoginCutoff.loggedOut("mine", there));
        assertFalse(LoginCutoff.loggedOut("other", there));
        assertFalse(LoginCutoff.loggedOut("mine", user(null, null)));
        // The same value ai_service's _login_key is tested against.
        assertEquals("fe108f37", LoginCutoff.key("header.payload.signature"));
    }
}
