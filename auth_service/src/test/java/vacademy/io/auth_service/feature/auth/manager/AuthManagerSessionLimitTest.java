package vacademy.io.auth_service.feature.auth.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.service.LearnerPortalAccessGuard;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The concurrent session limit stops learners at OTP sign-in, never staff. */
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

    @InjectMocks AuthManager authManager;

    @BeforeEach
    void limitIsAlreadyReached() {
        when(notificationService.verifyWhatsAppOTP(any())).thenReturn(true);
        when(userSessionService.checkSessionLimit(any(), any()))
                .thenReturn(Optional.of(List.of(ActiveSessionDTO.builder().sessionId("s1").build())));
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setToken("rt");
        when(refreshTokenService.createRefreshToken(any(), any())).thenReturn(refreshToken);
        when(userPermissionRepository.findByUserId("u1")).thenReturn(List.of());
        when(jwtService.generateToken(any(User.class), anyList(), anyList())).thenReturn("access");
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

    private JwtResponseDto signIn(String instituteId, String clientName, UserRole... roles) {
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
        request.setClientName(clientName);
        return authManager.verifyGenericWhatsAppOtpAndLogin(request);
    }

    private static void assertBlocked(JwtResponseDto response) {
        assertTrue(response.isSessionLimitExceeded());
    }

    private static void assertSignedIn(JwtResponseDto response) {
        assertEquals("access", response.getAccessToken());
    }

    @Test
    void learnersAreStillLimited() {
        assertBlocked(signIn("a", null, role("STUDENT", "a", "ACTIVE")));
        assertBlocked(signIn("a", null, role("PARENT", "a", "ACTIVE")));
    }

    @Test
    void staffOfTheInstituteAreNotLimited() {
        assertSignedIn(signIn("a", null, role("ADMIN", "a", "ACTIVE")));
        assertSignedIn(signIn("a", null, role("Counsellor", "a", "INVITED")));
        assertSignedIn(signIn("a", null, role("STUDENT", "a", "ACTIVE"), role("TEACHER", "a", "ACTIVE")));
    }

    @Test
    void staffSessionsAreStillRecorded() {
        signIn("a", null, role("ADMIN", "a", "ACTIVE"));
        verify(userSessionService).createSession("u1", "a", "access", null);
    }

    @Test
    void staffElsewhereOrRevokedStaffAreLimitedAsLearners() {
        assertBlocked(signIn("a", null, role("STUDENT", "a", "ACTIVE"), role("ADMIN", "b", "ACTIVE")));
        assertBlocked(signIn("a", "ADMIN", role("STUDENT", "a", "ACTIVE"), role("ADMIN", "b", "ACTIVE")));
        assertBlocked(signIn("a", null, role("STUDENT", "a", "ACTIVE"), role("TEACHER", "a", "DISABLED")));
    }

    @Test
    void adminPortalWithoutAnInstituteCountsAnyStaffRole() {
        assertSignedIn(signIn("", "ADMIN", role("ADMIN", "b", "ACTIVE"), role("STUDENT", "a", "ACTIVE")));
        assertBlocked(signIn("", "ADMIN", role("STUDENT", "a", "ACTIVE")));
    }
}
