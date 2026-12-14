package vacademy.io.notification_service.features.email_otp.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.email_otp.entity.EmailOtp;
import vacademy.io.notification_service.features.email_otp.repository.OtpRepository;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OtpSingleUseTest {

    private final OtpRepository repo = mock(OtpRepository.class);

    private static EmailOtp otp(String state) {
        EmailOtp otp = EmailOtp.builder().email("a@example.com").service("login").otp("123456").build();
        otp.setId("otp-1");
        otp.setIsVerified(state);
        return otp;
    }

    @AfterEach
    void reset() {
        new OTPService().setSingleUseMode("log");
    }

    @Test
    void defaultModeIsLog() {
        assertFalse(OTPService.singleUseEnforced);
    }

    @Test
    void logModeStillAcceptsAUsedCode() {
        new OTPService().setSingleUseMode("log");
        when(repo.takeVerifyAttempt(anyString(), anyInt())).thenReturn(1);

        assertTrue(OTPService.checkCode(repo, otp("true"), "123456"));
        verify(repo).markVerified("otp-1");
    }

    @Test
    void enforceAcceptsAFreshCodeOnce() {
        new OTPService().setSingleUseMode("enforce");
        when(repo.takeVerifyAttemptUnused(anyString(), anyInt())).thenReturn(1);
        when(repo.consumeVerified("otp-1")).thenReturn(1);

        assertTrue(OTPService.checkCode(repo, otp("false"), "123456"));
        verify(repo, never()).markVerified(anyString());
    }

    @Test
    void enforceRefusesAUsedCodeWithoutTakingAnAttempt() {
        new OTPService().setSingleUseMode("enforce");

        assertFalse(OTPService.checkCode(repo, otp("true"), "123456"));
        verify(repo, never()).takeVerifyAttemptUnused(anyString(), anyInt());
        verify(repo, never()).takeVerifyAttempt(anyString(), anyInt());
    }

    @Test
    void enforceRefusesTheSecondOfTwoSimultaneousChecks() {
        new OTPService().setSingleUseMode("enforce");
        when(repo.takeVerifyAttemptUnused(anyString(), anyInt())).thenReturn(1);
        when(repo.consumeVerified("otp-1")).thenReturn(0);

        assertFalse(OTPService.checkCode(repo, otp("fail:1"), "123456"));
    }

    @Test
    void enforceStillCountsWrongCodes() {
        new OTPService().setSingleUseMode("enforce");
        when(repo.takeVerifyAttemptUnused(anyString(), anyInt())).thenReturn(1, 0);

        assertFalse(OTPService.checkCode(repo, otp("false"), "000000"));
        assertFalse(OTPService.checkCode(repo, otp("fail:5"), "123456"));
        verify(repo, never()).consumeVerified(anyString());
    }
}
