package vacademy.io.community_service.feature.session.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.RefreshTokenRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.community_service.config.Callers;
import vacademy.io.community_service.feature.session.manager.LiveSessionService;
import vacademy.io.community_service.feature.session.manager.PresenterKeyService;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Presenter calls on a session without a key, by a caller who shows with {@code ?token=} who they are.
 * {@code security.jwt.token-kind.mode} decides about a token that is not an access token: log accepts it for what
 * it says and writes TOKEN_KIND_NOT_ACCESS, enforce answers as for a text that is not a token. The deck of
 * session-1 belongs to institute-1, that of session-2 to no institute.
 */
class AdminSessionControllerTokenKindTest {

    private static final String SUBJECT = "amy";
    private static final String OF_INSTITUTE = "session-1";
    private static final String WITHOUT_INSTITUTE = "session-2";
    private static final String ANONYMOUS = "PRESENTER_KEY_WOULD_REFUSE reason=unkeyed_anonymous";
    private static final String NOT_STAFF = "PRESENTER_KEY_WOULD_REFUSE reason=unkeyed_not_institute_staff";

    private final Logger tokens = (Logger) LoggerFactory.getLogger(JwtService.class);
    private final Logger presenters = (Logger) LoggerFactory.getLogger(AdminSessionController.class);
    private final Level tokensBefore = tokens.getLevel();
    private final Level presentersBefore = presenters.getLevel();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private final LiveSessionService sessions = mock(LiveSessionService.class);
    private final ScheduledExecutorService heartbeats = Executors.newSingleThreadScheduledExecutor();
    private final AdminSessionController controller = new AdminSessionController();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

    // The line is written once an hour for a user, so every test has a user of its own.
    private final User user = User.builder().id(UUID.randomUUID().toString()).username(SUBJECT).build();

    @BeforeEach
    void setUp() {
        controller.liveSessionService = sessions;
        when(sessions.getSessionInstituteId(OF_INSTITUTE)).thenReturn("institute-1");
        // It holds no key, so every session here is one without.
        controller.presenterKeyService = new PresenterKeyService();
        ReflectionTestUtils.setField(controller, "sseHeartbeatScheduler", heartbeats);
        // Set here: a test that starts the whole service may have changed them for this process.
        tokens.setLevel(Level.INFO);
        presenters.setLevel(Level.INFO);
        logs.start();
        tokens.addAppender(logs);
        presenters.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        tokens.detachAppender(logs);
        presenters.detachAppender(logs);
        tokens.setLevel(tokensBefore);
        presenters.setLevel(presentersBefore);
        heartbeats.shutdownNow();
        Callers.signOut();
        start(null);
    }

    /** Starts the library's token service with this setting, as this service does when it starts. */
    private void start(String mode) {
        Map<String, Object> settings = new HashMap<>(Map.of("security.jwt.allow-ephemeral-key", "true"));
        if (mode != null) {
            settings.put("security.jwt.token-kind.mode", mode);
            settings.put("spring.application.name", "community_service");
        }
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", settings));
            context.register(JwtService.class);
            context.refresh();
        }
        logs.list.clear();
    }

    private String accessToken(String role, String instituteId) {
        Role held = new Role();
        held.setName(role);
        UserRole userRole = new UserRole();
        userRole.setRole(held);
        userRole.setInstituteId(instituteId);
        return new JwtService().generateToken(user, List.of(userRole), null);
    }

    /** A refresh token from the service that issues them, for a login that may go unused this many days. */
    private String refreshToken(int idleDays) {
        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername(SUBJECT)).thenReturn(Optional.of(user));
        RefreshTokenRepository rows = mock(RefreshTokenRepository.class);
        when(rows.save(any(RefreshToken.class))).then(returnsFirstArg());
        RefreshTokenService logins = new RefreshTokenService();
        ReflectionTestUtils.setField(logins, "userRepository", users);
        ReflectionTestUtils.setField(logins, "refreshTokenRepository", rows);
        ReflectionTestUtils.setField(logins, "jwtService", new JwtService());
        ReflectionTestUtils.setField(logins, "idleDays", idleDays);
        return logins.createRefreshToken(SUBJECT, "web").getToken();
    }

    private String refreshToken() {
        return refreshToken(60);
    }

    /** Signed with the platform's key like a sign-up token, which names nobody. */
    private static String signUpToken() {
        return Jwts.builder().setClaims(Map.of("purpose", "sign-up", "email", "amy@example.com"))
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(JwtService.signingKey(), SignatureAlgorithm.HS256).compact();
    }

    private static String stream(String sessionId) {
        return "/community-service/engage/admin/" + sessionId;
    }

    private static String leaderboard(String sessionId) {
        return stream(sessionId) + "/leaderboard";
    }

    private void assertServed(String sessionId, String token) throws Exception {
        clearInvocations(sessions);
        mvc.perform(get(stream(sessionId)).param("token", token)).andExpect(status().isOk())
                .andExpect(request().asyncStarted());
        verify(sessions).setPresenterEmitter(eq(sessionId), any(), eq(true), any());
        mvc.perform(get(leaderboard(sessionId)).param("token", token)).andExpect(status().isOk());
        verify(sessions).computeLeaderboard(sessionId);
    }

    private void assertRefused(String sessionId, String token) throws Exception {
        clearInvocations(sessions);
        for (ResultActions answer : List.of(mvc.perform(get(stream(sessionId)).param("token", token)),
                mvc.perform(get(leaderboard(sessionId)).param("token", token)))) {
            answer.andExpect(status().isForbidden()).andExpect(request().asyncNotStarted())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                    .andExpect(jsonPath("$.message").value("Presenter key required"));
        }
        verify(sessions, never()).setPresenterEmitter(anyString(), any(), eq(true), any());
        verify(sessions, never()).computeLeaderboard(anyString());
    }

    /** What was written for an operator to read, since the last call. */
    private List<String> lines() {
        List<String> lines = logs.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN))
                .map(ILoggingEvent::getFormattedMessage).toList();
        logs.list.clear();
        return lines;
    }

    private String line(String mode) {
        return "TOKEN_KIND_NOT_ACCESS service=community_service kind=refresh user=" + user.getId() + " mode=" + mode;
    }

    @ParameterizedTest
    @ValueSource(strings = {"log", "enforce"})
    void anAccessTokenIsServedInEitherMode(String mode) throws Exception {
        start(mode);
        assertServed(OF_INSTITUTE, accessToken("TEACHER", "institute-1"));
        assertServed(WITHOUT_INSTITUTE, accessToken("TEACHER", "institute-1"));
        assertThat(lines()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"log", "enforce"})
    void anAccessTokenOfACallerWhoIsNotStaffOfTheInstituteIsNotServedInEitherMode(String mode) throws Exception {
        start(mode);
        assertRefused(OF_INSTITUTE, accessToken("STUDENT", "institute-1"));
        assertRefused(OF_INSTITUTE, accessToken("TEACHER", "institute-2"));
        assertThat(lines()).containsExactly(NOT_STAFF, NOT_STAFF, NOT_STAFF, NOT_STAFF);
    }

    @Test
    void inLogModeARefreshTokenIsServedWhereASignedInCallerIsWithOneLineAnHour() throws Exception {
        start("log");
        assertServed(WITHOUT_INSTITUTE, refreshToken());
        assertServed(WITHOUT_INSTITUTE, refreshToken());
        assertThat(lines()).containsExactly(line("log"));
    }

    @Test
    void inEnforceModeARefreshTokenIsAnsweredLikeATextThatIsNotAToken() throws Exception {
        start("enforce");
        assertRefused(WITHOUT_INSTITUTE, "undefined");
        assertThat(lines()).containsExactly(ANONYMOUS, ANONYMOUS);

        assertRefused(WITHOUT_INSTITUTE, refreshToken());
        assertThat(lines()).containsExactly(line("enforce"), ANONYMOUS, ANONYMOUS);
    }

    /** A refresh token holds no role, so it shows nobody to be staff of an institute. */
    @ParameterizedTest
    @ValueSource(strings = {"log", "enforce"})
    void aRefreshTokenIsNotServedForADeckOfAnInstituteInEitherMode(String mode) throws Exception {
        start(mode);
        assertRefused(OF_INSTITUTE, refreshToken());
        assertThat(lines()).containsExactly(line(mode), NOT_STAFF, NOT_STAFF);
    }

    @Test
    void aPlatformSuperAdminIsServedWithAnAccessTokenAndInLogModeWithARefreshToken() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> platform = mockStatic(SuperAdminAuthUtil.class)) {
            platform.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(user.getId())).thenReturn(true);
            for (String mode : List.of("log", "enforce")) {
                start(mode);
                assertServed(OF_INSTITUTE, accessToken("ADMIN", "institute-2"));
                assertServed(WITHOUT_INSTITUTE, accessToken("ADMIN", "institute-2"));
                assertThat(lines()).isEmpty();
            }
            start("log");
            assertServed(OF_INSTITUTE, refreshToken());
            assertThat(lines()).containsExactly(line("log"));
            start("enforce");
            assertRefused(OF_INSTITUTE, refreshToken());
            assertThat(lines()).endsWith(NOT_STAFF, NOT_STAFF);
        }
    }

    @Test
    void theSwitchForSessionsWithoutAKeyDecidesWhetherARefusedCallerIsTurnedAway() throws Exception {
        start("enforce");
        controller.unkeyedMode = "log";
        assertServed(WITHOUT_INSTITUTE, refreshToken());
        assertThat(lines()).containsExactly(line("enforce"), ANONYMOUS, ANONYMOUS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"log", "enforce"})
    void aSignUpTokenIsNotServedInEitherMode(String mode) throws Exception {
        start(mode);
        assertRefused(OF_INSTITUTE, signUpToken());
        assertRefused(WITHOUT_INSTITUTE, signUpToken());
    }

    @ParameterizedTest
    @ValueSource(strings = {"log", "enforce"})
    void aRefreshTokenThatHasRunOutHasTheSameAnswerInEitherMode(String mode) throws Exception {
        start(mode);
        assertRefused(WITHOUT_INSTITUTE, refreshToken(-1));
        assertThat(lines()).containsExactly(ANONYMOUS, ANONYMOUS);
    }
}
