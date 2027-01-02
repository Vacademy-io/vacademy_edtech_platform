package vacademy.io.admin_core_service.features.browser_policy_report;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrowserPolicyReportParserTest {

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void legacyReportGivesOneCompactLine() {
        String body = "{\"csp-report\":{"
                + "\"document-uri\":\"https://dash.vacademy.io/study-library/courses?token=abc&email=a@b.com#frag\","
                + "\"violated-directive\":\"script-src-elem\","
                + "\"effective-directive\":\"script-src-elem\","
                + "\"blocked-uri\":\"https://evil.example.com/x.js?id=secret\","
                + "\"script-sample\":\"alert('typed by user')\","
                + "\"original-policy\":\"default-src 'self'\"}}";
        List<String> lines = BrowserPolicyReportParser.toLogLines(bytes(body), null);
        assertEquals(List.of("BROWSER_POLICY_REPORT app=admin directive=script-src-elem"
                + " blocked=https://evil.example.com page=dash.vacademy.io/study-library/courses"), lines);
        String line = lines.get(0);
        assertFalse(line.contains("token"));
        assertFalse(line.contains("secret"));
        assertFalse(line.contains("typed by user"));
        assertFalse(line.contains("frag"));
    }

    @Test
    void legacyFallsBackToViolatedDirectiveAndKeywords() {
        String body = "{\"csp-report\":{\"document-uri\":\"https://learner.vacademy.io/\","
                + "\"violated-directive\":\"script-src 'self'\",\"blocked-uri\":\"inline\"}}";
        assertEquals(List.of("BROWSER_POLICY_REPORT app=learner directive=script-src blocked=inline"
                        + " page=learner.vacademy.io/"),
                BrowserPolicyReportParser.toLogLines(bytes(body), null));
    }

    @Test
    void reportingApiArrayKeepsOnlyCspViolations() {
        String body = "[{\"type\":\"csp-violation\",\"url\":\"https://school.example.org/x\",\"body\":{"
                + "\"documentURL\":\"https://school.example.org/courses/abc?q=1\","
                + "\"effectiveDirective\":\"img-src\","
                + "\"blockedURL\":\"data:image/png;base64,AAAA\","
                + "\"sample\":\"something\"}},"
                + "{\"type\":\"deprecation\",\"body\":{\"id\":\"x\"}},"
                + "{\"type\":\"csp-violation\",\"body\":{\"documentURL\":\"https://school.example.org/\","
                + "\"effectiveDirective\":\"script-src-elem\",\"blockedURL\":\"eval\"}}]";
        List<String> lines = BrowserPolicyReportParser.toLogLines(bytes(body), "learner");
        assertEquals(List.of(
                "BROWSER_POLICY_REPORT app=learner directive=img-src blocked=data page=school.example.org/courses/abc",
                "BROWSER_POLICY_REPORT app=learner directive=script-src-elem blocked=eval page=school.example.org/"),
                lines);
    }

    @Test
    void appHintOnlyAcceptsKnownValues() {
        String body = "{\"csp-report\":{\"document-uri\":\"https://school.example.org/a\"}}";
        assertTrue(BrowserPolicyReportParser.toLogLines(bytes(body), "admin").get(0).contains("app=admin "));
        assertTrue(BrowserPolicyReportParser.toLogLines(bytes(body), "x y").get(0).contains("app=other "));
    }

    @Test
    void badJsonNeverThrows() {
        assertTrue(BrowserPolicyReportParser.toLogLines(bytes("{not json"), null).isEmpty());
        assertTrue(BrowserPolicyReportParser.toLogLines(bytes(""), null).isEmpty());
        assertTrue(BrowserPolicyReportParser.toLogLines(null, null).isEmpty());
        assertTrue(BrowserPolicyReportParser.toLogLines(bytes("42"), null).isEmpty());
        assertTrue(BrowserPolicyReportParser.toLogLines(bytes("{\"csp-report\":\"str\"}"), null).isEmpty());
        assertTrue(BrowserPolicyReportParser.toLogLines(bytes("[1,null,{\"type\":\"csp-violation\"}]"), null)
                .isEmpty());
        // Fields of the wrong type or odd values still give a safe line.
        List<String> lines = BrowserPolicyReportParser.toLogLines(bytes(
                "{\"csp-report\":{\"document-uri\":5,\"blocked-uri\":\"ht tp://%%\","
                        + "\"violated-directive\":\"\\n FAKE=1\"}}"), null);
        assertEquals(List.of("BROWSER_POLICY_REPORT app=other directive=other blocked=other page=-"), lines);
    }

    @Test
    void oversizeBodyGivesNoLines() {
        byte[] big = new byte[BrowserPolicyReportParser.MAX_BODY_BYTES + 1];
        assertTrue(BrowserPolicyReportParser.toLogLines(big, null).isEmpty());
    }

    @Test
    void pageKeepsHostAndPathOnly() {
        assertEquals("dash.vacademy.io/a/b",
                BrowserPolicyReportParser.page("https://dash.vacademy.io/a/b?x=1#y").display());
        assertEquals("dash.vacademy.io/reset/*",
                BrowserPolicyReportParser.page("https://dash.vacademy.io/reset/someone@example.com").display());
        assertEquals("dash.vacademy.io/t/*",
                BrowserPolicyReportParser.page("https://dash.vacademy.io/t/" + "a".repeat(80)).display());
        assertEquals("other", BrowserPolicyReportParser.page("not a url").display());
    }

    @Test
    void blockedKeepsSchemeAndHostOnly() {
        assertEquals("https://cdn.example.com",
                BrowserPolicyReportParser.blocked("https://cdn.example.com:8443/a/b.js?k=v"));
        assertEquals("wss://live.example.com", BrowserPolicyReportParser.blocked("wss://live.example.com/socket"));
        assertEquals("blob", BrowserPolicyReportParser.blocked("blob:https://dash.vacademy.io/uuid"));
        assertEquals("inline", BrowserPolicyReportParser.blocked("INLINE"));
        assertEquals("chrome-extension", BrowserPolicyReportParser.blocked("chrome-extension://abcdef/x.js"));
        assertEquals("-", BrowserPolicyReportParser.blocked(""));
    }

    @Test
    void limiterCapsPerMinuteAndReportsDroppedOnce() {
        BrowserPolicyReportLimiter limiter = new BrowserPolicyReportLimiter(3);
        long t = 1_000_000L;
        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.admit(t + i).allowed());
        }
        assertFalse(limiter.admit(t + 10).allowed());
        assertFalse(limiter.admit(t + 20).allowed());
        BrowserPolicyReportLimiter.Decision next = limiter.admit(t + BrowserPolicyReportLimiter.WINDOW_MS);
        assertTrue(next.allowed());
        assertEquals(2, next.droppedInLastWindow());
        assertEquals(0, limiter.admit(t + BrowserPolicyReportLimiter.WINDOW_MS + 1).droppedInLastWindow());
    }

    @Test
    void controllerCapsLinesAndAnswers204Or413() {
        BrowserPolicyReportController controller = new BrowserPolicyReportController();
        byte[] one = bytes("{\"csp-report\":{\"document-uri\":\"https://dash.vacademy.io/\","
                + "\"effective-directive\":\"img-src\",\"blocked-uri\":\"https://x.example.com/a\"}}");
        int logged = 0;
        for (int i = 0; i < BrowserPolicyReportController.MAX_LINES_PER_MINUTE + 50; i++) {
            logged += controller.record(one, "admin", 5_000L);
        }
        assertEquals(BrowserPolicyReportController.MAX_LINES_PER_MINUTE, logged);
        assertEquals(1, controller.record(one, "admin", 5_000L + BrowserPolicyReportLimiter.WINDOW_MS));

        MockHttpServletRequest ok = new MockHttpServletRequest("POST", "/admin-core-service/open/v1/browser-policy-report");
        ok.setContentType("application/csp-report");
        ok.setContent(one);
        assertEquals(204, controller.receive(ok, "admin").getStatusCode().value());

        MockHttpServletRequest bad = new MockHttpServletRequest("POST", "/x");
        bad.setContentType("application/reports+json");
        bad.setContent(bytes("garbage"));
        assertEquals(204, controller.receive(bad, null).getStatusCode().value());

        MockHttpServletRequest big = new MockHttpServletRequest("POST", "/x");
        big.setContent(new byte[BrowserPolicyReportParser.MAX_BODY_BYTES + 1]);
        assertEquals(413, controller.receive(big, null).getStatusCode().value());
    }
}
