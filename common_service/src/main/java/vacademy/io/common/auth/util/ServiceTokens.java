package vacademy.io.common.auth.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

/**
 * The X-Internal-Service-Token check. INTERNAL_SERVICE_TOKEN is the main value; while it is being
 * changed, INTERNAL_SERVICE_TOKEN_ACCEPT (comma-separated) lists further accepted values. Unset,
 * only the main value counts.
 */
public final class ServiceTokens {

    private ServiceTokens() {
    }

    /** Constant-time; false when no main value is configured. */
    public static boolean matches(String given, String expected, String acceptList) {
        if (given == null || given.isEmpty() || expected == null || expected.isEmpty()) {
            return false;
        }
        byte[] token = given.getBytes(StandardCharsets.UTF_8);
        boolean ok = MessageDigest.isEqual(token, expected.getBytes(StandardCharsets.UTF_8));
        for (String extra : extras(acceptList)) {
            ok |= MessageDigest.isEqual(token, extra.getBytes(StandardCharsets.UTF_8));
        }
        return ok;
    }

    public static List<String> extras(String acceptList) {
        if (acceptList == null || acceptList.isBlank()) {
            return List.of();
        }
        return Arrays.stream(acceptList.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
