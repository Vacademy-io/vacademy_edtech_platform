package vacademy.io.common.auth.util;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class LoginCutoffKeyTest {

    private static String jwt(String payload) {
        return "h." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".s";
    }

    @Test
    void twoTokensOfOneLoginShareTheKey() {
        String a = jwt("{\"sub\":\"u\",\"iat\":1,\"sid\":\"s0123456789abcde\"}");
        String b = jwt("{\"sid\":\"s0123456789abcde\",\"iat\":2}");
        assertEquals("s0123456789abcde", LoginCutoff.key(a));
        assertEquals(LoginCutoff.key(a), LoginCutoff.key(b));
        assertTrue(LoginCutoff.isLoginKey(LoginCutoff.key(a)));
    }

    @Test
    void aTokenWithoutTheClaimKeepsItsOldKey() {
        for (String t : new String[] { jwt("{\"sub\":\"u\"}"), "not-a-jwt", "a.%%%.c", jwt("{\"sid\":\"admin\"}") }) {
            assertEquals(Integer.toHexString(t.hashCode()), LoginCutoff.key(t));
            assertFalse(LoginCutoff.isLoginKey(LoginCutoff.key(t)));
        }
    }

    @Test
    void aNameCannotPassForTheClaim() {
        String t = jwt("{\"fullname\":\"x\\\",\\\"sid\\\":\\\"s0123456789abcde\\\"\",\"iat\":1}");
        assertFalse(LoginCutoff.isLoginKey(LoginCutoff.key(t)));
    }
}
