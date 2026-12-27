package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.manager.AdminOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.VimotionAuthManager;
import vacademy.io.auth_service.feature.institute_oauth.service.OAuthClientSecretCipher;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.InMemorySecondStepStore;
import vacademy.io.auth_service.feature.second_step.InMemorySupportSignInStore;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.RefreshTokenService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The real gate, step service and settings on in-memory stores; sign-in managers and the mailer are mocks. */
abstract class SupportSignInTestBase {

    static final String DEV = "dev@example.com";
    static final String REASON = "Fee report shows a wrong total";
    static final SupportSignInService.RequestInfo FROM =
            new SupportSignInService.RequestInfo("192.0.2.7", "TestBrowser/1.0");

    final InMemorySecondStepStore challenges = new InMemorySecondStepStore();
    final InMemorySupportSignInStore store = new InMemorySupportSignInStore();
    final UserRoleRepository roles = mock(UserRoleRepository.class);
    final UserRepository users = mock(UserRepository.class);
    final NotificationService notifications = mock(NotificationService.class);
    final AuthManager authManager = mock(AuthManager.class);
    final LearnerAuthManager learnerAuthManager = mock(LearnerAuthManager.class);
    final VimotionAuthManager vimotionAuthManager = mock(VimotionAuthManager.class);
    final SupportSignInMailer mailer = mock(SupportSignInMailer.class);

    SignInStepGate gate;
    SecondStepFactors factors;
    SignInStepService steps;
    SupportSignInService support;
    Instant now = Instant.now();

    @BeforeEach
    void setUp() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        gate = new SignInStepGate(challenges, roles, "enforce", "", "");
        factors = new SecondStepFactors(challenges, notifications, authManager, new OAuthClientSecretCipher(""),
                InstitutePeople.accessGuardOff());
        steps = new SignInStepService(challenges, gate, factors, users, mock(RefreshTokenService.class), authManager,
                learnerAuthManager, mock(AdminOAuth2Manager.class), mock(LearnerOAuth2Manager.class), vimotionAuthManager);
        when(notifications.verifyOTP(any())).thenReturn(false);
        when(authManager.finishPasswordLogin(any(), any(), anyString())).thenAnswer(inv -> tokens());
        when(learnerAuthManager.finishPasswordLogin(any(), any(), anyString())).thenAnswer(inv -> tokens());
        list(DEV);
        at(now);
    }

    @AfterEach
    void unbind() {
        RequestContextHolder.resetRequestAttributes();
    }

    static JwtResponseDto tokens() {
        return JwtResponseDto.builder().accessToken("access").refreshToken("refresh").build();
    }

    /** Starts over with this list, as a restart would; rows stay. */
    void list(String emails) {
        SupportSignInSettings settings = new SupportSignInSettings(emails, "5", "5");
        gate.support = settings;
        support = new SupportSignInService(challenges, store, settings, steps, gate, mailer);
        support.superAdminIds = () -> "platform-1";
        at(now);
    }

    void at(Instant instant) {
        now = instant;
        Clock clock = Clock.fixed(instant, ZoneOffset.UTC);
        gate.clock = clock;
        factors.clock = clock;
        steps.clock = clock;
        support.clock = clock;
    }

    void later(Duration by) {
        at(now.plus(by));
    }

    User staff(String id) {
        return staff(id, id + "@example.org");
    }

    User staff(String id, String email) {
        User user = new User();
        user.setId(id);
        user.setUsername("name-" + id);
        user.setEmail(email);
        when(roles.findByUser(user)).thenReturn(List.of(SignInStepGateTest.role("ADMIN", "inst-a", "ACTIVE")));
        when(users.findById(id)).thenReturn(Optional.of(user));
        return user;
    }

    String ask(User user, SignInRoute route) {
        return gate.decide(user, route, SignInContext.builder().clientName("ADMIN_PORTAL").instituteId("inst-a")
                .build()).challenge().getChallenge();
    }

    String ask(String id) {
        return ask(staff(id), SignInRoute.ADMIN_PASSWORD);
    }

    Map<String, Object> send(String challenge, String email) {
        return support.send(new SignInStepRequests.SupportSend(challenge, email));
    }

    /** The code the last send made, whether or not anyone was mailed. */
    String lastCode() {
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(mailer, atLeastOnce()).send(any(), any(), code.capture(), any(), any());
        return code.getValue();
    }

    JwtResponseDto verifyCode(String challenge, String code) {
        return support.verify(new SignInStepRequests.SupportVerify(challenge, code, REASON), FROM);
    }

    JwtResponseDto continueWith(String challenge, String pass) {
        return support.continueWithPass(new SignInStepRequests.SupportContinue(challenge, pass, REASON), FROM);
    }

    /** Opens one account with a code; gives the pass value. */
    String openPass(String id) {
        String challenge = ask(id);
        send(challenge, DEV);
        return verifyCode(challenge, lastCode()).getSupportPass().value();
    }

    static SignInStepRefusedException refused(String code, HttpStatus status, Executable call) {
        SignInStepRefusedException e = assertThrows(SignInStepRefusedException.class, call);
        assertEquals("SIGN_IN_STEP_" + code, e.getCode());
        assertEquals(status, e.getStatus());
        return e;
    }

    static String wrong(String right) {
        return right.equals("00000000") ? "00000001" : "00000000";
    }
}
