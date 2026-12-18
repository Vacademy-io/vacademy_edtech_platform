package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.institute_oauth.service.OAuthClientSecretCipher;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.InMemorySecondStepStore;
import vacademy.io.auth_service.feature.second_step.controller.SecondStepSuperAdminController;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The user's own settings (authenticator, recovery codes, devices) and the super-admin reset and pause. */
class SecondStepSettingsTest {

    static final String RIGHT = "135790";

    final InMemorySecondStepStore store = new InMemorySecondStepStore();
    final UserRoleRepository roles = mock(UserRoleRepository.class);
    final UserRepository users = mock(UserRepository.class);
    final NotificationService notifications = mock(NotificationService.class);
    final OAuthClientSecretCipher cipher = new OAuthClientSecretCipher(
            Base64.getEncoder().encodeToString(SecondStepCrypto.randomBytes(32)));
    SignInStepGate gate;
    SecondStepFactors factors;
    SecondStepSelfService self;
    SecondStepAdminService admin;
    User staff;

    @BeforeEach
    void setUp() {
        gate = new SignInStepGate(store, roles, "enforce");
        factors = new SecondStepFactors(store, notifications, mock(AuthManager.class), cipher);
        self = new SecondStepSelfService(store, gate, factors, "Test");
        admin = new SecondStepAdminService(store, factors, users, roles);
        staff = new User();
        staff.setId("staff-1");
        staff.setUsername("teacher");
        staff.setEmail("teacher@example.org");
        when(roles.findByUser(staff)).thenReturn(List.of(SignInStepGateTest.role("ADMIN", "inst-a", "ACTIVE")));
        when(users.findById("staff-1")).thenReturn(Optional.of(staff));
        when(notifications.verifyOTP(any())).thenAnswer(inv -> RIGHT.equals(((EmailOTPRequest) inv.getArgument(0)).getOtp()));
    }

    // ── Recovery codes ──

    @Test
    void recoveryCodesAreTenStoredSaltedAndHashed() {
        List<String> codes = self.regenerateRecoveryCodes(staff, "EMAIL", RIGHT);
        assertEquals(10, codes.size());
        assertThat(new HashSet<>(codes)).hasSize(10);
        codes.forEach(c -> assertThat(c).matches("[A-Z2-7]{5}-[A-Z2-7]{5}"));
        List<SecondStepStore.RecoveryCode> stored = store.unusedRecoveryCodes("staff-1");
        assertEquals(10, stored.size());
        for (SecondStepStore.RecoveryCode row : stored) {
            assertThat(row.codeHash()).hasSize(64);
            codes.forEach(c -> assertThat(row.codeHash()).doesNotContain(c.replace("-", "")));
        }
        assertThat(new HashSet<>(stored.stream().map(SecondStepStore.RecoveryCode::salt).toList())).hasSize(10);
    }

    @Test
    void regeneratingInvalidatesTheOldCodes() {
        List<String> old = self.regenerateRecoveryCodes(staff, "EMAIL", RIGHT);
        self.regenerateRecoveryCodes(staff, "EMAIL", RIGHT);
        assertThat(factors.check(staff, "RECOVERY", old.get(0))).isNull();
    }

    @Test
    void recoveryCodeWorksOnce() {
        List<String> codes = self.regenerateRecoveryCodes(staff, "EMAIL", RIGHT);
        assertEquals(SecondStepLevel.RECOVERY, factors.check(staff, "RECOVERY", codes.get(3)));
        assertThat(factors.check(staff, "RECOVERY", codes.get(3))).isNull();
        assertEquals(9, store.unusedRecoveryCodes("staff-1").size());
        assertThat(store.audited("RECOVERY_USED")).isTrue();
    }

    @Test
    void changesNeedAFreshCode() {
        SignInStepRefusedException refused = assertThrows(SignInStepRefusedException.class,
                () -> self.regenerateRecoveryCodes(staff, "EMAIL", "000000"));
        assertEquals("SIGN_IN_STEP_FRESH_CODE_REQUIRED", refused.getCode());
        assertThrows(SignInStepRefusedException.class, () -> self.regenerateRecoveryCodes(staff, null, null));
        assertThrows(SignInStepRefusedException.class, () -> self.startTotp(staff, "EMAIL", "nope"));
        assertThrows(SignInStepRefusedException.class, () -> self.removeTotp(staff, "TOTP", "123456"));
        assertThat(store.unusedRecoveryCodes("staff-1")).isEmpty();
    }

    // ── Authenticator app ──

    @Test
    void authenticatorSetUpConfirmAndRemove() {
        Map<String, Object> started = self.startTotp(staff, "EMAIL", RIGHT);
        String secret = (String) started.get("secret");
        assertThat((String) started.get("otpauth_uri")).startsWith("otpauth://totp/").contains("secret=" + secret);
        // Kept encrypted only.
        SecondStepStore.UserStep pending = store.findUserStep("staff-1").orElseThrow();
        assertThat(pending.totpPendingEnc()).doesNotContain(secret);
        assertThat(pending.totpEnabled()).isFalse();

        assertThrows(SignInStepRefusedException.class, () -> self.confirmTotp(staff, "000000"));
        String code = SecondStepCrypto.totpCode(SecondStepCrypto.base32Decode(secret),
                SecondStepCrypto.totpStep(Instant.now().getEpochSecond()));
        Map<String, Object> confirmed = self.confirmTotp(staff, code);
        assertThat((List<?>) confirmed.get("recovery_codes")).hasSize(10);
        assertThat(gate.methods(staff)).contains("TOTP");

        // The same code cannot be replayed as a sign-in answer.
        assertThat(factors.check(staff, "TOTP", code)).isNull();

        self.removeTotp(staff, "EMAIL", RIGHT);
        assertThat(gate.methods(staff)).doesNotContain("TOTP");
    }

    @Test
    void authenticatorNeedsTheEncryptionKey() {
        SecondStepFactors noKey = new SecondStepFactors(store, notifications, mock(AuthManager.class),
                new OAuthClientSecretCipher(""));
        SecondStepSelfService noKeySelf = new SecondStepSelfService(store, gate, noKey, "Test");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(SignInStepRefusedException.class,
                () -> noKeySelf.startTotp(staff, "EMAIL", RIGHT)).getStatus());
    }

    @Test
    void rfc6238Vector() {
        byte[] secret = "12345678901234567890".getBytes();
        assertEquals("287082", SecondStepCrypto.totpCode(secret, SecondStepCrypto.totpStep(59)));
        assertEquals("081804", SecondStepCrypto.totpCode(secret, SecondStepCrypto.totpStep(1111111109L)));
        assertEquals(SecondStepCrypto.totpStep(59), SecondStepCrypto.matchTotp(secret, "287082", 59 + 30));
        assertEquals(-1, SecondStepCrypto.matchTotp(secret, "287082", 59 + 90));
        byte[] random = SecondStepCrypto.randomBytes(20);
        assertThat(SecondStepCrypto.base32Decode(SecondStepCrypto.base32Encode(random))).isEqualTo(random);
    }

    // ── Devices ──

    @Test
    void forgettingDevicesStopsThemCounting() {
        Instant now = Instant.now();
        store.saveDevice("d1", "staff-1", "h1", "lk", "Laptop", now, now.plus(Duration.ofDays(30)));
        store.saveDevice("d2", "staff-1", "h2", "lk", "Phone", now, now.plus(Duration.ofDays(30)));
        assertEquals(2, self.devices(staff).size());
        assertEquals(1, self.forgetDevices(staff, "d1"));
        assertEquals(1, self.devices(staff).size());
        assertEquals(1, self.forgetDevices(staff, null));
        assertThat(self.devices(staff)).isEmpty();
    }

    // ── Super-admin ──

    @Test
    void resetClearsEverythingAuditsAndTellsTheUser() {
        self.regenerateRecoveryCodes(staff, "EMAIL", RIGHT);
        store.enableTotp("staff-1", "enc", 1, Instant.now());
        Instant now = Instant.now();
        store.saveDevice("d1", "staff-1", "h1", "lk", "Laptop", now, now.plus(Duration.ofDays(30)));

        admin.resetUser("platform-1", "staff-1", "Lost phone, confirmed by call");

        assertThat(store.findUserStep("staff-1").orElseThrow().totpEnabled()).isFalse();
        assertThat(store.unusedRecoveryCodes("staff-1")).isEmpty();
        assertThat(store.listDevices("staff-1", Instant.now())).isEmpty();
        assertThat(store.audit).anyMatch(a -> a[3].equals("RESET") && a[1].equals("platform-1")
                && a[0].equals("staff-1") && a[4].startsWith("Lost phone"));
        verify(notifications).sendGenericHtmlMailViaUnified(argThat(m -> "teacher@example.org".equals(m.getTo())),
                any());
    }

    @Test
    void resetNeedsAReasonAndNeverTargetsSelf() {
        assertThrows(VacademyException.class, () -> admin.resetUser("platform-1", "staff-1", " "));
        VacademyException self = assertThrows(VacademyException.class,
                () -> admin.resetUser("staff-1", "staff-1", "my own reset please"));
        assertEquals(HttpStatus.FORBIDDEN, self.getStatus());
        assertThat(store.audited("RESET")).isFalse();
    }

    @Test
    void pauseIsBoundedAuditedAndTellsTheAdmins() {
        User instituteAdmin = new User();
        instituteAdmin.setId("adm");
        instituteAdmin.setEmail("head@example.org");
        when(roles.findUsersByInstituteIdAndRoleName("inst-a", "ADMIN")).thenReturn(List.of(instituteAdmin));

        assertThrows(VacademyException.class, () -> admin.pauseInstitute("platform-1", "inst-a",
                Instant.now().plus(Duration.ofHours(73)), "too long a pause"));
        assertThrows(VacademyException.class, () -> admin.pauseInstitute("platform-1", "inst-a",
                Instant.now().minusSeconds(5), "already over"));
        assertThrows(VacademyException.class, () -> admin.pauseInstitute("platform-1", "inst-a",
                Instant.now().plus(Duration.ofHours(1)), null));

        admin.pauseInstitute("platform-1", "inst-a", Instant.now().plus(Duration.ofHours(24)), "Exam week rollout");
        assertThat(store.audited("INSTITUTE_PAUSED")).isTrue();
        verify(notifications).sendGenericHtmlMailViaUnified(argThat(m -> "head@example.org".equals(m.getTo())),
                eq("inst-a"));
        assertThat(store.pausedInstitutes(List.of("inst-a"), Instant.now())).containsExactly("inst-a");
        // Ends by itself.
        assertThat(store.pausedInstitutes(List.of("inst-a"), Instant.now().plus(Duration.ofHours(25)))).isEmpty();

        admin.resumeInstitute("platform-1", "inst-a", "done early");
        assertThat(store.audited("INSTITUTE_RESUMED")).isTrue();
        assertThat(store.pausedInstitutes(List.of("inst-a"), Instant.now())).isEmpty();
    }

    @Test
    void superAdminRoutesRefuseEveryoneWithoutTheAllowlist() {
        // SUPER_ADMIN_USER_IDS is not set in tests, so the guard fails closed.
        SecondStepAdminService mocked = mock(SecondStepAdminService.class);
        SecondStepSuperAdminController controller = new SecondStepSuperAdminController(mocked);
        CustomUserDetails anyone = mock(CustomUserDetails.class);
        when(anyone.getUserId()).thenReturn("staff-1");
        assertThrows(VacademyException.class, () -> controller.reset(anyone, "other",
                new SignInStepRequests.Reason("a reason here")));
        assertThrows(VacademyException.class, () -> controller.pause(anyone, "inst-a",
                new SignInStepRequests.Pause(Instant.now().plusSeconds(60), "a reason here")));
        assertThrows(VacademyException.class, () -> controller.resume(anyone, "inst-a", null));
        verifyNoInteractions(mocked);
    }

    @Test
    void ownCodeSendIsLimited() {
        self.sendOwnCode(staff, null, null);
        verify(notifications).sendOtp(any(), eq("inst-a"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(SignInStepRefusedException.class,
                () -> self.sendOwnCode(staff, "EMAIL", null)).getStatus());
        assertThrows(SignInStepRefusedException.class, () -> self.sendOwnCode(staff, "WHATSAPP", null));
        verify(notifications, never()).sendWhatsAppOtp(any());
    }
}
