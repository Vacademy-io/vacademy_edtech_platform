package vacademy.io.notification_service.features.announcements.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.RefreshTokenRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.notification_service.features.announcements.exception.NotificationGlobalExceptionHandler;
import vacademy.io.notification_service.features.announcements.service.AnnouncementEventService;
import vacademy.io.notification_service.features.announcements.service.SSEConnectionManager;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A stream opened with {@code ?token=}: with an access token always, with a refresh token while
 * {@code security.jwt.token-kind.mode} is log. When it is enforce a refresh token is answered like a
 * text that is not a token.
 */
class SSEControllerTokenKindTest {

    private static final String SUBJECT = "amy";
    private static final String INSTITUTE = "inst-1";
    private static final List<String> STREAMS = List.of("/notification-service/v1/sse/stream/%s",
            "/notification-service/v1/sse/stream/%s/mode/TASKS");

    private final Logger tokens = (Logger) LoggerFactory.getLogger(JwtService.class);
    private final Logger streams = (Logger) LoggerFactory.getLogger(SSEController.class);
    private final Level tokensBefore = tokens.getLevel();
    private final Level streamsBefore = streams.getLevel();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private final SSEConnectionManager connections = mock(SSEConnectionManager.class);
    private final SSEController controller = new SSEController(connections, mock(AnnouncementEventService.class));
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new NotificationGlobalExceptionHandler()).build();

    // The line is written once an hour for a user, so every test has a user of its own.
    private final User user = User.builder().id(UUID.randomUUID().toString()).username(SUBJECT).build();

    @BeforeEach
    void capture() {
        when(connections.createConnection(anyString(), anyString())).thenAnswer(open -> new SseEmitter());
        clearInvocations(connections);
        // Set here: a test that starts the whole service may have changed them for this process.
        tokens.setLevel(Level.INFO);
        streams.setLevel(Level.INFO);
        logs.start();
        tokens.addAppender(logs);
        streams.addAppender(logs);
    }

    @AfterEach
    void release() {
        tokens.detachAppender(logs);
        streams.detachAppender(logs);
        tokens.setLevel(tokensBefore);
        streams.setLevel(streamsBefore);
        SecurityContextHolder.clearContext();
        start(null);
    }

    /** Starts the library's token service with this setting, as this service does when it starts. */
    private void start(String mode) {
        Map<String, Object> settings = new HashMap<>(Map.of("security.jwt.allow-ephemeral-key", "true"));
        if (mode != null) {
            settings.put("security.jwt.token-kind.mode", mode);
            settings.put("spring.application.name", "notification_service");
        }
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", settings));
            context.register(JwtService.class);
            context.refresh();
        }
        logs.list.clear();
    }

    private String accessToken() {
        return new JwtService().generateToken(user, List.of(), null);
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

    private ResultActions open(String stream, String userId, String token) throws Exception {
        return mvc.perform(get(stream.formatted(userId)).param("instituteId", INSTITUTE).param("token", token)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON));
    }

    private void assertOpens(String stream, String token) throws Exception {
        open(stream, user.getId(), token).andExpect(status().isOk()).andExpect(request().asyncStarted());
        verify(connections).createConnection(user.getId(), INSTITUTE);
        clearInvocations(connections);
    }

    private void assertRefused(ResultActions answer, int status, String message) throws Exception {
        answer.andExpect(status().is(status)).andExpect(request().asyncNotStarted())
                .andExpect(jsonPath("$.message").value(message));
        verifyNoInteractions(connections);
    }

    /** What was written for an operator to read about tokens and refused streams. */
    private List<String> lines() {
        return logs.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN))
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    private String line(String mode) {
        return "TOKEN_KIND_NOT_ACCESS service=notification_service kind=refresh user=" + user.getId() + " mode=" + mode;
    }

    @Test
    void anAccessTokenOpensTheUsersStreamInEitherMode() throws Exception {
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            for (String stream : STREAMS) {
                assertOpens(stream, accessToken());
            }
            assertThat(lines()).isEmpty();
        }
    }

    @Test
    void inLogModeARefreshTokenOpensTheStream() throws Exception {
        start("log");
        for (String stream : STREAMS) {
            assertOpens(stream, refreshToken());
        }
    }

    @Test
    void inLogModeARefreshTokenWritesOneLineAnHour() throws Exception {
        start("log");
        for (String stream : STREAMS) {
            assertOpens(stream, refreshToken());
        }
        assertThat(lines()).containsExactly(line("log"));
    }

    @Test
    void inEnforceModeARefreshTokenIsAnsweredLikeATextThatIsNotAToken() throws Exception {
        start("enforce");
        for (String stream : STREAMS) {
            assertRefused(open(stream, user.getId(), "undefined"), 401, "TOKEN_REQUIRED");
            assertRefused(open(stream, user.getId(), refreshToken()), 401, "TOKEN_REQUIRED");
        }
        assertThat(lines()).containsOnlyOnce(line("enforce")).filteredOn(line -> !line.equals(line("enforce")))
                .contains("SSE_STREAM_WOULD_REFUSE route=stream reason=invalid_token",
                        "SSE_STREAM_WOULD_REFUSE route=stream/mode reason=invalid_token");
    }

    @Test
    void theStreamsOwnSwitchDecidesWhetherARefusedCallerIsTurnedAway() throws Exception {
        start("enforce");
        controller.sseStreamMode = "log";
        assertOpens(STREAMS.get(0), refreshToken());
        assertThat(lines()).containsExactly(line("enforce"),
                "SSE_STREAM_WOULD_REFUSE route=stream reason=invalid_token");
    }

    @Test
    void theStreamOfAnotherUserStaysClosedInEitherMode() throws Exception {
        for (String stream : STREAMS) {
            start("log");
            assertRefused(open(stream, "another-user", accessToken()), 403, "STREAM_NOT_YOURS");
            assertRefused(open(stream, "another-user", refreshToken()), 403, "STREAM_NOT_YOURS");
            start("enforce");
            assertRefused(open(stream, "another-user", accessToken()), 403, "STREAM_NOT_YOURS");
            assertRefused(open(stream, "another-user", refreshToken()), 401, "TOKEN_REQUIRED");
        }
    }

    @Test
    void aRefreshTokenThatHasRunOutHasTheSameAnswerInEitherMode() throws Exception {
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            assertRefused(open(STREAMS.get(0), user.getId(), refreshToken(-1)), 401, "TOKEN_REQUIRED");
            assertThat(lines()).contains("SSE_STREAM_WOULD_REFUSE route=stream reason=expired_token")
                    .noneMatch(line -> line.startsWith("TOKEN_KIND_NOT_ACCESS"));
        }
    }

    @Test
    void aSignUpTokenOpensNoStreamInEitherMode() throws Exception {
        for (String mode : List.of("log", "enforce")) {
            start(mode);
            for (String stream : STREAMS) {
                assertRefused(open(stream, user.getId(), signUpToken()), 401, "TOKEN_REQUIRED");
            }
        }
    }

    @Test
    void aRequestThatIsSignedInDoesNotNeedTheToken() throws Exception {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUsername(SUBJECT);
        dto.setUserId(user.getId());
        CustomUserDetails signedIn = new CustomUserDetails(dto);
        start("enforce");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(signedIn, null, signedIn.getAuthorities()));
        for (String stream : STREAMS) {
            assertOpens(stream, refreshToken());
        }
        assertThat(lines()).isEmpty();
    }
}
