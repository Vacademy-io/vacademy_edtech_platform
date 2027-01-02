package vacademy.io.notification_service.features.email_otp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.notification_service.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.notification_service.features.email_otp.entity.EmailOtp;
import vacademy.io.notification_service.features.email_otp.repository.OtpRepository;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A code works once; a code entered to sign in, once per completed sign-in. */
class OtpSingleUseTest {

    private static final String CODE = "123456";

    private final OtpRepository repo = mock(OtpRepository.class);
    private final EmailOtp row = EmailOtp.builder().id("otp-1").email("a@example.com").service("login").otp(CODE).build();
    private boolean heldTooLong;
    private boolean usedMomentsAgo;

    /** The repository's updates, on one row. */
    OtpSingleUseTest() {
        when(repo.takeVerifyAttempt(anyString(), anyInt())).thenAnswer(i -> take(i.getArgument(1), false));
        when(repo.takeVerifyAttemptUnused(anyString(), anyInt())).thenAnswer(i -> take(i.getArgument(1), true));
        when(repo.consumeVerified("otp-1")).thenAnswer(i -> used() ? 0 : set("true"));
        when(repo.markVerified("otp-1")).thenAnswer(i -> set("true"));
        when(repo.holdForLogin("otp-1")).thenAnswer(i -> used() ? 0 : set("held:0"));
        when(repo.countHeldLongerThan(eq("otp-1"), anyInt()))
                .thenAnswer(i -> heldTooLong && row.getIsVerified().startsWith("held:") ? 1L : 0L);
        when(repo.countUsedWithin(eq("otp-1"), anyInt())).thenAnswer(i -> usedMomentsAgo && used() ? 1L : 0L);
    }

    private boolean used() {
        return row.getIsVerified().equals("true") || row.getIsVerified().startsWith("used:");
    }

    private int set(String state) {
        row.setIsVerified(state);
        return 1;
    }

    private int take(int max, boolean unusedOnly) {
        String s = row.getIsVerified();
        int wrong = s.length() > 5 && s.charAt(4) == ':' ? Integer.parseInt(s.substring(5)) : 0;
        if ((unusedOnly && used()) || wrong >= max) return 0;
        return set((used() ? "used:" : s.startsWith("held:") ? "held:" : "fail:") + (wrong + 1));
    }

    private boolean enter(String code, boolean forLogin) {
        return OTPService.checkCode(repo, row, code, forLogin);
    }

    private boolean completeLogin() {
        return OTPService.useForLogin(repo, Optional.of(row));
    }

    private static void mode(String mode) {
        new OTPService().setSingleUseMode(mode);
    }

    @AfterEach
    void reset() {
        mode("enforce");
        new OTPService().setAccountLimit("enforce", 15, 60);
        new OTPService().setRepeatGraceSeconds(20);
    }

    @Test
    void defaultsEnforce() throws Exception {
        assertTrue(OTPService.singleUseEnforced);
        assertEquals(OTPService.LimitMode.ENFORCE, OTPService.accountLimitMode);
        assertEquals("${otp.single-use.mode:enforce}", OTPService.class
                .getDeclaredMethod("setSingleUseMode", String.class).getAnnotation(Value.class).value());
        assertEquals("${otp.account-limit.mode:enforce}", OTPService.class
                .getDeclaredMethod("setAccountLimit", String.class, int.class, int.class)
                .getParameters()[0].getAnnotation(Value.class).value());
    }

    @Test
    void logModeStillAcceptsAUsedCode() {
        mode("log");
        assertTrue(enter(CODE, false));
        assertTrue(enter(CODE, false));
        assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        assertEquals("true", row.getIsVerified());
    }

    @Test
    void logModeRemembersACodeWasUsedAfterAWrongEntry() {
        mode("log");
        assertTrue(enter(CODE, false));
        assertFalse(enter("000000", false));
        assertEquals("used:1", row.getIsVerified());
    }

    @Test
    void aCodeCheckedOnItsOwnWorksOnce() {
        mode("enforce");
        assertTrue(enter(CODE, false));
        assertFalse(enter(CODE, false));
        assertFalse(enter(CODE, true));
    }

    @Test
    void theSameCodeWorksAgainUntilTheSignInCompletes() {
        mode("enforce");
        // Device-limit screen: each try is answered with the list of sessions, no tokens.
        for (int i = 0; i < 10; i++) assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        assertFalse(enter(CODE, true));
        assertFalse(enter(CODE, false));
        assertFalse(completeLogin());
    }

    @Test
    void aFormSentTwiceSignsInOnce() {
        mode("enforce");
        assertTrue(enter(CODE, true));
        assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        assertFalse(completeLogin());
    }

    @Test
    void aSignInSentTwiceMomentsApartSucceedsBothTimes() {
        mode("enforce");
        assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        usedMomentsAgo = true;
        assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        assertEquals("true", row.getIsVerified());
    }

    @Test
    void theRepeatGraceIsForSignInsOnlyAndShort() {
        mode("enforce");
        assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        usedMomentsAgo = true;
        assertFalse(enter(CODE, false));
        usedMomentsAgo = false;
        assertFalse(enter(CODE, true));
        assertFalse(completeLogin());
    }

    @Test
    void wrongEntriesCountDuringTheRepeatGrace() {
        mode("enforce");
        assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        usedMomentsAgo = true;
        for (int i = 0; i < 5; i++) assertFalse(enter("000000", true));
        assertFalse(enter(CODE, true));
    }

    @Test
    void theRepeatGraceCanBeTurnedOff() {
        mode("enforce");
        new OTPService().setRepeatGraceSeconds(0);
        assertTrue(enter(CODE, true));
        assertTrue(completeLogin());
        usedMomentsAgo = true;
        assertFalse(enter(CODE, true));
        assertFalse(completeLogin());
    }

    @Test
    void anUnfinishedSignInKeepsTheCodeForTheGraceOnly() {
        mode("enforce");
        assertTrue(enter(CODE, true));
        heldTooLong = true;
        assertFalse(enter(CODE, true));
        mode("log");
        assertTrue(enter(CODE, true));
    }

    @Test
    void wrongEntriesStillCountWhileTheCodeIsKept() {
        mode("enforce");
        assertTrue(enter(CODE, true));
        for (int i = 0; i < 5; i++) assertFalse(enter("000000", true));
        assertFalse(enter(CODE, true));
    }

    @Test
    void enforceRefusesTheSecondOfTwoSimultaneousChecks() {
        mode("enforce");
        when(repo.consumeVerified("otp-1")).thenReturn(0);
        assertFalse(enter(CODE, false));
    }

    @Test
    void anUnknownCodeCompletesNothingWhenEnforcing() {
        mode("log");
        assertTrue(OTPService.useForLogin(repo, Optional.empty()));
        mode("enforce");
        assertFalse(OTPService.useForLogin(repo, Optional.empty()));
    }

    @Test
    void newCodesDoNotGiveNewTriesPastTheAccountLimit() {
        mode("log");
        when(repo.countWrongForEmail("a@example.com", 60)).thenReturn(14L, 15L, 15L, 15L);
        new OTPService().setAccountLimit("enforce", 15, 60);
        assertTrue(enter(CODE, true));
        assertThrows(VacademyException.class, () -> enter(CODE, true));
        new OTPService().setAccountLimit("log", 15, 60);
        assertTrue(enter(CODE, true));
        new OTPService().setAccountLimit("off", 15, 60);
        assertTrue(enter(CODE, true));
    }

    @Test
    void theAccountLimitCoversWhatsAppCodes() {
        mode("log");
        row.setEmail(null);
        row.setPhoneNumber("910000000000");
        when(repo.countWrongForPhone("910000000000", 60)).thenReturn(15L);
        new OTPService().setAccountLimit("enforce", 15, 60);
        assertThrows(VacademyException.class, () -> enter(CODE, false));
    }

    @Test
    void theLoginMarkTravelsInBothRequests() throws Exception {
        ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();
        EmailOTPRequest sent = EmailOTPRequest.builder().to("a@example.com").otp(CODE).forLogin(true).build();
        assertEquals(Boolean.TRUE, mapper.readValue(mapper.writeValueAsString(sent), EmailOTPRequest.class).getForLogin());
        assertNull(mapper.readValue("{\"to\":\"a@example.com\",\"otp\":\"1\"}", EmailOTPRequest.class).getForLogin());
        assertEquals(Boolean.TRUE, mapper.readValue("{\"phone_number\":\"1\",\"for_login\":true}",
                WhatsAppOTPVerifyRequest.class).getForLogin());
    }
}
