package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.institute_oauth.service.OAuthClientSecretCipher;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.InMemorySecondStepStore;
import vacademy.io.auth_service.feature.second_step.controller.SecondStepController;
import vacademy.io.auth_service.feature.second_step.controller.SecondStepSuperAdminController;
import vacademy.io.auth_service.feature.second_step.controller.SignInStepExceptionAdvice;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
        gate = new SignInStepGate(store, roles, "enforce", "", "");
        factors = new SecondStepFactors(store, notifications, mock(AuthManager.class), cipher,
                InstitutePeople.accessGuardOff());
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

    // ── Status ──

    static final Instant START = Instant.parse("2030-01-31T18:30:00Z");

    private Map<String, Object> statusAt(Instant now, String mode, String date, String early) {
        SignInStepGate dated = new SignInStepGate(store, roles, mode, date, early);
        dated.clock = Clock.fixed(now, ZoneOffset.UTC);
        return new SecondStepSelfService(store, dated, factors, "Test").status(staff);
    }

    @Test
    void statusShowsTheModeThatAppliesNowAndTheDate() {
        String date = START.toString();
        assertThat(statusAt(START.minusSeconds(1), "log", date, "")).containsEntry("mode", "LOG")
                .containsEntry("enforce_from", "2030-01-31T18:30:00Z").containsEntry("applies", true);
        assertThat(statusAt(START, "log", date, "")).containsEntry("mode", "ENFORCE")
                .containsEntry("enforce_from", "2030-01-31T18:30:00Z");
        assertThat(statusAt(START.minusSeconds(1), "log", "2030-02-01T00:00:00+05:30", "inst-a"))
                .containsEntry("mode", "ENFORCE").containsEntry("enforce_from", "2030-01-31T18:30:00Z");
        assertThat(statusAt(START, "log", "", "inst-b")).containsEntry("mode", "LOG")
                .doesNotContainKey("enforce_from");
        assertThat(statusAt(START, "log", "31 January", "")).containsEntry("mode", "LOG")
                .doesNotContainKey("enforce_from");
        assertThat(statusAt(START, "off", date, "inst-a")).containsEntry("mode", "OFF")
                .doesNotContainKey("enforce_from");
    }

    @Test
    void statusTellsDemoStaffOfNoDate() {
        String date = START.toString();
        when(notifications.emailTakesMail("teacher@example.org")).thenReturn(false);
        for (Instant now : List.of(START.minusSeconds(1), START)) {
            SignInStepGate demo = new SignInStepGate(store, roles, "log", date, "", "inst-a");
            demo.clock = Clock.fixed(now, ZoneOffset.UTC);
            assertThat(new SecondStepSelfService(store, demo, factors, "Test").status(staff))
                    .containsEntry("mode", "LOG").containsEntry("applies", true)
                    .doesNotContainKey("enforce_from").doesNotContainKey("email_takes_mail");
        }
        // Another institute's demo list changes nothing for this person.
        SignInStepGate other = new SignInStepGate(store, roles, "log", date, "", "inst-b");
        other.clock = Clock.fixed(START, ZoneOffset.UTC);
        assertThat(new SecondStepSelfService(store, other, factors, "Test").status(staff))
                .containsEntry("mode", "ENFORCE").containsEntry("enforce_from", "2030-01-31T18:30:00Z");
    }

    @Test
    void statusSaysWhenMailToTheAddressDoesNotGoOut() {
        String date = START.toString();
        Instant before = START.minusSeconds(1);
        when(notifications.emailTakesMail("teacher@example.org")).thenReturn(false);
        assertThat(statusAt(before, "log", date, "")).containsEntry("email_takes_mail", false);
        assertThat(statusAt(before, "log", "", "inst-a")).containsEntry("email_takes_mail", false);
        assertThat(self.status(staff)).containsEntry("email_takes_mail", false);

        // Unknown, or an address that takes mail: nothing is said.
        when(notifications.emailTakesMail("teacher@example.org")).thenReturn(null, true);
        assertThat(self.status(staff)).doesNotContainKey("email_takes_mail");
        assertThat(self.status(staff)).doesNotContainKey("email_takes_mail");
    }

    @Test
    void theAddressIsLookedUpOnlyForPeopleWhoWillBeAsked() {
        when(notifications.emailTakesMail(any())).thenReturn(false);
        Instant before = START.minusSeconds(1);
        // No start date, or the step is off.
        assertThat(statusAt(before, "log", "", "")).doesNotContainKey("email_takes_mail");
        assertThat(statusAt(before, "off", START.toString(), "inst-a")).doesNotContainKey("email_takes_mail");
        // No e-mail on the account.
        staff.setEmail(null);
        assertThat(self.status(staff)).doesNotContainKey("email_takes_mail");
        staff.setEmail("teacher@example.org");
        // Not staff.
        when(roles.findByUser(staff)).thenReturn(List.of(SignInStepGateTest.role("STUDENT", "inst-a", "ACTIVE")));
        assertThat(self.status(staff)).doesNotContainKey("email_takes_mail");
        when(roles.findByUser(staff)).thenReturn(List.of(SignInStepGateTest.role("ADMIN", "inst-a", "ACTIVE")));
        // A code already arrived there.
        self.confirmAddress(staff, "EMAIL", RIGHT);
        assertThat(self.status(staff)).containsEntry("email_confirmed", true).doesNotContainKey("email_takes_mail");
        verify(notifications, never()).emailTakesMail(any());
    }

    @Test
    void anOwnCodeThatCannotGoOutIsRefusedAndNotCountedAsSent() {
        when(notifications.sendCodeMail(any(), any())).thenReturn(NotificationService.CodeMail.ADDRESS_REFUSED);
        SignInStepRefusedException refused = assertThrows(SignInStepRefusedException.class,
                () -> self.sendOwnCode(staff, "EMAIL", "inst-a"));
        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        assertEquals("SIGN_IN_STEP_CANNOT_DELIVER", refused.getCode());
        assertThat(store.audited(SecondStepFactors.EVENT_SENT)).isFalse();
        // Once the address is corrected the next code goes at once: the refusal starts no wait.
        when(notifications.sendCodeMail(any(), any())).thenReturn(NotificationService.CodeMail.SENT);
        staff.setEmail("right@example.org");
        assertThat(self.sendOwnCode(staff, "EMAIL", "inst-a")).containsEntry("sent", true);
    }

    @Test
    void triesThatSendNothingAreLimitedToo() {
        when(notifications.sendCodeMail(any(), any())).thenReturn(NotificationService.CodeMail.ADDRESS_REFUSED);
        for (int i = 0; i < 30; i++) {
            assertEquals("SIGN_IN_STEP_CANNOT_DELIVER", assertThrows(SignInStepRefusedException.class,
                    () -> self.sendOwnCode(staff, "EMAIL", "inst-a")).getCode());
        }
        assertEquals("SIGN_IN_STEP_TOO_MANY_SENDS", assertThrows(SignInStepRefusedException.class,
                () -> self.sendOwnCode(staff, "EMAIL", "inst-a")).getCode());
        verify(notifications, times(30)).sendCodeMail(any(), any());
    }

    // ── Confirming an address ──

    private SignInStepRefusedException refusedConfirm(String method, String code) {
        return assertThrows(SignInStepRefusedException.class, () -> self.confirmAddress(staff, method, code));
    }

    @Test
    void confirmingTheEmailHoldsUntilTheAddressChanges() {
        assertThat(self.status(staff)).containsEntry("email_confirmed", false).containsEntry("phone_confirmed", false);
        assertThat(self.confirmAddress(staff, "email", RIGHT)).containsEntry("confirmed", true)
                .containsEntry("method", "EMAIL");
        assertThat(self.status(staff)).containsEntry("email_confirmed", true).containsEntry("phone_confirmed", false);
        String[] row = store.audit.stream().filter(a -> a[3].equals("EMAIL_CONFIRMED")).findFirst().orElseThrow();
        assertThat(row[4]).matches("[0-9a-f]{32}");

        staff.setEmail(" Teacher@Example.org ");
        assertThat(self.status(staff)).containsEntry("email_confirmed", true);
        staff.setEmail("other@example.org");
        assertThat(self.status(staff)).containsEntry("email_confirmed", false);
        self.confirmAddress(staff, "EMAIL", RIGHT);
        assertThat(self.status(staff)).containsEntry("email_confirmed", true);
        // Only the newest confirmation counts.
        staff.setEmail("teacher@example.org");
        assertThat(self.status(staff)).containsEntry("email_confirmed", false);
        staff.setEmail(null);
        assertThat(self.status(staff)).containsEntry("email_confirmed", false);
    }

    @Test
    void confirmingThePhoneHoldsUntilTheNumberChanges() {
        staff.setMobileNumber("+91 98765 43210");
        when(notifications.verifyWhatsAppOTP(any())).thenReturn(true);
        assertThat(self.confirmAddress(staff, "WHATSAPP", RIGHT)).containsEntry("method", "WHATSAPP");
        assertThat(self.status(staff)).containsEntry("phone_confirmed", true).containsEntry("email_confirmed", false);
        staff.setMobileNumber("919876543210");
        assertThat(self.status(staff)).containsEntry("phone_confirmed", true);
        staff.setMobileNumber("919876543211");
        assertThat(self.status(staff)).containsEntry("phone_confirmed", false);
    }

    @Test
    void wrongConfirmCodeIsRefusedAndCounted() {
        SignInStepRefusedException refused = refusedConfirm("EMAIL", "000000");
        assertEquals(HttpStatus.UNAUTHORIZED, refused.getStatus());
        assertEquals("SIGN_IN_STEP_FRESH_CODE_REQUIRED", refused.getCode());
        assertThat(store.audited(SecondStepFactors.EVENT_FAILED)).isTrue();
        assertThat(store.audited("EMAIL_CONFIRMED")).isFalse();
        for (int i = 0; i < 9; i++) {
            refusedConfirm("EMAIL", "000000");
        }
        assertEquals("SIGN_IN_STEP_HELD", refusedConfirm("EMAIL", RIGHT).getCode());
        assertThat(self.status(staff)).containsEntry("email_confirmed", false);
    }

    @Test
    void onlyAUsableEmailOrPhoneCanBeConfirmed() {
        String recovery = self.newRecoveryCodes(staff).get(0);
        staff.setMobileNumber("12");
        for (String method : new String[] { "RECOVERY", "TOTP", "SMS", "", null, "WHATSAPP" }) {
            SignInStepRefusedException refused = refusedConfirm(method, recovery);
            assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
            assertEquals("SIGN_IN_STEP_METHOD_UNAVAILABLE", refused.getCode());
        }
        staff.setEmail(null);
        assertEquals("SIGN_IN_STEP_METHOD_UNAVAILABLE", refusedConfirm("EMAIL", RIGHT).getCode());
        assertEquals(10, store.unusedRecoveryCodes("staff-1").size());
        assertThat(store.audited(SecondStepFactors.EVENT_FAILED)).isFalse();
    }

    @Test
    void confirmRouteActsOnTheSignedInUser() throws Exception {
        CustomUserDetails me = mock(CustomUserDetails.class);
        when(me.getUserId()).thenReturn("staff-1");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SecondStepController(self, users))
                .setControllerAdvice(new SignInStepExceptionAdvice()).build();
        mvc.perform(post("/auth-service/v1/second-step/confirm").requestAttr("user", me)
                .contentType(MediaType.APPLICATION_JSON).content("{\"method\":\"EMAIL\",\"code\":\"000000\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SIGN_IN_STEP_FRESH_CODE_REQUIRED"));
        mvc.perform(post("/auth-service/v1/second-step/confirm").requestAttr("user", me)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"EMAIL\",\"code\":\"" + RIGHT + "\"}"))
                .andExpect(status().isOk()).andExpect(content().json("{\"confirmed\":true,\"method\":\"EMAIL\"}"));
        assertThat(self.status(staff)).containsEntry("email_confirmed", true);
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
                new OAuthClientSecretCipher(""), InstitutePeople.accessGuardOff());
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
        // No institute is involved, so the notice goes out through the platform mail route.
        verify(notifications).sendPlatformEmail(argThat(m -> "teacher@example.org".equals(m.to())
                && m.keepText() == null));
        verify(notifications, never()).sendGenericHtmlMailViaUnified(any(), any());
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
    void pauseStateIsNoneLiveOrEnded() throws Exception {
        String path = "/auth-service/super-admin/v1/institutes/inst-a/second-step-pause";
        CustomUserDetails platform = mock(CustomUserDetails.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SecondStepSuperAdminController(admin)).build();
        try (MockedStatic<SuperAdminAuthUtil> guard = mockStatic(SuperAdminAuthUtil.class)) {
            mvc.perform(get(path).requestAttr("user", platform)).andExpect(status().isOk())
                    .andExpect(content().json("{\"paused\":false,\"until\":null,\"reason\":null}", true));

            Instant until = Instant.now().plus(Duration.ofHours(2));
            store.savePause("inst-a", until, "Mail outage", "platform-1", Instant.now());
            mvc.perform(get(path).requestAttr("user", platform)).andExpect(status().isOk())
                    .andExpect(content().json("{\"paused\":true,\"until\":\"" + until
                            + "\",\"reason\":\"Mail outage\"}", true));

            admin.clock = Clock.fixed(until, ZoneOffset.UTC);
            mvc.perform(get(path).requestAttr("user", platform)).andExpect(status().isOk())
                    .andExpect(content().json("{\"paused\":false,\"until\":null,\"reason\":null}", true));
            guard.verify(() -> SuperAdminAuthUtil.requireSuperAdmin(platform), times(3));
        }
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
        assertThrows(VacademyException.class, () -> controller.pauseState(anyone, "inst-a"));
        verifyNoInteractions(mocked);
    }

    @Test
    void ownCodeSendIsLimited() {
        self.sendOwnCode(staff, null, null);
        verify(notifications).sendCodeMail(any(), eq("inst-a"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(SignInStepRefusedException.class,
                () -> self.sendOwnCode(staff, "EMAIL", null)).getStatus());
        assertThrows(SignInStepRefusedException.class, () -> self.sendOwnCode(staff, "WHATSAPP", null));
        verify(notifications, never()).sendWhatsAppOtp(any());
    }
}
