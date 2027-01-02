package vacademy.io.media_service.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.util.ServletRequestPathUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MediaOpenRouteGuardTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, path);
        r.addHeader("X-Real-IP", "198.51.100.7");
        return r;
    }

    private static boolean pass(MediaOpenRouteGuard guard, MockHttpServletRequest r) {
        return guard.preHandle(r, new MockHttpServletResponse(), new Object());
    }

    @Test
    void anonymousConversionIsOnlyLoggedInLogMode() {
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("log", 5);
        assertTrue(pass(guard, request("POST", "/media-service/convert/doc-to-html")));
        assertTrue(pass(guard, request("PUT", "/media-service/public/upload-file")));
    }

    @Test
    void anonymousConversionAndUploadAreRefusedWhenEnforcing() {
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("enforce", 5);
        for (String path : new String[]{"/media-service/convert/doc-to-html", "/media-service/convert/ppt-to-pdf",
                "/media-service/convert-presentations/import-ppt", "/media-service/public/upload-file"}) {
            assertThrows(VacademyException.class, () -> pass(guard, request("POST", path)), path);
        }
    }

    @Test
    void signedInCallerPassesWhenEnforcing() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user", null, List.of()));
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("enforce", 1);
        assertTrue(pass(guard, request("POST", "/media-service/convert/doc-to-html")));
        assertTrue(pass(guard, request("POST", "/media-service/public/get-signed-url")));
        assertTrue(pass(guard, request("POST", "/media-service/public/get-signed-url")));
    }

    @Test
    void preflightIsNeverChecked() {
        assertTrue(pass(new MediaOpenRouteGuard("enforce", 1), request("OPTIONS", "/media-service/convert/doc-to-html")));
    }

    @Test
    void anonymousSignedUrlsAreCappedPerAddressWhenEnforcing() {
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("enforce", 2);
        assertTrue(pass(guard, request("POST", "/media-service/public/get-signed-url")));
        assertTrue(pass(guard, request("POST", "/media-service/public/get-signed-url")));
        assertThrows(VacademyException.class, () -> pass(guard, request("POST", "/media-service/public/get-signed-url")));
        MockHttpServletRequest other = request("POST", "/media-service/public/get-signed-url");
        other.removeHeader("X-Real-IP");
        other.addHeader("X-Real-IP", "203.0.113.9");
        assertTrue(pass(guard, other));
    }

    @Test
    void capOnlyLogsInLogModeAndWindowResets() {
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("log", 1);
        assertTrue(pass(guard, request("POST", "/media-service/public/get-signed-url")));
        assertTrue(pass(guard, request("POST", "/media-service/public/get-signed-url")));
        assertTrue(guard.withinLimit("a", 0));
        assertFalse(guard.withinLimit("a", 1000));
        assertTrue(guard.withinLimit("a", 60L * 60 * 1000));
    }

    /**
     * The signed-URL route as the handler mapping routes it: plain, and with one character of the
     * route or of the service prefix written as a percent-escape, in lower-case and upper-case hex.
     */
    private static final String[] SIGNED_URL_FORMS = {
            "/media-service/public/get-signed-url",
            "/media-service/public/get-signed-ur%6c",
            "/media-service/public/get-signed-ur%6C",
            "/%6dedia-service/public/get-signed-url",
            "/%6Dedia-service/public/get-signed-url",
    };

    private static HttpStatus refusal(MediaOpenRouteGuard guard, String method, String path) {
        return assertThrows(VacademyException.class, () -> pass(guard, request(method, path)), path).getStatus();
    }

    @Test
    void signedUrlRouteIsCappedInItsEscapedFormsToo() {
        for (String path : SIGNED_URL_FORMS) {
            MediaOpenRouteGuard guard = new MediaOpenRouteGuard("enforce", 1);
            assertTrue(pass(guard, request("POST", path)), path);
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, refusal(guard, "POST", path), path);
            // The sign-in routes keep their own answer, whatever is left of the cap.
            assertEquals(HttpStatus.UNAUTHORIZED, refusal(guard, "PUT", "/media-service/public/upload-file"));
            assertEquals(HttpStatus.UNAUTHORIZED, refusal(guard, "PUT", "/media-service/public/upload-fil%65"));
            assertEquals(HttpStatus.UNAUTHORIZED, refusal(guard, "POST", "/%6Dedia-service/convert/doc-to-html"));
        }
    }

    @Test
    void everyFormOfTheSignedUrlRouteCountsTowardsOneCap() {
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("enforce", SIGNED_URL_FORMS.length);
        // A sign-in route is not counted towards the cap.
        assertEquals(HttpStatus.UNAUTHORIZED, refusal(guard, "PUT", "/media-service/public/upload-file"));
        for (String path : SIGNED_URL_FORMS) {
            assertTrue(pass(guard, request("POST", path)), path);
        }
        for (String path : SIGNED_URL_FORMS) {
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, refusal(guard, "POST", path), path);
        }
        // A path that cannot be decoded is not the signed-URL route: it gets the sign-in answer.
        assertEquals(HttpStatus.UNAUTHORIZED, refusal(guard, "POST", "/media-service/public/get-signed-ur%zz"));
    }

    @Test
    void logModeCountsTheEscapedFormsToo() {
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("log", 2);
        for (int i = 1; i < SIGNED_URL_FORMS.length; i++) {
            assertTrue(pass(guard, request("POST", SIGNED_URL_FORMS[i])), SIGNED_URL_FORMS[i]);
        }
        assertFalse(guard.withinLimit("198.51.100.7", System.currentTimeMillis()));
        assertTrue(guard.withinLimit("203.0.113.9", System.currentTimeMillis()));
    }

    private static final class Registry extends InterceptorRegistry {
        List<Object> registered() {
            return getInterceptors();
        }
    }

    /** The guard's answer as the dispatcher applies it; null when its path patterns do not take the request. */
    private static HttpStatus dispatched(MediaOpenRouteGuard guard, String method, String path) {
        MockHttpServletRequest r = request(method, path);
        ServletRequestPathUtils.parseAndCache(r);
        Registry registry = new Registry();
        guard.addInterceptors(registry);
        for (Object registered : registry.registered()) {
            if (((MappedInterceptor) registered).matches(r)) {
                try {
                    return pass(guard, r) ? HttpStatus.OK : null;
                } catch (VacademyException refused) {
                    return refused.getStatus();
                }
            }
        }
        return null;
    }

    @Test
    void thePathPatternsAndTheGuardReadTheSameFormOfThePath() {
        MediaOpenRouteGuard guard = new MediaOpenRouteGuard("enforce", SIGNED_URL_FORMS.length);
        for (String path : SIGNED_URL_FORMS) {
            assertEquals(HttpStatus.OK, dispatched(guard, "POST", path), path);
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, dispatched(guard, "POST", SIGNED_URL_FORMS[0]));
        assertEquals(HttpStatus.UNAUTHORIZED, dispatched(guard, "PUT", "/media-service/public/upload-file"));
        assertEquals(HttpStatus.UNAUTHORIZED, dispatched(guard, "PUT", "/media-service/public/upload-fil%65"));
        // Routes outside the guard's path patterns are still not judged by it.
        assertNull(dispatched(guard, "GET", "/media-service/public/get-public-url"));
        assertNull(dispatched(guard, "GET", "/media-service/public/get-details/id"));
        assertNull(dispatched(guard, "POST", "/media-service/public/get-signed-url/more"));
    }
}
