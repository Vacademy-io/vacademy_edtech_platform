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
import vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.service.LearnerPortalAccessGuard;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** OTP sign-in: the learner portal is limited, a staff member on the admin side is not. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthManagerSessionLimitTest {

    @Mock UserRepository userRepository;
    @Mock NotificationService notificationService;
    @Mock LearnerPortalAccessGuard learnerPortalAccessGuard;
    @Mock UserSessionService userSessionService;
    @Mock RefreshTokenService refreshTokenService;
    @Mock UserPermissionRepository userPermissionRepository;
    @Mock JwtService jwtService;
    @Spy UserAccountAccessGuard accountAccessGuard = InstitutePeople.accessGuardOff();

    @InjectMocks AuthManager authManager;

    @BeforeEach
    void otpIsValid() {
        when(notificationService.verifyWhatsAppOTP(any())).thenReturn(true);
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setToken("rt");
        when(refreshTokenService.createRefreshToken(any(), any())).thenReturn(refreshToken);
        when(userPermissionRepository.findByUserId("u1")).thenReturn(List.of());
        when(jwtService.generateToken(any(User.class), anyList(), anyList(), (String) any())).thenReturn("admin-access");
        when(jwtService.generateLearnerPortalToken(any(User.class), anyList(), anyList(), (String) any()))
                .thenReturn("learner-access");
    }

    private static UserRole role(String name, String instituteId, String status) {
        Role role = new Role();
        role.setName(name);
        UserRole userRole = new UserRole();
        userRole.setRole(role);
        userRole.setInstituteId(instituteId);
        userRole.setStatus(status);
        return userRole;
    }

    private JwtResponseDto signIn(String instituteId, String portalInstituteId, UserRole... roles) {
        User user = new User();
        user.setId("u1");
        user.setUsername("priya");
        user.setRoles(new HashSet<>(List.of(roles)));
        when(userRepository.findLatestUserByMobileNumberAndInstitute(any(), any())).thenReturn(Optional.of(user));
        when(userRepository.findLatestUserByMobileNumber(any())).thenReturn(Optional.of(user));
        AuthRequestDto request = new AuthRequestDto();
        request.setPhoneNumber("910000000000");
        request.setOtp("123456");
        request.setInstituteId(instituteId);
        request.setPortalInstituteId(portalInstituteId);
        return authManager.verifyGenericWhatsAppOtpAndLogin(request);
    }

    private void limitIsReached() {
        when(userSessionService.checkSessionLimit(any(), any()))
                .thenReturn(Optional.of(List.of(ActiveSessionDTO.builder().sessionId("s1").build())));
    }

    private static UserRole student(String instituteId) {
        return role("STUDENT", instituteId, "ACTIVE");
    }

    private static UserRole teacher(String instituteId) {
        return role("TEACHER", instituteId, "ACTIVE");
    }

    @Test
    void learnerPortalIsLimitedEvenForSomeoneWhoIsAlsoStaff() {
        limitIsReached();
        assertTrue(signIn("a", "a", student("a")).isSessionLimitExceeded());
        assertTrue(signIn("a", "a", student("a"), teacher("a")).isSessionLimitExceeded());
        assertTrue(signIn("a", "a", student("a"), teacher("a"), role("ADMIN", "a", "ACTIVE"))
                .isSessionLimitExceeded());
    }

    @Test
    void adminSideIsNotLimitedForSomeoneWhoAlsoLearns() {
        limitIsReached();
        assertEquals("admin-access", signIn("a", null, student("a"), teacher("a")).getAccessToken());
        verify(userSessionService, never()).createSession(any(), any(), any(), any());
    }

    @Test
    void learnerPortalSignInIsRecordedAndMarked() {
        assertEquals("learner-access", signIn("a", "a", student("a"), teacher("a")).getAccessToken());
        verify(userSessionService).createSession("u1", "a", "learner-access", null);
    }

    @Test
    void staffOnlyAdminSignInIsNotLimitedAndStillRecorded() {
        limitIsReached();
        assertEquals("admin-access", signIn("a", null, teacher("a")).getAccessToken());
        verify(userSessionService).createSession("u1", "a", "admin-access", null);
    }

    @Test
    void staffElsewhereOrRevokedStaffAreLimitedAsLearners() {
        limitIsReached();
        assertTrue(signIn("a", null, student("a"), teacher("b")).isSessionLimitExceeded());
        assertTrue(signIn("a", null, student("a"), role("TEACHER", "a", "DISABLED")).isSessionLimitExceeded());
    }

    @Test
    void withoutAnInstituteStaffAreRecordedWhereTheyAreStaff() {
        signIn("", null, student("a"), teacher("b"));
        verify(userSessionService).createSession("u1", "b", "admin-access", null);
    }

    @Test
    void theCodeIsKeptWhenTheDeviceLimitStopsTheSignIn() {
        limitIsReached();
        assertTrue(signIn("a", "a", student("a")).isSessionLimitExceeded());
        verify(notificationService, never()).whatsAppOtpAlreadyUsed(any(), any());
    }

    @Test
    void theCodeIsUsedUpByTheSignInThatHandsOutTokens() {
        signIn("a", "a", student("a"));
        verify(notificationService).whatsAppOtpAlreadyUsed("910000000000", "123456");
        verify(notificationService).verifyWhatsAppOTP(org.mockito.ArgumentMatchers.argThat(
                r -> Boolean.TRUE.equals(r.getForLogin())));
    }

    @Test
    void aSecondSignInWithTheSameCodeGetsNoTokensAndLeavesTheFirstAlone() {
        when(notificationService.whatsAppOtpAlreadyUsed(any(), any())).thenReturn(true);
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> signIn("a", "a", student("a")));
        verify(refreshTokenService, never()).beforeNewLogin(any());
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
    }
}
