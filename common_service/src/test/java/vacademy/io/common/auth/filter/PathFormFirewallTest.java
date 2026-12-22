package vacademy.io.common.auth.filter;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.firewall.FirewalledRequest;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The path form rule: which paths it matches, what it does in each mode, what it writes to the
 * log, and that it is applied on top of Spring Security's default firewall, not in its place.
 */
class PathFormFirewallTest {

    private static final String PLAIN = "/admin-core-service/v1/items/5";
    private static final String ESCAPED_ID_DIGIT = "/admin-core-service/v1/items/%35";
    private static final String ESCAPED_PREFIX_LETTER = "/%61dmin-core-service/v1/items/5";
    private static final String ESCAPED_LOWER_HEX = "/admin-core-service/v1/ite%6ds/5";
    private static final String ESCAPED_UPPER_HEX = "/admin-core-service/v1/ite%6Ds/5";
    private static final List<String> ESCAPED_FORMS =
            List.of(ESCAPED_ID_DIGIT, ESCAPED_PREFIX_LETTER, ESCAPED_LOWER_HEX, ESCAPED_UPPER_HEX);

    /** Requests Spring Security's default firewall refuses by itself. */
    private static final List<String> REFUSED_BY_DEFAULT = List.of(
            "/admin-core-service/v1/items/5;x=1",
            "/admin-core-service//v1/items/5",
            "/admin-core-service/v1/items/a%2Fb",
            "/admin-core-service/v1/items/a%2fb",
            "/admin-core-service/v1/items/a%5Cb",
            "/admin-core-service/v1/items/%2535",
            "/admin-core-service/v1/x/../items/5",
            "/admin-core-service/./v1/items/5",
            "/admin-core-service/v1/items/a%2Eb",
            "/admin-core-service/v1/items/a%00b",
            "/admin-core-service/v1/items/a%0Ab");

    private ListAppender<ILoggingEvent> appender;
    private Logger logbackLogger;
    private Level levelBefore;

    @BeforeEach
    void captureLog() {
        logbackLogger = (Logger) LoggerFactory.getLogger(PathFormFirewall.class);
        levelBefore = logbackLogger.getLevel();
        logbackLogger.setLevel(Level.INFO);
        appender = new ListAppender<>();
        appender.start();
        logbackLogger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logbackLogger.detachAppender(appender);
        logbackLogger.setLevel(levelBefore);
    }

    private List<String> markerLines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith(PathFormFirewall.MARKER)).toList();
    }

    private static HttpServletRequest get(String path) {
        return new FakeRequest("GET", path).proxy();
    }

    // ---- which paths the rule matches ----

    @Test
    void anEscapedLetterDigitHyphenDotOrUnderscoreIsMatched() {
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter(ESCAPED_ID_DIGIT));
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter(ESCAPED_PREFIX_LETTER));
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter(ESCAPED_LOWER_HEX));
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter(ESCAPED_UPPER_HEX));
        // the ends of each range: a z A Z 0 9
        for (String escape : List.of("%61", "%7a", "%7A", "%41", "%5a", "%5A", "%30", "%39")) {
            assertTrue(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/x" + escape), escape);
        }
        // hyphen, dot, underscore, with the hex digits in either case
        for (String escape : List.of("%2d", "%2D", "%2e", "%2E", "%5f", "%5F")) {
            assertTrue(PathFormFirewall.hasEscapedPlainCharacter("/admin" + escape + "core/v1/items/5"), escape);
        }
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter("%35"));
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%20b%35"));
    }

    @Test
    void aPlainPathAndEscapesOfOtherCharactersAreNotMatched() {
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter(PLAIN));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter(""));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter(null));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%20b"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%40example.com"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%7Eb"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%7eb"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/%C3%A9"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/%c3%a9"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/%E0%A4%95"));
        // the characters next to each range: / : @ [ ` { and , + ^
        for (String escape : List.of("%2F", "%3A", "%40", "%5B", "%60", "%7B", "%2C", "%2B", "%5E", "%00", "%7F", "%FF")) {
            assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/x" + escape), escape);
        }
        // an escaped percent sign followed by plain digits is not an escaped digit
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/%2535"));
    }

    @Test
    void aPercentSignThatIsNotAnEscapeIsSkipped() {
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%4"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%zz"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%4g"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%g1"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("%"));
        assertFalse(PathFormFirewall.hasEscapedPlainCharacter("%%"));
        // an escape that follows it is still read
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/a%%35"));
        assertTrue(PathFormFirewall.hasEscapedPlainCharacter("/admin-core-service/v1/items/%4%61"));
    }

    @Test
    void escapesInTheQueryStringAreNotLookedAt() {
        FakeRequest request = new FakeRequest("GET", PLAIN);
        request.queryString = "name=%61%2E%35&next=%2Dx%5F";
        PathFormFirewall firewall = new PathFormFirewall("enforce");

        assertNotNull(firewall.getFirewalledRequest(request.proxy()));
        assertEquals(List.of(), markerLines());
    }

    // ---- the two modes ----

    @Test
    void logModeWritesOneLineAndLetsTheRequestGoOn() {
        PathFormFirewall firewall = new PathFormFirewall("log");
        assertFalse(firewall.isEnforcing());

        for (String path : ESCAPED_FORMS) {
            assertNotNull(firewall.getFirewalledRequest(get(path)), path);
        }
        assertNotNull(firewall.getFirewalledRequest(get(PLAIN)));

        assertEquals(List.of(
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/items/{id}",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/%61dmin-core-service/v1/items/{id}",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/ite%6ds/{id}",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/ite%6Ds/{id}"),
                markerLines());
    }

    @Test
    void enforceModeRefusesEveryEscapedFormAndLetsThePlainPathGoOn() {
        PathFormFirewall firewall = new PathFormFirewall("enforce");
        assertTrue(firewall.isEnforcing());

        for (String path : ESCAPED_FORMS) {
            assertThrows(RequestRejectedException.class, () -> firewall.getFirewalledRequest(get(path)), path);
        }
        assertNotNull(firewall.getFirewalledRequest(get(PLAIN)));
        assertNotNull(firewall.getFirewalledRequest(get("/admin-core-service/v1/items/a%20b")));
        assertNotNull(firewall.getFirewalledRequest(get("/admin-core-service/v1/items/a%40example.com")));
        assertNotNull(firewall.getFirewalledRequest(get("/admin-core-service/v1/items/%C3%A9")));
        assertNotNull(firewall.getFirewalledRequest(get("/admin-core-service/v1/items/a%7Eb")));

        assertEquals(ESCAPED_FORMS.size(), markerLines().size());
        assertEquals("PATH_FORM_ESCAPED_PLAIN_CHAR mode=enforce method=GET path=/admin-core-service/v1/items/{id}",
                markerLines().get(0));
    }

    @Test
    void theModeIsLogUnlessItSaysEnforce() {
        for (String mode : new String[] { null, "", "  ", "log", "LOG", "on", "true", "enforced", "refuse" }) {
            assertFalse(PathFormFirewall.enforces(mode), String.valueOf(mode));
        }
        for (String mode : new String[] { "enforce", "ENFORCE", "Enforce", "  enforce " }) {
            assertTrue(PathFormFirewall.enforces(mode), mode);
        }
    }

    @Test
    void aRequestThatPassesTheFirewallAgainIsLoggedOnce() {
        PathFormFirewall firewall = new PathFormFirewall("log");
        HttpServletRequest request = get(ESCAPED_ID_DIGIT);

        firewall.getFirewalledRequest(request);
        firewall.getFirewalledRequest(request);
        assertEquals(1, markerLines().size());

        firewall.getFirewalledRequest(get(ESCAPED_ID_DIGIT));
        assertEquals(2, markerLines().size());
    }

    // ---- on top of the default firewall ----

    @Test
    void whatTheDefaultFirewallRefusesStaysRefusedInBothModes() {
        StrictHttpFirewall defaultFirewall = new StrictHttpFirewall();
        for (String mode : List.of("log", "enforce")) {
            PathFormFirewall firewall = new PathFormFirewall(mode);
            for (String path : REFUSED_BY_DEFAULT) {
                String byDefault = assertThrows(RequestRejectedException.class,
                        () -> defaultFirewall.getFirewalledRequest(get(path)), path).getMessage();
                String here = assertThrows(RequestRejectedException.class,
                        () -> firewall.getFirewalledRequest(get(path)), mode + " " + path).getMessage();
                assertEquals(byDefault, here, mode + " " + path);
            }
            assertThrows(RequestRejectedException.class,
                    () -> firewall.getFirewalledRequest(new FakeRequest("TRACE", PLAIN).proxy()), mode);
        }
        // The default firewall is asked first: its refusals are not this rule's, so no line.
        assertEquals(List.of(), markerLines());
    }

    @Test
    void theRequestThatGoesOnIsTheOneTheDefaultFirewallReturns() {
        FirewalledRequest fromDefault = new StrictHttpFirewall().getFirewalledRequest(get(PLAIN));
        HttpServletResponse responseFromDefault = new FakeResponse().proxy();
        HttpFirewall recording = new HttpFirewall() {
            @Override
            public FirewalledRequest getFirewalledRequest(HttpServletRequest request) {
                return fromDefault;
            }

            @Override
            public HttpServletResponse getFirewalledResponse(HttpServletResponse response) {
                return responseFromDefault;
            }
        };
        PathFormFirewall firewall = new PathFormFirewall("log", recording);

        assertSame(fromDefault, firewall.getFirewalledRequest(get(PLAIN)));
        assertSame(fromDefault, firewall.getFirewalledRequest(get(ESCAPED_ID_DIGIT)));
        assertSame(responseFromDefault, firewall.getFirewalledResponse(new FakeResponse().proxy()));
    }

    /** What Spring Security's FilterChainProxy, with its default handler for refusals, does with a request. */
    private record Outcome(int errorSent, boolean wentOn) {
    }

    private static Outcome throughTheSecurityFilter(String mode, String path) throws Exception {
        FilterChainProxy securityFilter = new FilterChainProxy(List.of());
        securityFilter.setFirewall(new PathFormFirewall(mode));
        int[] errorSent = { 0 };
        HttpServletResponse response = new HttpServletResponseWrapper(new FakeResponse().proxy()) {
            @Override
            public void sendError(int status) {
                errorSent[0] = status;
            }
        };
        RecordingChain chain = new RecordingChain();
        securityFilter.doFilter(get(path), response, chain);
        return new Outcome(errorSent[0], chain.called);
    }

    @Test
    void anEnforcedRefusalIsAnsweredLikeARefusalOfTheDefaultFirewall() throws Exception {
        Outcome refusedByDefault = throughTheSecurityFilter("enforce", "/admin-core-service/v1/items/5;x=1");
        assertEquals(new Outcome(400, false), refusedByDefault);

        for (String path : ESCAPED_FORMS) {
            assertEquals(refusedByDefault, throughTheSecurityFilter("enforce", path), path);
        }
        assertEquals(new Outcome(0, true), throughTheSecurityFilter("enforce", PLAIN));
    }

    @Test
    void inLogModeTheSecurityFilterPassesEveryEscapedFormOn() throws Exception {
        for (String path : ESCAPED_FORMS) {
            assertEquals(new Outcome(0, true), throughTheSecurityFilter("log", path), path);
        }
        assertEquals(new Outcome(0, true), throughTheSecurityFilter("log", PLAIN));
        assertEquals(new Outcome(400, false), throughTheSecurityFilter("log", "/admin-core-service/v1/items/5;x=1"));
    }

    // ---- what is written to the log ----

    @Test
    void theLoggedPathKeepsRouteWordsAndReplacesIdLikeParts() {
        assertEquals("/admin-core-service/v1/items/{id}",
                PathFormFirewall.loggedPath("/admin-core-service/v1/items/3f2b8c1e-7d44-4a09-9b1e-5c2d7e8f9a10"));
        assertEquals("/admin-core-service/v1/items/{id}/notes",
                PathFormFirewall.loggedPath("/admin-core-service/v1/items/48213/notes"));
        assertEquals("/auth-service/v1/users/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/someone@example.com"));
        assertEquals("/auth-service/v1/users/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/someone%40ex%61mple.com"));
        assertEquals("/auth-service/v1/users/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/first%20last"));
        assertEquals("/auth-service/v1/users/{id}", PathFormFirewall.loggedPath("/auth-service/v1/users/a1b2c3d4"));
        assertEquals("/auth-service/v1/users/{id}", PathFormFirewall.loggedPath("/auth-service/v1/users/%C3%A9t%65"));
        assertEquals("/auth-service/v1/users/{id}", PathFormFirewall.loggedPath("/auth-service/v1/users/a%zz"));
        // route words: letters, at most three digits, short runs
        assertEquals("/admin-core-service/student-360/v2/form16/export.csv",
                PathFormFirewall.loggedPath("/admin-core-service/student-360/v2/form16/export.csv"));
        assertEquals("/admin-core-service/get-all-learners-of-a-package-session-for-export",
                PathFormFirewall.loggedPath("/admin-core-service/get-all-learners-of-a-package-session-for-export"));
        // a part that reads as a route word once decoded is written as it was sent
        assertEquals("/%61dmin-core-service/v1/ite%6Ds/{id}",
                PathFormFirewall.loggedPath("/%61dmin-core-service/v1/ite%6Ds/%35"));
        assertEquals("/", PathFormFirewall.loggedPath("/"));
        assertEquals("/admin-core-service/", PathFormFirewall.loggedPath("/admin-core-service/"));
        assertEquals("-", PathFormFirewall.loggedPath(null));
    }

    @Test
    void aRunOfMoreThanTwentyFourLettersAndDigitsIsReplaced() {
        assertEquals("/media-service/" + "a".repeat(24), PathFormFirewall.loggedPath("/media-service/" + "a".repeat(24)));
        assertEquals("/media-service/{id}", PathFormFirewall.loggedPath("/media-service/" + "a".repeat(25)));
        assertEquals("/media-service/{id}/view",
                PathFormFirewall.loggedPath("/media-service/prefix-" + "Ab".repeat(13) + "/view"));
    }

    @Test
    void theLoggedPathIsBoundedAndTheLineHoldsNoQueryString() {
        String logged = PathFormFirewall.loggedPath("/admin-core-service" + "/items".repeat(60));
        assertEquals(203, logged.length());
        assertTrue(logged.startsWith("/admin-core-service/items/items/"), logged);
        assertTrue(logged.endsWith("/items/..."), logged);

        FakeRequest request = new FakeRequest("DELETE", ESCAPED_ID_DIGIT);
        request.queryString = "token=abc123&name=someone";
        request.header("Authorization", "Bearer abc.def.ghi");
        new PathFormFirewall("log").getFirewalledRequest(request.proxy());

        assertEquals(List.of("PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=DELETE path=/admin-core-service/v1/items/{id}"),
                markerLines());
    }

    @Test
    void theLoggedMethodIsAShortWordOfLetters() {
        assertEquals("POST", PathFormFirewall.loggedMethod("POST"));
        assertEquals("-", PathFormFirewall.loggedMethod(null));
        assertEquals("-", PathFormFirewall.loggedMethod(""));
        assertEquals("-", PathFormFirewall.loggedMethod("GET /x"));
        assertEquals("-", PathFormFirewall.loggedMethod("A".repeat(17)));
    }
}
