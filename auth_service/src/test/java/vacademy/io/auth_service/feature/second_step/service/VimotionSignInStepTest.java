package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.VimotionLoginRequest;
import vacademy.io.auth_service.feature.auth.manager.AdminOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.VimotionAuthManager;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter;
import vacademy.io.auth_service.feature.institute_oauth.service.OAuthClientSecretCipher;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.InMemorySecondStepStore;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The Vimotion password sign-in with the real gate and the real step service, start to finish. */
@ExtendWith({ MockitoExtension.class, OutputCaptureExtension.class })
@MockitoSettings(strictness = Strictness.LENIENT)
class VimotionSignInStepTest {

    static final String RIGHT = "246810";
    static final Instant START = Instant.parse("2030-01-31T18:30:00Z");

    @Mock UserRepository users;
    @Mock RefreshTokenService refreshTokens;
    @Mock AuthService authService;
    @Mock LoginAttemptLimiter limiter;
    @Mock NotificationService notifications;
    @InjectMocks VimotionAuthManager manager;

    final InMemorySecondStepStore store = new InMemorySecondStepStore();
    final UserRoleRepository roles = mock(UserRoleRepository.class);
    final RefreshToken token = new RefreshToken();
    final JwtResponseDto tokens = JwtResponseDto.builder().accessToken("access").refreshToken("refresh").build();
    MockHttpServletRequest request;
    SignInStepService service;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest();
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(refreshTokens.createRefreshToken(anyString(), any())).thenReturn(token);
        when(refreshTokens.createRefreshToken(anyString(), any(), anyString())).thenReturn(token);
        when(notifications.verifyOTP(any()))
                .thenAnswer(inv -> RIGHT.equals(((EmailOTPRequest) inv.getArgument(0)).getOtp()));
    }

    @AfterEach
    void unbind() {
        RequestContextHolder.resetRequestAttributes();
    }

    private SignInStepGate gate(String mode, String from) {
        SignInStepGate gate = new SignInStepGate(store, roles, mode, from, "");
        ReflectionTestUtils.setField(manager, "signInStepGate", gate);
        SecondStepFactors factors = new SecondStepFactors(store, notifications, mock(AuthManager.class),
                new OAuthClientSecretCipher(Base64.getEncoder().encodeToString(SecondStepCrypto.randomBytes(32))),
                InstitutePeople.accessGuardOff());
        service = new SignInStepService(store, gate, factors, users, refreshTokens, mock(AuthManager.class),
                mock(LearnerAuthManager.class), mock(AdminOAuth2Manager.class), mock(LearnerOAuth2Manager.class),
                manager);
        return gate;
    }

    private User person(String role) {
        UserRole userRole = SignInStepGateTest.role(role, "inst-a", "ACTIVE");
        User user = new User();
        user.setId("person-1");
        user.setUsername("maker");
        user.setEmail("maker@example.com");
        user.setPassword("pw");
        user.setRoles(Set.of(userRole));
        when(users.findFirstByEmailOrderByCreatedAtDesc("maker@example.com")).thenReturn(Optional.of(user));
        when(users.findById("person-1")).thenReturn(Optional.of(user));
        when(roles.findByUser(user)).thenReturn(List.of(userRole));
        when(authService.generateJwtTokenForUser(user, token, List.of(userRole))).thenReturn(tokens);
        return user;
    }

    private JwtResponseDto login() {
        VimotionLoginRequest body = new VimotionLoginRequest();
        body.setEmail("Maker@example.com");
        body.setPassword("pw");
        return manager.login(body);
    }

    @Test
    void askedUnderEnforceWithTheUsualAnswerAndNothingChanged() {
        person("ADMIN");
        gate("enforce", "");
        JsonNode json = new ObjectMapper().valueToTree(login());
        assertThat(json.path("second_step_required").asBoolean()).isTrue();
        assertThat(json.path("challenge").asText()).isNotBlank();
        assertThat(json.path("methods").toString()).isEqualTo("[\"EMAIL\"]");
        assertThat(json.path("email_hint").asText()).isEqualTo("ma***@e***.com");
        assertThat(json.path("expires_in").asInt()).isEqualTo(600);
        assertThat(json.path("accessToken").asText("")).isIn("", "null");
        assertThat(json.path("refreshToken").asText("")).isIn("", "null");
        verifyNoInteractions(refreshTokens, authService);
    }

    @Test
    void inLogModeAskedFromTheDateAndOnlyRecordedBeforeIt(CapturedOutput output) {
        person("ADMIN");
        SignInStepGate gate = gate("log", START.toString());
        gate.clock = Clock.fixed(START.minusSeconds(1), ZoneOffset.UTC);
        assertSame(tokens, login());
        assertThat(output.getAll()).contains("TWO_STEP_WOULD_ASK user=person-1")
                .contains("route=VIMOTION_PASSWORD");
        verify(refreshTokens).createRefreshToken("maker", "VIMOTION-WEB", SecondStepLevel.NOT_ASKED);

        gate.clock = Clock.fixed(START, ZoneOffset.UTC);
        assertEquals(Boolean.TRUE, login().getSecondStepRequired());
    }

    @Test
    void switchedOffSignsInWithoutALevel() {
        person("ADMIN");
        gate("off", "");
        assertSame(tokens, login());
        verify(refreshTokens).createRefreshToken("maker", "VIMOTION-WEB");
    }

    @Test
    void rightCodeGivesTheAnswerASignInGives() {
        User user = person("ADMIN");
        gate("enforce", "");
        String challenge = login().getChallenge();
        service.send(challenge, "EMAIL");
        assertSame(tokens, service.verify(challenge, "EMAIL", RIGHT, false, null));
        InOrder order = inOrder(refreshTokens, authService);
        order.verify(refreshTokens).beforeNewLogin(user);
        order.verify(refreshTokens).createRefreshToken("maker", "VIMOTION-WEB", SecondStepLevel.CODE);
        order.verify(authService).generateJwtTokenForUser(user, token, List.copyOf(user.getRoles()));

        assertEquals(SignInStepRefusedException.INVALID_CHALLENGE, assertThrows(SignInStepRefusedException.class,
                () -> service.verify(challenge, "EMAIL", RIGHT, false, null)).getCode());
    }

    @Test
    void aWrongCodeIsCountedAndGivesNoSession() {
        person("ADMIN");
        gate("enforce", "");
        String challenge = login().getChallenge();
        service.send(challenge, "EMAIL");
        assertEquals(SignInStepRefusedException.WRONG_CODE, assertThrows(SignInStepRefusedException.class,
                () -> service.verify(challenge, "EMAIL", "000000", false, null)).getCode());
        assertEquals(1, store.findChallenge(SecondStepCrypto.sha256Hex(challenge)).orElseThrow().failedAttempts());
        verify(refreshTokens, never()).createRefreshToken(any(), any(), any());
    }

    @Test
    void aClientWithoutTheHeaderIsRefused() {
        person("ADMIN");
        gate("enforce", "");
        request.removeHeader(SignInStepGate.CLIENT_HEADER);
        assertEquals(SignInStepRefusedException.UNSUPPORTED_CLIENT,
                assertThrows(SignInStepRefusedException.class, this::login).getCode());
        verifyNoInteractions(refreshTokens, authService);
    }

    @Test
    void aLearnerOnlyPersonIsNeverAsked() {
        person("STUDENT");
        gate("enforce", "");
        JwtResponseDto answer = login();
        assertSame(tokens, answer);
        assertNull(answer.getChallenge());
    }

    @Test
    void anAccountThatLostItsRolesWhileWaitingIsNotSignedIn() {
        User user = person("ADMIN");
        gate("enforce", "");
        String challenge = login().getChallenge();
        service.send(challenge, "EMAIL");
        user.setRoles(Set.of());
        assertThrows(VacademyException.class, () -> service.verify(challenge, "EMAIL", RIGHT, false, null));
        verifyNoInteractions(authService);
    }
}
