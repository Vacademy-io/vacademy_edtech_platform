package vacademy.io.auth_service.feature.auth.manager;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.core.config.UserDetailsServiceImpl;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.NotificationTemplateConfigDTO;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.auth.service.PasswordResetManager;
import vacademy.io.auth_service.feature.auth.service.UniformAuthResponses;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.auth_service.feature.login_link.service.LoginCodeService;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.OriginInstituteResolver;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * security.auth.uniform-responses: off keeps every current answer; on, the code, forgot-password
 * and join-link routes answer the same for an unknown account as for a known one, and only send
 * when the account exists. AUTH_UNKNOWN_ACCOUNT is logged in both states, without identifiers.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UniformAuthResponsesTest {

    private static final String KNOWN = "known@example.com";
    private static final String UNKNOWN = "nobody@example.com";
    private static final String KNOWN_PHONE = "919800000001";
    private static final String UNKNOWN_PHONE = "919800000002";

    @Mock UserRepository userRepository;
    @Mock NotificationService notificationService;
    @Mock InstituteSettingsService instituteSettingsService;
    @Mock OriginInstituteResolver originInstituteResolver;
    @Mock ProductConfigClient productConfigClient;
    @Mock LoginCodeService loginCodeService;

    @InjectMocks AuthManager authManager;
    @InjectMocks LearnerAuthManager learnerAuthManager;

    private ListAppender<ILoggingEvent> logs;
    private final Logger switchLog = (Logger) LoggerFactory.getLogger(UniformAuthResponses.class);

    private final User account = User.builder().id("u-1").username("asha").password("pw").email(KNOWN).build();

    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        switchLog.addAppender(logs);

        when(instituteSettingsService.getUserIdentifier(any())).thenReturn("EMAIL");
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(eq(KNOWN), anyList(), anyList()))
                .thenReturn(Optional.of(account));
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(eq(UNKNOWN), anyList(), anyList()))
                .thenReturn(Optional.empty());
        when(userRepository.findUserByPhoneWithEmailNotNull(eq(KNOWN_PHONE), anyList(), anyList()))
                .thenReturn(Optional.of(account));
        when(userRepository.findUserByPhoneWithEmailNotNull(eq(UNKNOWN_PHONE), anyList(), anyList()))
                .thenReturn(Optional.empty());
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        when(notificationService.getTemplateConfig(anyString(), any(), anyString()))
                .thenReturn(NotificationTemplateConfigDTO.builder().templateName("otp").build());
        when(notificationService.sendWhatsAppOtp(any())).thenReturn("{\"success\":true}");
        ReflectionTestUtils.setField(learnerAuthManager, "trustedLoginEnabled", true);
    }

    @AfterEach
    void tearDown() {
        switchLog.detachAppender(logs);
    }

    private void switchOn() {
        UniformAuthResponses on = new UniformAuthResponses(true, 0);
        ReflectionTestUtils.setField(authManager, "uniformAuthResponses", on);
        ReflectionTestUtils.setField(learnerAuthManager, "uniformAuthResponses", on);
    }

    private void switchOff() {
        UniformAuthResponses off = new UniformAuthResponses(false, 600);
        ReflectionTestUtils.setField(authManager, "uniformAuthResponses", off);
        ReflectionTestUtils.setField(learnerAuthManager, "uniformAuthResponses", off);
    }

    private static AuthRequestDto emailRequest(String email, String clientName) {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setEmail(email);
        dto.setInstituteId("inst-1");
        dto.setClientName(clientName);
        return dto;
    }

    private static AuthRequestDto phoneRequest(String phone) {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setPhoneNumber(phone);
        dto.setInstituteId("inst-1");
        return dto;
    }

    private void assertUnknownLogged(String route) {
        List<String> lines = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertTrue(lines.contains("AUTH_UNKNOWN_ACCOUNT route=" + route), lines.toString());
        for (String line : lines) {
            assertFalse(line.contains("@") || line.contains("98000"), "identifier leaked into log: " + line);
        }
    }

    // ---------- staff / admin email code (/auth-service/v1/request-otp) ----------

    @Test
    void staffCodeRequest_off_keepsTodaysAnswers() {
        switchOff();
        UsernameNotFoundException refused = assertThrows(UsernameNotFoundException.class,
                () -> authManager.requestOtp(emailRequest(UNKNOWN, "ADMIN")));
        assertEquals("invalid user request..!!", refused.getMessage());
        assertEquals("OTP sent to " + KNOWN, authManager.requestOtp(emailRequest(KNOWN, "ADMIN")));
        assertUnknownLogged("staff_request_otp");
    }

    @Test
    void staffCodeRequest_offWhenBeanMissing_keepsTodaysAnswers() {
        // Built without the bean (as older unit tests do): behaves as switched off.
        assertThrows(UsernameNotFoundException.class,
                () -> authManager.requestOtp(emailRequest(UNKNOWN, "ADMIN")));
        assertEquals("OTP sent to " + KNOWN, authManager.requestOtp(emailRequest(KNOWN, "ADMIN")));
    }

    @Test
    void staffCodeRequest_on_sameAnswerAndSendsOnlyForKnown() {
        switchOn();
        String unknown = authManager.requestOtp(emailRequest(UNKNOWN, "ADMIN"));
        verify(notificationService, never()).sendOtp(any(), any());
        String known = authManager.requestOtp(emailRequest(KNOWN, "ADMIN"));
        verify(notificationService).sendOtp(any(), eq("inst-1"));
        assertEquals(UniformAuthResponses.CODE_SENT, unknown);
        assertEquals(unknown, known);
        assertUnknownLogged("staff_request_otp");
    }

    // ---------- learner email code (/auth-service/learner/v1/request-otp) ----------

    @Test
    void learnerCodeRequest_off_keepsTodaysAnswers() {
        switchOff();
        UsernameNotFoundException refused = assertThrows(UsernameNotFoundException.class,
                () -> learnerAuthManager.requestOtp(emailRequest(UNKNOWN, null)));
        assertEquals("User not found!", refused.getMessage());
        assertEquals("OTP sent to " + KNOWN, learnerAuthManager.requestOtp(emailRequest(KNOWN, null)));
        assertUnknownLogged("learner_request_otp");
    }

    @Test
    void learnerCodeRequest_on_sameAnswerAndSendsOnlyForKnown() {
        switchOn();
        String unknown = learnerAuthManager.requestOtp(emailRequest(UNKNOWN, null));
        verify(notificationService, never()).sendOtp(any(), any());
        String known = learnerAuthManager.requestOtp(emailRequest(KNOWN, null));
        verify(notificationService).sendOtp(any(), eq("inst-1"));
        assertEquals(UniformAuthResponses.CODE_SENT, unknown);
        assertEquals(unknown, known);
        assertUnknownLogged("learner_request_otp");
    }

    // ---------- WhatsApp code (/auth-service/v1/request-whatsapp-otp) ----------

    @Test
    void whatsAppCodeRequest_off_keepsTodaysAnswers() {
        switchOff();
        UsernameNotFoundException refused = assertThrows(UsernameNotFoundException.class,
                () -> authManager.requestWhatsAppOtp(phoneRequest(UNKNOWN_PHONE)));
        assertEquals("No user found with phone number: " + UNKNOWN_PHONE, refused.getMessage());
        assertEquals("WhatsApp OTP sent to " + KNOWN_PHONE, authManager.requestWhatsAppOtp(phoneRequest(KNOWN_PHONE)));
        assertUnknownLogged("staff_request_whatsapp_otp");
    }

    @Test
    void whatsAppCodeRequest_on_sameAnswerAndSendsOnlyForKnown() {
        switchOn();
        String unknown = authManager.requestWhatsAppOtp(phoneRequest(UNKNOWN_PHONE));
        verify(notificationService, never()).sendWhatsAppOtp(any());
        String known = authManager.requestWhatsAppOtp(phoneRequest(KNOWN_PHONE));
        verify(notificationService).sendWhatsAppOtp(any());
        assertEquals(UniformAuthResponses.CODE_SENT, unknown);
        assertEquals(unknown, known);
        assertUnknownLogged("staff_request_whatsapp_otp");
    }

    // ---------- forgot password (/auth-service/v1/send-password) ----------

    private PasswordResetManager passwordResetManager(UniformAuthResponses responses) {
        OriginInstituteResolver origin = mock(OriginInstituteResolver.class);
        when(origin.chooseInstituteIdFor(anyCollection())).thenReturn("inst-1");
        PasswordResetManager manager = new PasswordResetManager(userRepository, notificationService, origin);
        ReflectionTestUtils.setField(manager, "uniformAuthResponses", responses);
        UserRole role = new UserRole();
        role.setInstituteId("inst-1");
        account.setRoles(new HashSet<>(Set.of(role)));
        when(notificationService.sendGenericHtmlMailViaUnifiedAsBoolean(any(), anyString(), anyBoolean())).thenReturn(true);
        return manager;
    }

    @Test
    void forgotPassword_off_keepsTodaysAnswers() {
        PasswordResetManager manager = passwordResetManager(new UniformAuthResponses(false, 600));
        for (String client : new String[] {"ADMIN", null}) {
            VacademyException refused = assertThrows(VacademyException.class,
                    () -> manager.sendPasswordToUser(UNKNOWN, client));
            assertEquals("User not found", refused.getMessage());
            assertEquals(HttpStatus.NOT_EXTENDED, refused.getStatus());
            assertEquals("Email sent successfully", manager.sendPasswordToUser(KNOWN, client));
        }
        assertUnknownLogged("staff_forgot_password");
        assertUnknownLogged("learner_forgot_password");
    }

    @Test
    void forgotPassword_on_sameAnswerAndMailsOnlyKnown() {
        PasswordResetManager manager = passwordResetManager(new UniformAuthResponses(true, 0));
        String unknown = manager.sendPasswordToUser(UNKNOWN, "ADMIN");
        verify(notificationService, never()).sendGenericHtmlMailViaUnifiedAsBoolean(any(), anyString(), anyBoolean());
        String known = manager.sendPasswordToUser(KNOWN, "ADMIN");
        verify(notificationService).sendGenericHtmlMailViaUnifiedAsBoolean(any(), eq("inst-1"), eq(false));
        assertEquals(UniformAuthResponses.PASSWORD_MAIL_SENT, unknown);
        assertEquals(unknown, known);
        assertUnknownLogged("staff_forgot_password");
    }

    // ---------- join-link sign-in (/auth-service/learner/v1/login-by-username-trusted) ----------

    @Test
    void trustedLogin_off_unknownIs404AsBefore() {
        switchOff();
        VacademyException refused = assertThrows(VacademyException.class,
                () -> learnerAuthManager.loginByUsernameTrusted("ghost", null, null, "1.2.3.4"));
        assertEquals(HttpStatus.NOT_FOUND, refused.getStatus());
        assertEquals("User not found", refused.getMessage());
        assertUnknownLogged("learner_trusted_login");
    }

    @Test
    void trustedLogin_on_unknownGetsTheRefusedLinkAnswer() {
        switchOn();
        VacademyException refused = assertThrows(VacademyException.class,
                () -> learnerAuthManager.loginByUsernameTrusted("ghost", null, null, "1.2.3.4"));
        assertEquals(HttpStatus.UNAUTHORIZED, refused.getStatus());
        assertEquals("This login link is invalid or has expired.", refused.getMessage());
        assertUnknownLogged("learner_trusted_login");
    }

    // ---------- password sign-in: already uniform in both states ----------

    @Test
    void passwordSignIn_unknownUsernameAndWrongPasswordGiveTheSameAnswer() throws Exception {
        UserRoleRepository roles = mock(UserRoleRepository.class);
        when(roles.findByUser(any())).thenReturn(List.of());
        UserDetailsServiceImpl details = new UserDetailsServiceImpl();
        ReflectionTestUtils.setField(details, "userRepository", userRepository);
        ReflectionTestUtils.setField(details, "userRoleRepository", roles);
        ReflectionTestUtils.setField(details, "loginCutoffService", mock(LoginCutoffService.class));
        when(userRepository.findByUsername("asha")).thenReturn(Optional.of(account));

        // Built exactly as ApplicationSecurityConfig builds it.
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(details);
        provider.setPasswordEncoder(NoOpPasswordEncoder.getInstance());
        provider.afterPropertiesSet();

        BadCredentialsException wrongPassword = assertThrows(BadCredentialsException.class,
                () -> provider.authenticate(new UsernamePasswordAuthenticationToken("inst-1@asha", "nope")));
        BadCredentialsException unknownUser = assertThrows(BadCredentialsException.class,
                () -> provider.authenticate(new UsernamePasswordAuthenticationToken("inst-1@ghost", "nope")));
        assertEquals(wrongPassword.getMessage(), unknownUser.getMessage());
        assertEquals(wrongPassword.getClass(), unknownUser.getClass());
    }

    @Test
    void passwordSignIn_unknownUsernameIsCounted() {
        org.springframework.security.authentication.AuthenticationManager authentication =
                mock(org.springframework.security.authentication.AuthenticationManager.class);
        when(authentication.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));
        ReflectionTestUtils.setField(authManager, "authenticationManager", authentication);
        ReflectionTestUtils.setField(learnerAuthManager, "authenticationManager", authentication);
        vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter limiter =
                new vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter("LOG", 10, 15, 15);
        ReflectionTestUtils.setField(authManager, "loginAttemptLimiter", limiter);
        ReflectionTestUtils.setField(learnerAuthManager, "loginAttemptLimiter", limiter);

        AuthRequestDto dto = new AuthRequestDto();
        dto.setUserName("ghost");
        dto.setPassword("nope");
        dto.setInstituteId("inst-1");
        assertThrows(BadCredentialsException.class, () -> authManager.loginUser(dto));
        assertThrows(BadCredentialsException.class, () -> learnerAuthManager.loginUser(dto));
        assertUnknownLogged("staff_password_login");
        assertUnknownLogged("learner_password_login");
    }

    @Test
    void padHoldsTheAnswerOnlyWhenOn() {
        long start = System.nanoTime();
        new UniformAuthResponses(false, 300).padSince(start);
        assertTrue((System.nanoTime() - start) / 1_000_000L < 250);
        start = System.nanoTime();
        new UniformAuthResponses(true, 120).padSince(start);
        assertTrue((System.nanoTime() - start) / 1_000_000L >= 110);
    }
}
