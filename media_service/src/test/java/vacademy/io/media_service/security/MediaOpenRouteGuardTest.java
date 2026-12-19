package vacademy.io.media_service.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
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
}
