package vacademy.io.common.auth.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.service.JwtService.LegacyKeyMode;
import vacademy.io.common.auth.service.JwtService.TokenKindMode;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An access token is a signed token that holds {@code authorities} as a JSON object. Every token a
 * request signs in with is issued that way, and no refresh token is. A request made with a token of
 * another kind is, by {@code security.jwt.token-kind.mode}, accepted with one TOKEN_KIND_NOT_ACCESS
 * line an hour (log, the default) or not accepted (enforce).
 */
class JwtServiceTokenKindTest {

    private static final String CURRENT = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String PREVIOUS = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String OTHER = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String SUBJECT = "someone@example.com";
    private static final String LOGIN = "s0123456789abcde";

    private final Logger logger = (Logger) LoggerFactory.getLogger(JwtService.class);
    private final Level levelBefore = logger.getLevel();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void capture() {
        TokenKindModes.reset();
        logger.setLevel(Level.INFO);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
        TokenKindModes.reset();
        TokenTextModes.reset();
    }

    private static String signed(String key, Map<String, Object> claims, long expiresInMs) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setClaims(claims)
                .setSubject(SUBJECT)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expiresInMs))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key)), SignatureAlgorithm.HS256)
                .compact();
    }

    /** The claims of a token signed with the platform key, as a service reads them. */
    private static Claims read(Map<String, Object> claims) {
        return JwtService.parseSignedClaims(signed(JwtService.secretKey, claims, 60_000));
    }

    private static Claims refreshClaims(String userId) {
        return read(Map.of("user", userId, "jti", "1f"));
    }

    private static String line(String kind, String user, String mode) {
        return "TOKEN_KIND_NOT_ACCESS service=" + JwtService.serviceName + " kind=" + kind + " user=" + user
                + " mode=" + mode;
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    // ------------------------------------------------------- the tokens that are issued

    /** Every method of JwtService that issues an access token. One added there is checked here too. */
    private static List<Method> accessTokenMethods() {
        List<Method> methods = Arrays.stream(JwtService.class.getMethods())
                .filter(method -> method.getReturnType() == String.class && method.getName().startsWith("generate"))
                .filter(method -> !method.getName().equals("generateRefreshToken"))
                .toList();
        assertEquals(7, methods.size(), methods.toString());
        return methods;
    }

    private static String issue(Method method, User user, List<UserRole> roles, List<String> permissions)
            throws Exception {
        List<List<?>> lists = new ArrayList<>(Arrays.asList(roles, permissions));
        Object[] arguments = new Object[method.getParameterCount()];
        for (int i = 0; i < arguments.length; i++) {
            Class<?> type = method.getParameterTypes()[i];
            arguments[i] = type == User.class ? user
                    : type == List.class ? lists.remove(0)
                    : type == int.class ? (Object) 7
                    : LOGIN;
        }
        return (String) method.invoke(new JwtService(), arguments);
    }

    private static String payload(String token) {
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
    }

    @Test
    void everyAccessTokenIsOneWhateverRolesAndPermissionsTheAccountHas() throws Exception {
        User user = IssuedTokens.user("u-1", SUBJECT);
        Map<String, List<UserRole>> roles = new LinkedHashMap<>();
        roles.put("roles in two institutes", List.of(IssuedTokens.role("inst-1", "ADMIN", "ACTIVE", "CREATE"),
                IssuedTokens.role("inst-2", "STUDENT", "INVITED")));
        roles.put("no role", List.of());
        roles.put("a role that was taken away", List.of(IssuedTokens.role("inst-1", "ADMIN", "DISABLED")));
        List<List<String>> permissions = Arrays.asList(null, List.of(), List.of("CREATE"));

        int issued = 0;
        for (Method method : accessTokenMethods()) {
            for (Map.Entry<String, List<UserRole>> held : roles.entrySet()) {
                for (List<String> permission : permissions) {
                    String name = method + ", " + held.getKey() + ", permissions " + permission;
                    String token = issue(method, user, held.getValue(), permission);
                    Claims claims = JwtService.parseSignedClaims(token);

                    assertEquals("u-1", claims.get("user"), name);
                    assertEquals(permission, claims.get("permissions"), name);
                    Map<?, ?> authorities = assertInstanceOf(Map.class, claims.get("authorities"), name);
                    assertEquals(held.getKey().startsWith("roles in") ? 2 : 0, authorities.size(), name);
                    assertTrue(payload(token).contains(authorities.isEmpty() ? "\"authorities\":{}"
                            : "\"authorities\":{\""), name);

                    assertTrue(JwtService.isAccessToken(claims), name);
                    assertEquals("access", JwtService.tokenKind(claims), name);
                    for (TokenKindMode mode : TokenKindMode.values()) {
                        JwtService.tokenKindMode = mode;
                        assertTrue(JwtService.signsIn(claims), name);
                        assertEquals(claims, JwtService.parseSignInClaims(token), name);
                    }
                    issued++;
                }
            }
        }
        assertEquals(7 * 3 * 3, issued);
        assertTrue(lines().isEmpty(), lines().toString());
    }

    @Test
    void noAccessTokenIsIssuedWithoutAListOfRoles() {
        for (Method method : accessTokenMethods()) {
            InvocationTargetException failed = assertThrows(InvocationTargetException.class,
                    () -> issue(method, IssuedTokens.user("u-2", SUBJECT), null, List.of()), method.toString());
            assertInstanceOf(NullPointerException.class, failed.getCause(), method.toString());
        }
    }

    /** One of each refresh token RefreshTokenService issues. */
    private static Map<String, String> refreshTokens(String userId) {
        User user = IssuedTokens.user(userId, SUBJECT);
        Map<String, String> tokens = new LinkedHashMap<>();
        tokens.put("one for all devices",
                IssuedTokens.refreshTokens(user, false).createRefreshToken(SUBJECT, "web").getToken());
        RefreshTokenService perDevice = IssuedTokens.refreshTokens(user, true);
        RefreshToken login = perDevice.createRefreshToken(SUBJECT, "web");
        tokens.put("one for this device", login.getToken());
        tokens.put("for a login made from another", perDevice.branch(login).getToken());
        tokens.put("after a renewal", perDevice.renew(login, login.getToken()).getToken());
        assertEquals(4, new HashSet<>(tokens.values()).size(), "four different tokens");
        return tokens;
    }

    @Test
    void noRefreshTokenIsAnAccessToken() {
        Map<String, String> tokens = refreshTokens("u-3");
        tokens.put("made by JwtService", new JwtService().generateRefreshToken(new HashMap<>(Map.of("user", "u-3")),
                IssuedTokens.user("u-3", SUBJECT), Duration.ofDays(1)));

        tokens.forEach((name, token) -> {
            Claims claims = JwtService.parseSignedClaims(token);
            assertEquals("u-3", claims.get("user"), name);
            assertEquals(SUBJECT, claims.getSubject(), name);
            assertFalse(claims.containsKey("authorities"), name);
            assertFalse(claims.containsKey("permissions"), name);

            assertFalse(JwtService.isAccessToken(claims), name);
            assertEquals("refresh", JwtService.tokenKind(claims), name);
        });
    }

    @Test
    void onlyAnObjectOfAuthoritiesMakesAnAccessToken() {
        assertTrue(JwtService.isAccessToken(read(Map.of("authorities", Map.of()))));
        assertTrue(JwtService.isAccessToken(read(Map.of("authorities", Map.of("inst-1", Map.of())))));

        for (Object other : List.of("", "ADMIN", "{}", List.of(), List.of("ADMIN"), 1, true)) {
            Claims claims = read(Map.of("user", "u-4", "authorities", other));
            assertEquals(other, claims.get("authorities"));
            assertFalse(JwtService.isAccessToken(claims), String.valueOf(other));
            assertEquals("other", JwtService.tokenKind(claims), String.valueOf(other));
        }
        // What else an access token holds does not make one.
        Claims rest = read(Map.of("user", "u-4", "username", SUBJECT, "email", SUBJECT, "sid", LOGIN,
                "is_root_user", true, "permissions", List.of("CREATE")));
        assertFalse(JwtService.isAccessToken(rest));
        assertEquals("other", JwtService.tokenKind(rest));
        assertFalse(JwtService.isAccessToken(Jwts.claims(Collections.singletonMap("authorities", null))));
        assertFalse(JwtService.isAccessToken(Jwts.claims()));
    }

    // -------------------------------------------------------------------- the two modes

    @Test
    void inLogModeAnotherTokenIsAcceptedWithOneLine() {
        assertEquals(TokenKindMode.LOG, JwtService.tokenKindMode);
        refreshTokens("u-5").forEach((name, token) -> {
            logs.list.clear();
            JwtService.tokenKindLoggedAt.clear();
            assertTrue(JwtService.signsIn(JwtService.parseSignedClaims(token)), name);
            assertEquals(List.of(line("refresh", "u-5", "log")), lines(), name);
            assertEquals(Level.WARN, logs.list.get(0).getLevel(), name);

            JwtService.tokenKindLoggedAt.clear();
            assertEquals("u-5", JwtService.parseSignInClaims(token).get("user"), name);
            assertEquals(2, lines().size(), name);
        });
    }

    @Test
    void inEnforceModeAnotherTokenIsNotAccepted() {
        JwtService.tokenKindMode = TokenKindMode.ENFORCE;
        refreshTokens("u-6").forEach((name, token) -> {
            logs.list.clear();
            JwtService.tokenKindLoggedAt.clear();
            assertFalse(JwtService.signsIn(JwtService.parseSignedClaims(token)), name);
            assertEquals(List.of(line("refresh", "u-6", "enforce")), lines(), name);
            assertEquals(Level.WARN, logs.list.get(0).getLevel(), name);

            MalformedJwtException refused = assertThrows(MalformedJwtException.class,
                    () -> JwtService.parseSignInClaims(token), name);
            assertEquals("JWT is not an access token.", refused.getMessage(), name);
        });
    }

    @Test
    void aTokenThatNamesNoUserIsOfAnotherKind() {
        Claims signUp = read(Map.of("purpose", "sign-up", "email", SUBJECT));

        assertTrue(JwtService.signsIn(signUp));
        JwtService.tokenKindMode = TokenKindMode.ENFORCE;
        JwtService.tokenKindLoggedAt.clear();
        assertFalse(JwtService.signsIn(signUp));

        assertEquals(List.of(line("other", "-", "log"), line("other", "-", "enforce")), lines());
    }

    @Test
    void whatDoesNotSignAnyoneInReadsEveryKindInEitherMode() {
        // Renewing a login, ending one, and reading a stored token ask for the claims only.
        String token = refreshTokens("u-7").values().iterator().next();
        JwtService service = new JwtService();
        for (TokenKindMode mode : TokenKindMode.values()) {
            JwtService.tokenKindMode = mode;
            assertEquals("u-7", JwtService.parseSignedClaims(token).get("user"));
            assertEquals("u-7", service.extractClaim(token, claims -> claims.get("user")));
            assertEquals(SUBJECT, service.extractUsername(token));
            assertFalse(service.isTokenExpired(token));
        }
        assertTrue(lines().isEmpty(), lines().toString());

        // The same token does write a line where it is to sign someone in.
        assertThrows(MalformedJwtException.class, () -> JwtService.parseSignInClaims(token));
        assertEquals(List.of(line("refresh", "u-7", "enforce")), lines());
    }

    @Test
    void aTokenThatDoesNotVerifyFailsAsItDoesElsewhereAndWritesNothing() {
        Map<String, Object> refresh = Map.of("user", "u-8");
        Map<String, Object> access = Map.of("user", "u-8", "authorities", Map.of());
        for (TokenKindMode mode : TokenKindMode.values()) {
            JwtService.tokenKindMode = mode;
            for (Map<String, Object> claims : List.of(refresh, access)) {
                assertThrows(ExpiredJwtException.class,
                        () -> JwtService.parseSignInClaims(signed(JwtService.secretKey, claims, -60_000)));
                assertThrows(SignatureException.class,
                        () -> JwtService.parseSignInClaims(signed(OTHER, claims, 60_000)));
            }
            assertThrows(MalformedJwtException.class, () -> JwtService.parseSignInClaims("undefined"));
            assertThrows(IllegalArgumentException.class, () -> JwtService.parseSignInClaims(""));
        }
        assertTrue(lines().isEmpty(), lines().toString());
    }

    @Test
    void aRefreshTokenThatHasRunOutIsReportedAsRunOut() {
        String token = IssuedTokens.refreshTokensThatHaveRunOut(IssuedTokens.user("u-9", SUBJECT))
                .createRefreshToken(SUBJECT, "web").getToken();
        for (TokenKindMode mode : TokenKindMode.values()) {
            JwtService.tokenKindMode = mode;
            assertThrows(ExpiredJwtException.class, () -> JwtService.parseSignInClaims(token));
        }
        assertTrue(lines().isEmpty(), lines().toString());
    }

    // ------------------------------------------------------------------------- the line

    @Test
    void theLineIsWrittenOncePerUserInAnHour() {
        for (TokenKindMode mode : TokenKindMode.values()) {
            JwtService.tokenKindMode = mode;
            String word = mode.name().toLowerCase(java.util.Locale.ROOT);
            boolean accepted = mode == TokenKindMode.LOG;
            logs.list.clear();
            JwtService.tokenKindLoggedAt.clear();

            for (int i = 0; i < 6; i++) {
                // Another token of the same user each time: the user counts, not the token.
                assertEquals(accepted, JwtService.signsIn(read(Map.of("user", "u-10", "jti", "" + i))));
            }
            assertEquals(List.of(line("refresh", "u-10", word)), lines());

            assertEquals(accepted, JwtService.signsIn(refreshClaims("u-11")));
            assertEquals(List.of(line("refresh", "u-10", word), line("refresh", "u-11", word)), lines());

            // 59 minutes later: still nothing. An hour later: the next line.
            long now = System.currentTimeMillis();
            JwtService.tokenKindLoggedAt.put("u-10", now - 59 * 60_000L);
            assertEquals(accepted, JwtService.signsIn(refreshClaims("u-10")));
            assertEquals(2, lines().size());
            JwtService.tokenKindLoggedAt.put("u-10", now - 60 * 60_000L);
            assertEquals(accepted, JwtService.signsIn(refreshClaims("u-10")));
            assertEquals(3, lines().size());
            assertEquals(accepted, JwtService.signsIn(refreshClaims("u-10")));
            assertEquals(3, lines().size());
        }
    }

    @Test
    void requestsSentTogetherWriteOneLine() throws Exception {
        int together = 8;
        int rounds = 200;
        ExecutorService requests = Executors.newFixedThreadPool(together);
        try {
            CyclicBarrier start = new CyclicBarrier(together);
            for (int round = 0; round < rounds; round++) {
                Claims claims = refreshClaims("u-12-" + round);
                List<Future<Boolean>> answers = new ArrayList<>();
                for (int i = 0; i < together; i++) {
                    answers.add(requests.submit(() -> {
                        start.await();
                        return JwtService.signsIn(claims);
                    }));
                }
                for (Future<Boolean> answer : answers) {
                    assertTrue(answer.get());
                }
            }
        } finally {
            requests.shutdownNow();
        }
        assertEquals(rounds, lines().size());
        assertEquals(rounds, new HashSet<>(lines()).size());
    }

    @Test
    void theUsersRememberedForTheLineAreBounded() {
        long now = System.currentTimeMillis();
        for (int i = 0; i < 49_999; i++) {
            JwtService.tokenKindLoggedAt.put("x-" + i, now);
        }
        JwtService.signsIn(refreshClaims("u-13"));
        assertEquals(50_000, JwtService.tokenKindLoggedAt.size());
        JwtService.signsIn(refreshClaims("u-14"));
        assertEquals(1, JwtService.tokenKindLoggedAt.size());
        assertEquals(List.of(line("refresh", "u-13", "log"), line("refresh", "u-14", "log")), lines());
    }

    @Test
    void theUserIsWrittenAsOneBoundedWord() {
        JwtService.signsIn(refreshClaims("u 15\nTOKEN_KIND_NOT_ACCESS\u00e9"));
        assertEquals(List.of(line("refresh", "u_15_TOKEN_KIND_NOT_ACCESS_", "log")), lines());

        logs.list.clear();
        JwtService.signsIn(refreshClaims("y".repeat(5_000)));
        assertEquals(List.of(line("refresh", "y".repeat(64), "log")), lines());
        assertTrue(JwtService.tokenKindLoggedAt.keySet().stream().allMatch(key -> key.length() <= 64));

        // An id of this platform is written whole.
        logs.list.clear();
        String id = UUID.randomUUID().toString();
        JwtService.signsIn(refreshClaims(id));
        assertEquals(List.of(line("refresh", id, "log")), lines());
    }

    @Test
    void theLineNamesTheServiceAndNothingElseOfTheToken() {
        String before = JwtService.serviceName;
        try {
            JwtService.serviceName = "some_service";
            JwtService.signsIn(read(Map.of("user", "u-16", "username", "someone", "email", SUBJECT, "jti", "1f2e3d")));
        } finally {
            JwtService.serviceName = before;
        }
        assertEquals(List.of("TOKEN_KIND_NOT_ACCESS service=some_service kind=refresh user=u-16 mode=log"), lines());
    }

    @Test
    void theLinesAboutTheOldKeyNameTheKindToo() {
        JwtService.legacyKeyLoggedAt.clear();
        JwtService service = new JwtService();
        String access = signed(PREVIOUS, JwtService.parseSignedClaims(
                service.generateToken(IssuedTokens.user("u-17", SUBJECT), List.of(), null)), 60_000);
        String refresh = signed(PREVIOUS, JwtService.parseSignedClaims(refreshTokens("u-18").values().iterator().next()),
                60_000);
        String signUp = signed(PREVIOUS, Map.of("purpose", "sign-up"), 60_000);

        JwtService.parseSignedClaims(access, CURRENT, PREVIOUS, true, LegacyKeyMode.LOG);
        JwtService.parseSignedClaims(refresh, CURRENT, PREVIOUS, true, LegacyKeyMode.LOG);
        JwtService.parseSignedClaims(signUp, CURRENT, PREVIOUS, true, LegacyKeyMode.LOG);

        String day = new Date(System.currentTimeMillis() + 60_000).toInstant().toString().substring(0, 10);
        assertEquals(List.of(
                "JWT_LEGACY_KEY_ACCEPTED user=u-17 service=" + JwtService.serviceName + " kind=access exp=" + day,
                "JWT_LEGACY_KEY_ACCEPTED user=u-18 service=" + JwtService.serviceName + " kind=refresh exp=" + day,
                "JWT_LEGACY_KEY_ACCEPTED user=- service=" + JwtService.serviceName + " kind=other exp=" + day), lines());
    }

    // ----------------------------------------------------------------------- the switch

    // The mode before any bean has started: JwtServiceTokenTextTest, for both switches.

    @Test
    void onlyEnforceEnforces() {
        for (String enforce : List.of("enforce", "ENFORCE", "Enforce", "  enforce\n")) {
            assertEquals(TokenKindMode.ENFORCE, TokenKindMode.resolve(enforce), enforce);
        }
        for (String log : List.of("log", "LOG", " log ", "", "  ", "refuse", "enforced", "on", "true", "off")) {
            assertEquals(TokenKindMode.LOG, TokenKindMode.resolve(log), log);
        }
        assertEquals(TokenKindMode.LOG, TokenKindMode.resolve(null));
    }

    @Test
    void theSettingIsReadFromThePropertyWithLogAsItsDefault() throws Exception {
        assertEquals("security.jwt.token-kind.mode", JwtService.TOKEN_KIND_MODE_PROPERTY);
        assertEquals("${security.jwt.token-kind.mode:log}",
                JwtService.class.getDeclaredField("tokenKindModeSetting").getAnnotation(Value.class).value());
        // The environment variable an operator sets is found under the property's name.
        assertEquals("enforce", new SystemEnvironmentPropertySource("environment",
                Map.of("SECURITY_JWT_TOKEN_KIND_MODE", "enforce")).getProperty(JwtService.TOKEN_KIND_MODE_PROPERTY));
    }

    @Test
    void theBeanAppliesTheSettingWhenItStartsAndSaysSo() {
        assertEquals(TokenKindMode.ENFORCE, modeAfterStartWith(Map.of("SECURITY_JWT_TOKEN_KIND_MODE", " Enforce ")));
        assertStartLine("enforce", "unknown");

        assertEquals(TokenKindMode.LOG, modeAfterStartWith(Map.of("SECURITY_JWT_TOKEN_KIND_MODE", "log",
                "SPRING_APPLICATION_NAME", "some_service")));
        assertStartLine("log", "some_service");

        assertEquals(TokenKindMode.ENFORCE, modeAfterStartWith(Map.of("security.jwt.token-kind.mode", "enforce")));
        assertStartLine("enforce", "unknown");

        // A value that is neither: log, and the service says so.
        assertEquals(TokenKindMode.LOG, modeAfterStartWith(Map.of("SECURITY_JWT_TOKEN_KIND_MODE", "strict")));
        assertTrue(lines().contains("security.jwt.token-kind.mode=strict is not one of log|enforce; using log."),
                lines().toString());
        assertStartLine("log", "unknown");

        // Nothing set: log.
        assertEquals(TokenKindMode.LOG, modeAfterStartWith(Map.of()));
        assertStartLine("log", "unknown");

        // One switch does not set the other.
        assertEquals(TokenKindMode.LOG, modeAfterStartWith(Map.of("SECURITY_JWT_TOKEN_TEXT_MODE", "enforce")));
        assertStartLine("log", "unknown");
    }

    private void assertStartLine(String mode, String service) {
        String expected = "Token kind: security.jwt.token-kind.mode=" + mode + " on service=" + service + ".";
        List<ILoggingEvent> written = logs.list.stream()
                .filter(event -> event.getFormattedMessage().startsWith("Token kind:")).toList();
        assertEquals(List.of(expected), written.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertEquals(Level.INFO, written.get(0).getLevel());
    }

    /** Starts the bean in a context of its own whose environment holds only {@code settings}. */
    private TokenKindMode modeAfterStartWith(Map<String, Object> settings) {
        Map<String, Object> environment = new HashMap<>(settings);
        // The build has no JWT_SECRET_KEY; a service without one starts only with this.
        environment.put("SECURITY_JWT_ALLOW_EPHEMERAL_KEY", "true");
        StandardEnvironment onlyThese = new StandardEnvironment() {
            @Override
            protected void customizePropertySources(MutablePropertySources propertySources) {
                // Neither the variables nor the system properties of the build.
            }
        };
        onlyThese.getPropertySources().addFirst(new SystemEnvironmentPropertySource("environment", environment));
        logs.list.clear();
        String before = JwtService.serviceName;
        JwtService.tokenKindMode = null;
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(onlyThese);
            context.register(JwtService.class);
            context.refresh();
            return JwtService.tokenKindMode;
        } finally {
            JwtService.serviceName = before;
        }
    }
}
