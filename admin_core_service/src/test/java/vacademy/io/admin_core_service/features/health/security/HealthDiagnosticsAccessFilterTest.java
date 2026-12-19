package vacademy.io.admin_core_service.features.health.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class HealthDiagnosticsAccessFilterTest {

    private static MockFilterChain run(String mode, String path, boolean throughIngress, MockHttpServletResponse res)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
        if (throughIngress) {
            req.addHeader("X-Forwarded-For", "203.0.113.9");
        }
        MockFilterChain chain = new MockFilterChain();
        new HealthDiagnosticsAccessFilter(mode).doFilter(req, res, chain);
        return chain;
    }

    @Test
    void enforceRefusesOutsideCallersOnDiagnosticsOnly() throws Exception {
        MockHttpServletResponse refused = new MockHttpServletResponse();
        assertNull(run("enforce", "/admin-core-service/health/connectivity/all", true, refused).getRequest());
        assertEquals(404, refused.getStatus());

        assertNotNull(run("enforce", "/admin-core-service/health/ping", true, new MockHttpServletResponse()).getRequest());
        assertNotNull(run("enforce", "/admin-core-service/health/connectivity/all", false,
                new MockHttpServletResponse()).getRequest());
    }

    @Test
    void logModeChangesNothing() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        assertNotNull(run("log", "/admin-core-service/health/db", true, res).getRequest());
        assertEquals(200, res.getStatus());
        assertNotNull(run(null, "/admin-core-service/health/db", true, new MockHttpServletResponse()).getRequest());
    }
}
