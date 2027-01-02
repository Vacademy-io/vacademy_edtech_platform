package vacademy.io.auth_service.feature.auth.manager;

import vacademy.io.common.auth.model.CustomUserDetails;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.repository.PortalUserLookupRepository;
import vacademy.io.auth_service.feature.auth.service.LearnerPortalAccessGuard;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Learner sign-in on a white-label portal: a refused login must not touch the owner's sessions,
 * and OTP login must find the learner's account in the portal institute, not just the newest one.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LearnerAuthManagerPortalScopeTest {

    @Mock RefreshTokenService refreshTokenService;
    @Mock UserRepository userRepository;
    @Mock UserRoleRepository userRoleRepository;
    @Mock AuthenticationManager authenticationManager;
    @Mock vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter loginAttemptLimiter;
    @Mock NotificationService notificationService;
    @Mock vacademy.io.auth_service.feature.user.service.UserSessionService userSessionService;
    @Mock InstituteSettingsService instituteSettingsService;
    @Mock LearnerPortalAccessGuard guard;
    @Mock PortalUserLookupRepository portalUserLookupRepository;

    @InjectMocks LearnerAuthManager manager;

    private static User user(String id) {
        User u = new User();
        u.setId(id);
        u.setUsername("name-" + id);
        u.setEmail("kid@example.com");
        return u;
    }

    /** What the password check answers with: the account whose password it compared. */
    private static Authentication checked(User user) {
        return new UsernamePasswordAuthenticationToken(new CustomUserDetails(user, "inst-1", List.of()), null, List.of());
    }

    @Test
    void theAccountSignedInIsTheOneWhosePasswordWasChecked() {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setUserName("kid");
        dto.setPassword("pw");
        dto.setInstituteId("inst-1");
        when(authenticationManager.authenticate(any())).thenReturn(checked(user("u-other")));
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.of(user("u-kid")));

        assertThrows(BadCredentialsException.class, () -> manager.loginUser(dto));
        verify(refreshTokenService, never()).beforeNewLogin(any());
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
    }

    @Test
    void anInstituteIdWithAnAtSignIsAWrongLogin() {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setUserName("kid");
        dto.setPassword("pw");
        dto.setInstituteId("inst-1@team");
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.of(user("u-kid")));

        assertThrows(BadCredentialsException.class, () -> manager.loginUser(dto));
        verify(authenticationManager, never()).authenticate(any());
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
    }

    private AuthRequestDto otpRequest() {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setEmail("kid@example.com");
        dto.setOtp("123456");
        dto.setPortalInstituteId("shiksha");
        return dto;
    }

    @Test
    void passwordLoginRefusedByGuardLeavesSessionsAlone() {
        AuthRequestDto dto = new AuthRequestDto();
        dto.setUserName("ssdc-kid");
        dto.setPassword("pw");
        dto.setPortalInstituteId("shiksha");
        User ssdcKid = user("u-ssdc");
        when(authenticationManager.authenticate(any())).thenReturn(checked(ssdcKid));
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.of(ssdcKid));
        doThrow(new VacademyException(LearnerPortalAccessGuard.NOT_A_MEMBER_MESSAGE))
                .when(guard).assertUserBelongsToPortal(anyString(), anyString(), anyList());

        assertThrows(VacademyException.class, () -> manager.loginUser(dto));
        verify(refreshTokenService, never()).beforeNewLogin(any());
    }

    @Test
    void emailOtpLoginRefusedByGuardLeavesSessionsAlone() {
        when(notificationService.verifyOTP(any())).thenReturn(true);
        when(instituteSettingsService.getUserIdentifier(any())).thenReturn("EMAIL");
        User ssdcKid = user("u-ssdc");
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(anyString(), anyList(), anyList()))
                .thenReturn(Optional.of(ssdcKid));
        when(guard.appliesTo("shiksha")).thenReturn(true);
        when(portalUserLookupRepository.findMostRecentByEmailInInstitute(anyString(), anyString(), anyList(), anyList()))
                .thenReturn(Optional.empty());
        doThrow(new VacademyException(LearnerPortalAccessGuard.NOT_A_MEMBER_MESSAGE))
                .when(guard).assertUserBelongsToPortal(anyString(), anyString(), anyList());

        assertThrows(VacademyException.class, () -> manager.loginViaOtp(otpRequest()));
        verify(refreshTokenService, never()).beforeNewLogin(any());
    }

    @Test
    void emailOtpPrefersTheAccountInThePortalInstitute() {
        when(notificationService.verifyOTP(any())).thenReturn(true);
        when(instituteSettingsService.getUserIdentifier(any())).thenReturn("EMAIL");
        User newestElsewhere = user("u-ssdc");
        User ownAccount = user("u-shiksha");
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(anyString(), anyList(), anyList()))
                .thenReturn(Optional.of(newestElsewhere));
        when(guard.appliesTo("shiksha")).thenReturn(true);
        when(portalUserLookupRepository.findMostRecentByEmailInInstitute(anyString(), anyString(), anyList(), anyList()))
                .thenReturn(Optional.of(ownAccount));

        try {
            manager.loginViaOtp(otpRequest());
        } catch (RuntimeException ignoredLaterWiring) {
            // token/session collaborators are not mocked; only the account choice is under test
        }
        verify(guard).assertUserBelongsToPortal(org.mockito.ArgumentMatchers.eq("shiksha"),
                org.mockito.ArgumentMatchers.eq("u-shiksha"), anyList());
    }

    @Test
    void sharedPortalKeepsTheNewestAccountLookup() {
        when(notificationService.verifyOTP(any())).thenReturn(true);
        when(instituteSettingsService.getUserIdentifier(any())).thenReturn("EMAIL");
        User newest = user("u-newest");
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(anyString(), anyList(), anyList()))
                .thenReturn(Optional.of(newest));
        when(guard.appliesTo("shiksha")).thenReturn(false);

        try {
            manager.loginViaOtp(otpRequest());
        } catch (RuntimeException ignoredLaterWiring) {
            // see above
        }
        verify(portalUserLookupRepository, never()).findMostRecentByEmailInInstitute(any(), any(), any(), any());
        verify(guard).assertUserBelongsToPortal(org.mockito.ArgumentMatchers.eq("shiksha"),
                org.mockito.ArgumentMatchers.eq("u-newest"), anyList());
    }

    @Test
    void aSecondSignInWithTheSameCodeGetsNoTokensAndLeavesTheFirstAlone() {
        when(notificationService.verifyOTP(any())).thenReturn(true);
        when(notificationService.emailOtpAlreadyUsed("kid@example.com", "123456")).thenReturn(true);
        when(instituteSettingsService.getUserIdentifier(any())).thenReturn("EMAIL");
        User learner = user("u-1");
        learner.setRoles(new java.util.HashSet<>());
        when(userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(anyString(), anyList(), anyList()))
                .thenReturn(Optional.of(learner));
        when(guard.appliesTo("shiksha")).thenReturn(false);
        when(userSessionService.checkSessionLimit(any(), any())).thenReturn(Optional.empty());

        assertThrows(RuntimeException.class, () -> manager.loginViaOtp(otpRequest()));
        assertThrows(RuntimeException.class, () -> manager.loginViaOtpForTenDays(otpRequest()));
        verify(notificationService, org.mockito.Mockito.times(2)).emailOtpAlreadyUsed("kid@example.com", "123456");
        verify(refreshTokenService, never()).beforeNewLogin(any());
    }
}
