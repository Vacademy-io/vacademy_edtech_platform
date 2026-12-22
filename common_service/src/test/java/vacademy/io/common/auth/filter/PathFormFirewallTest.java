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
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.firewall.FirewalledRequest;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    /** Requests Spring Security's default firewall refuses by itself; the rule matches none of them. */
    private static final List<String> REFUSED_BY_DEFAULT = List.of(
            "/admin-core-service/v1/items/5;x=1",
            "/admin-core-service//v1/items/5",
            "/admin-core-service/v1/items/a%2Fb",
            "/admin-core-service/v1/items/a%2fb",
            "/admin-core-service/v1/items/a%5Cb",
            "/admin-core-service/v1/items/%2535",
            "/admin-core-service/v1/x/../items/5",
            "/admin-core-service/./v1/items/5",
            "/admin-core-service/v1/items/a%00b",
            "/admin-core-service/v1/items/a%0Ab");

    /** Requests the rule matches that the default firewall refuses as well. */
    private static final List<String> MATCHED_AND_REFUSED_BY_DEFAULT = List.of(
            "/admin-core-service/v1/items/a%2Eb",
            "/admin-core-service/v1/items/a%2eb",
            "/admin-core-service/v1/items/%35;x=1",
            "/%61dmin-core-service//v1/items/5",
            "/admin-core-service/v1/ite%6Ds/a%2Fb");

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

    /** A context that holds a handler mapping with these mapped paths, as the context of a service does. */
    private static ApplicationContext contextWithRoutes(String... mappedPaths) {
        RequestMappingHandlerMapping mapping = new RequestMappingHandlerMapping();
        Object handler = new Object();
        try {
            for (String mappedPath : mappedPaths) {
                mapping.registerMapping(RequestMappingInfo.paths(mappedPath).build(), handler,
                        Object.class.getMethod("hashCode"));
            }
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("requestMappingHandlerMapping", mapping);
        context.refresh();
        return context;
    }

    /** The firewall as it is inside a service whose routes are those of {@link #PLAIN}. */
    private static PathFormFirewall firewall(String mode) {
        PathFormFirewall firewall = new PathFormFirewall(mode);
        firewall.setApplicationContext(contextWithRoutes("/admin-core-service/v1/items/{id}"));
        return firewall;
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
        PathFormFirewall firewall = firewall("enforce");

        assertNotNull(firewall.getFirewalledRequest(request.proxy()));
        assertEquals(List.of(), markerLines());
    }

    // ---- the two modes ----

    @Test
    void logModeWritesOneLineAndLetsTheRequestGoOn() {
        PathFormFirewall firewall = firewall("log");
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
        PathFormFirewall firewall = firewall("enforce");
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
        PathFormFirewall firewall = firewall("log");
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
            PathFormFirewall firewall = firewall(mode);
            for (String path : REFUSED_BY_DEFAULT) {
                String byDefault = assertThrows(RequestRejectedException.class,
                        () -> defaultFirewall.getFirewalledRequest(get(path)), path).getMessage();
                HttpServletRequest request = get(path);
                String here = assertThrows(RequestRejectedException.class,
                        () -> firewall.getFirewalledRequest(request), mode + " " + path).getMessage();
                assertEquals(byDefault, here, mode + " " + path);
                assertNull(request.getAttribute(PathFormFirewall.REFUSED_ATTRIBUTE), mode + " " + path);
            }
            assertThrows(RequestRejectedException.class,
                    () -> firewall.getFirewalledRequest(new FakeRequest("TRACE", PLAIN).proxy()), mode);
        }
        // These refusals are the default firewall's, not this rule's: no line.
        assertEquals(List.of(), markerLines());
    }

    @Test
    void theRuleIsReadBeforeTheDefaultFirewallIsAsked() {
        StrictHttpFirewall defaultFirewall = new StrictHttpFirewall();
        PathFormFirewall logging = firewall("log");
        PathFormFirewall enforcing = firewall("enforce");
        String refusalOfTheRule = assertThrows(RequestRejectedException.class,
                () -> enforcing.getFirewalledRequest(get(ESCAPED_ID_DIGIT))).getMessage();
        appender.list.clear();

        for (String path : MATCHED_AND_REFUSED_BY_DEFAULT) {
            String byDefault = assertThrows(RequestRejectedException.class,
                    () -> defaultFirewall.getFirewalledRequest(get(path)), path).getMessage();
            assertNotEquals(refusalOfTheRule, byDefault, path);

            // log: the line is written, and the default firewall refuses the request as before
            HttpServletRequest logged = get(path);
            assertEquals(byDefault, assertThrows(RequestRejectedException.class,
                    () -> logging.getFirewalledRequest(logged), path).getMessage(), path);
            assertNull(logged.getAttribute(PathFormFirewall.REFUSED_ATTRIBUTE), path);

            // enforce: the refusal is this rule's, as for every other escaped form
            HttpServletRequest refused = get(path);
            assertEquals(refusalOfTheRule, assertThrows(RequestRejectedException.class,
                    () -> enforcing.getFirewalledRequest(refused), path).getMessage(), path);
            assertNotNull(refused.getAttribute(PathFormFirewall.REFUSED_ATTRIBUTE), path);
        }
        assertEquals(2 * MATCHED_AND_REFUSED_BY_DEFAULT.size(), markerLines().size());
        assertEquals(List.of(
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/items/{id}",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=enforce method=GET path=/admin-core-service/v1/items/{id}"),
                markerLines().subList(0, 2));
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
        securityFilter.setFirewall(firewall(mode));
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
    void theLoggedPathKeepsTheWordsOfTheRoutesAndReplacesEveryOtherPart() {
        Set<String> words = Set.of("admin-core-service", "auth-service", "v1", "v2", "items", "users", "notes",
                "by-name", "student-360", "form16", "export.csv");
        // ids, numbers, addresses, text that cannot be decoded
        assertEquals("/admin-core-service/v1/items/{id}",
                PathFormFirewall.loggedPath("/admin-core-service/v1/items/3f2b8c1e-7d44-4a09-9b1e-5c2d7e8f9a10", words));
        assertEquals("/admin-core-service/v1/items/{id}/notes",
                PathFormFirewall.loggedPath("/admin-core-service/v1/items/48213/notes", words));
        assertEquals("/auth-service/v1/users/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/someone@example.com", words));
        assertEquals("/auth-service/v1/users/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/someone%40ex%61mple.com", words));
        assertEquals("/auth-service/v1/users/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/first%20last", words));
        assertEquals("/auth-service/v1/users/{id}", PathFormFirewall.loggedPath("/auth-service/v1/users/a1b2c3d4", words));
        assertEquals("/auth-service/v1/users/{id}", PathFormFirewall.loggedPath("/auth-service/v1/users/%C3%A9t%65", words));
        assertEquals("/auth-service/v1/users/{id}", PathFormFirewall.loggedPath("/auth-service/v1/users/a%zz", words));
        // a name, a short code: they read like words, and are not words of the routes
        assertEquals("/auth-service/v1/users/by-name/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/by-name/john.smith", words));
        assertEquals("/auth-service/v1/users/by-name/{id}",
                PathFormFirewall.loggedPath("/auth-service/v1/users/by-name/j%6Fhn", words));
        assertEquals("/auth-service/v1/users/{id}", PathFormFirewall.loggedPath("/auth-service/v1/users/ABCDEF", words));
        // a word of other routes, and a route word in another letter case
        assertEquals("/{id}/v1/{id}", PathFormFirewall.loggedPath("/media-service/v1/files", words));
        assertEquals("/auth-service/v1/{id}", PathFormFirewall.loggedPath("/auth-service/v1/Users", words));
        // route words with digits and a dot
        assertEquals("/admin-core-service/student-360/v2/form16/export.csv",
                PathFormFirewall.loggedPath("/admin-core-service/student-360/v2/form16/export.csv", words));
        // a part that is a route word once decoded is written as it was sent
        assertEquals("/%61dmin-core-service/v1/ite%6Ds/{id}",
                PathFormFirewall.loggedPath("/%61dmin-core-service/v1/ite%6Ds/%35", words));
        // a part that holds a character that is neither plain nor an escape is never written,
        // whatever the decoding makes of it
        assertEquals("/admin-core-service/v1/{id}/{id}",
                PathFormFirewall.loggedPath("/admin-core-service/v1/it\u0165m%73/5", words));
        assertEquals("/admin-core-service/v1/{id}/{id}",
                PathFormFirewall.loggedPath("/admin-core-service/v1/item%73\u202E/5", words));
        assertEquals("/admin-core-service/v1/{id}", PathFormFirewall.loggedPath("/admin-core-service/v1/item%73+", words));
        assertEquals("/", PathFormFirewall.loggedPath("/", words));
        assertEquals("/admin-core-service/", PathFormFirewall.loggedPath("/admin-core-service/", words));
        assertEquals("-", PathFormFirewall.loggedPath(null, words));
        // without the routes no part is written
        assertEquals("/{id}/{id}/{id}/{id}", PathFormFirewall.loggedPath("/admin-core-service/v1/items/%35", Set.of()));
    }

    @Test
    void aPartOfMoreThanTwentyFourCharactersIsReplaced() {
        String longWord = "get-all-learners-of-a-package-session-for-export";
        Set<String> words = Set.of("media-service", "view", "a".repeat(24), "a".repeat(25), longWord);

        assertEquals("/media-service/" + "a".repeat(24), PathFormFirewall.loggedPath("/media-service/" + "a".repeat(24), words));
        assertEquals("/media-service/{id}", PathFormFirewall.loggedPath("/media-service/" + "a".repeat(25), words));
        assertEquals("/media-service/{id}/view", PathFormFirewall.loggedPath("/media-service/" + longWord + "/view", words));
        // the length is that of the part as it was sent
        assertEquals("/media-service/{id}", PathFormFirewall.loggedPath("/media-service/" + "a".repeat(23) + "%61", words));
        assertEquals("/media-service/" + "a".repeat(21) + "%61",
                PathFormFirewall.loggedPath("/media-service/" + "a".repeat(21) + "%61", Set.of("media-service", "a".repeat(22))));
    }

    @Test
    void theWordsOfTheRoutesAreThePlainPartsOfTheMappedPaths() {
        assertTrue(PathFormFirewall.isRouteWord("admin-core-service"));
        assertTrue(PathFormFirewall.isRouteWord("v2"));
        assertTrue(PathFormFirewall.isRouteWord("student-360"));
        assertTrue(PathFormFirewall.isRouteWord("export.csv"));
        assertTrue(PathFormFirewall.isRouteWord("institute_learner"));
        assertTrue(PathFormFirewall.isRouteWord("a".repeat(24)));
        for (String part : List.of("", "{id}", "{name}.pdf", "*", "**", "{code:[a-z]+}", "12345", "a1b2c3d4", "a b",
                "caf\u00e9", "a".repeat(25))) {
            assertFalse(PathFormFirewall.isRouteWord(part), part);
        }

        PathFormFirewall firewall = new PathFormFirewall("log");
        firewall.setApplicationContext(contextWithRoutes(
                "/admin-core-service/v1/items/{id}",
                "/admin-core-service/v1/files/{name}.pdf",
                "/admin-core-service/v1/reports/*/export.csv",
                "/admin-core-service/open/**",
                "/admin-core-service/v1/codes/{code:[a-z]+}/12345/" + "b".repeat(25) + "/list"));

        firewall.getFirewalledRequest(get("/admin-core-service/v1/files/x%35.pdf"));
        firewall.getFirewalledRequest(get("/admin-core-service/v1/reports/%61/export.csv"));
        firewall.getFirewalledRequest(get("/admin-core-service/open/%61/items"));
        firewall.getFirewalledRequest(get("/admin-core-service/v1/codes/%61bc/12345/" + "b".repeat(25) + "/list"));
        firewall.getFirewalledRequest(get("/admin-core-service/v1/items/name.pdf/%7Bid%7D/%35"));

        assertEquals(List.of(
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/files/{id}",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/reports/{id}/export.csv",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/open/{id}/items",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/codes/{id}/{id}/{id}/list",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/admin-core-service/v1/items/{id}/{id}/{id}"),
                markerLines());
    }

    @Test
    void outsideAServiceNoPartOfThePathIsWritten() {
        new PathFormFirewall("log").getFirewalledRequest(get(ESCAPED_ID_DIGIT));

        assertEquals(List.of("PATH_FORM_ESCAPED_PLAIN_CHAR mode=log method=GET path=/{id}/{id}/{id}/{id}"), markerLines());
    }

    @Test
    void theLoggedPathIsBoundedAndTheLineHoldsNoQueryString() {
        String logged = PathFormFirewall.loggedPath("/admin-core-service" + "/items".repeat(60),
                Set.of("admin-core-service", "items"));
        assertEquals(203, logged.length());
        assertTrue(logged.startsWith("/admin-core-service/items/items/"), logged);
        assertTrue(logged.endsWith("/items/..."), logged);

        FakeRequest request = new FakeRequest("DELETE", ESCAPED_ID_DIGIT);
        request.queryString = "token=abc123&name=someone";
        request.header("Authorization", "Bearer abc.def.ghi");
        firewall("log").getFirewalledRequest(request.proxy());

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
