package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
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
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Sending and checking the second step: single use, expiry, limits, and finishing the right sign-in. */
class SignInStepServiceTest {

    static final String RIGHT = "246810";

    final InMemorySecondStepStore store = new InMemorySecondStepStore();
    final UserRoleRepository roles = mock(UserRoleRepository.class);
    final UserRepository users = mock(UserRepository.class);
    final NotificationService notifications = mock(NotificationService.class);
    final AuthManager authManager = mock(AuthManager.class);
    final LearnerAuthManager learnerAuthManager = mock(LearnerAuthManager.class);
    final AdminOAuth2Manager adminOAuth = mock(AdminOAuth2Manager.class);
    final LearnerOAuth2Manager learnerOAuth = mock(LearnerOAuth2Manager.class);
    final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    final OAuthClientSecretCipher cipher = new OAuthClientSecretCipher(
            Base64.getEncoder().encodeToString(SecondStepCrypto.randomBytes(32)));

    SignInStepGate gate;
    SecondStepFactors factors;
    SignInStepService service;
    User staff;
    MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest();
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        gate = new SignInStepGate(store, roles, "enforce", "", "");
        factors = new SecondStepFactors(store, notifications, authManager, cipher, InstitutePeople.accessGuardOff());
        service = new SignInStepService(store, gate, factors, users, refreshTokens, authManager, learnerAuthManager,
                adminOAuth, learnerOAuth, mock(VimotionAuthManager.class));
        staff = new User();
        staff.setId("staff-1");
        staff.setUsername("teacher");
        staff.setEmail("teacher@example.org");
        when(roles.findByUser(staff)).thenReturn(List.of(SignInStepGateTest.role("ADMIN", "inst-a", "ACTIVE")));
        when(users.findById("staff-1")).thenReturn(Optional.of(staff));
        when(notifications.verifyOTP(any())).thenAnswer(inv -> RIGHT.equals(((EmailOTPRequest) inv.getArgument(0)).getOtp()));
        JwtResponseDto tokens = JwtResponseDto.builder().accessToken("access").refreshToken("refresh").build();
        when(authManager.finishPasswordLogin(any(), any(), anyString())).thenReturn(tokens);
        when(learnerAuthManager.finishPasswordLogin(any(), any(), anyString())).thenReturn(tokens);
        when(learnerAuthManager.issueTrustedLoginTokens(any(), any(), anyString())).thenReturn(tokens);
        when(adminOAuth.finishLogin(any(), anyString())).thenReturn(tokens);
        when(learnerOAuth.finishLogin(any(), any(), anyString())).thenReturn(tokens);
    }

    @AfterEach
    void unbind() {
        RequestContextHolder.resetRequestAttributes();
    }

    private String ask(SignInRoute route) {
        return gate.decide(staff, route, SignInContext.builder().clientName("ADMIN").instituteId("inst-a")
                .userType("admin").build()).challenge().getChallenge();
    }

    private String askAndSend(SignInRoute route) {
        String challenge = ask(route);
        service.send(challenge, "EMAIL");
        return challenge;
    }

    private void advance(Duration by) {
        Clock later = Clock.fixed(Instant.now().plus(by), ZoneOffset.UTC);
        service.clock = later;
        factors.clock = later;
        gate.clock = later;
    }

    @Test
    void rightCodeFinishesTheSignInTheChallengeWasMadeFor() {
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        JwtResponseDto answer = service.verify(challenge, "EMAIL", RIGHT, false, null);
        assertEquals("access", answer.getAccessToken());
        assertNull(answer.getDeviceTrust());
        verify(authManager).finishPasswordLogin(eq(staff),
                argThat(ctx -> "inst-a".equals(ctx.getInstituteId())), eq(SecondStepLevel.CODE));
    }

    private long confirmations(String event) {
        return store.audit.stream().filter(a -> a[3].equals(event)).count();
    }

    @Test
    void passingWithAnEmailCodeConfirmsTheAddressOnce() {
        service.verify(askAndSendAfterGap(SignInRoute.ADMIN_PASSWORD), "EMAIL", RIGHT, false, null);
        assertEquals(1, confirmations("EMAIL_CONFIRMED"));
        assertThat(factors.addressConfirmed(staff, "EMAIL")).isTrue();

        service.verify(askAndSendAfterGap(SignInRoute.ADMIN_PASSWORD), "EMAIL", RIGHT, false, null);
        assertEquals(1, confirmations("EMAIL_CONFIRMED"));

        staff.setEmail("other@example.org");
        service.verify(askAndSendAfterGap(SignInRoute.ADMIN_PASSWORD), "EMAIL", RIGHT, false, null);
        assertEquals(2, confirmations("EMAIL_CONFIRMED"));
        assertEquals(0, confirmations("PHONE_CONFIRMED"));
    }

    @Test
    void passingWithAWhatsAppCodeConfirmsThePhone() {
        staff.setMobileNumber("+91 98765 43210");
        when(notifications.verifyWhatsAppOTP(any())).thenReturn(true);
        String challenge = ask(SignInRoute.ADMIN_PASSWORD);
        service.send(challenge, "WHATSAPP");
        service.verify(challenge, "WHATSAPP", RIGHT, false, null);
        assertThat(factors.addressConfirmed(staff, "WHATSAPP")).isTrue();
        assertEquals(0, confirmations("EMAIL_CONFIRMED"));
    }

    @Test
    void aFailingConfirmationReadOrWriteNeverFailsTheSignIn() {
        RefreshToken login = new RefreshToken();
        login.setLoginKey("lk-1");
        when(refreshTokens.findByToken("refresh")).thenReturn(Optional.of(login));
        store.failLatestReason = true;
        JwtResponseDto first = service.verify(askAndSendAfterGap(SignInRoute.ADMIN_PASSWORD), "EMAIL", RIGHT, true,
                "Office laptop");
        assertEquals("access", first.getAccessToken());
        assertThat(first.getDeviceTrust()).isNotBlank();
        assertEquals(0, confirmations("EMAIL_CONFIRMED"));

        store.failLatestReason = false;
        store.failAuditOfEvent = "EMAIL_CONFIRMED";
        JwtResponseDto second = service.verify(askAndSendAfterGap(SignInRoute.ADMIN_PASSWORD), "EMAIL", RIGHT, false,
                null);
        assertEquals("access", second.getAccessToken());
        assertEquals(0, confirmations("EMAIL_CONFIRMED"));

        store.failAuditOfEvent = null;
        service.verify(askAndSendAfterGap(SignInRoute.ADMIN_PASSWORD), "EMAIL", RIGHT, false, null);
        assertEquals(1, confirmations("EMAIL_CONFIRMED"));
    }

    @Test
    void wrongOrOtherAnswersConfirmNoAddress() {
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        assertThrows(SignInStepRefusedException.class,
                () -> service.verify(challenge, "EMAIL", "000000", false, null));
        List<String> codes = new SecondStepSelfService(store, gate, factors, "Test").newRecoveryCodes(staff);
        service.verify(challenge, "RECOVERY", codes.get(0), false, null);
        assertEquals(0, confirmations("EMAIL_CONFIRMED") + confirmations("PHONE_CONFIRMED"));
    }

    @Test
    void eachRouteResumesItsOwnFinish() {
        service.verify(askAndSendAfterGap(SignInRoute.LEARNER_PASSWORD), "EMAIL", RIGHT, false, null);
        verify(learnerAuthManager).finishPasswordLogin(eq(staff), any(), eq(SecondStepLevel.CODE));
        service.verify(askAndSendAfterGap(SignInRoute.TRUSTED_LINK), "EMAIL", RIGHT, false, null);
        verify(learnerAuthManager).issueTrustedLoginTokens(staff, "inst-a", SecondStepLevel.CODE);
        service.verify(askAndSendAfterGap(SignInRoute.OAUTH_GITHUB), "EMAIL", RIGHT, false, null);
        verify(adminOAuth).finishLogin(staff, SecondStepLevel.CODE);
    }

    private int gaps = 0;

    private String askAndSendAfterGap(SignInRoute route) {
        advance(Duration.ofSeconds(31L * ++gaps));
        String challenge = ask(route);
        service.send(challenge, "EMAIL");
        return challenge;
    }

    @Test
    void challengeIsSingleUse() {
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        service.verify(challenge, "EMAIL", RIGHT, false, null);
        SignInStepRefusedException again = assertThrows(SignInStepRefusedException.class,
                () -> service.verify(challenge, "EMAIL", RIGHT, false, null));
        assertEquals("SIGN_IN_STEP_INVALID_CHALLENGE", again.getCode());
        verify(authManager, times(1)).finishPasswordLogin(any(), any(), anyString());
    }

    @Test
    void challengeExpiresAfterTenMinutes() {
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        advance(Duration.ofMinutes(11));
        assertThrows(SignInStepRefusedException.class, () -> service.verify(challenge, "EMAIL", RIGHT, false, null));
        verify(authManager, never()).finishPasswordLogin(any(), any(), anyString());
    }

    @Test
    void unknownChallengeIsRefused() {
        assertThrows(SignInStepRefusedException.class,
                () -> service.verify(SecondStepCrypto.newOpaqueValue(), "EMAIL", RIGHT, false, null));
        assertThrows(SignInStepRefusedException.class, () -> service.verify(null, "EMAIL", RIGHT, false, null));
    }

    @Test
    void challengeOnlyFinishesItsOwnUser() {
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        service.verify(challenge, "EMAIL", RIGHT, false, null);
        // The session is always the challenge's user; nothing in the request names another.
        verify(authManager).finishPasswordLogin(argThat(u -> "staff-1".equals(u.getId())), any(), anyString());
    }

    @Test
    void emailCodeCountsOnlyAfterItWasSentForThisChallenge() {
        String challenge = ask(SignInRoute.ADMIN_PASSWORD);
        SignInStepRefusedException refused = assertThrows(SignInStepRefusedException.class,
                () -> service.verify(challenge, "EMAIL", RIGHT, false, null));
        assertEquals("SIGN_IN_STEP_METHOD_UNAVAILABLE", refused.getCode());
    }

    @Test
    void methodTheUserDoesNotHaveIsRefused() {
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        assertThrows(SignInStepRefusedException.class, () -> service.verify(challenge, "TOTP", "123456", false, null));
        assertThrows(SignInStepRefusedException.class, () -> service.send(challenge, "WHATSAPP"));
    }

    @Test
    void sendIsLimitedPerChallenge() {
        String challenge = ask(SignInRoute.ADMIN_PASSWORD);
        service.send(challenge, null);
        SignInStepRefusedException tooSoon = assertThrows(SignInStepRefusedException.class,
                () -> service.send(challenge, "EMAIL"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, tooSoon.getStatus());
        for (int i = 1; i <= 4; i++) {
            advance(Duration.ofSeconds(31L * i));
            service.send(challenge, "EMAIL");
        }
        advance(Duration.ofSeconds(31L * 5));
        assertThrows(SignInStepRefusedException.class, () -> service.send(challenge, "EMAIL"));
        verify(notifications, times(5)).sendCodeMail(any(), eq("inst-a"));
    }

    private SignInStepRefusedException refusedSend(String channel) {
        String challenge = ask(SignInRoute.ADMIN_PASSWORD);
        return assertThrows(SignInStepRefusedException.class, () -> service.send(challenge, channel));
    }

    private String notSentReason() {
        return store.audit.stream().filter(a -> a[3].equals("NOT_SENT")).reduce((a, b) -> b).orElseThrow()[4];
    }

    @Test
    void aCodeMailThatDidNotGoOutIsNeverCalledSent() {
        when(notifications.sendCodeMail(any(), any())).thenReturn(NotificationService.CodeMail.ADDRESS_REFUSED,
                NotificationService.CodeMail.TOO_MANY, NotificationService.CodeMail.FAILED)
                .thenThrow(new IllegalStateException("mail service is down"));

        SignInStepRefusedException refused = refusedSend("EMAIL");
        assertEquals("SIGN_IN_STEP_CANNOT_DELIVER", refused.getCode());
        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        assertFalse(refused.getMessage().contains("teacher"), "the address stays out of the message");
        assertEquals("EMAIL:ADDRESS_REFUSED", notSentReason());

        SignInStepRefusedException tooMany = refusedSend("EMAIL");
        assertEquals("SIGN_IN_STEP_TOO_MANY_SENDS", tooMany.getCode());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, tooMany.getStatus());
        assertEquals("EMAIL:TOO_MANY", notSentReason());

        for (int i = 0; i < 2; i++) {
            SignInStepRefusedException failed = refusedSend("EMAIL");
            assertEquals("SIGN_IN_STEP_NOT_SENT", failed.getCode());
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failed.getStatus());
            assertEquals("EMAIL:FAILED", notSentReason());
        }
        assertFalse(store.audited(SecondStepFactors.EVENT_SENT));
    }

    @Test
    void aRefusedAddressLeavesTheOtherWaysOpen() {
        staff.setMobileNumber("+91 98765 43210");
        when(notifications.sendCodeMail(any(), any())).thenReturn(NotificationService.CodeMail.ADDRESS_REFUSED);
        String challenge = ask(SignInRoute.ADMIN_PASSWORD);
        assertThrows(SignInStepRefusedException.class, () -> service.send(challenge, "EMAIL"));
        // At once: nothing went out, so there is nothing to wait for.
        assertEquals("WHATSAPP", service.send(challenge, "WHATSAPP").get("channel"));
        SignInStepRefusedException tooSoon = assertThrows(SignInStepRefusedException.class,
                () -> service.send(challenge, "WHATSAPP"));
        assertEquals("SIGN_IN_STEP_TOO_MANY_SENDS", tooSoon.getCode(), "a code that went out does start the wait");
        when(notifications.verifyWhatsAppOTP(any())).thenReturn(true);
        assertEquals("access", service.verify(challenge, "WHATSAPP", RIGHT, false, null).getAccessToken());
    }

    @Test
    void refusedSendsStillCountTowardsTheMostPerSignIn() {
        when(notifications.sendCodeMail(any(), any())).thenReturn(NotificationService.CodeMail.ADDRESS_REFUSED);
        String challenge = ask(SignInRoute.ADMIN_PASSWORD);
        for (int i = 0; i < SignInStepService.SENDS_PER_CHALLENGE; i++) {
            assertEquals("SIGN_IN_STEP_CANNOT_DELIVER", assertThrows(SignInStepRefusedException.class,
                    () -> service.send(challenge, "EMAIL")).getCode());
        }
        assertEquals("SIGN_IN_STEP_TOO_MANY_SENDS", assertThrows(SignInStepRefusedException.class,
                () -> service.send(challenge, "EMAIL")).getCode());
        verify(notifications, times(SignInStepService.SENDS_PER_CHALLENGE)).sendCodeMail(any(), any());
    }

    @Test
    void whatsAppThatIsNotSetUpSaysSoAndOtherFailuresCanBeTriedAgain() {
        staff.setMobileNumber("+91 98765 43210");
        String notSetUp = (String) ReflectionTestUtils.getField(AuthManager.class, "WHATSAPP_OTP_NOT_SET_UP_MESSAGE");
        when(authManager.requestGenericWhatsAppOtp(any())).thenThrow(new VacademyException(notSetUp))
                .thenThrow(new VacademyException("Failed to send WhatsApp OTP: refused"));
        assertEquals("SIGN_IN_STEP_CANNOT_DELIVER", refusedSend("WHATSAPP").getCode());
        assertEquals("WHATSAPP:NOT_SET_UP", notSentReason());
        SignInStepRefusedException failed = refusedSend("WHATSAPP");
        assertEquals("SIGN_IN_STEP_NOT_SENT", failed.getCode());
        assertFalse(failed.getMessage().contains("refused"), "the inner error stays in the log");
        assertFalse(store.audited(SecondStepFactors.EVENT_SENT));
    }

    @Test
    void sendIsLimitedPerUserPerHour() {
        for (int i = 0; i < 10; i++) {
            store.audit("staff-1", "staff-1", null, SecondStepFactors.EVENT_SENT, "EMAIL", Instant.now());
        }
        String challenge = ask(SignInRoute.ADMIN_PASSWORD);
        SignInStepRefusedException refused = assertThrows(SignInStepRefusedException.class,
                () -> service.send(challenge, "EMAIL"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, refused.getStatus());
    }

    @Test
    void fiveWrongAnswersKillTheChallenge() {
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        for (int i = 0; i < 4; i++) {
            assertEquals("SIGN_IN_STEP_WRONG_CODE", assertThrows(SignInStepRefusedException.class,
                    () -> service.verify(challenge, "EMAIL", "000000", false, null)).getCode());
        }
        assertEquals("SIGN_IN_STEP_INVALID_CHALLENGE", assertThrows(SignInStepRefusedException.class,
                () -> service.verify(challenge, "EMAIL", "000000", false, null)).getCode());
        assertThrows(SignInStepRefusedException.class, () -> service.verify(challenge, "EMAIL", RIGHT, false, null));
        verify(authManager, never()).finishPasswordLogin(any(), any(), anyString());
    }

    @Test
    void tenWrongInAnHourHoldTheStepWith429() {
        for (int round = 0; round < 2; round++) {
            advance(Duration.ofSeconds(31L * (round + 1)));
            String challenge = ask(SignInRoute.ADMIN_PASSWORD);
            service.send(challenge, "EMAIL");
            for (int i = 0; i < 5; i++) {
                assertThrows(SignInStepRefusedException.class,
                        () -> service.verify(challenge, "EMAIL", "000000", false, null));
            }
        }
        assertThat(store.findUserStep("staff-1").orElseThrow().heldUntil()).isNotNull();
        String fresh = ask(SignInRoute.ADMIN_PASSWORD);
        SignInStepRefusedException held = assertThrows(SignInStepRefusedException.class,
                () -> service.verify(fresh, "EMAIL", RIGHT, false, null));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, held.getStatus());
        assertEquals("SIGN_IN_STEP_HELD", held.getCode());
        assertThrows(SignInStepRefusedException.class, () -> service.send(fresh, "EMAIL"));
        // Once the 15 minutes are over the step works again.
        advance(Duration.ofMinutes(17));
        String later = ask(SignInRoute.ADMIN_PASSWORD);
        service.send(later, "EMAIL");
        assertEquals("access", service.verify(later, "EMAIL", RIGHT, false, null).getAccessToken());
    }

    @Test
    void deviceLimitAnswerLeavesTheChallengeForARetry() {
        when(learnerAuthManager.finishPasswordLogin(any(), any(), anyString()))
                .thenReturn(JwtResponseDto.builder().sessionLimitExceeded(true).build());
        String challenge = askAndSend(SignInRoute.LEARNER_PASSWORD);
        assertThat(service.verify(challenge, "EMAIL", RIGHT, false, null).isSessionLimitExceeded()).isTrue();
        assertNull(store.findChallenge(SecondStepCrypto.sha256Hex(challenge)).orElseThrow().usedAt());
    }

    @Test
    void rememberDeviceGivesAValueStoredOnlyAsAHash() {
        RefreshToken login = new RefreshToken();
        login.setLoginKey("lk-1");
        when(refreshTokens.findByToken("refresh")).thenReturn(Optional.of(login));
        String challenge = askAndSend(SignInRoute.ADMIN_PASSWORD);
        JwtResponseDto answer = service.verify(challenge, "EMAIL", RIGHT, true, "Office laptop");
        String device = answer.getDeviceTrust();
        assertThat(device).isNotBlank();
        assertThat(store.devices).doesNotContainKey(device);
        var stored = store.findDevice(SecondStepCrypto.sha256Hex(device)).orElseThrow();
        assertEquals("lk-1", stored.loginKey());
        assertEquals(Duration.ofDays(30), Duration.between(stored.createdAt(), stored.expiresAt()));

        // Next sign-in from that device passes without a code.
        request.addHeader(SignInStepGate.DEVICE_HEADER, device);
        assertEquals(SecondStepLevel.DEVICE,
                gate.decide(staff, SignInRoute.ADMIN_PASSWORD, SignInContext.builder().build()).level());
    }

    @Test
    void totpCodeIsAcceptedOnceOnly() {
        byte[] secret = SecondStepCrypto.randomBytes(20);
        store.savePendingTotp("staff-1", factors.encryptSecret(secret), Instant.now());
        store.enableTotp("staff-1", factors.encryptSecret(secret), 0, Instant.now());
        String code = SecondStepCrypto.totpCode(secret, SecondStepCrypto.totpStep(Instant.now().getEpochSecond()));
        String first = ask(SignInRoute.ADMIN_PASSWORD);
        service.verify(first, "TOTP", code, false, null);
        verify(authManager).finishPasswordLogin(any(), any(), eq(SecondStepLevel.TOTP));
        String second = ask(SignInRoute.ADMIN_PASSWORD);
        assertThrows(SignInStepRefusedException.class, () -> service.verify(second, "TOTP", code, false, null));
    }

    @Test
    void recoveryCodeIsSingleUseAndTellsTheUser() {
        SecondStepSelfService self = new SecondStepSelfService(store, gate, factors, "Test");
        List<String> codes = self.newRecoveryCodes(staff);
        String first = ask(SignInRoute.ADMIN_PASSWORD);
        service.verify(first, "RECOVERY", codes.get(0).toLowerCase(), false, null);
        verify(authManager).finishPasswordLogin(any(), any(), eq(SecondStepLevel.RECOVERY));
        verify(notifications).sendPlatformEmail(argThat(m -> m.body().contains("9 recovery codes")));
        String second = ask(SignInRoute.ADMIN_PASSWORD);
        assertThrows(SignInStepRefusedException.class,
                () -> service.verify(second, "RECOVERY", codes.get(0), false, null));
    }
}
