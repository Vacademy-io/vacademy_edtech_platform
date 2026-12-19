package vacademy.io.common.auth.util;

import vacademy.io.common.auth.model.CustomUserDetails;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a login was ended before its token ran out (auth_service's user_login_cutoff: a
 * password change or "log out everywhere"). auth_service puts the cutoff on the user it returns
 * for every token check, so all services apply it; a service may hold that answer for a few
 * minutes.
 */
public final class LoginCutoff {

    /** Claim with the key of the login an access token belongs to: the prefix and 15 hex digits. */
    public static final String LOGIN_CLAIM = "sid";
    public static final String LOGIN_KEY_PREFIX = "s";
    private static final Pattern LOGIN_KEY = Pattern.compile("s[0-9a-f]{15}");
    /** Quotes inside a JSON string are escaped, so no name or email can look like this. */
    private static final Pattern LOGIN_CLAIM_IN_PAYLOAD = Pattern.compile("[{,]\"sid\":\"(s[0-9a-f]{15})\"");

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

    /**
     * Names one login among a user's own; also the tail of its user_session.session_token. A token
     * with a login claim gives that, so it stays the same when the login renews its access token.
     * The claim is read without checking the signature: callers have done that, or only use this as a name.
     */
    public static String key(String jwt) {
        String claim = loginClaim(jwt);
        return claim != null ? claim : Integer.toHexString(jwt.hashCode());
    }

    /** True for a key that came from the login claim, not from a single token. */
    public static boolean isLoginKey(String key) {
        return key != null && LOGIN_KEY.matcher(key).matches();
    }

    private static String loginClaim(String jwt) {
        int first = jwt.indexOf('.');
        int second = jwt.indexOf('.', first + 1);
        if (first < 0 || second < 0) {
            return null;
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(jwt.substring(first + 1, second)), StandardCharsets.UTF_8);
            Matcher m = LOGIN_CLAIM_IN_PAYLOAD.matcher(payload);
            return m.find() ? m.group(1) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static String fingerprint(String jwt) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jwt.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
