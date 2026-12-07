package vacademy.io.auth_service.feature.auth.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which institute an OTP sign-in is limited and recorded against. */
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
    void otpIsValid() {
        when(notificationService.verifyWhatsAppOTP(any())).thenReturn(true);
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

    private void signIn(String instituteId, UserRole... roles) {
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
        authManager.verifyGenericWhatsAppOtpAndLogin(request);
    }

    private void assertSignedInAgainst(String instituteId) {
        verify(userSessionService).checkSessionLimit("u1", instituteId);
        verify(userSessionService).createSession("u1", instituteId, "access", null);
    }

    @Test
    void theRequestedInstituteIsUsed() {
        signIn("a", role("STUDENT", "a", "ACTIVE"), role("ADMIN", "b", "ACTIVE"));
        assertSignedInAgainst("a");
    }

    @Test
    void withoutAnInstituteStaffAreRecordedWhereTheyAreStaff() {
        signIn("", role("STUDENT", "a", "ACTIVE"), role("ADMIN", "b", "ACTIVE"));
        assertSignedInAgainst("b");
    }

    @Test
    void withoutAnInstituteALearnerKeepsTheirOwn() {
        signIn("", role("STUDENT", "a", "ACTIVE"));
        assertSignedInAgainst("a");
    }
}
