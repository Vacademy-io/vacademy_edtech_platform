package vacademy.io.common.auth.util;

import vacademy.io.common.auth.model.CustomUserDetails;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;

/**
 * Whether a login was ended before its token ran out (auth_service's user_login_cutoff: a
 * password change or "log out everywhere"). auth_service puts the cutoff on the user it returns
 * for every token check, so all services apply it; a service may hold that answer for a few
 * minutes.
 */
public final class LoginCutoff {

    private LoginCutoff() {
    }

    /**
     * True when {@code jwt} was issued before the user's cutoff and is not the login that was kept.
     * Tokens carry whole seconds, so one from the same second as the cutoff is still accepted:
     * otherwise signing in right after the change could fail.
     */
    public static boolean ended(String jwt, Date issuedAt, CustomUserDetails user) {
        Long validAfter = user == null ? null : user.getLoginsValidAfter();
        if (validAfter == null || issuedAt == null || issuedAt.getTime() / 1000 >= validAfter / 1000) {
            return false;
        }
        return user.getKeptLogin() == null || !user.getKeptLogin().equals(fingerprint(jwt));
    }

    /** True when this one login was ended: "Log out", or the device-limit popup. */
    public static boolean loggedOut(String jwt, CustomUserDetails user) {
        return user != null && user.getEndedLogins() != null && user.getEndedLogins().contains(key(jwt));
    }

    /** Names one login among a user's own; also the tail of its user_session.session_token. */
    public static String key(String jwt) {
        return Integer.toHexString(jwt.hashCode());
    }

    public static String fingerprint(String jwt) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jwt.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
