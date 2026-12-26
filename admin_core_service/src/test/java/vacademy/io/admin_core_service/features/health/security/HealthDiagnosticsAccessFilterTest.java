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

    @Test
    void aPathWrittenWithEscapesGetsTheAnswerOfThePlainOne() throws Exception {
        // One character of the area, of the service prefix, of the route; hex digits in either case.
        for (String path : java.util.List.of("/admin-core-service/health/connectivity/all",
                "/admin-core-service/%68ealth/connectivity/all", "/%61dmin-core-service/health/connectivity/all",
                "/admin-core-service/health/co%6enectivity/all", "/admin-core-service/health/co%6Enectivity/all",
                "/admin-core-service/health;x=y/connectivity/all",
                "/admin-core-service/health/%70ing/x", "/admin-core-service/health/%zz")) {
            MockHttpServletResponse refused = new MockHttpServletResponse();
            assertNull(run("enforce", path, true, refused).getRequest(), path);
            assertEquals(404, refused.getStatus(), path);
            assertNotNull(run("enforce", path, false, new MockHttpServletResponse()).getRequest(), path);
            assertNotNull(run("log", path, true, new MockHttpServletResponse()).getRequest(), path);
        }
        // The ping and the routes outside the diagnostics stay as they are in every form.
        for (String path : java.util.List.of("/admin-core-service/health/pin%67", "/%61dmin-core-service/health/ping",
                "/admin-core-service/health/ping;x=y",
                "/admin-core-service/he%61lthy/connectivity", "/admin-core-service/v1/%68ealth/x",
                "/admin-core-service/%2568ealth/connectivity/all")) {
            assertNotNull(run("enforce", path, true, new MockHttpServletResponse()).getRequest(), path);
        }
    }
}
