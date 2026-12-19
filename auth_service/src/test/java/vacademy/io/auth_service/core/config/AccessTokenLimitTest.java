package vacademy.io.auth_service.core.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccessTokenLimitTest {

    private static final long DAY = 86_400_000L;
    private static final long NONE = Long.MAX_VALUE;

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static long limit(long hours, String origins, String origin, String renews, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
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
}
