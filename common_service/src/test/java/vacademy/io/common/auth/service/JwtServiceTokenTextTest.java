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
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.service.JwtService.LegacyKeyMode;
import vacademy.io.common.auth.service.JwtService.TokenTextMode;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.TokenSpellings;
import vacademy.io.common.testsupport.TokenSpellings.Spelling;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A signed token is accepted in the spelling it was issued in. Another spelling that the JWT
 * parser also verifies is, by {@code security.jwt.token-text.mode}, accepted as before with one
 * TOKEN_TEXT_NOT_EXACT line (log, the default) or not a valid token (enforce).
 */
class JwtServiceTokenTextTest {

    private static final String CURRENT = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String PREVIOUS = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String OTHER = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String NOT_EXACT_MESSAGE = "JWT text is not written the way a token is issued.";

    private final Logger logger = (Logger) LoggerFactory.getLogger(JwtService.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void capture() {
        JwtService.tokenTextLoggedAt.clear();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
        JwtService.tokenTextMode = TokenTextMode.LOG;
        JwtService.tokenTextLoggedAt.clear();
    }

    private static String token(String key, String userId, long expiresInMs) {
        return token(key, userId, "someone@example.com", expiresInMs);
    }

    private static String token(String key, String userId, String subject, long expiresInMs) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setClaims(Map.of("user", userId))
                .setSubject(subject)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expiresInMs))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key)), SignatureAlgorithm.HS256)
                .compact();
    }

    /** One key, the previous key not being the old one: the plain case. */
    private static Claims parse(String text, TokenTextMode mode) {
        return JwtService.parseSignedClaims(text, CURRENT, null, false, LegacyKeyMode.LOG, mode);
    }

    private static String line(String mode, String path) {
        return "TOKEN_TEXT_NOT_EXACT service=" + JwtService.serviceName + " mode=" + mode + " path=" + path;
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private List<String> markerLines() {
        return lines().stream().filter(line -> line.contains(JwtService.TOKEN_TEXT_NOT_EXACT)).toList();
    }

    /** Starts every spelling from an empty log and a user that has not been written about. */
    private void fresh() {
        logs.list.clear();
        JwtService.tokenTextLoggedAt.clear();
    }

    /** Nothing that was taken from the token: not a part, not the start or end of one, not its length. */
    private static void assertHoldsNothingOf(String written, String text, String name) {
        for (String piece : text.split("[^A-Za-z0-9_-]+")) {
            if (piece.length() < 6) {
                continue;
            }
            assertFalse(written.contains(piece.substring(0, 6)), name);
            assertFalse(written.contains(piece.substring(piece.length() - 6)), name);
        }
        assertFalse(written.contains(String.valueOf(text.length())), name);
        assertFalse(written.matches(".*\\d.*"), name);
    }

    // ---------------------------------------------------------------- the spellings

    @Test
    void theParserReadsEverySpellingAsRecorded() {
        int accepted = 0;
        int refused = 0;
        // Subjects of three lengths: the middle part then ends with no, two or four bits that belong to no byte.
        for (String subject : List.of("a@example.com", "ab@example.com", "abc@example.com")) {
            String token = token(CURRENT, "u-1", subject, 60_000);
            assertTrue(TokenSpellings.parserAccepts(token, CURRENT));
            for (Spelling spelling : TokenSpellings.of(token)) {
                assertEquals(spelling.parserAccepts(), TokenSpellings.parserAccepts(spelling.text(), CURRENT),
                        spelling.name() + ": the parser reads it another way than TokenSpellings records");
                if (spelling.parserAccepts()) {
                    accepted++;
                } else {
                    refused++;
                }
            }
        }
        assertTrue(accepted > 0 && refused > 0, accepted + " accepted, " + refused + " refused");
    }

    // ---------------------------------------------------------------------- log mode

    @Test
    void inLogModeASpellingTheParserAcceptsIsAcceptedAsBeforeAndWritesOneLine() {
        String token = token(CURRENT, "u-2", 60_000);
        Claims issued = parse(token, TokenTextMode.LOG);
        assertTrue(logs.list.isEmpty(), "the issued spelling writes nothing");

        int accepted = 0;
        for (Spelling spelling : TokenSpellings.of(token)) {
            fresh();
            RuntimeException alone = TokenSpellings.parserFailure(spelling.text(), CURRENT);
            if (alone != null) {
                // Not a token of ours for the parser either: the same failure, and nothing written.
                assertThrows(alone.getClass(), () -> parse(spelling.text(), TokenTextMode.LOG), spelling.name());
                assertTrue(logs.list.isEmpty(), spelling.name());
                continue;
            }
            accepted++;
            assertEquals(issued, parse(spelling.text(), TokenTextMode.LOG), spelling.name());
            assertEquals(List.of(line("log", "-")), lines(), spelling.name());
            assertEquals(Level.WARN, logs.list.get(0).getLevel(), spelling.name());
            assertHoldsNothingOf(lines().get(0), spelling.text(), spelling.name());
        }
        assertTrue(accepted > 0, "the parser accepted no other spelling, so nothing was checked");
    }

    @Test
    void theModeIsLogBeforeAnyBeanHasStarted() throws Exception {
        // What a process that has only just loaded the class has. The copy these tests share has had
        // its modes set and set back by now, so the class is loaded a second time, apart from that copy.
        String name = JwtService.class.getName();
        ClassLoader apart = new ClassLoader(JwtService.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String className, boolean resolve) throws ClassNotFoundException {
                if (!className.equals(name) && !className.startsWith(name + "$")) {
                    return super.loadClass(className, resolve);
                }
                synchronized (getClassLoadingLock(className)) {
                    Class<?> loaded = findLoadedClass(className);
                    if (loaded != null) {
                        return loaded;
                    }
                    try (InputStream in = getParent().getResourceAsStream(className.replace('.', '/') + ".class")) {
                        if (in == null) {
                            throw new ClassNotFoundException(className);
                        }
                        byte[] bytes = in.readAllBytes();
                        return defineClass(className, bytes, 0, bytes.length);
                    } catch (IOException e) {
                        throw new ClassNotFoundException(className, e);
                    }
                }
            }
        };
        Class<?> justLoaded = Class.forName(name, true, apart);
        assertNotSame(JwtService.class, justLoaded);
        for (String field : List.of("tokenTextMode", "tokenKindMode")) {
            Field mode = justLoaded.getDeclaredField(field);
            mode.setAccessible(true);
            assertEquals("LOG", String.valueOf(mode.get(null)), field);
        }
    }

    @Test
    void withNoBeanStartedThePublicFormsBehaveAsInLogMode() {
        assertEquals(TokenTextMode.LOG, JwtService.tokenTextMode);
        String token = token(JwtService.secretKey, "u-3", 60_000);
        String respelled = token + "=";
        assertTrue(TokenSpellings.parserAccepts(respelled, JwtService.secretKey));

        // The public forms, with no bean started.
        assertEquals("u-3", JwtService.parseSignedClaims(respelled).get("user"));
        assertEquals("someone@example.com", new JwtService().extractUsername(respelled));
        assertEquals(1, markerLines().size());
    }

    // ------------------------------------------------------------------ enforce mode

    @Test
    void inEnforceModeASpellingTheParserAcceptsIsNotAValidToken() {
        String token = token(CURRENT, "u-4", 60_000);

        int accepted = 0;
        for (Spelling spelling : TokenSpellings.of(token)) {
            fresh();
            RuntimeException alone = TokenSpellings.parserFailure(spelling.text(), CURRENT);
            if (alone != null) {
                assertThrows(alone.getClass(), () -> parse(spelling.text(), TokenTextMode.ENFORCE), spelling.name());
                assertTrue(logs.list.isEmpty(), spelling.name());
                continue;
            }
            accepted++;
            MalformedJwtException refused = assertThrows(MalformedJwtException.class,
                    () -> parse(spelling.text(), TokenTextMode.ENFORCE), spelling.name());
            assertEquals(NOT_EXACT_MESSAGE, refused.getMessage(), spelling.name());
            assertEquals(List.of(line("enforce", "-")), lines(), spelling.name());
            assertHoldsNothingOf(lines().get(0), spelling.text(), spelling.name());
        }
        assertTrue(accepted > 0, "the parser accepted no other spelling, so nothing was checked");
    }

    @Test
    void inEnforceModeTheIssuedSpellingIsAccepted() {
        for (String subject : List.of("a@example.com", "ab@example.com", "abc@example.com")) {
            Claims claims = parse(token(CURRENT, "u-5", subject, 60_000), TokenTextMode.ENFORCE);
            assertEquals("u-5", claims.get("user"));
            assertEquals(subject, claims.getSubject());
        }
        assertTrue(logs.list.isEmpty());
    }

    @Test
    void inEnforceModeTheTokensThisServiceIssuesAreAccepted() {
        JwtService.tokenTextMode = TokenTextMode.ENFORCE;
        User user = User.builder().id("u-6").username("someone@example.com").email("someone@example.com")
                .fullName("Some One").build();
        JwtService service = new JwtService();

        String access = service.generateToken(user, List.of(), List.of(), "s0123456789abcde");
        assertEquals("u-6", JwtService.parseSignedClaims(access).get("user"));
        assertEquals("someone@example.com", service.extractUsername(access));
        assertFalse(service.isTokenExpired(access));

        String refresh = service.generateRefreshToken(new HashMap<String, Object>(Map.of("user", "u-6")), user,
                java.time.Duration.ofDays(1));
        assertEquals("u-6", JwtService.parseSignedClaims(refresh).get("user"));
        assertTrue(markerLines().isEmpty());
    }

    @Test
    void everyFormOfTheCheckFollowsTheMode() {
        String token = token(JwtService.secretKey, "u-7", 60_000);
        String respelled = token.replaceFirst("\\.", ". ");
        assertTrue(TokenSpellings.parserAccepts(respelled, JwtService.secretKey));
        JwtService service = new JwtService();

        JwtService.tokenTextMode = TokenTextMode.ENFORCE;
        assertThrows(MalformedJwtException.class, () -> JwtService.parseSignedClaims(respelled));
        assertThrows(MalformedJwtException.class, () -> service.extractUsername(respelled));
        assertThrows(MalformedJwtException.class, () -> service.extractClaim(respelled, claims -> claims.get("user")));
        assertThrows(MalformedJwtException.class, () -> service.isTokenExpired(respelled));
        assertThrows(MalformedJwtException.class,
                () -> service.isTokenValid(respelled, new vacademy.io.common.auth.model.CustomUserDetails()));
        assertThrows(MalformedJwtException.class,
                () -> JwtService.parseSignedClaims(respelled, JwtService.secretKey, null));
        assertThrows(MalformedJwtException.class,
                () -> JwtService.parseSignedClaims(respelled, JwtService.secretKey, null, false, true));
        assertThrows(MalformedJwtException.class,
                () -> JwtService.parseSignedClaims(respelled, JwtService.secretKey, null, false, LegacyKeyMode.LOG));
        assertEquals("u-7", JwtService.parseSignedClaims(token).get("user"));

        JwtService.tokenTextMode = TokenTextMode.LOG;
        assertEquals("u-7", JwtService.parseSignedClaims(respelled).get("user"));
        assertEquals("u-7", service.extractClaim(respelled, claims -> claims.get("user")));
        assertEquals("u-7", JwtService.parseSignedClaims(respelled, JwtService.secretKey, null).get("user"));
    }

    // ------------------------------------------- tokens that do not verify, or ran out

    @Test
    void aTokenThatDoesNotVerifyFailsAsBeforeAndWritesNothingInEitherMode() {
        String foreign = token(OTHER, "u-8", 60_000);
        List<String> texts = new ArrayList<>(List.of(foreign, "undefined", "a.b.c", "..", " ", "x y z"));
        // Signed with a key this service does not hold, in every spelling.
        TokenSpellings.of(foreign).forEach(spelling -> texts.add(spelling.text()));
        // Ours, with the signature of another token.
        String ours = token(CURRENT, "u-8", 60_000);
        texts.add(ours.substring(0, ours.lastIndexOf('.') + 1) + foreign.substring(foreign.lastIndexOf('.') + 1));

        for (TokenTextMode mode : TokenTextMode.values()) {
            for (String text : texts) {
                RuntimeException alone = TokenSpellings.parserFailure(text, CURRENT);
                assertNotNull(alone);
                assertThrows(alone.getClass(), () -> parse(text, mode));
            }
            assertThrows(IllegalArgumentException.class, () -> parse("", mode));
            assertThrows(IllegalArgumentException.class, () -> parse(null, mode));
            assertThrows(SignatureException.class, () -> parse(foreign, mode));
            assertThrows(SignatureException.class, () -> parse(" " + foreign, mode));
        }
        assertTrue(logs.list.isEmpty());
    }

    @Test
    void aTokenThatHasRunOutIsReportedAsBeforeInEitherMode() {
        String expired = token(CURRENT, "u-9", -60_000);
        int respelledAndExpired = 0;
        for (TokenTextMode mode : TokenTextMode.values()) {
            assertThrows(ExpiredJwtException.class, () -> parse(expired, mode));
            for (Spelling spelling : TokenSpellings.of(expired)) {
                // Whatever the parser alone says of this text, the check says the same.
                RuntimeException alone = TokenSpellings.parserFailure(spelling.text(), CURRENT);
                assertNotNull(alone, spelling.name());
                assertThrows(alone.getClass(), () -> parse(spelling.text(), mode), spelling.name());
                if (spelling.parserAccepts()) {
                    // A spelling that would verify: run out, as the issued spelling is.
                    assertEquals(ExpiredJwtException.class, alone.getClass(), spelling.name());
                    respelledAndExpired++;
                }
            }
        }
        assertTrue(respelledAndExpired > 0, "no other spelling of the expired token reached the expiry check");
        assertTrue(logs.list.isEmpty());
    }

    // ------------------------------------------------------------- the previous key

    @Test
    void aTokenSignedWithThePreviousKeyBehavesAsBeforeInEnforceMode() {
        String token = token(PREVIOUS, "u-10", 60_000);
        TokenTextMode enforce = TokenTextMode.ENFORCE;

        // An ordinary previous key, and the old key in each of its modes.
        assertEquals("u-10", JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, false, LegacyKeyMode.LOG, enforce)
                .get("user"));
        assertEquals("u-10", JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, LegacyKeyMode.ACCEPT, enforce)
                .get("user"));
        assertEquals("u-10", JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, LegacyKeyMode.LOG, enforce)
                .get("user"));
        assertThrows(SignatureException.class,
                () -> JwtService.parseSignedClaims(token, CURRENT, PREVIOUS, true, LegacyKeyMode.REFUSE, enforce));
        // Without the previous key it is signed with a key this service does not hold.
        assertThrows(SignatureException.class, () -> parse(token, enforce));
        // Run out: still reported as run out.
        assertThrows(ExpiredJwtException.class, () -> JwtService.parseSignedClaims(token(PREVIOUS, "u-10", -60_000),
                CURRENT, PREVIOUS, false, LegacyKeyMode.LOG, enforce));
        assertTrue(markerLines().isEmpty());
    }

    @Test
    void anotherSpellingOfATokenSignedWithThePreviousKeyFollowsTheModeToo() {
        String respelled = " " + token(PREVIOUS, "u-11", 60_000);
        assertTrue(TokenSpellings.parserAccepts(respelled, PREVIOUS));

        assertEquals("u-11", JwtService.parseSignedClaims(respelled, CURRENT, PREVIOUS, false, LegacyKeyMode.LOG,
                TokenTextMode.LOG).get("user"));
        assertEquals(List.of(line("log", "-")), markerLines());

        fresh();
        assertThrows(MalformedJwtException.class, () -> JwtService.parseSignedClaims(respelled, CURRENT, PREVIOUS,
                false, LegacyKeyMode.LOG, TokenTextMode.ENFORCE));
        assertEquals(List.of(line("enforce", "-")), markerLines());

        // The old key refused: a bad signature as before, whatever the spelling and the mode.
        fresh();
        for (TokenTextMode mode : TokenTextMode.values()) {
            assertThrows(SignatureException.class,
                    () -> JwtService.parseSignedClaims(respelled, CURRENT, PREVIOUS, true, LegacyKeyMode.REFUSE, mode));
        }
        assertTrue(markerLines().isEmpty());
    }

    // -------------------------------------------------------------------- the line

    @Test
    void theLineIsWrittenOncePerUserInFiveMinutes() {
        String token = token(CURRENT, "u-12", 60_000);
        // One request reads its token several times, and the next request brings the same text.
        for (int i = 0; i < 6; i++) {
            parse(" " + token, TokenTextMode.LOG);
        }
        parse(token + "=", TokenTextMode.LOG);
        assertEquals(1, markerLines().size());

        parse(" " + token(CURRENT, "u-13", 60_000), TokenTextMode.LOG);
        assertEquals(2, markerLines().size());

        // Refused every time, written once.
        fresh();
        for (int i = 0; i < 3; i++) {
            assertThrows(MalformedJwtException.class, () -> parse(" " + token, TokenTextMode.ENFORCE));
        }
        assertEquals(List.of(line("enforce", "-")), markerLines());
    }

    @Test
    void theLineNamesThePathOfTheRequestWithoutItsQuery() {
        String token = token(CURRENT, "u-14", 60_000);
        FakeRequest request = new FakeRequest("GET", "/admin-core-service/v1/something");
        request.queryString = "token=" + token + "&page=2";
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request.proxy()));

        parse(token + "=", TokenTextMode.LOG);

        // The token came in the query string: the line holds the path only.
        assertEquals(List.of(line("log", "/admin-core-service/v1/something")), lines());
    }

    @Test
    void thePathIsWrittenAsTheRequestLogWritesIt() {
        String token = token(CURRENT, "u-15", 60_000);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(
                new FakeRequest("POST", "/x/webhook/v1/provider/t/abc123/incoming").proxy()));

        parse(token + "=", TokenTextMode.LOG);

        assertEquals(List.of(line("log", "/x/webhook/v1/provider/t/[Filtered]/incoming")), lines());

        // Longer than the request log writes: cut, and still one line.
        fresh();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(
                new FakeRequest("GET", "/x/" + "y".repeat(400)).proxy()));
        parse(token + "=", TokenTextMode.LOG);
        assertEquals(List.of(line("log", "/x/" + "y".repeat(147))), lines());
    }

    @Test
    void thePathIsOneBoundedLineOfVisibleCharacters() {
        assertEquals("/a/b", JwtService.loggablePath("/a/b"));
        assertEquals("/a_b_c_d_e_", JwtService.loggablePath("/a b\tc\nd\re\u00e9"));
        assertEquals(150, JwtService.loggablePath("/" + "x".repeat(400)).length());
    }

    // ------------------------------------------------------------------ the switch

    @Test
    void onlyEnforceEnforces() {
        for (String enforce : List.of("enforce", "ENFORCE", "Enforce", "  enforce\n")) {
            assertEquals(TokenTextMode.ENFORCE, TokenTextMode.resolve(enforce), enforce);
        }
        for (String log : List.of("log", "LOG", " log ", "", "  ", "refuse", "enforced", "on", "true", "off")) {
            assertEquals(TokenTextMode.LOG, TokenTextMode.resolve(log), log);
        }
        assertEquals(TokenTextMode.LOG, TokenTextMode.resolve(null));
    }

    @Test
    void theSettingIsReadFromThePropertyWithLogAsItsDefault() throws Exception {
        assertEquals("security.jwt.token-text.mode", JwtService.TOKEN_TEXT_MODE_PROPERTY);
        assertEquals("${security.jwt.token-text.mode:log}",
                JwtService.class.getDeclaredField("tokenTextModeSetting").getAnnotation(Value.class).value());
        // The environment variable an operator sets is found under the property's name.
        assertEquals("enforce", new SystemEnvironmentPropertySource("environment",
                Map.of("SECURITY_JWT_TOKEN_TEXT_MODE", "enforce")).getProperty(JwtService.TOKEN_TEXT_MODE_PROPERTY));
    }

    @Test
    void theBeanAppliesTheSettingWhenItStarts() {
        assertEquals(TokenTextMode.ENFORCE, modeAfterStartWith(Map.of("SECURITY_JWT_TOKEN_TEXT_MODE", " Enforce ")));
        // What the service says at start, so the mode in force can be read from its log.
        assertTrue(lines().contains(startLine("enforce")), lines().toString());

        assertEquals(TokenTextMode.LOG, modeAfterStartWith(Map.of("SECURITY_JWT_TOKEN_TEXT_MODE", "log")));
        assertTrue(lines().contains(startLine("log")), lines().toString());

        assertEquals(TokenTextMode.ENFORCE, modeAfterStartWith(Map.of("security.jwt.token-text.mode", "enforce")));

        // A value that is neither: log, and the service says so.
        logs.list.clear();
        assertEquals(TokenTextMode.LOG, modeAfterStartWith(Map.of("SECURITY_JWT_TOKEN_TEXT_MODE", "strict")));
        assertTrue(lines().contains("security.jwt.token-text.mode=strict is not one of log|enforce; using log."),
                lines().toString());
        assertTrue(lines().contains(startLine("log")), lines().toString());

        // Nothing set: log.
        assertEquals(TokenTextMode.LOG, modeAfterStartWith(Map.of()));
    }

    private static String startLine(String mode) {
        return "Token text: security.jwt.token-text.mode=" + mode + " on service=unknown.";
    }

    /** Starts the bean in a context of its own whose environment holds only {@code settings}. */
    private static TokenTextMode modeAfterStartWith(Map<String, Object> settings) {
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
        JwtService.tokenTextMode = null;
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(onlyThese);
            context.register(JwtService.class);
            context.refresh();
            return JwtService.tokenTextMode;
        }
    }
}
