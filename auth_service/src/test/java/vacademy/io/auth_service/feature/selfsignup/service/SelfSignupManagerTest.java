package vacademy.io.auth_service.feature.selfsignup.service;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.RegisterRequest;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupOtpRequest;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupRequest;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.product.ProductConfigDTO;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SelfSignupManagerTest {

    @Mock NotificationService notificationService;
    @Mock UserRepository userRepository;
    @Mock AuthManager authManager;
    @Mock SelfSignupTokenService tokenService;
    @Mock SelfSignupRateLimiter rateLimiter;
    @Mock Claims claims;
    @Mock ProductConfigClient productConfigClient;
    @Mock SelfSignupAlertClient alertClient;

    @InjectMocks SelfSignupManager manager;

    @BeforeEach
    void freeEmailAndUsername() {
        when(productConfigClient.get(anyString())).thenReturn(Optional.empty());
        when(productConfigClient.get("evalezy")).thenReturn(Optional.of(ProductConfigDTO.builder()
                .productKey("evalezy").displayName("Evalezy").fromEmail("hello@evalezy.com").fromName("Evalezy")
                .trialDays(3).selfSignupEnabled(true).appPath("/evalezy").logoUrl("/l.svg").build()));
        when(userRepository.findFirstByEmailOrderByCreatedAtDesc(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        when(claims.get("email", String.class)).thenReturn("teacher@school.in");
        when(claims.get("method", String.class)).thenReturn(SelfSignupTokenService.METHOD_EMAIL_OTP);
        when(claims.get("name", String.class)).thenReturn("");
        when(claims.get("subject_id", String.class)).thenReturn("");
        when(claims.get("vendor_id", String.class)).thenReturn("");
        when(tokenService.verify("good")).thenReturn(claims);
        when(authManager.registerRootUser(any(), any())).thenReturn(JwtResponseDto.builder().accessToken("a").refreshToken("r").build());
    }

    private SelfSignupRequest valid() {
        SelfSignupRequest r = new SelfSignupRequest();
        r.setSignupToken("good");
        r.setProduct("evalezy");
        r.setFullName("A Teacher");
        r.setPhone("+91 98765-43210");
        r.setUsername("ateacher");
        r.setPassword("longenough1");
        r.setInstituteName("Sunrise School");
        r.setInstituteType("school");
        r.setTeachers(3);
        return r;
    }

    private static void assertEndsInDays(long days, RegisterRequest sent) {
        long left = sent.getInstitute().getDemoExpiresAt().getTime() - System.currentTimeMillis();
        long expected = days * 86_400_000L;
        assertTrue(left <= expected && left > expected - 60_000L, "trial ends " + days + " days from now");
    }

    private SelfSignupOtpRequest otp(String email) {
        SelfSignupOtpRequest r = new SelfSignupOtpRequest();
        r.setProduct("evalezy");
        r.setEmail(email);
        return r;
    }

    @Test
    void otpIsMailedUnderTheProductsName() {
        manager.requestOtp(otp(" Teacher@School.in "), "1.1.1.1");
        ArgumentCaptor<EmailOTPRequest> mail = ArgumentCaptor.forClass(EmailOTPRequest.class);
        verify(notificationService).sendOtp(mail.capture(), any());
        assertEquals("teacher@school.in", mail.getValue().getTo());
        assertTrue(mail.getValue().getSubject().contains("Evalezy"));
        assertEquals("evalezy", mail.getValue().getProduct());
    }

    @Test
    void otherProductsCannotSignUp() {
        SelfSignupOtpRequest r = otp("t@s.in");
        r.setProduct("vacademy");
        assertThrows(VacademyException.class, () -> manager.requestOtp(r, "1.1.1.1"));
        verifyNoInteractions(notificationService);
    }

    @Test
    void anExistingAccountGetsNoCode() {
        when(userRepository.findFirstByEmailOrderByCreatedAtDesc("t@s.in")).thenReturn(Optional.of(new User()));
        VacademyException e = assertThrows(VacademyException.class, () -> manager.requestOtp(otp("t@s.in"), "1.1.1.1"));
        assertTrue(e.getMessage().contains("log in"));
        verifyNoInteractions(notificationService);
    }

    @Test
    void aWrongCodeGetsNoToken() {
        when(notificationService.verifyOTP(any())).thenReturn(false);
        SelfSignupOtpRequest r = otp("t@s.in");
        r.setOtp("000000");
        assertThrows(VacademyException.class, () -> manager.verifyOtp(r));
        verify(tokenService, never()).issue(any(), any(), any(), any(), any());
    }

    @Test
    void signupCreatesAMarkedTrialWithTheProvenEmail() {
        SelfSignupRequest r = valid();
        manager.signup(r, "1.1.1.1");
        ArgumentCaptor<RegisterRequest> reg = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(reg.capture(), any());
        RegisterRequest sent = reg.getValue();
        assertEquals("teacher@school.in", sent.getEmail());
        assertEquals("ateacher", sent.getUserName());
        assertEquals("919876543210", sent.getMobileNumber());
        assertEquals("919876543210", sent.getInstitute().getPhone());
        assertEquals("evalezy", sent.getInstitute().getProduct());
        assertEquals("FREE_TRIAL", sent.getInstitute().getLeadTag());
        assertEquals(List.of("1"), sent.getInstitute().getModuleRequestIds());
        assertEndsInDays(3, sent);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFinishedSignupReportsTheEvent() {
        manager.signup(valid(), "1.1.1.1");
        ArgumentCaptor<java.util.Map<String, Object>> event = ArgumentCaptor.forClass(java.util.Map.class);
        verify(alertClient).signupCompleted(eq("evalezy"), event.capture());
        assertEquals("teacher@school.in", event.getValue().get("email"));
        assertEquals("919876543210", event.getValue().get("phone"));
        assertEquals("Sunrise School", event.getValue().get("institute_name"));
        // No utm tags on the visit: the event carries none.
        assertFalse(event.getValue().keySet().stream().anyMatch(k -> k.startsWith("utm_")), event.getValue().toString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theVisitsUtmTagsReachTheEventBesideTheSource() {
        SelfSignupRequest r = valid();
        r.setSource("website");
        r.setUtmSource(" instagram ");
        r.setUtmCampaign("launch");
        r.setUtmMedium(" ");
        r.setUtmTerm("x".repeat(300));
        manager.signup(r, "1.1.1.1");
        ArgumentCaptor<java.util.Map<String, Object>> event = ArgumentCaptor.forClass(java.util.Map.class);
        verify(alertClient).signupCompleted(eq("evalezy"), event.capture());
        assertEquals("website", event.getValue().get("source"));
        assertEquals("instagram", event.getValue().get("utm_source"));
        assertEquals("launch", event.getValue().get("utm_campaign"));
        assertFalse(event.getValue().containsKey("utm_medium"));
        assertEquals(SelfSignupManager.MAX_UTM, ((String) event.getValue().get("utm_term")).length());
    }

    @Test
    void aFailedSignupReportsNothing() {
        SelfSignupRequest r = valid();
        r.setPhone(null);
        assertThrows(VacademyException.class, () -> manager.signup(r, "1.1.1.1"));
        verifyNoInteractions(alertClient);
    }

    @Test
    void aMissingOrBadPhoneCreatesNothing() {
        for (String bad : new String[] {null, "", "12345", "1234567890123456"}) {
            SelfSignupRequest r = valid();
            r.setPhone(bad);
            assertThrows(VacademyException.class, () -> manager.signup(r, "1.1.1.1"), String.valueOf(bad));
        }
        verify(authManager, never()).registerRootUser(any(), any());
    }

    @Test
    void aBlankInstituteNameUsesTheTeachersName() {
        SelfSignupRequest r = valid();
        r.setInstituteName(" ");
        manager.signup(r, "1.1.1.1");
        ArgumentCaptor<RegisterRequest> reg = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(reg.capture(), any());
        assertEquals("A Teacher", reg.getValue().getInstitute().getInstituteName());
    }

    @Test
    void weakPasswordAndTakenUsernameCreateNothing() {
        SelfSignupRequest weak = valid();
        weak.setPassword("short");
        assertThrows(VacademyException.class, () -> manager.signup(weak, "1.1.1.1"));

        when(userRepository.findByUsername("ateacher")).thenReturn(Optional.of(new User()));
        assertThrows(VacademyException.class, () -> manager.signup(valid(), "1.1.1.1"));
        verify(authManager, never()).registerRootUser(any(), any());
    }

    @Test
    void googleNeedsNoPasswordAndLinksTheGoogleAccount() {
        when(claims.get("method", String.class)).thenReturn(SelfSignupTokenService.METHOD_GOOGLE);
        when(claims.get("name", String.class)).thenReturn("G Teacher");
        when(claims.get("subject_id", String.class)).thenReturn("sub1");
        when(claims.get("vendor_id", String.class)).thenReturn("google");
        SelfSignupRequest r = valid();
        r.setFullName(null);
        r.setUsername(null);
        r.setPassword(null);
        manager.signup(r, "1.1.1.1");
        ArgumentCaptor<RegisterRequest> reg = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(reg.capture(), any());
        assertEquals("G Teacher", reg.getValue().getFullName());
        assertEquals("sub1", reg.getValue().getSubjectId());
        assertNotNull(reg.getValue().getPassword());
    }

    @Test
    void aBadInstituteTypeIsRefused() {
        SelfSignupRequest r = valid();
        r.setInstituteType("hacker");
        assertThrows(VacademyException.class, () -> manager.signup(r, "1.1.1.1"));
    }

    @Test
    void aClosedProductCannotSignUp() {
        when(productConfigClient.get("evalezy")).thenReturn(Optional.of(ProductConfigDTO.builder()
                .productKey("evalezy").selfSignupEnabled(false).build()));
        assertThrows(VacademyException.class, () -> manager.requestOtp(otp("t@s.in"), "1.1.1.1"));
        verifyNoInteractions(notificationService);
    }

    @Test
    void trialDaysComeFromTheProductsSettings() {
        when(productConfigClient.get("evalezy")).thenReturn(Optional.of(ProductConfigDTO.builder()
                .productKey("evalezy").displayName("Evalezy").trialDays(10).selfSignupEnabled(true).build()));
        manager.signup(valid(), "1.1.1.1");
        ArgumentCaptor<RegisterRequest> reg = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(reg.capture(), any());
        assertEndsInDays(10, reg.getValue());
    }

    @Test
    void theScreensConfigHasNoSender() {
        assertEquals(3, manager.config("evalezy").getTrialDays());
        assertEquals("/evalezy", manager.config("evalezy").getAppPath());
    }

    /** A demo request whose email was proven by the code: its proof carries {@code provenEmail}. */
    private vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest demo(String provenEmail) {
        Claims proof = mock(Claims.class);
        when(proof.get("email", String.class)).thenReturn(provenEmail);
        when(tokenService.verify("proof:" + provenEmail)).thenReturn(proof);
        vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest r =
                new vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest();
        r.setProduct("evalezy");
        r.setFullName("Asha Verma");
        r.setSignupToken("proof:" + provenEmail);
        r.setEmail(provenEmail);
        r.setPhone("+91 98765 43210");
        r.setSource("demo");
        return r;
    }

    @Test
    void demoOpensNothingWithoutAProvenEmail() {
        when(tokenService.verify(null)).thenThrow(
                new VacademyException(org.springframework.http.HttpStatus.UNAUTHORIZED, "Please verify your email again"));
        vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest r = demo("asha@school.in");
        r.setSignupToken(null);
        assertThrows(VacademyException.class, () -> manager.demoSignup(r, "1.1.1.1"));
        verify(authManager, never()).registerRootUser(any(), any());
    }

    @Test
    void demoUsesTheProvenAddressNotTheTypedOne() {
        vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest r = demo("asha@school.in");
        r.setEmail("someone.else@example.com");
        manager.demoSignup(r, "1.1.1.1");
        ArgumentCaptor<RegisterRequest> sent = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(sent.capture(), any());
        assertEquals("asha@school.in", sent.getValue().getEmail());
        assertEquals("asha@school.in", sent.getValue().getInstitute().getEmail());
    }

    @Test
    void aDemoCodeIsNotSentToAnAddressTheDemoRefuses() {
        SelfSignupOtpRequest plus = new SelfSignupOtpRequest();
        plus.setProduct("evalezy");
        plus.setEmail("asha+2@gmail.com");
        plus.setDemo(true);
        assertThrows(VacademyException.class, () -> manager.requestOtp(plus, "1.1.1.1"));
        SelfSignupOtpRequest throwaway = new SelfSignupOtpRequest();
        throwaway.setProduct("evalezy");
        throwaway.setEmail("asha@mailinator.com");
        throwaway.setDemo(true);
        assertThrows(VacademyException.class, () -> manager.requestOtp(throwaway, "1.1.1.1"));
        verify(notificationService, never()).sendOtp(any(), anyString());

        // The full sign-up keeps allowing a "+tag" address, as before.
        SelfSignupOtpRequest trial = new SelfSignupOtpRequest();
        trial.setProduct("evalezy");
        trial.setEmail("asha+2@gmail.com");
        manager.requestOtp(trial, "1.1.1.1");
        verify(notificationService).sendOtp(any(), anyString());
    }

    @Test
    void demoOpensATrialWorkspaceTaggedForTheDemoCreditAmount() {
        JwtResponseDto tokens = manager.demoSignup(demo(" Asha@School.in "), "1.1.1.1");
        assertEquals("a", tokens.getAccessToken());
        ArgumentCaptor<RegisterRequest> sent = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(sent.capture(), any());
        RegisterRequest r = sent.getValue();
        assertEquals("asha@school.in", r.getEmail());
        assertEquals("919876543210", r.getMobileNumber());
        assertEquals("Asha Verma", r.getInstitute().getInstituteName());
        assertEquals("evalezy", r.getInstitute().getProduct());
        assertEquals("FREE_TRIAL", r.getInstitute().getLeadTag());
        assertEquals(List.of(SelfSignupManager.DEMO_PORTAL_TAG), r.getInstitute().getTags());
        assertTrue(r.getPassword().length() >= 12);
        assertEndsInDays(3, r);
        verify(rateLimiter).checkSignup("1.1.1.1");
        verify(alertClient).signupCompleted(eq("evalezy"), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theDemoPassesTheVisitsUtmTagsOn() {
        var r = demo("asha@school.in");
        r.setUtmSource("linkedin");
        r.setUtmCampaign("launch");
        manager.demoSignup(r, "1.1.1.1");
        ArgumentCaptor<java.util.Map<String, Object>> event = ArgumentCaptor.forClass(java.util.Map.class);
        verify(alertClient).signupCompleted(eq("evalezy"), event.capture());
        assertEquals("demo", event.getValue().get("source"));
        assertEquals("Demo portal", event.getValue().get("method"));
        assertEquals("linkedin", event.getValue().get("utm_source"));
        assertEquals("launch", event.getValue().get("utm_campaign"));
    }

    @Test
    void demoRefusesAnEmailThatAlreadyHasAnAccount() {
        when(userRepository.findFirstByEmailOrderByCreatedAtDesc("asha@school.in")).thenReturn(Optional.of(new User()));
        VacademyException e = assertThrows(VacademyException.class,
                () -> manager.demoSignup(demo("asha@school.in"), "1.1.1.1"));
        assertTrue(e.getMessage().contains("log in"));
        verify(authManager, never()).registerRootUser(any(), any());
    }

    @Test
    void demoRefusesPlusAliasesAndThrowawayInboxes() {
        assertThrows(VacademyException.class, () -> manager.demoSignup(demo("asha+2@gmail.com"), "1.1.1.1"));
        assertThrows(VacademyException.class, () -> manager.demoSignup(demo("asha@mailinator.com"), "1.1.1.1"));
        verify(authManager, never()).registerRootUser(any(), any());
    }

    @Test
    void demoNeedsANameAndAPhone() {
        vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest noName = demo("asha@school.in");
        noName.setFullName(" ");
        assertThrows(VacademyException.class, () -> manager.demoSignup(noName, "1.1.1.1"));
        vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest noPhone = demo("asha@school.in");
        noPhone.setPhone("123");
        assertThrows(VacademyException.class, () -> manager.demoSignup(noPhone, "1.1.1.1"));
        verify(authManager, never()).registerRootUser(any(), any());
    }

    @Test
    void demoIsClosedWhenSignUpIsClosed() {
        vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest r = demo("asha@school.in");
        r.setProduct("vacademy");
        assertThrows(VacademyException.class, () -> manager.demoSignup(r, "1.1.1.1"));
        verify(authManager, never()).registerRootUser(any(), any());
    }

    @Test
    void aBuySignUpGetsNoTrialAndWaitsForPayment() {
        SelfSignupRequest r = valid();
        r.setBuy(" Starter ");
        manager.signup(r, "1.1.1.1");
        ArgumentCaptor<RegisterRequest> sent = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(sent.capture(), any());
        assertEquals("LEAD", sent.getValue().getInstitute().getLeadTag());
        assertNull(sent.getValue().getInstitute().getDemoExpiresAt());
        assertEquals(List.of(SelfSignupManager.BUY_TAG), sent.getValue().getInstitute().getTags());
        verify(alertClient).signupCompleted(eq("evalezy"), any());
    }

    @Test
    void aTrialSignUpIsUnchangedWithoutBuy() {
        manager.signup(valid(), "1.1.1.1");
        ArgumentCaptor<RegisterRequest> sent = ArgumentCaptor.forClass(RegisterRequest.class);
        verify(authManager).registerRootUser(sent.capture(), any());
        assertEquals("FREE_TRIAL", sent.getValue().getInstitute().getLeadTag());
        assertEndsInDays(3, sent.getValue());
        assertNull(sent.getValue().getInstitute().getTags());
        assertNull(SelfSignupManager.buyingPlan("bad key!"));
    }
}
