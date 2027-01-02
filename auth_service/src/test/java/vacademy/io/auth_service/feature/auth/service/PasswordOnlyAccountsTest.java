package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.ResponseStatus;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.manager.AdminOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerOAuth2Manager;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.service.SignInStepGate;
import vacademy.io.auth_service.feature.second_step.service.SignInStepRefusedException;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.InviteUserService;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.OriginInstituteResolver;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A platform super-admin's account opens with its password only: no e-mailed or WhatsApp code and
 * no outside identity signs it in, and no mail carries its password. Everyone else is unchanged.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PasswordOnlyAccountsTest {

    private static final String PLATFORM_MAIL = "platform@example.com";
    private static final String STAFF_MAIL = "asha@example.com";
    private static final String PLATFORM_PHONE = "919800000009";

    @Mock UserRepository userRepository;
    @Mock UserRoleRepository userRoleRepository;
    @Mock UserPermissionRepository userPermissionRepository;
    @Mock NotificationService notificationService;
    @Mock InstituteSettingsService instituteSettingsService;
    @Mock InstitutePolicyService institutePolicyService;
    @Mock OriginInstituteResolver originInstituteResolver;
    @Mock RefreshTokenService refreshTokenService;
    @Mock JwtService jwtService;
    @Mock LearnerPortalAccessGuard learnerPortalAccessGuard;
    @Mock ProductConfigClient productConfigClient;
    @Spy UserAccountAccessGuard accountAccessGuard = InstitutePeople.accessGuardOff();

    @InjectMocks AuthManager authManager;
    @InjectMocks LearnerAuthManager learnerAuthManager;
    @InjectMocks AdminOAuth2Manager adminOAuth2Manager;
    @InjectMocks LearnerOAuth2Manager learnerOAuth2Manager;
    @InjectMocks PasswordResetManager passwordResetManager;
    @InjectMocks UserOperationService userOperationService;

    private MockedStatic<SuperAdminAuthUtil> platformList;

    private final User platform = account("platform-1", PLATFORM_MAIL);
    private final User staff = account("staff-1", STAFF_MAIL);

    private static User account(String id, String email) {
        User user = new User();
        user.setId(id);
        user.setUsername(id);
        user.setEmail(email);
        user.setPassword("stored-pw");
        user.setRoles(new HashSet<>());
        return user;
    }

    @BeforeEach
    void setUp() {
        platformList = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS);
        platformList.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("platform-1")).thenReturn(true);
        when(instituteSettingsService.getUserIdentifier(any())).thenReturn("EMAIL");
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(eq(PLATFORM_MAIL), anyList(), anyList()))
                .thenReturn(Optional.of(platform));
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(eq(STAFF_MAIL), anyList(), anyList()))
                .thenReturn(Optional.of(staff));
        when(userRepository.findUserByPhoneWithEmailNotNull(eq(PLATFORM_PHONE), anyList(), anyList()))
                .thenReturn(Optional.of(platform));
        when(userRepository.findLatestUserByMobileNumber(PLATFORM_PHONE)).thenReturn(Optional.of(platform));
        // Every code presented here is right: the account, not the code, is what is refused.
        when(notificationService.verifyOTP(any())).thenReturn(true);
        when(notificationService.verifyWhatsAppOTP(any())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        platformList.close();
    }

    private static AuthRequestDto request(String clientName) {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setEmail(PLATFORM_MAIL);
        dto.setPhoneNumber(PLATFORM_PHONE);
        dto.setOtp("482913");
        dto.setInstituteId("inst-1");
        dto.setClientName(clientName);
        return dto;
    }

    private void assertNoSession(Executable signIn) {
        assertThrows(UsernameNotFoundException.class, signIn);
        verify(refreshTokenService, never()).beforeNewLogin(any());
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
        verify(refreshTokenService, never()).createRefreshToken(any(), any(), any());
        verifyNoInteractions(jwtService);
    }

    @Test
    void noCodeIsSentAndTheAnswerIsThatOfAnUnknownAccount() {
        assertThrows(UsernameNotFoundException.class, () -> authManager.requestOtp(request("ADMIN")));
        assertThrows(UsernameNotFoundException.class, () -> learnerAuthManager.requestOtp(request("LEARNER")));
        assertThrows(UsernameNotFoundException.class, () -> authManager.requestWhatsAppOtp(request("ADMIN")));

        UniformAuthResponses on = new UniformAuthResponses(true, 0);
        ReflectionTestUtils.setField(authManager, "uniformAuthResponses", on);
        ReflectionTestUtils.setField(learnerAuthManager, "uniformAuthResponses", on);
        assertEquals(UniformAuthResponses.CODE_SENT, authManager.requestOtp(request("ADMIN")));
        assertEquals(UniformAuthResponses.CODE_SENT, learnerAuthManager.requestOtp(request("LEARNER")));
        assertEquals(UniformAuthResponses.CODE_SENT, authManager.requestWhatsAppOtp(request("ADMIN")));

        verify(notificationService, never()).sendOtp(any(), any());
        verify(notificationService, never()).sendWhatsAppOtp(any());
    }

    @Test
    void aRightCodeDoesNotSignIn() {
        assertNoSession(() -> authManager.loginViaOtp(request("ADMIN")));
        assertNoSession(() -> authManager.loginViaOtp(request("LEARNER")));
        assertNoSession(() -> authManager.loginViaWhatsAppOtp(request("ADMIN")));
        assertNoSession(() -> authManager.verifyGenericWhatsAppOtpAndLogin(request("ADMIN")));
        assertNoSession(() -> learnerAuthManager.loginViaOtp(request("LEARNER")));
        assertNoSession(() -> learnerAuthManager.loginViaOtpForTenDays(request("LEARNER")));
    }

    @Test
    void anOutsideIdentityDoesNotSignIn() {
        assertNoSession(() -> adminOAuth2Manager.loginUserByEmail(PLATFORM_MAIL, "google"));
        assertNoSession(() -> adminOAuth2Manager.loginUserByEmail(PLATFORM_MAIL, "github"));
        assertNoSession(() -> learnerOAuth2Manager.loginUserByEmail("P", PLATFORM_MAIL, "inst-1", "sub", "google"));
        // Refused, not taken for a new learner to sign up.
        verifyNoInteractions(institutePolicyService);
    }

    @Test
    void aRouteThatForgetsTheRuleIsStoppedByTheGate() {
        assertThrows(UsernameNotFoundException.class, () -> SignInStepGate.oneTime(null, platform));
        assertEquals(null, SignInStepGate.oneTime(null, staff));
        assertNoSession(() -> learnerAuthManager.issueTrustedLoginTokens(platform, "inst-1"));
    }

    @Test
    void noMailCarriesThePassword() {
        assertThrows(VacademyException.class, () -> passwordResetManager.sendPasswordToUser(PLATFORM_MAIL, "ADMIN"));
        when(userRepository.findById("platform-1")).thenReturn(Optional.of(platform));
        assertEquals(0, userOperationService.resendLoginDetails("platform-1", "inst-1", null).getSent());
        userOperationService.sendPasswordToUser(platform);

        verifyNoInteractions(notificationService);
        assertEquals(PasswordOnlyAccounts.NOT_MAILED, PasswordOnlyAccounts.passwordForMail(platform));
        assertEquals("stored-pw", PasswordOnlyAccounts.passwordForMail(staff));
    }

    @Test
    void aReminderNeverCarriesThePasswordEvenBeforeTheFirstSignIn() throws Exception {
        InviteUserService invites = new InviteUserService(null, null, notificationService, userRoleRepository);
        when(userRoleRepository.findByUser(any())).thenReturn(List.of());
        java.lang.reflect.Method rule = InviteUserService.class
                .getDeclaredMethod("mayResendGeneratedCredentials", User.class, String.class);
        rule.setAccessible(true);
        assertFalse((Boolean) rule.invoke(invites, platform, "inst-1"));
        assertTrue((Boolean) rule.invoke(invites, staff, "inst-1"), "an ordinary new account is unchanged");
    }

    @Test
    void anOrdinaryAccountStillGetsItsCode() {
        AuthRequestDto dto = request("ADMIN");
        dto.setEmail(STAFF_MAIL);
        assertEquals("OTP sent to " + STAFF_MAIL, authManager.requestOtp(dto));
        verify(notificationService).sendOtp(any(), any());
        assertTrue(PasswordOnlyAccounts.exclude(Optional.of(staff)).isPresent());
        assertTrue(PasswordOnlyAccounts.exclude(Optional.empty()).isEmpty());
    }

    @Test
    void signInRequestsNeverPrintTheirSecrets() {
        AuthRequestDto dto = request("ADMIN");
        dto.setUserName("asha");
        dto.setPassword("stored-pw");
        assertFalse(dto.toString().contains("stored-pw") || dto.toString().contains("482913"), dto.toString());
    }

    @Test
    void aRefusedStepCountsAsAClientError() {
        ResponseStatus status = AnnotatedElementUtils.findMergedAnnotation(SignInStepRefusedException.class,
                ResponseStatus.class);
        assertTrue(status != null && status.value().is4xxClientError());
    }
}
