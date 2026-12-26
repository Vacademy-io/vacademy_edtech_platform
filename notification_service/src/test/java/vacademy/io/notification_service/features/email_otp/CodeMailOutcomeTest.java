package vacademy.io.notification_service.features.email_otp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.institute.OriginInstituteResolver;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.notification_service.controller.EmailController;
import vacademy.io.notification_service.controller.OtpInternalController;
import vacademy.io.notification_service.features.email_otp.entity.EmailOtp;
import vacademy.io.notification_service.features.email_otp.repository.OtpRepository;
import vacademy.io.notification_service.features.email_otp.service.OTPService;
import vacademy.io.notification_service.features.email_otp.service.OTPService.CodeMail;
import vacademy.io.notification_service.service.EmailService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A signed internal caller learns what became of a code mail; the open route's answer never changes. */
class CodeMailOutcomeTest {

    private static final String TO = "person37@example.com";
    private static final String TEXT = "Email OTP sent successfully";

    private OtpRepository repo;
    private EmailService email;
    private OTPService service;
    private OtpInternalController internal;

    @BeforeEach
    void setUp() {
        repo = mock(OtpRepository.class);
        email = mock(EmailService.class);
        service = new OTPService();
        ReflectionTestUtils.setField(service, "otpRepository", repo);
        ReflectionTestUtils.setField(service, "emailService", email);
        ReflectionTestUtils.setField(service, "originInstituteResolver", mock(OriginInstituteResolver.class));
        ReflectionTestUtils.setField(service, "productConfigClient", mock(ProductConfigClient.class));
        when(repo.save(any(EmailOtp.class))).thenAnswer(inv -> inv.getArgument(0));
        internal = new OtpInternalController();
        ReflectionTestUtils.setField(internal, "otpService", service);
        ReflectionTestUtils.setField(internal, "emailService", email);
    }

    private void theMailGoesOut(boolean out) {
        when(email.sendEmailOtp(eq(TO), any(), any(), any(), any(), any(), any())).thenReturn(out);
    }

    private ResponseEntity<String> ask() {
        return internal.sendEmailOtp(EmailOTPRequest.builder().to(TO).service("auth-service").build(), "inst-1");
    }

    private void answers(CodeMail outcome) {
        ResponseEntity<String> answer = ask();
        assertEquals(200, answer.getStatusCode().value());
        assertEquals(TEXT, answer.getBody());
        assertEquals(outcome.name(), answer.getHeaders().getFirst("X-Code-Mail"));
    }

    @Test
    void aCodeThatWentOut() {
        theMailGoesOut(true);
        answers(CodeMail.SENT);
        assertTrue(service.sendEmailOtp(TO, null, "auth", "Asha", "inst-1"));
    }

    @Test
    void anAddressThatTakesNoMail() {
        theMailGoesOut(false);
        answers(CodeMail.ADDRESS_REFUSED);
        // The plain answer stays what it was: it says nothing about the address.
        assertTrue(service.sendEmailOtp(TO, null, "auth", "Asha", "inst-1"));
    }

    @Test
    void tooManyCodesToOneAddress() {
        when(repo.countRecentForEmail(eq(TO), anyInt())).thenReturn(5L);
        answers(CodeMail.TOO_MANY);
        assertFalse(service.sendEmailOtp(TO, null, "auth", "Asha", "inst-1"));
        verifyNoInteractions(email);
    }

    @Test
    void aMailThatFailed() {
        when(email.sendEmailOtp(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("smtp down"));
        answers(CodeMail.FAILED);
        assertFalse(service.sendEmailOtp(TO, null, "auth", "Asha", "inst-1"));
    }

    @Test
    void theOpenRouteSaysTheSameForEveryAddress() {
        EmailController open = mock(EmailController.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(open, "otpService", service);
        EmailOTPRequest request = EmailOTPRequest.builder().to(TO).service("signup").build();
        theMailGoesOut(true);
        ResponseEntity<String> taken = open.sendEmailOtp(request, "inst-1");
        theMailGoesOut(false);
        ResponseEntity<String> refused = open.sendEmailOtp(request, "inst-1");
        assertEquals(taken, refused);
        assertEquals(TEXT, refused.getBody());
        assertTrue(refused.getHeaders().isEmpty());
    }

    @Test
    void theQuestionSendsNothing() {
        when(email.takesMail(TO)).thenReturn(false);
        when(email.takesMail("other@example.com")).thenReturn(true);
        assertEquals(false, internal.emailTakesMail(EmailOTPRequest.builder().to(TO).build()).getBody());
        assertEquals(true, internal.emailTakesMail(EmailOTPRequest.builder().to("other@example.com").build()).getBody());
        verifyNoInteractions(repo);
    }
}
