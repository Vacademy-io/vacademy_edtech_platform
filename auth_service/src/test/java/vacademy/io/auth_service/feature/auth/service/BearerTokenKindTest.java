package vacademy.io.auth_service.feature.auth.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.controller.SessionController;
import vacademy.io.auth_service.feature.panel.service.PanelTokenService;
import vacademy.io.auth_service.feature.selfsignup.service.SelfSignupTokenService;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.filter.JwtAuthFilter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.RefreshTokenRepository;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.util.LoginCutoff;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What each signed token this service issues gives as a bearer while
 * {@code security.jwt.token-kind.mode} is log and while it is enforce: an access token and a panel's
 * token sign in either way, a refresh token only in log mode, a sign-up token never. Reading a
 * sign-up token from a request body and ending a login work in both modes.
 */
class BearerTokenKindTest {

    private static final String SUBJECT = "amy";
    private static final String INSTITUTE = "inst-a";

    private final Logger tokens = (Logger) LoggerFactory.getLogger(JwtService.class);
    private final Level levelBefore = tokens.getLevel();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private final UserRepository users = mock(UserRepository.class);
    private final UserRoleRepository roles = mock(UserRoleRepository.class);
    private final RefreshTokenRepository rows = mock(RefreshTokenRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RefreshTokenService logins = new RefreshTokenService();
    private final LoginCutoffService cutoffs = new LoginCutoffService(jdbc, users, roles, logins,
            new ConcurrentMapCacheManager("authUserDetails"));

    // The line is written once an hour for a user, so every test has a user of its own.
    private final User user = User.builder().id(UUID.randomUUID().toString()).username(SUBJECT)
            .email("amy@example.com").build();
    private final List<UserRole> held = List.of(role("TEACHER", INSTITUTE), role("ADMIN", "inst-b"));
    private final CustomUserDetails account = new CustomUserDetails(user, INSTITUTE, held);
    private int lookups;

    @BeforeEach
    void setUp() {
        when(users.findByUsername(SUBJECT)).thenReturn(Optional.of(user));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(roles.findByUser(user)).thenReturn(held);
        when(rows.save(any(RefreshToken.class))).then(returnsFirstArg());
        ReflectionTestUtils.setField(logins, "userRepository", users);
        ReflectionTestUtils.setField(logins, "refreshTokenRepository", rows);
        ReflectionTestUtils.setField(logins, "jwtService", new JwtService());
        ReflectionTestUtils.setField(logins, "perDevice", true);
        // Set here: a test that starts the whole service may have changed it for this process.
        tokens.setLevel(Level.INFO);
        logs.start();
        tokens.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        tokens.detachAppender(logs);
        tokens.setLevel(levelBefore);
        SecurityContextHolder.clearContext();
        start(null);
    }

    private static UserRole role(String name, String institute) {
        Role role = new Role();
        role.setName(name);
        UserRole held = new UserRole();
        held.setRole(role);
        held.setInstituteId(institute);
        return held;
    }

    /** Starts the library's token service with this setting, as this service does when it starts. */
    private void start(String mode) {
        Map<String, Object> settings = new HashMap<>(Map.of("security.jwt.allow-ephemeral-key", "true"));
        if (mode != null) {
            settings.put("security.jwt.token-kind.mode", mode);
            settings.put("spring.application.name", "auth_service");
        }
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", settings));
            context.register(JwtService.class);
            context.refresh();
        }
        logs.list.clear();
    }

    /** One request with this bearer: how it was answered, who it was signed in as, and why not. */
    private record Answer(int status, int served, Authentication caller, Object reason) {
    }

    private Answer send(String bearer) throws Exception {
        SecurityContextHolder.clearContext();
        UserDetailsService accounts = username -> {
            lookups++;
            if (!username.equals(INSTITUTE + "@" + SUBJECT)) {
                throw new UsernameNotFoundException("no such user");
            }
            return account;
        };
        JwtAuthFilter filter = new JwtAuthFilter();
        ReflectionTestUtils.setField(filter, "userDetailsService", accounts);
        ReflectionTestUtils.setField(filter, "jwtService", new JwtService());
        ReflectionTestUtils.setField(filter, "serviceName", "auth_service");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth-service/v1/anything");
        request.addHeader("Authorization", "Bearer " + bearer);
        request.addHeader("clientId", INSTITUTE);
        MockHttpServletResponse response = new MockHttpServletResponse();
        List<Authentication> served = new ArrayList<>();
        filter.doFilter(request, response,
                (passed, out) -> served.add(SecurityContextHolder.getContext().getAuthentication()));
        return new Answer(response.getStatus(), served.size(), served.isEmpty() ? null : served.get(0),
                request.getAttribute(JwtAuthFilter.AUTH_FAILURE_REASON));
    }

    private void assertSignsIn(String bearer) throws Exception {
        Answer answer = send(bearer);
        assertEquals(200, answer.status());
        assertEquals(1, answer.served());
        assertNotNull(answer.caller());
        assertSame(account, answer.caller().getPrincipal());
        assertNull(answer.reason());
        assertEquals(1, lookups);
        lookups = 0;
    }

    private void assertSignsNobodyIn(String bearer) throws Exception {
        Answer answer = send(bearer);
        assertEquals(200, answer.status());
        assertEquals(1, answer.served(), "a route that needs no sign-in still serves the request");
        assertNull(answer.caller());
        assertEquals(JwtAuthFilter.TOKEN_INVALID, answer.reason());
        assertEquals(0, lookups);
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("TOKEN_KIND_NOT_ACCESS")).toList();
    }

    private static String line(String kind, String user, String mode) {
        return "TOKEN_KIND_NOT_ACCESS service=auth_service kind=" + kind + " user=" + user + " mode=" + mode;
    }

    @Test
    void anAccessTokenAndAPanelsTokenSignInInEitherMode() throws Exception {
        PanelTokenService panels = new PanelTokenService(roles, mock(UserPermissionRepository.class));
        String panel = panels.mint(user, INSTITUTE, "panel-session-1");
        assertEquals("panel-session-1", JwtService.parseSignedClaims(panel).get("pnl"));
        // A panel at an institute where the person holds no role.
        String elsewhere = panels.mint(user, "inst-c", "panel-session-2");
        JwtService jwt = new JwtService();
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            assertSignsIn(jwt.generateToken(user, held, List.of(), "s0123456789abcde"));
            assertSignsIn(jwt.generateLearnerPortalToken(user, List.of(), null));
            assertSignsIn(panel);
            assertSignsIn(elsewhere);
            assertEquals(List.of(), lines());
        }
    }

    @Test
    void afterALogOutTheRefreshTokenOfThatLoginSignsNobodyInWhenEnforced() throws Exception {
        RefreshToken login = logins.createRefreshToken(SUBJECT, "web");
        when(rows.findAllByUserInfo(user)).thenReturn(List.of(login));
        String access = new JwtService().generateToken(user, held, List.of(), login.getLoginKey());
        start("log");
        assertSignsIn(access);
        assertSignsIn(login.getToken());
        assertEquals(List.of(line("refresh", user.getId(), "log")), lines());

        cutoffs.logOut(access);

        verify(rows).delete(login);
        ArgumentCaptor<Object> key = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(contains("INSERT INTO user_ended_login"), eq(user.getId()), key.capture(),
                eq(LoginCutoffService.LOGGED_OUT), any());
        assertEquals(login.getLoginKey(), key.getValue());
        account.setEndedLogins(List.of(String.valueOf(key.getValue())));

        // Log mode: only the access token is known to belong to the login.
        assertEquals(460, send(access).status());
        lookups = 0;
        assertSignsIn(login.getToken());

        start("enforce");
        assertEquals(460, send(access).status());
        lookups = 0;
        assertSignsNobodyIn(login.getToken());
    }

    @Test
    void aSignUpTokenIsForTheRequestBodyOnly() throws Exception {
        SelfSignupTokenService selfSignup = new SelfSignupTokenService();
        VimotionSignupTokenService phoneSignup = new VimotionSignupTokenService();
        String forEmail = selfSignup.issue("amy@example.com", SelfSignupTokenService.METHOD_EMAIL_OTP, "Amy", "", "");
        String forPhone = phoneSignup.issue("15550100", "amy@example.com", "invite-1");
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            assertNull(send(forEmail).caller());
            assertNull(send(forPhone).caller());
            // In the body of the request that ends the sign-up it is read in either mode.
            assertEquals("amy@example.com", selfSignup.verify(forEmail).get("email"));
            assertEquals("15550100", phoneSignup.verify(forPhone, "15550100").get("phone_number"));
        }
        assertEquals(2, lookups, "looked up in log mode only");
        lookups = 0;
        assertSignsNobodyIn(forEmail);
        assertSignsNobodyIn(forPhone);
    }

    @Test
    void endingALoginReadsEveryTokenInEitherMode() {
        int ended = 0;
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            RefreshToken login = logins.createRefreshToken(SUBJECT, "web");
            String access = new JwtService().generateToken(user, held, List.of(), login.getLoginKey());
            for (String token : List.of(access, login.getToken())) {
                cutoffs.logOut(token);
                verify(jdbc).update(contains("INSERT INTO user_ended_login"), eq(user.getId()),
                        eq(LoginCutoff.key(token)), eq(LoginCutoffService.LOGGED_OUT), any());
                ended++;
            }
            assertTrue(lines().isEmpty());
        }
        assertEquals(4, ended);
    }

    @Test
    void theLogOutRouteEndsTheLoginOfEitherTokenInEitherMode() {
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            RefreshToken login = logins.createRefreshToken(SUBJECT, "web");
            for (String token : List.of(new JwtService().generateToken(user, held, List.of(), login.getLoginKey()),
                    login.getToken())) {
                UserSessionService sessions = mock(UserSessionService.class);
                SessionController route = new SessionController();
                ReflectionTestUtils.setField(route, "userSessionService", sessions);
                MockHttpServletRequest request = new MockHttpServletRequest();
                request.addHeader("Authorization", "Bearer " + token);

                assertEquals("Session terminated.", route.logoutCurrentSession(request).getBody());

                verify(sessions).terminateSessionByToken(token, user.getId());
            }
            assertTrue(lines().isEmpty());
        }
    }
}
