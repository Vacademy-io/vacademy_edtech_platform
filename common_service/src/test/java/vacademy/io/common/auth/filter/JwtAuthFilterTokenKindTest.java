package vacademy.io.common.auth.filter;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import vacademy.io.common.auth.config.JsonAuthEntryPoint;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.IssuedTokens;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.TokenKindModes;
import vacademy.io.common.auth.service.UserActivityTrackingService;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.auth.util.LoginCutoff;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who a request is made by when its bearer is a token of this platform that is not an access
 * token, such as a refresh token: while {@code security.jwt.token-kind.mode} is log its user, with
 * one TOKEN_KIND_NOT_ACCESS line an hour; when it is enforce nobody, with the answer of a login
 * that was ended. An access token signs in either way.
 */
class JwtAuthFilterTokenKindTest {

    private static final String SUBJECT = "someone@example.com";
    private static final String PATH = "/admin-core-service/v1/something";
    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_KEY = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final User USER = IssuedTokens.user("u-1", SUBJECT);
    private static final List<UserRole> ROLES = List.of(IssuedTokens.role(INSTITUTE, "TEACHER", "ACTIVE"));

    private final Logger logger = (Logger) LoggerFactory.getLogger("vacademy.io.common.auth");
    private final Level levelBefore = logger.getLevel();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final AtomicInteger lookups = new AtomicInteger();
    private final List<String> stored = new ArrayList<>();
    /** What the lookup finds for the subject of these tokens. */
    private CustomUserDetails account = account();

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
        SecurityContextHolder.clearContext();
        TokenKindModes.reset();
    }

    private static CustomUserDetails account() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUsername(SUBJECT);
        dto.setUserId("u-1");
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }

    private static String accessToken(String login) {
        return new JwtService().generateToken(USER, ROLES, List.of("CREATE"), login);
    }

    private static String refreshToken() {
        return IssuedTokens.refreshTokens(USER, true).createRefreshToken(SUBJECT, "web").getToken();
    }

    private static String signed(String key, SignatureAlgorithm algorithm, String subject, Map<String, Object> claims) {
        long now = System.currentTimeMillis();
        return Jwts.builder().setClaims(claims).setSubject(subject).setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key)), algorithm).compact();
    }

    /** One request and what became of it. */
    private static final class Call {
        final FakeRequest request;
        final FakeResponse response = new FakeResponse();
        int served;
        /** Who the request was signed in as when it was served. */
        Authentication caller;

        Call(String bearer) {
            this("GET", INSTITUTE, bearer);
        }

        Call(String method, String institute, String bearer) {
            request = new FakeRequest(method, PATH).header("Authorization", "Bearer " + bearer);
            if (institute != null) {
                request.header("clientId", institute);
            }
        }

        Object reason() {
            return request.attributes.get(JwtAuthFilter.AUTH_FAILURE_REASON);
        }

        /** The body a route that needs a sign-in answers with, when the request was not signed in. */
        String refusal() throws Exception {
            FakeResponse refused = new FakeResponse();
            HttpServletResponse out = refused.proxy();
            new JsonAuthEntryPoint().commence(request.proxy(), out, null);
            out.getWriter().flush();
            assertEquals(403, refused.status);
            return refused.bodyText();
        }
    }

    /** Sends one request with this bearer, to a service that holds no session yet for it. */
    private Call send(String bearer) throws Exception {
        SecurityContextHolder.clearContext();
        Call call = new Call(bearer);
        pass(call);
        return call;
    }

    private void pass(Call call) throws Exception {
        HttpServletResponse out = call.response.proxy();
        filter().doFilterInternal(call.request.proxy(), out, new RecordingChain(served -> {
            call.served++;
            call.caller = SecurityContextHolder.getContext().getAuthentication();
        }));
        out.getWriter().flush();
    }

    private JwtAuthFilter filter() throws Exception {
        JwtAuthFilter filter = new JwtAuthFilter();
        filter.userDetailsService = username -> {
            lookups.incrementAndGet();
            if (!username.equals(INSTITUTE + "@" + SUBJECT)) {
                throw new UsernameNotFoundException("no such user");
            }
            return account;
        };
        set(filter, "jwtService", new JwtService());
        set(filter, "userService", new UserService() {
            @Override
            public void updateLastLoginTimeForUser(String userId) {
                stored.add("sign-in time of " + userId);
            }
        });
        set(filter, "userActivityTrackingService", new UserActivityTrackingService() {
            @Override
            public void logUserActivity(String userId, String instituteId, String serviceName, String endpoint,
                    String actionType, String sessionId, String ipAddress, String userAgent, Integer responseStatus,
                    Long responseTimeMs) {
                stored.add("activity of " + userId);
            }

            @Override
            public void createOrUpdateSession(String userId, String instituteId, String sessionToken,
                    String ipAddress, String userAgent) {
                stored.add("session " + sessionToken + " of " + userId);
            }
        });
        return filter;
    }

    private static void set(JwtAuthFilter filter, String name, Object value) throws Exception {
        Field field = JwtAuthFilter.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(filter, value);
    }

    private void assertSignedIn(Call call, String token, String name) {
        assertEquals(1, call.served, name);
        assertNotNull(call.caller, name);
        assertSame(account, call.caller.getPrincipal(), name);
        assertEquals("[TEACHER]", call.caller.getAuthorities().toString(), name);
        assertSame(account, call.request.attributes.get("user"), name);
        assertEquals("u-1", call.request.attributes.get(SuperAdminAuthUtil.JWT_USER_ID_ATTRIBUTE), name);
        assertNull(call.reason(), name);
        assertEquals(200, call.response.status, name);
        assertEquals("", call.response.bodyText(), name);
        assertEquals(1, lookups.getAndSet(0), name);
        assertEquals(List.of("sign-in time of u-1", "activity of u-1",
                "session jwt_session_" + LoginCutoff.key(token) + " of u-1"), stored, name);
        stored.clear();
    }

    private void assertNotSignedIn(Call call, String name) {
        assertNotSignedIn(call, JwtAuthFilter.TOKEN_INVALID, name);
    }

    private void assertNotSignedIn(Call call, String reason, String name) {
        assertEquals(1, call.served, name + ": a route that needs no sign-in still serves the request");
        assertNull(call.caller, name);
        assertNull(SecurityContextHolder.getContext().getAuthentication(), name);
        assertNull(call.request.attributes.get("user"), name);
        assertNull(call.request.attributes.get(SuperAdminAuthUtil.JWT_USER_ID_ATTRIBUTE), name);
        assertEquals(reason, call.reason(), name);
        // The filter itself answered nothing.
        assertEquals(200, call.response.status, name);
        assertEquals("", call.response.bodyText(), name);
        assertEquals(List.of(), stored, name);
    }

    /** What was written for an operator to read: everything from INFO up. */
    private List<String> lines() {
        return logs.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.INFO))
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String service, String kind, String user, String mode) {
        return "TOKEN_KIND_NOT_ACCESS service=" + service + " kind=" + kind + " user=" + user + " mode=" + mode;
    }

    private static String line(String kind, String user, String mode) {
        return line("unknown", kind, user, mode);
    }

    // ------------------------------------------------------------------------ access tokens

    @Test
    void anAccessTokenSignsInInEitherModeAndWritesNothing() throws Exception {
        JwtService jwt = new JwtService();
        Map<String, String> tokens = new HashMap<>();
        tokens.put("with roles", accessToken(null));
        tokens.put("of a login with a key", accessToken("s0123456789abcde"));
        tokens.put("without a role", jwt.generateToken(USER, List.of(), null));
        tokens.put("with roles that were taken away", jwt.generateToken(USER,
                List.of(IssuedTokens.role(INSTITUTE, "ADMIN", "DISABLED")), List.of(), 7));
        tokens.put("of the learner portal", jwt.generateLearnerPortalToken(USER, ROLES, null, "s0123456789abcde"));
        for (String mode : new String[] { null, "log", "enforce" }) {
            TokenKindModes.use(mode);
            for (Map.Entry<String, String> token : tokens.entrySet()) {
                assertSignedIn(send(token.getValue()), token.getValue(), token.getKey() + ", " + mode);
            }
        }
        assertEquals(List.of(), lines());
    }

    // ----------------------------------------------------------------------- refresh tokens

    @Test
    void inLogModeARefreshTokenSignsIn() throws Exception {
        for (String mode : new String[] { null, "log" }) {
            TokenKindModes.use(mode);
            String token = refreshToken();
            assertSignedIn(send(token), token, "mode " + mode);
        }
    }

    @Test
    void inLogModeARefreshTokenWritesOneLineAnHour() throws Exception {
        for (int i = 0; i < 5; i++) {
            String token = refreshToken();
            assertSignedIn(send(token), token, "request " + i);
        }
        assertEquals(List.of(line("refresh", "u-1", "log")), lines());
    }

    @Test
    void inEnforceModeARefreshTokenSignsNobodyInAndNoAccountIsLookedUp() throws Exception {
        TokenKindModes.use("enforce");
        for (int i = 0; i < 5; i++) {
            assertNotSignedIn(send(refreshToken()), "request " + i);
        }
        assertEquals(0, lookups.get());
        assertEquals(List.of(line("refresh", "u-1", "enforce")), lines());

        // The access token of the same account, in the same service.
        String token = accessToken(null);
        assertSignedIn(send(token), token, "access token");
    }

    @Test
    void inEnforceModeTheRestOfTheRequestMakesNoDifference() throws Exception {
        TokenKindModes.use("enforce");
        String refresh = refreshToken();
        String access = accessToken(null);
        for (String method : List.of("GET", "POST", "PUT", "DELETE")) {
            for (String institute : new String[] { INSTITUTE, "inst-2", "", null }) {
                String name = method + ", institute " + institute;
                Call refused = new Call(method, institute, refresh);
                pass(refused);
                assertNotSignedIn(refused, name);
                assertEquals(0, lookups.get(), name);

                // The account of an access token is looked up; it is found in one institute only.
                Call asked = new Call(method, institute, access);
                pass(asked);
                assertEquals(1, lookups.getAndSet(0), name);
                assertEquals(INSTITUTE.equals(institute), asked.caller != null, name);
                SecurityContextHolder.clearContext();
                stored.clear();
            }
        }
    }

    @Test
    void inEnforceModeTheAnswerIsThatOfALoginThatWasEnded() throws Exception {
        // A password change ten minutes from now has ended every login there is.
        account.setLoginCutoff(System.currentTimeMillis() + 600_000, null);
        Call ended = send(accessToken(null));
        assertNotSignedIn(ended, "a login that was ended");
        assertEquals(1, lookups.getAndSet(0));
        String refusal = ended.refusal();
        assertTrue(refusal.contains("\"error\":\"TOKEN_INVALID\""), refusal);

        account = account();
        TokenKindModes.use("enforce");
        Call refresh = send(refreshToken());
        assertNotSignedIn(refresh, "a refresh token");
        assertEquals(0, lookups.get());
        assertEquals(refusal, refresh.refusal());
        assertEquals(ended.request.attributes.keySet(), refresh.request.attributes.keySet());
        assertEquals(ended.response.headers, refresh.response.headers);
    }

    @Test
    void whatTheRouteThrowsIsPassedOnAsItIs() throws Exception {
        // The request goes on once, outside the part that reads the token.
        IllegalStateException fromTheRoute = new IllegalStateException("from the route");
        for (String mode : new String[] { "log", "enforce" }) {
            TokenKindModes.use(mode);
            SecurityContextHolder.clearContext();
            AtomicInteger served = new AtomicInteger();
            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> filter().doFilterInternal(new Call(refreshToken()).request.proxy(), new FakeResponse().proxy(),
                            new RecordingChain(request -> {
                                served.incrementAndGet();
                                throw fromTheRoute;
                            })), mode);
            assertSame(fromTheRoute, thrown, mode);
            assertEquals(1, served.get(), mode);
        }
    }

    @Test
    void afterALogOutTheRefreshTokenOfThatLoginIsNotAcceptedInEnforceMode() throws Exception {
        RefreshToken login = IssuedTokens.refreshTokens(USER, true).createRefreshToken(SUBJECT, "web");
        String access = accessToken(login.getLoginKey());
        assertSignedIn(send(access), access, "before the log-out");

        // "Log out" ends the login by the key its access token carries. The refresh token has no key.
        account.setEndedLogins(List.of(LoginCutoff.key(access)));
        assertEquals(login.getLoginKey(), LoginCutoff.key(access));

        for (String mode : new String[] { "log", "enforce" }) {
            TokenKindModes.use(mode);
            Call loggedOut = send(access);
            assertEquals(460, loggedOut.response.status, mode);
            assertEquals(0, loggedOut.served, mode);
            assertEquals(List.of(), stored, mode);
            lookups.set(0);
        }

        TokenKindModes.use("log");
        assertSignedIn(send(login.getToken()), login.getToken(), "log mode");

        TokenKindModes.use("enforce");
        Call refused = send(login.getToken());
        assertNotSignedIn(refused, "enforce mode");
        assertTrue(refused.refusal().contains("\"error\":\"TOKEN_INVALID\""));
    }

    // ------------------------------------------------------------------------- other tokens

    @Test
    void aTokenThatNamesNoUserIsNotAcceptedInEnforceModeEither() throws Exception {
        String signUp = signed(JwtService.secretKey, SignatureAlgorithm.HS256, null,
                Map.of("purpose", "sign-up", "email", SUBJECT));

        // It has no subject, so in log mode the lookup finds nobody.
        Call logged = send(signUp);
        assertEquals(1, logged.served);
        assertNull(logged.caller);
        assertTrue(String.valueOf(logged.reason()).startsWith("Token subject could not be matched"));
        assertEquals(1, lookups.getAndSet(0));

        TokenKindModes.use("enforce");
        assertNotSignedIn(send(signUp), "enforce");
        assertEquals(0, lookups.get());

        List<String> marked = lines().stream().filter(line -> line.startsWith("TOKEN_KIND_NOT_ACCESS")).toList();
        assertEquals(List.of(line("other", "-", "log"), line("other", "-", "enforce")), marked);
    }

    @Test
    void aTokenThatHasRunOutHasTheSameAnswerInEitherMode() throws Exception {
        String refresh = IssuedTokens.refreshTokensThatHaveRunOut(USER).createRefreshToken(SUBJECT, "web").getToken();
        String access = new JwtService().generateToken(USER, ROLES, List.of(), -1);
        for (String mode : new String[] { "log", "enforce" }) {
            TokenKindModes.use(mode);
            for (String token : List.of(refresh, access)) {
                Call call = new Call(token);
                VacademyException thrown = assertThrows(VacademyException.class, () -> pass(call), mode);
                assertEquals("Expired Token", thrown.getMessage(), mode);
                assertEquals(510, thrown.getStatus().value(), mode);
                assertEquals(0, call.served, mode);
                assertNull(call.reason(), mode);
            }
        }
        assertEquals(0, lookups.get());
        assertEquals(List.of(), lines());
    }

    @Test
    void aTokenOfAnotherIssuerIsPassedOverInSilence() throws Exception {
        String anotherKey = signed(OTHER_KEY, SignatureAlgorithm.HS256, SUBJECT, Map.of("user", "u-1"));
        // As a meeting server signs its own: a longer key and HS512.
        String anotherAlgorithm = signed(OTHER_KEY + OTHER_KEY, SignatureAlgorithm.HS512, SUBJECT, Map.of("meeting", "m-1"));
        for (String mode : new String[] { "log", "enforce" }) {
            TokenKindModes.use(mode);
            assertNotSignedIn(send(anotherKey), "another key, " + mode);
            assertNotSignedIn(send(anotherAlgorithm), null, "another algorithm, " + mode);
            assertNotSignedIn(send("undefined"), "not a token, " + mode);
        }
        assertEquals(0, lookups.get());
        assertEquals(List.of(), lines());
    }

    @Test
    void aRequestThatIsSignedInAlreadyIsNotLookedAt() throws Exception {
        Authentication already = new UsernamePasswordAuthenticationToken("a key of the institute", null, List.of());
        for (String mode : new String[] { "log", "enforce" }) {
            TokenKindModes.use(mode);
            SecurityContextHolder.getContext().setAuthentication(already);
            Call call = new Call(refreshToken());
            pass(call);
            assertEquals(1, call.served, mode);
            assertSame(already, call.caller, mode);
            assertNull(call.reason(), mode);
        }
        assertEquals(0, lookups.get());
        assertEquals(List.of(), lines());
    }

    @Test
    void aRequestWithoutABearerIsServedInEitherMode() throws Exception {
        for (String mode : new String[] { "log", "enforce" }) {
            TokenKindModes.use(mode);
            Call call = new Call("");
            call.request.headers.remove("Authorization");
            pass(call);
            assertEquals(1, call.served, mode);
            assertNull(call.caller, mode);
            assertNull(call.reason(), mode);
        }
        assertEquals(List.of(), lines());
    }
}
