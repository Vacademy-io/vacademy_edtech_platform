package vacademy.io.auth_service.feature.auth.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.auth.service.LearnerPortalAccessGuard;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An institute can send sign-in codes from its own WhatsApp account. Such a code opens accounts of
 * that institute only; one from the platform's account opens any.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WhatsAppCodeCarrierTest {

    private static final String PHONE = "915550001234";

    @Mock UserRepository userRepository;
    @Mock NotificationService notificationService;
    @Mock LearnerPortalAccessGuard learnerPortalAccessGuard;
    @Mock UserSessionService userSessionService;
    @Mock RefreshTokenService refreshTokenService;
    @Mock UserPermissionRepository userPermissionRepository;
    @Mock InstituteSettingsService instituteSettingsService;
    @Mock JwtService jwtService;
    @Spy UserAccountAccessGuard accountAccessGuard = InstitutePeople.accessGuardOff();

    @InjectMocks AuthManager authManager;

    @BeforeEach
    void setUp() {
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setToken("rt");
        when(refreshTokenService.createRefreshToken(any(), any())).thenReturn(refreshToken);
        when(userPermissionRepository.findByUserId(any())).thenReturn(List.of());
        when(jwtService.generateToken(any(User.class), anyList(), anyList(), (String) any()))
                .thenAnswer(call -> "token-of-" + call.getArgument(0, User.class).getId());
        when(userRepository.findLatestUserByMobileNumberAndInstitute(any(), any())).thenReturn(Optional.empty());
    }

    /** The code "123456" is right; {@code carrier} is the institute whose account sent it, null = ours. */
    private void codeSentBy(String carrier) {
        reset(notificationService);
        when(notificationService.verifyWhatsAppOTP(any())).thenAnswer(call -> {
            WhatsAppOTPVerifyRequest check = call.getArgument(0);
            boolean mayHaveCarriedIt = carrier == null || check.getCarriers() == null
                    || check.getCarriers().contains(carrier);
            return mayHaveCarriedIt && "123456".equals(check.getOtp());
        });
    }

    private static User account(String id, String... roleAndInstitute) {
        User user = new User();
        user.setId(id);
        user.setUsername(id);
        user.setEmail(id + "@example.com");
        user.setRoles(new HashSet<>());
        for (int i = 0; i < roleAndInstitute.length; i += 2) {
            Role role = new Role();
            role.setName(roleAndInstitute[i]);
            UserRole held = new UserRole();
            held.setId(id + i);
            held.setRole(role);
            held.setInstituteId(roleAndInstitute[i + 1]);
            held.setStatus("ACTIVE");
            user.getRoles().add(held);
        }
        return user;
    }

    private static AuthRequestDto request(String instituteId, String otp) {
        AuthRequestDto request = new AuthRequestDto();
        request.setPhoneNumber(PHONE);
        request.setInstituteId(instituteId);
        request.setClientName("ADMIN");
        request.setOtp(otp);
        return request;
    }

    private void newestAccountIs(User user) {
        when(userRepository.findLatestUserByMobileNumber(PHONE)).thenReturn(Optional.of(user));
        when(userRepository.findUserByMobileNumberAndRoleStatusAndRoleNames(any(), anyList(), anyList()))
                .thenReturn(Optional.of(user));
    }

    private static String token(JwtResponseDto answer) {
        return answer.getAccessToken();
    }

    @Test
    void itOpensAnAccountOfTheInstituteThatSentIt() {
        codeSentBy("inst-a");
        User teacher = account("teacher", "TEACHER", "inst-a");
        when(userRepository.findLatestUserByMobileNumberAndInstitute(PHONE, "inst-a")).thenReturn(Optional.of(teacher));

        assertEquals("token-of-teacher", token(authManager.loginViaWhatsAppOtp(request("inst-a", "123456"))));
        assertEquals("token-of-teacher",
                token(authManager.verifyGenericWhatsAppOtpAndLogin(request("inst-a", "123456"))));
    }

    @Test
    void itDoesNotOpenAnAccountThatIsOnlyInAnotherInstitute() {
        codeSentBy("inst-a");
        newestAccountIs(account("other", "ADMIN", "inst-b"));

        // The same answer as for a number without an account, so the page can offer sign-up.
        for (Exception refused : List.of(
                assertThrows(RuntimeException.class,
                        () -> authManager.loginViaWhatsAppOtp(request("inst-a", "123456"))),
                assertThrows(RuntimeException.class,
                        () -> authManager.verifyGenericWhatsAppOtpAndLogin(request("inst-a", "123456"))))) {
            assertTrue(refused.getMessage().toLowerCase().contains("found with phone number"), refused.getMessage());
        }
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
    }

    /** Someone of two institutes: a code of the one they joined first opens the account, one of the other does not. */
    @Test
    void itOpensASharedAccountOnlyFromTheInstituteJoinedFirst() {
        User both = account("both", "STUDENT", "inst-a", "STUDENT", "inst-b");
        when(userRepository.findLatestUserByMobileNumberAndInstitute(any(), any())).thenReturn(Optional.of(both));
        try (InstitutePeople people = new InstitutePeople()) {
            people.role("both", "inst-a", "STUDENT");
            people.role("both", "inst-b", "STUDENT");
            ReflectionTestUtils.setField(authManager, "accountAccessGuard",
                    people.accessGuard(Mode.LOG, Mode.LOG, Mode.ENFORCE));

            codeSentBy("inst-b");
            assertTrue(assertThrows(RuntimeException.class,
                    () -> authManager.verifyGenericWhatsAppOtpAndLogin(request("inst-b", "123456")))
                    .getMessage().startsWith("No user found"));
            for (String carrier : new String[]{"inst-a", null}) {
                codeSentBy(carrier);
                assertEquals("token-of-both",
                        token(authManager.verifyGenericWhatsAppOtpAndLogin(request("inst-b", "123456"))));
            }
        }
    }

    @Test
    void aCodeFromThePlatformOpensAnyAccountAsBefore() {
        codeSentBy(null);
        newestAccountIs(account("other", "ADMIN", "inst-b"));
        assertEquals("token-of-other", token(authManager.loginViaWhatsAppOtp(request("inst-a", "123456"))));
        assertEquals("token-of-other",
                token(authManager.verifyGenericWhatsAppOtpAndLogin(request("inst-a", "123456"))));
    }

    @Test
    void anAccountWithoutARoleIsOpenedAsBefore() {
        codeSentBy("inst-a");
        newestAccountIs(account("lead"));
        assertEquals("token-of-lead",
                token(authManager.verifyGenericWhatsAppOtpAndLogin(request("inst-a", "123456"))));
    }

    @Test
    void theAccountOfTheNamedInstituteComesBeforeANewerOne() {
        codeSentBy("inst-a");
        newestAccountIs(account("newer", "ADMIN", "inst-b"));
        when(userRepository.findLatestUserByMobileNumberAndInstitute(PHONE, "inst-a"))
                .thenReturn(Optional.of(account("here", "ADMIN", "inst-a")));
        assertEquals("token-of-here", token(authManager.loginViaWhatsAppOtp(request("inst-a", "123456"))));
    }

    @Test
    void aLearnerAccountIsNotChosenForTheStaffSite() {
        codeSentBy(null);
        newestAccountIs(account("head", "ADMIN", "inst-b"));
        when(userRepository.findLatestUserByMobileNumberAndInstitute(PHONE, "inst-a"))
                .thenReturn(Optional.of(account("learner", "STUDENT", "inst-a")));
        assertEquals("token-of-head", token(authManager.loginViaWhatsAppOtp(request("inst-a", "123456"))));
    }

    @Test
    void aWrongCodeIsAnsweredAsBefore() {
        codeSentBy("inst-a");
        newestAccountIs(account("other", "ADMIN", "inst-b"));
        assertEquals("Invalid or expired OTP", assertThrows(RuntimeException.class,
                () -> authManager.loginViaWhatsAppOtp(request("inst-a", "000000"))).getMessage());
        assertEquals("Invalid or expired OTP", assertThrows(RuntimeException.class,
                () -> authManager.verifyGenericWhatsAppOtpAndLogin(request("inst-a", "000000"))).getMessage());
    }
}
