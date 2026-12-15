package vacademy.io.auth_service.feature.login_link.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.login_link.dto.LinkOtpRequest;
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
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class LinkOtpLoginServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final UserSessionService sessions = mock(UserSessionService.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final JwtService jwt = mock(JwtService.class);
    private final LinkOtpLoginService service = new LinkOtpLoginService(users, notifications, sessions, refreshTokens,
            mock(UserPermissionRepository.class), jwt);
    private final User asha = user("STUDENT");

    private static User user(String roleName) {
        Role role = new Role();
        role.setName(roleName);
        UserRole userRole = new UserRole();
        userRole.setRole(role);
        userRole.setInstituteId("inst-1");
        User u = new User();
        u.setId("u-1");
        u.setUsername("asha");
        u.setEmail("asha@example.co.in");
        u.setRoles(Set.of(userRole));
        return u;
    }

    @BeforeEach
    void setUp() {
        when(users.findUserByUsernameAndInstituteId("asha", "inst-1")).thenReturn(Optional.of(asha));
        when(sessions.checkSessionLimit(any(), any())).thenReturn(Optional.empty());
        RefreshToken token = new RefreshToken();
        token.setToken("refresh");
        when(refreshTokens.createRefreshToken(any(), any())).thenReturn(token);
        when(jwt.generateLearnerPortalToken(any(), any(), any(), anyInt())).thenReturn("access");
    }

    private JwtResponseDto login(String otp) {
        return service.login(new LinkOtpRequest("asha", "inst-1", otp, "web", "WEB"));
    }

    @Test
    void theCodeGoesToTheLearnerAndOnlyAMaskedAddressComesBack() {
        assertEquals("a***@e***.in", service.sendCode("asha", "inst-1"));
        ArgumentCaptor<EmailOTPRequest> sent = ArgumentCaptor.forClass(EmailOTPRequest.class);
        verify(notifications).sendOtp(sent.capture(), eq("inst-1"));
        assertEquals("asha@example.co.in", sent.getValue().getTo());
    }

    @Test
    void theRightCodeSignsInThatLearner() {
        when(notifications.verifyOTP(any())).thenReturn(true);
        JwtResponseDto answer = login(" 123456 ");
        assertEquals("access", answer.getAccessToken());
        assertEquals("refresh", answer.getRefreshToken());
        ArgumentCaptor<EmailOTPRequest> checked = ArgumentCaptor.forClass(EmailOTPRequest.class);
        verify(notifications).verifyOTP(checked.capture());
        assertEquals("asha@example.co.in", checked.getValue().getTo());
        assertEquals("123456", checked.getValue().getOtp());
        verify(jwt).generateLearnerPortalToken(eq(asha), any(), any(), eq(10));
        verify(sessions).createSession("u-1", "inst-1", "access", "WEB");
    }

    @Test
    void aWrongOrMissingCodeGivesNothing() {
        when(notifications.verifyOTP(any())).thenReturn(false);
        for (String otp : new String[]{"000000", "", null}) {
            assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(VacademyException.class, () -> login(otp)).getStatus());
        }
        verifyNoInteractions(jwt, refreshTokens);
    }

    @Test
    void theDeviceLimitStillApplies() {
        when(notifications.verifyOTP(any())).thenReturn(true);
        when(sessions.checkSessionLimit("u-1", "inst-1")).thenReturn(Optional.of(List.of()));
        JwtResponseDto answer = login("123456");
        assertTrue(answer.isSessionLimitExceeded());
        assertNull(answer.getAccessToken());
        verifyNoInteractions(jwt, refreshTokens);
    }

    @Test
    void withoutAnInstituteOnlyALearnerAccountIsFound() {
        when(users.findByUsername("boss")).thenReturn(Optional.of(user("ADMIN")));
        when(users.findByUsername("asha")).thenReturn(Optional.of(asha));
        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(VacademyException.class, () -> service.sendCode("boss", null)).getStatus());
        assertEquals("a***@e***.in", service.sendCode("asha", " "));
        verify(notifications, times(1)).sendOtp(any(), isNull());
    }

    @Test
    void anAccountWithoutAnEmailIsToldApart() {
        asha.setEmail(null);
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(VacademyException.class, () -> service.sendCode("asha", "inst-1")).getStatus());
        verifyNoInteractions(notifications);
    }
}
