package vacademy.io.auth_service.core.config;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseCookie;
import org.springframework.http.HttpHeaders;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * A random value added to the OAuth {@code state} of every social login, so the state is no
 * longer something a third party can predict from the portal's own data.
 *
 * <p>The state sent to the provider is {@code <portal state>~<nonce>}. The same nonce goes into an
 * HttpOnly cookie when the login starts (see {@link #withCookie}); on return the success handler
 * compares the two. {@code ~} never occurs in base64, so the portal's state is recovered exactly
 * with {@link #portalState} before anything reads it.
 */
public final class OAuthStateNonce {

    public static final String SEPARATOR = "~";
    public static final String COOKIE = "vac_oauth_state";
    static final int COOKIE_MAX_AGE_SECONDS = 15 * 60;

    private static final Pattern NONCE = Pattern.compile("[A-Za-z0-9_-]{22,64}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private OAuthStateNonce() {
    }

    /** 128 random bits, URL-safe. */
    public static String newNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String withNonce(String portalState, String nonce) {
        return (portalState == null ? "" : portalState) + SEPARATOR + nonce;
    }

    /** The nonce carried by a returned state, or null when it carries none. */
    public static String nonceOf(String state) {
        if (state == null) {
            return null;
        }
        int at = state.lastIndexOf(SEPARATOR);
        if (at < 0) {
            return null;
        }
        String nonce = state.substring(at + 1);
        return NONCE.matcher(nonce).matches() ? nonce : null;
    }

    /** The state as the portal sent it: the returned state without the nonce. */
    public static String portalState(String state) {
        if (nonceOf(state) == null) {
            return state;
        }
        return state.substring(0, state.lastIndexOf(SEPARATOR));
    }

    /**
     * Why the returned state does not match this browser's login, or null when it does:
     * {@code missing} when the state or the cookie has no nonce, {@code mismatch} when they differ.
     */
    public static String problem(String returnedState, HttpServletRequest request) {
        String fromState = nonceOf(returnedState);
        String fromCookie = cookieValue(request);
        if (fromState == null || fromCookie == null) {
            return "missing";
        }
        return java.security.MessageDigest.isEqual(fromState.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                fromCookie.getBytes(java.nio.charset.StandardCharsets.US_ASCII)) ? null : "mismatch";
    }

    static String cookieValue(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName()) && cookie.getValue() != null && NONCE.matcher(cookie.getValue()).matches()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /** Sets the cookie for the login being started. Lax: the provider's return is a top-level GET. */
    public static void withCookie(HttpServletResponse response, String nonce, boolean secure) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(nonce, COOKIE_MAX_AGE_SECONDS, secure).toString());
    }

    public static void clearCookie(HttpServletResponse response, boolean secure) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", 0, secure).toString());
    }

    private static ResponseCookie cookie(String value, int maxAgeSeconds, boolean secure) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAgeSeconds)
                .build();
    }
}
