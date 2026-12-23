package vacademy.io.common.auth.util;

import io.jsonwebtoken.io.Decoders;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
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

    /** The six bits each base64url character stands for; -1 for every other character below 128. */
    private static final byte[] SIX_BITS = new byte[128];

    static {
        Arrays.fill(SIX_BITS, (byte) -1);
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        for (int i = 0; i < alphabet.length(); i++) {
            SIX_BITS[alphabet.charAt(i)] = (byte) i;
        }
    }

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
     *
     * <p>A token has one key in every spelling of it that the JWT parser verifies: the key of the
     * text it was issued as, which {@code asIssued} recovers.
     */
    public static String key(String jwt) {
        String issued = asIssued(jwt);
        String claim = loginClaim(issued);
        return claim != null ? claim : Integer.toHexString(issued.hashCode());
    }

    /** True for a key that came from the login claim, not from a single token. */
    public static boolean isLoginKey(String key) {
        return key != null && LOGIN_KEY.matcher(key).matches();
    }

    /**
     * The text a signed token was issued as, when {@code jwt} is another spelling of it that the
     * JWT parser verifies. Otherwise {@code jwt} itself: a token written as issued, and a text
     * that is no token of three parts.
     *
     * <p>The parser removes the whitespace around the first two parts and compares the last part
     * by the bytes it decodes to (TokenText in auth.service describes the spellings). So two
     * spellings of one token differ only at the edges of the first two parts and in the last
     * part. A text with no whitespace at those edges and a last part that is the unpadded
     * base64url text of its bytes is returned as it is: that takes one pass over the last part
     * and builds nothing. Any other text of three parts is rewritten the way the parser reads it.
     */
    private static String asIssued(String jwt) {
        int first = jwt.indexOf('.');
        int second = jwt.indexOf('.', first + 1);
        if (first < 1 || second < first + 2 || second == jwt.length() - 1) {
            return jwt; // fewer than three parts, or an empty one
        }
        if (!Character.isWhitespace(jwt.charAt(0)) && !Character.isWhitespace(jwt.charAt(first - 1))
                && !Character.isWhitespace(jwt.charAt(first + 1)) && !Character.isWhitespace(jwt.charAt(second - 1))
                && isUnpaddedBase64Url(jwt, second + 1)) {
            return jwt;
        }
        if (jwt.indexOf('.', second + 1) >= 0) {
            return jwt; // more than three parts
        }
        String header = withoutWhitespaceAround(jwt, 0, first);
        String payload = withoutWhitespaceAround(jwt, first + 1, second);
        if (header == null || payload == null) {
            return jwt;
        }
        byte[] signature;
        try {
            // The decoder the parser reads the last part with.
            signature = Decoders.BASE64URL.decode(jwt.substring(second + 1));
        } catch (RuntimeException notBase64Url) {
            return jwt;
        }
        // The platform key verifies HS256, HS384 and HS512, whose signatures have 32, 48 and 64
        // bytes. A last part of any other length is no signature: the text stays as it is.
        if (signature.length != 32 && signature.length != 48 && signature.length != 64) {
            return jwt;
        }
        return header + '.' + payload + '.' + Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
    }

    /** Whether {@code jwt} from {@code from} to its end is the unpadded base64url text of the bytes it decodes to. */
    private static boolean isUnpaddedBase64Url(String jwt, int from) {
        int end = jwt.length();
        for (int i = from; i < end; i++) {
            if (!isBase64Url(jwt.charAt(i))) {
                return false;
            }
        }
        // One character over a multiple of four encodes no byte. Two or three encode one or two
        // bytes, and the last of them then has four or two low bits that belong to no byte.
        int over = (end - from) % 4;
        int unusedBits = over == 2 ? 0b1111 : over == 3 ? 0b11 : 0;
        return end > from && over != 1 && (SIX_BITS[jwt.charAt(end - 1)] & unusedBits) == 0;
    }

    /**
     * One of the first two parts as the parser reads it: {@code jwt} from {@code from} to
     * {@code to} without the whitespace around it. Null when what is left is not base64url text.
     */
    private static String withoutWhitespaceAround(String jwt, int from, int to) {
        while (from < to && Character.isWhitespace(jwt.charAt(from))) {
            from++;
        }
        while (to > from && Character.isWhitespace(jwt.charAt(to - 1))) {
            to--;
        }
        for (int i = from; i < to; i++) {
            if (!isBase64Url(jwt.charAt(i))) {
                return null;
            }
        }
        return from == to ? null : jwt.substring(from, to);
    }

    private static boolean isBase64Url(char c) {
        return c < SIX_BITS.length && SIX_BITS[c] >= 0;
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
