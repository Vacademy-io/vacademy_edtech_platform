package vacademy.io.auth_service.core.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccessTokenLimitTest {

    private static final long DAY = 86_400_000L;
    private static final long NONE = Long.MAX_VALUE;

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** A request as the container hands it over: the path as it was sent, and decoded as the servlet path. */
    private static MockHttpServletRequest request(String method, String sent) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, sent);
        request.setServletPath(UriUtils.decode(sent, StandardCharsets.UTF_8));
        return request;
    }

    private static long limit(long hours, String origins, String origin, String renews, String path) {
        MockHttpServletRequest request = request("POST", path);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        if (renews != null) {
            request.addHeader("X-Client-Renews", renews);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return new AccessTokenLimit(hours, origins).limitMillis();
    }

    @Test
    void offByDefault() {
        assertEquals(NONE, limit(0, "*", "https://a.example.com", "1", "/x"));
        assertEquals(NONE, limit(24, "", "https://a.example.com", "1", "/x"));
    }

    @Test
    void onlyTheListedSitesDuringATrial() {
        assertEquals(DAY, limit(24, "a.example.com", "https://A.example.com", null, "/x"));
        assertEquals(NONE, limit(24, "a.example.com", "https://b.example.com", null, "/x"));
        assertEquals(NONE, limit(24, "a.example.com", null, null, "/x"));
    }

    @Test
    void everyoneButAnOlderInstalledApp() {
        assertEquals(DAY, limit(24, "*", "https://a.example.com", null, "/x"));
        assertEquals(DAY, limit(24, "*", null, null, "/x"));
        for (String app : new String[] { "https://localhost", "http://localhost", "capacitor://localhost", "ionic://localhost" }) {
            assertEquals(NONE, limit(24, "*", app, null, "/x"), app);
            assertEquals(DAY, limit(24, "*", app, "1", "/x"), app);
        }
        assertEquals(NONE, limit(24, "*", null, null, "/login/oauth2/code/google"));
    }

    /** The return of a sign-in with an outside provider; {@code renews} is what the portal's state said. */
    private static long limitOnReturn(String sent, Boolean renews, String origin) {
        MockHttpServletRequest request = request("GET", sent);
        request.setAttribute(AccessTokenLimit.RENEWS_ATTRIBUTE, renews);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return new AccessTokenLimit(24, "*").limitMillis();
    }

    @Test
    void theReturnOfASignInFollowsItsStateHoweverThePathIsWritten() {
        String[] forms = {
                "/login/oauth2/code/google",
                "/login/oauth2/code/%67oogle", // one character of the provider id
                "/%6cogin/oauth2/code/google", // one character of the prefix, lower-case hex
                "/%6Cogin/oauth2/code/google", // the same, upper-case hex
                "/login/oauth%32/code/google", // a digit of the prefix
        };
        for (String sent : forms) {
            assertEquals(DAY, limitOnReturn(sent, true, "https://localhost"), sent);
            assertEquals(DAY, limitOnReturn(sent, true, null), sent);
            assertEquals(NONE, limitOnReturn(sent, false, null), sent);
            assertEquals(NONE, limitOnReturn(sent, null, null), sent);
        }
        // Any other path keeps the usual rule: the origin decides, whatever the state said.
        for (String other : new String[] { "/auth-service/v1/login", "/auth-service/login/oauth2/code/google" }) {
            assertEquals(NONE, limitOnReturn(other, true, "https://localhost"), other);
            assertEquals(DAY, limitOnReturn(other, false, null), other);
        }
    }
}
