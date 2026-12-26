package vacademy.io.notification_service.features.email_otp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.email_otp.entity.EmailOtp;
import vacademy.io.notification_service.features.email_otp.repository.OtpRepository;
import vacademy.io.notification_service.features.email_otp.service.OTPService;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.service.WhatsAppOTPService;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A code opens an account only when it was carried by the platform or by an institute the sign-in accepts. */
class OtpCarrierTest {

    private static final String PHONE = "919999999999";
    private static final String EMAIL = "person37@example.com";

    private final OtpRepository repo = mock(OtpRepository.class);
    private final WhatsAppOTPService whatsApp = new WhatsAppOTPService();
    private final OTPService email = new OTPService();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(whatsApp, "otpRepository", repo);
        ReflectionTestUtils.setField(email, "otpRepository", repo);
        ReflectionTestUtils.setField(email, "emailService", mock(EmailService.class));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(repo.takeVerifyAttempt(any(), anyInt())).thenReturn(1);
        when(repo.consumeVerified(any())).thenReturn(1);
        when(repo.holdForLogin(any())).thenReturn(1);
        // Whether a used code still works has its own test; here the carrier decides.
        ReflectionTestUtils.invokeMethod(email, "setSingleUseMode", "log");
    }

    @AfterEach
    void reset() {
        ReflectionTestUtils.invokeMethod(email, "setSingleUseMode", "enforce");
    }

    private void whatsAppCodeCarriedBy(String carrier) {
        when(repo.findTopByPhoneNumberAndTypeOrderByCreatedAtDesc(PHONE, "WHATSAPP")).thenReturn(Optional.of(
                EmailOtp.builder().id("otp-1").phoneNumber(PHONE).type("WHATSAPP").otp("123456").carrier(carrier)
                        .createdAt(new Date()).build()));
    }

    private boolean signIn(List<String> carriers) {
        return whatsApp.verifyWhatsAppOtp(PHONE, "123456", true, carriers);
    }

    @Test
    void anInstitutesCodeOpensOnlyAccountsItMayHandle() {
        whatsAppCodeCarriedBy("inst-1");
        assertTrue(signIn(List.of("inst-1", "inst-2")));
        assertFalse(signIn(List.of("inst-2")));
        assertFalse(signIn(List.of()));
    }

    @Test
    void aRefusedCarrierUsesUpNoTry() {
        whatsAppCodeCarriedBy("inst-1");
        signIn(List.of("inst-2"));
        verify(repo, never()).takeVerifyAttempt(any(), anyInt());
        verify(repo, never()).holdForLogin(any());
    }

    @Test
    void thePlatformsCodeAlwaysWorks() {
        whatsAppCodeCarriedBy(null);
        assertTrue(signIn(List.of()));
        assertTrue(signIn(List.of("inst-2")));
    }

    @Test
    void aCheckThatNamesNoInstitutesAcceptsAnyCarrier() {
        whatsAppCodeCarriedBy("inst-1");
        assertTrue(whatsApp.verifyWhatsAppOtp(PHONE, "123456"));
        assertTrue(signIn(null));
    }

    @Test
    void aCodeInAnInstitutesOwnTemplateNamesItAndSignsNobodyIn() {
        email.sendCustomEmailOtp(EMAIL, "inst-1", null, "Confirm", "<p>{{otp}}</p>", null, "lead");
        ArgumentCaptor<EmailOtp> stored = ArgumentCaptor.forClass(EmailOtp.class);
        verify(repo).save(stored.capture());
        assertEquals("inst-1", stored.getValue().getCarrier());

        EmailOtp row = EmailOtp.builder().id("otp-2").email(EMAIL).otp("123456").carrier("inst-1")
                .createdAt(new Date()).build();
        when(repo.findTopByEmailOrderByCreatedAtDesc(EMAIL)).thenReturn(Optional.of(row));
        when(repo.findTopByEmailAndCarrierIsNullOrderByCreatedAtDesc(EMAIL)).thenReturn(Optional.empty());
        assertTrue(email.verifyEmailOtp("123456", EMAIL, false));
        assertFalse(email.verifyEmailOtp("123456", EMAIL, true));
    }
}
