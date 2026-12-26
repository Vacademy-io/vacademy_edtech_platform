package vacademy.io.auth_service.feature.second_step.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.notification.dto.PlatformEmail;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.auth_service.feature.second_step.store.SupportSignInStore;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Support sign-in from the challenge to the tokens: who may, how often, for how long, and what is kept. */
@ExtendWith(OutputCaptureExtension.class)
class SupportSignInServiceTest extends SupportSignInTestBase {

    private SecondStepStore.Challenge challenge(String value) {
        return challenges.findChallenge(SecondStepCrypto.sha256Hex(value)).orElseThrow();
    }

    // ── Sending ──

    @Test
    void aListedAndAnUnlistedAddressAreAnsweredAlike() {
        Map<String, Object> listed = send(ask("staff-1"), " DEV@example.com");
        List<String> calls = List.copyOf(store.calls);
        store.calls.clear();
        Map<String, Object> unlisted = send(ask("staff-2"), "other@example.com");

        assertEquals(Map.of("resend_after", 30L, "expires_in", 600L, "code_length", 8), listed);
        assertEquals(listed, unlisted);
        assertEquals(calls, store.calls);
        assertEquals(2, store.codes.size());
        verify(mailer).send(eq(DEV), eq("st***@e***.org"), anyString(), eq("staff-1"), anyString());
        verify(mailer).send(isNull(), eq("st***@e***.org"), anyString(), eq("staff-2"), anyString());
        // No account is looked up by the typed address: the only reads are of the accounts being opened.
        assertThat(mockingDetails(users).getInvocations())
                .allMatch(call -> call.getMethod().getName().equals("findById"));
    }

    @Test
    void aCodeNeverOutlivesTheSignIn() {
        String challenge = ask("staff-1");
        later(Duration.ofMinutes(1));
        assertEquals(540L, send(challenge, DEV).get("expires_in"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "dev", "dev@example", "a@example.com,b@example.com", "dev@example.com\u0000" })
    void aMalformedAddressIsRefused(String email) {
        String challenge = ask("staff-1");
        refused("SUPPORT_DETAILS", HttpStatus.BAD_REQUEST, () -> send(challenge, email));
        refused("SUPPORT_DETAILS", HttpStatus.BAD_REQUEST, () -> send(challenge, null));
        assertThat(store.codes).isEmpty();
    }

    @Test
    void fiveCodesPerSignInThirtySecondsApart() {
        String challenge = ask("staff-1");
        send(challenge, DEV);
        refused("TOO_MANY_SENDS", HttpStatus.TOO_MANY_REQUESTS, () -> send(challenge, DEV));
        for (int i = 0; i < 4; i++) {
            later(Duration.ofSeconds(30));
            send(challenge, DEV);
        }
        later(Duration.ofSeconds(30));
        refused("TOO_MANY_SENDS", HttpStatus.TOO_MANY_REQUESTS, () -> send(challenge, DEV));
        verify(mailer, times(5)).send(any(), any(), any(), any(), any());
    }

    @Test
    void tenCodesAnHourPerAccountAndTwentyPerAddress() {
        for (int i = 0; i < 10; i++) {
            send(ask("staff-1"), "a" + i + "@example.com");
        }
        refused("TOO_MANY_SENDS", HttpStatus.TOO_MANY_REQUESTS, () -> send(ask("staff-1"), DEV));
        for (int i = 0; i < 20; i++) {
            send(ask("other-" + i), "unlisted@example.com");
        }
        refused("TOO_MANY_SENDS", HttpStatus.TOO_MANY_REQUESTS, () -> send(ask("staff-2"), "unlisted@example.com"));
        later(Duration.ofMinutes(61));
        send(ask("staff-1"), "unlisted@example.com");
    }

    // ── The code ──

    @Test
    void aRightCodeFinishesTheSignInAndOpensAPass() throws Exception {
        String challenge = ask("staff-1");
        send(challenge, DEV);
        String code = lastCode();
        JwtResponseDto answer = verifyCode(challenge, code.substring(0, 4) + " " + code.substring(4));

        verify(authManager).finishPasswordLogin(argThat(u -> "staff-1".equals(u.getId())),
                argThat(ctx -> "inst-a".equals(ctx.getInstituteId())), eq(SecondStepLevel.SUPPORT));
        assertEquals("access", answer.getAccessToken());
        assertNull(answer.getDeviceTrust());
        assertThat(challenges.devices).isEmpty();
        assertThat(challenge(challenge).usedAt()).isNotNull();

        assertEquals(1, store.uses.size());
        var use = store.uses.get(0);
        assertEquals("SIGNED_IN", use.outcome);
        assertEquals("staff-1", use.use.targetUserId());
        assertEquals("inst-a", use.use.instituteId());
        assertEquals("ADMIN_PASSWORD", use.use.route());
        assertEquals("ADMIN_PORTAL", use.use.clientName());
        assertEquals(REASON, use.use.reason());
        assertEquals("192.0.2.7", use.use.ip());
        assertEquals("TestBrowser/1.0", use.use.userAgent());

        String value = answer.getSupportPass().value();
        var pass = store.passes.values().iterator().next().pass;
        assertEquals(SecondStepCrypto.sha256Hex(value), pass.passHash());
        assertEquals(DEV, pass.devEmail());
        assertEquals(now.plus(Duration.ofHours(5)), pass.expiresAt());

        String json = new ObjectMapper().writeValueAsString(answer);
        assertThat(json).contains("\"support_pass\":{\"value\":\"" + value
                + "\",\"expires_in\":18000,\"accounts_left\":4,\"accounts\":5}").doesNotContain("device_trust");
    }

    @Test
    void theUseIsWrittenBeforeTheTokens() {
        when(authManager.finishPasswordLogin(any(), any(), anyString())).thenAnswer(inv -> {
            assertEquals(1, store.uses.size());
            assertEquals("STARTED", store.uses.get(0).outcome);
            return tokens();
        });
        openPass("staff-1");
        assertEquals("SIGNED_IN", store.uses.get(0).outcome);
    }

    @Test
    void aCodeWorksOnlyInTheSignInItWasAskedFor() {
        String first = ask("staff-1");
        send(first, DEV);
        String code = lastCode();
        String second = ask("staff-1");
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> verifyCode(second, code));
        send(second, DEV);
        assertNotEquals(code, lastCode());
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(second, code));
        assertEquals("access", verifyCode(first, code).getAccessToken());
    }

    @Test
    void aNewerCodeEndsTheOneBefore() {
        String challenge = ask("staff-1");
        send(challenge, DEV);
        String old = lastCode();
        later(Duration.ofSeconds(31));
        send(challenge, DEV);
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, old));
        assertEquals("access", verifyCode(challenge, lastCode()).getAccessToken());
    }

    @Test
    void aCodeWorksOnce() {
        when(learnerAuthManager.finishPasswordLogin(any(), any(), anyString()))
                .thenAnswer(inv -> JwtResponseDto.builder().sessionLimitExceeded(true).build());
        String challenge = ask(staff("staff-1"), SignInRoute.LEARNER_PASSWORD);
        send(challenge, DEV);
        String code = lastCode();
        verifyCode(challenge, code);
        // The sign-in is still open after the device limit, the code is not.
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, code));
        assertEquals(1, store.passes.size());
    }

    @Test
    void aGuessForAnUnlistedAddressIsWrongEvenWhenItMatches() {
        String challenge = ask("staff-1");
        send(challenge, "other@example.com");
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, lastCode()));
        assertThat(store.passes).isEmpty();
        assertThat(store.uses).isEmpty();
    }

    @Test
    void fiveWrongCodesEndTheSignInTogetherWithTheAccountsOwn() {
        String challenge = ask("staff-1");
        steps.send(challenge, "EMAIL");
        for (int i = 0; i < 2; i++) {
            refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> steps.verify(challenge, "EMAIL", "000000", false, null));
        }
        send(challenge, DEV);
        String code = lastCode();
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, wrong(code)));
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, null));
        refused("INVALID_CHALLENGE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, wrong(code)));
        refused("INVALID_CHALLENGE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, code));
        verify(authManager, never()).finishPasswordLogin(any(), any(), anyString());
    }

    private void fiveWrong(String id, String email) {
        String challenge = ask(id);
        send(challenge, email);
        String code = lastCode();
        for (int i = 0; i < 5; i++) {
            assertThrows(SignInStepRefusedException.class, () -> verifyCode(challenge, wrong(code)));
        }
    }

    @Test
    void tenWrongCodesAnHourHoldTheAccountForSupportOnly() {
        String open = ask("staff-1");
        send(open, DEV);
        String code = lastCode();
        fiveWrong("staff-1", "a@example.com");
        fiveWrong("staff-1", "b@example.com");
        refused("HELD", HttpStatus.TOO_MANY_REQUESTS, () -> send(ask("staff-1"), DEV));
        refused("HELD", HttpStatus.TOO_MANY_REQUESTS, () -> verifyCode(open, code));

        // The staff member's own second step is untouched.
        assertThat(challenges.findUserStep("staff-1")).isEmpty();
        assertThat(challenges.audited(SecondStepFactors.EVENT_FAILED)).isFalse();
        steps.send(ask("staff-1"), "EMAIL");
        openPass("staff-2");
        later(Duration.ofMinutes(61));
        openPass("staff-1");
    }

    @Test
    void triesSentAtTheSameMomentDoNotPassTheHourlyLimitTogether() {
        String open = ask("staff-1");
        send(open, DEV);
        String code = lastCode();
        fiveWrong("staff-1", "a@example.com");
        String other = ask("staff-1");
        send(other, "b@example.com");
        String otherCode = lastCode();
        for (int i = 0; i < 4; i++) {
            assertThrows(SignInStepRefusedException.class, () -> verifyCode(other, wrong(otherCode)));
        }
        // Nine wrong tries are on record. The tenth arrives while the right code's try is being taken.
        var otherRow = store.codes.get(store.codes.size() - 1);
        store.duringTry = () -> otherRow.tries++;
        refused("HELD", HttpStatus.TOO_MANY_REQUESTS, () -> verifyCode(open, code));
        assertThat(challenge(open).usedAt()).isNull();
        assertThat(store.passes).isEmpty();

        // Alone, the tenth try is still taken: nine wrong tries do not hold a right code.
        store.duringTry = null;
        later(Duration.ofMinutes(61));
        fiveWrong("staff-3", "c@example.com");
        String last = ask("staff-3");
        send(last, DEV);
        String lastCode = lastCode();
        for (int i = 0; i < 4; i++) {
            assertThrows(SignInStepRefusedException.class, () -> verifyCode(last, wrong(lastCode)));
        }
        assertEquals("access", verifyCode(last, lastCode).getAccessToken());
    }

    @Test
    void twentyWrongCodesAnHourHoldTheAddressListedOrNot() {
        for (String email : List.of(DEV, "other@example.com")) {
            for (int i = 0; i < 4; i++) {
                fiveWrong(email.charAt(0) + "-" + i, email);
            }
            refused("HELD", HttpStatus.TOO_MANY_REQUESTS, () -> send(ask("staff-9"), email));
        }
    }

    @Test
    void rightCodesDoNotCountAsWrong() {
        for (int i = 0; i < 10; i++) {
            openPass("staff-1");
        }
        assertEquals(0, store.wrongByTarget("staff-1", now.minus(Duration.ofHours(1))));
    }

    // ── The pass ──

    @Test
    void aPassOpensFourMoreAccountsWithoutACode() throws Exception {
        String pass = openPass("staff-1");
        for (int i = 2; i <= 5; i++) {
            JwtResponseDto answer = continueWith(ask("staff-" + i), pass);
            assertEquals("access", answer.getAccessToken());
            assertEquals(5 - i, answer.getSupportPass().accountsLeft());
            assertThat(new ObjectMapper().writeValueAsString(answer))
                    .contains("\"support_pass\":{\"expires_in\":18000,\"accounts_left\":" + (5 - i) + ",\"accounts\":5}");
        }
        // Going back to one that counts takes no slot, also on a full pass.
        assertEquals(0, continueWith(ask("staff-3"), pass).getSupportPass().accountsLeft());

        String sixth = ask("staff-6");
        refused("SUPPORT_PASS_FULL", HttpStatus.CONFLICT, () -> continueWith(sixth, pass));
        assertNull(challenge(sixth).usedAt());
        assertEquals(6, store.uses.size());
        // A new code on the same screen opens a new pass.
        send(sixth, DEV);
        assertEquals(4, verifyCode(sixth, lastCode()).getSupportPass().accountsLeft());
        verify(mailer, times(2)).send(any(), any(), any(), any(), any());
    }

    @Test
    void theSameAccountTwiceUsesOneSlot() {
        String pass = openPass("staff-1");
        assertEquals(4, continueWith(ask("staff-1"), pass).getSupportPass().accountsLeft());
        assertEquals(2, store.uses.size());
    }

    private void assertEnded(String pass) {
        String challenge = ask("staff-2");
        refused("SUPPORT_PASS_ENDED", HttpStatus.UNAUTHORIZED, () -> continueWith(challenge, pass));
        assertNull(challenge(challenge).usedAt());
        assertEquals(0, challenge(challenge).failedAttempts());
    }

    @Test
    void aPassEndsWithItsTime() {
        String pass = openPass("staff-1");
        later(Duration.ofHours(5).minusSeconds(1));
        assertEquals(1, continueWith(ask("staff-1"), pass).getSupportPass().expiresIn());
        later(Duration.ofSeconds(1));
        assertEnded(pass);
    }

    @Test
    void aPassEndsWhenItIsRevoked() {
        String pass = openPass("staff-1");
        store.revokePass(store.passes.keySet().iterator().next(), "platform-1", REASON, now);
        assertEnded(pass);
    }

    @Test
    void aPassEndsWhenItsAddressLeavesTheList() {
        String pass = openPass("staff-1");
        list("someone@example.com");
        assertEnded(pass);
        list(DEV);
        assertEquals("access", continueWith(ask("staff-2"), pass).getAccessToken());
    }

    @Test
    void anUnknownPassHasEnded() {
        for (String none : new String[] { null, "", " ", "x", "y".repeat(5000), SecondStepCrypto.newOpaqueValue() }) {
            assertEnded(none);
        }
    }

    // ── Accounts that are never opened ──

    private void assertRefusedAfterProofOnly(User target) {
        String pass = openPass("staff-1");
        int passes = store.passes.size();
        String challenge = ask(target, SignInRoute.ADMIN_PASSWORD);
        send(challenge, DEV);
        String code = lastCode();
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, wrong(code)));
        refused("SUPPORT_REFUSED", HttpStatus.FORBIDDEN, () -> verifyCode(challenge, code));
        refused("SUPPORT_REFUSED", HttpStatus.FORBIDDEN, () -> continueWith(challenge, pass));
        assertNull(challenge(challenge).usedAt());
        assertEquals(passes, store.passes.size());
        assertEquals(1, store.uses.size());
    }

    @Test
    void aPlatformSuperAdminIsRefused() {
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("platform-1")).thenReturn(true);
            assertRefusedAfterProofOnly(staff("platform-1"));
        }
    }

    @Test
    void anAccountWithAListedAddressIsRefused() {
        assertRefusedAfterProofOnly(staff("dev-1", " Dev@Example.com "));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "  ", " , " })
    void withoutASuperAdminListEveryAccountIsRefused(String ids, CapturedOutput output) {
        support.superAdminIds = () -> ids;
        String challenge = ask("staff-1");
        send(challenge, DEV);
        refused("SUPPORT_REFUSED", HttpStatus.FORBIDDEN, () -> verifyCode(challenge, lastCode()));
        assertThat(output).contains("why=no_admin_list");
        assertThat(store.passes).isEmpty();
    }

    // ── Finishing ──

    @Test
    void theDeviceLimitUsesNoSlotAndStillGivesThePass() throws Exception {
        when(learnerAuthManager.finishPasswordLogin(any(), any(), anyString()))
                .thenAnswer(inv -> JwtResponseDto.builder().sessionLimitExceeded(true).activeSessions(List.of()).build())
                .thenAnswer(inv -> tokens());
        String challenge = ask(staff("staff-1"), SignInRoute.LEARNER_PASSWORD);
        send(challenge, DEV);
        JwtResponseDto limited = verifyCode(challenge, lastCode());
        assertTrue(limited.isSessionLimitExceeded());
        assertNull(limited.getAccessToken());
        assertEquals(5, limited.getSupportPass().accountsLeft());
        assertEquals("NOT_FINISHED", store.uses.get(0).outcome);
        assertNull(challenge(challenge).usedAt());

        JwtResponseDto finished = continueWith(challenge, limited.getSupportPass().value());
        assertEquals("access", finished.getAccessToken());
        assertEquals(4, finished.getSupportPass().accountsLeft());
        verify(learnerAuthManager, times(2)).finishPasswordLogin(any(), any(), eq(SecondStepLevel.SUPPORT));
    }

    @Test
    void aSignInThatFailsTakesNoSlot() {
        when(authManager.finishPasswordLogin(any(), any(), anyString())).thenThrow(new IllegalStateException("db"));
        String challenge = ask("staff-1");
        send(challenge, DEV);
        assertThrows(IllegalStateException.class, () -> verifyCode(challenge, lastCode()));
        assertEquals("NOT_FINISHED", store.uses.get(0).outcome);
    }

    @Test
    void anOutcomeThatCannotBeSavedDoesNotFailTheSignIn(CapturedOutput output) {
        store.failOutcome = SupportSignInStore.SIGNED_IN;
        openPass("staff-1");
        assertEquals("STARTED", store.uses.get(0).outcome);
        assertThat(output).contains("TWO_STEP_SUPPORT_OUTCOME_NOT_SAVED").contains("accounts=1/5");
    }

    @Test
    void theInstituteKeptIsOneWhereTheAccountIsStaff() {
        User user = staff("staff-1");
        String challenge = gate.decide(user, SignInRoute.ADMIN_PASSWORD,
                SignInContext.builder().instituteId("inst-other").build()).challenge().getChallenge();
        send(challenge, DEV);
        verifyCode(challenge, lastCode());
        assertEquals("inst-a", store.uses.get(0).use.instituteId());
    }

    @Test
    void longTextsAreCutToTheirColumns() {
        String challenge = ask("staff-1");
        send(challenge, DEV);
        support.verify(new SignInStepRequests.SupportVerify(challenge, lastCode(), " " + "r".repeat(500) + "\u0000 "),
                new SupportSignInService.RequestInfo("1".repeat(80), "u".repeat(900)));
        var use = store.uses.get(0).use;
        assertEquals(500, use.reason().length());
        assertEquals(64, use.ip().length());
        assertEquals(400, use.userAgent().length());
    }

    @Test
    void theUsualMarkersAreWritten(CapturedOutput output) {
        openPass("staff-1");
        String tag = SupportSignInSettings.tag(SupportSignInSettings.key(DEV));
        assertThat(output).contains("TWO_STEP_SUPPORT_CODE_ASKED user=staff-1 inst=inst-a route=ADMIN_PASSWORD "
                        + "client=ADMIN_PORTAL dev=" + tag + " listed=true")
                .contains("TWO_STEP_SUPPORT_PASS_MADE").contains("TWO_STEP_SUPPORT_SIGN_IN").contains("accounts=1/5")
                .containsPattern("TWO_STEP_PASSED user=staff-1 .*method=SUPPORT");
    }

    @Test
    void aVimotionPasswordSignInFinishesThroughItsOwnSignIn() {
        when(vimotionAuthManager.finishPasswordLogin(any(), any(), anyString())).thenAnswer(inv -> tokens());
        String challenge = ask(staff("staff-1"), SignInRoute.VIMOTION_PASSWORD);
        send(challenge, DEV);
        JwtResponseDto answer = verifyCode(challenge, lastCode());

        verify(vimotionAuthManager).finishPasswordLogin(argThat(u -> "staff-1".equals(u.getId())), any(),
                eq(SecondStepLevel.SUPPORT));
        verify(authManager, never()).finishPasswordLogin(any(), any(), anyString());
        assertEquals("access", answer.getAccessToken());
        assertEquals("VIMOTION_PASSWORD", store.uses.get(0).use.route());
        assertEquals("SIGNED_IN", store.uses.get(0).outcome);
    }

    @Test
    void aRouteWithoutAStepScreenNeverTakesIt() {
        assertEquals(false, SupportSignInService.offeredOn(SignInRoute.PANEL_PASSWORD));
    }

    // ── When it is not offered ──

    @ParameterizedTest
    @EnumSource(value = SignInRoute.class, names = { "TRUSTED_LINK", "OAUTH_GITHUB" })
    void linksAndGitHubDoNotTakeIt(SignInRoute route) {
        String challenge = ask(staff("staff-1"), route);
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> send(challenge, DEV));
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> verifyCode(challenge, "12345678"));
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> continueWith(challenge, "x"));
        assertThat(store.calls).isEmpty();
    }

    @Test
    void anEmptyListTurnsEveryRouteOff() {
        String pass = openPass("staff-1");
        store.calls.clear();
        list("");
        String challenge = ask("staff-2");
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> send(challenge, DEV));
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> verifyCode(challenge, "12345678"));
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> continueWith(challenge, pass));
        assertThat(store.calls).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = { "off", "log" })
    void offAndLogAskNobody(String mode) {
        gate = new SignInStepGate(challenges, roles, mode, "", "");
        list(DEV);
        assertTrue(gate.decide(staff("staff-1"), SignInRoute.ADMIN_PASSWORD, new SignInContext()).proceeds());
        assertThat(challenges.challengesByHash).isEmpty();
    }

    @Test
    void aChallengeIsNeeded() {
        refused("INVALID_CHALLENGE", HttpStatus.UNAUTHORIZED, () -> send(null, DEV));
        refused("INVALID_CHALLENGE", HttpStatus.UNAUTHORIZED, () -> send(SecondStepCrypto.newOpaqueValue(), DEV));
        String challenge = ask("staff-1");
        send(challenge, DEV);
        later(Duration.ofMinutes(11));
        refused("INVALID_CHALLENGE", HttpStatus.UNAUTHORIZED, () -> verifyCode(challenge, lastCode()));
        String used = ask("staff-1");
        challenges.markUsed(challenge(used).id(), now);
        refused("INVALID_CHALLENGE", HttpStatus.UNAUTHORIZED, () -> send(used, DEV));
    }

    @Test
    void aBadReasonIsRefusedBeforeATryIsTaken() {
        String pass = openPass("staff-1");
        String challenge = ask("staff-1");
        send(challenge, DEV);
        String code = lastCode();
        for (String bad : new String[] { null, "", "  abc ", "\u200Babcd\u200B", "x".repeat(501) }) {
            refused("SUPPORT_DETAILS", HttpStatus.BAD_REQUEST,
                    () -> support.verify(new SignInStepRequests.SupportVerify(challenge, code, bad), FROM));
            refused("SUPPORT_DETAILS", HttpStatus.BAD_REQUEST,
                    () -> support.continueWithPass(new SignInStepRequests.SupportContinue(challenge, pass, bad), FROM));
        }
        assertEquals(0, store.latestCode(challenge(challenge).id()).orElseThrow().failedAttempts());
        verifyCode(challenge, code);
    }

    // ── The mail ──

    @Test
    void theMailHoldsTheCodeLateAndNoBrand() {
        SupportSignInMailer real = new SupportSignInMailer(notifications);
        when(notifications.sendPlatformEmail(any())).thenReturn("SENT");
        real.send(null, null, "12345678", "staff-1", "tag");
        verify(notifications, never()).sendPlatformEmail(any());
        real.send(DEV, "te***@e***.org", "12345678", "staff-1", "tag");
        verify(notifications).sendPlatformEmail(argThat((PlatformEmail m) -> DEV.equals(m.to())
                && "Your support sign-in code".equals(m.subject()) && m.body().contains("1234 5678")
                && m.body().contains("(te***@e***.org)") && m.body().indexOf("1234 5678") > 50
                && !m.body().toLowerCase().contains("vacademy")
                // The message log is asked to keep a note, not the text with the code.
                && Boolean.FALSE.equals(m.keepText())));
        assertThat(SupportSignInMailer.body(null, "12345678")).contains("to a staff account with support sign-in");
    }

    @Test
    void aMailThatIsNotSentIsLoggedWithoutTheAddress(CapturedOutput output) {
        SupportSignInMailer real = new SupportSignInMailer(notifications);
        when(notifications.sendPlatformEmail(any())).thenReturn("SKIPPED_BLOCKED")
                .thenThrow(new IllegalStateException("no route to " + DEV));
        real.send(DEV, null, "12345678", "staff-1", "tag");
        real.send(DEV, null, "12345678", "staff-1", "tag");
        assertThat(output).contains("TWO_STEP_SUPPORT_CODE_NOT_SENT user=staff-1 dev=tag outcome=SKIPPED_BLOCKED")
                .contains("error=IllegalStateException").doesNotContain(DEV).doesNotContain("12345678");
    }

    @Test
    void codesHaveEightDigits() {
        for (int i = 0; i < 500; i++) {
            assertThat(SecondStepCrypto.newDigits(8)).matches("\\d{8}");
        }
    }
}
