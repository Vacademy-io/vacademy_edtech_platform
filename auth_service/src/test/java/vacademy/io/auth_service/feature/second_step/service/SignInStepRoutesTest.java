package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.auth.service.LearnerPortalAccessGuard;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter;
import vacademy.io.auth_service.feature.auth.service.TrustedLoginEligibility;
import vacademy.io.auth_service.feature.demo.service.TrialAccessGuard;
import vacademy.io.auth_service.feature.login_link.service.LoginCodeService;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.dto.RefreshTokenRequestDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Each password-like route asks before it touches the account: while the step is pending the
 * user's other devices keep their refresh tokens, no invite is accepted and no device slot is used.
 * Finishing after the step issues the right token and applies the device limit then.
 */
class SignInStepRoutesTest {

    static final JwtResponseDto CHALLENGE = JwtResponseDto.builder().secondStepRequired(true).challenge("c").build();

    static User staffUser() {
        User user = new User();
        user.setId("staff-1");
        user.setUsername("teacher");
        user.setRoles(new HashSet<>(List.of(SignInStepGateTest.role("ADMIN", "inst-a", "ACTIVE"),
                SignInStepGateTest.role("STUDENT", "inst-a", "ACTIVE"))));
        return user;
    }

    /** What the password check answers with: the account whose password it compared. */
    static Authentication checked(User user) {
        return new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                new vacademy.io.common.auth.model.CustomUserDetails(user, "inst-a", List.of()), null, List.of());
    }

    static RefreshToken token() {
        RefreshToken token = new RefreshToken();
        token.setToken("refresh");
        token.setLoginKey("lk");
        return token;
    }

    @ExtendWith(MockitoExtension.class)
    @MockitoSettings(strictness = Strictness.LENIENT)
    @org.junit.jupiter.api.Nested
    class AdminPassword {
        @Mock RefreshTokenService refreshTokenService;
        @Mock UserRoleRepository userRoleRepository;
        @Mock UserPermissionRepository userPermissionRepository;
        @Mock JwtService jwtService;
        @Mock AuthenticationManager authenticationManager;
        @Mock LoginAttemptLimiter loginAttemptLimiter;
        @Mock UserRepository userRepository;
        @Mock TrialAccessGuard trialAccessGuard;
        @Mock SignInStepGate signInStepGate;
        @InjectMocks AuthManager authManager;

        User user = staffUser();

        AuthRequestDto request() {
            Authentication ok = checked(user);
            when(authenticationManager.authenticate(any())).thenReturn(ok);
            when(userRepository.findByUsername("teacher")).thenReturn(Optional.of(user));
            when(userRoleRepository.findByUser(user)).thenReturn(List.copyOf(user.getRoles()));
            when(refreshTokenService.createRefreshToken(anyString(), any(), anyString())).thenReturn(token());
            when(jwtService.generateToken(any(User.class), anyList(), anyList(), (String) any())).thenReturn("access");
            AuthRequestDto dto = new AuthRequestDto();
            dto.setUserName("teacher");
            dto.setPassword("pw");
            dto.setInstituteId("inst-a");
            dto.setClientName("ADMIN_PORTAL");
            return dto;
        }

        @Test
        void pendingStepChangesNothing() {
            AuthRequestDto dto = request();
            when(signInStepGate.decide(eq(user), eq(SignInRoute.ADMIN_PASSWORD), any())).thenReturn(
                    SignInStepDecision.ask(CHALLENGE));
            JwtResponseDto answer = authManager.loginUser(dto);
            assertEquals("c", answer.getChallenge());
            assertNull(answer.getAccessToken());
            verify(refreshTokenService, never()).beforeNewLogin(any());
            verify(refreshTokenService, never()).createRefreshToken(any(), any());
            verify(refreshTokenService, never()).createRefreshToken(any(), any(), any());
            verify(userRoleRepository, never()).activateInvitedRolesByInstituteIdAndUserId(any(), anyList());
        }

        @Test
        void finishAfterStepRecordsTheLevel() {
            request();
            JwtResponseDto answer = authManager.finishPasswordLogin(user,
                    SignInContext.builder().clientName("ADMIN_PORTAL").instituteId("inst-a").userName("teacher").build(),
                    SecondStepLevel.TOTP);
            assertEquals("access", answer.getAccessToken());
            verify(refreshTokenService).beforeNewLogin(user);
            verify(refreshTokenService).createRefreshToken("teacher", "ADMIN_PORTAL", SecondStepLevel.TOTP);
            verify(userRoleRepository).activateInvitedRolesByInstituteIdAndUserId("inst-a", List.of("staff-1"));
        }

        @Test
        void refreshNeverAsks() {
            RefreshToken found = token();
            found.setUserInfo(user);
            found.setSecondStep(SecondStepLevel.CODE);
            when(refreshTokenService.findByToken("rt")).thenReturn(Optional.of(found));
            when(refreshTokenService.verifyExpiration(found)).thenReturn(found);
            when(refreshTokenService.renew(found, "rt")).thenReturn(found);
            when(refreshTokenService.branch(found)).thenReturn(found);
            when(userRoleRepository.findByUser(user)).thenReturn(List.copyOf(user.getRoles()));
            when(jwtService.generateToken(any(User.class), anyList(), anyList(), (String) any())).thenReturn("a2");
            RefreshTokenRequestDTO renew = new RefreshTokenRequestDTO();
            renew.setToken("rt");
            assertEquals("a2", authManager.refreshToken(renew).getAccessToken());
            renew.setSeparate(true);
            assertEquals("a2", authManager.refreshToken(renew).getAccessToken());
            verifyNoInteractions(signInStepGate);
        }
    }

    @ExtendWith(MockitoExtension.class)
    @MockitoSettings(strictness = Strictness.LENIENT)
    @org.junit.jupiter.api.Nested
    class LearnerRoutes {
        @Mock RefreshTokenService refreshTokenService;
        @Mock UserRepository userRepository;
        @Mock UserRoleRepository userRoleRepository;
        @Mock UserPermissionRepository userPermissionRepository;
        @Mock JwtService jwtService;
        @Mock AuthenticationManager authenticationManager;
        @Mock LoginAttemptLimiter loginAttemptLimiter;
        @Mock UserSessionService userSessionService;
        @Mock LearnerPortalAccessGuard learnerPortalAccessGuard;
        @Mock LoginCodeService loginCodeService;
        @Mock TrustedLoginEligibility trustedLoginEligibility;
        @Mock SignInStepGate signInStepGate;
        @InjectMocks LearnerAuthManager manager;

        User user = staffUser();

        void common() {
            when(userRepository.findByUsername("teacher")).thenReturn(Optional.of(user));
            when(refreshTokenService.createRefreshToken(anyString(), any(), anyString())).thenReturn(token());
            when(jwtService.generateLearnerPortalToken(any(User.class), anyList(), anyList(), (String) any()))
                    .thenReturn("learner-access");
            when(jwtService.generateToken(any(User.class), anyList(), anyList(), anyInt(), any())).thenReturn("link-access");
            when(userRoleRepository.findUserRolesByUserIdAndStatusesAndRoleNames(anyString(), anyList(), anyList()))
                    .thenReturn(List.of(SignInStepGateTest.role("STUDENT", "inst-a", "ACTIVE")));
            when(signInStepGate.decide(any(), any(), any())).thenReturn(SignInStepDecision.ask(CHALLENGE));
        }

        @Test
        void learnerPasswordPendingStepChangesNothing() {
            common();
            Authentication ok = checked(user);
            when(authenticationManager.authenticate(any())).thenReturn(ok);
            AuthRequestDto dto = new AuthRequestDto();
            dto.setUserName("teacher");
            dto.setPassword("pw");
            dto.setInstituteId("inst-a");
            assertEquals("c", manager.loginUser(dto).getChallenge());
            verify(refreshTokenService, never()).beforeNewLogin(any());
            verify(userSessionService, never()).checkSessionLimit(any(), any());
            verify(userSessionService, never()).createSession(any(), any(), any(), any());
            verify(signInStepGate).decide(eq(user), eq(SignInRoute.LEARNER_PASSWORD), any());
        }

        @Test
        void learnerFinishRunsTheDeviceLimitAfterTheStep() {
            common();
            when(userSessionService.checkSessionLimit("staff-1", "inst-a")).thenReturn(Optional.of(List.of()));
            JwtResponseDto limited = manager.finishPasswordLogin(user,
                    SignInContext.builder().instituteId("inst-a").userName("teacher").build(), SecondStepLevel.CODE);
            assertEquals(true, limited.isSessionLimitExceeded());

            when(userSessionService.checkSessionLimit("staff-1", "inst-a")).thenReturn(Optional.empty());
            JwtResponseDto ok = manager.finishPasswordLogin(user,
                    SignInContext.builder().instituteId("inst-a").userName("teacher").build(), SecondStepLevel.CODE);
            assertEquals("learner-access", ok.getAccessToken());
            verify(refreshTokenService).createRefreshToken("teacher", null, SecondStepLevel.CODE);
        }

        @Test
        void trustedLinkPendingStepChangesNothing() {
            common();
            ReflectionTestUtils.setField(manager, "trustedLoginEnabled", true);
            when(loginCodeService.anyInstituteRequiresCode(anyString(), any(), any())).thenReturn(false);
            when(trustedLoginEligibility.nonLearnerAccess(any())).thenReturn(List.of());
            JwtResponseDto answer = manager.loginByUsernameTrusted("teacher", null, null, null, "198.51.100.7");
            assertEquals("c", answer.getChallenge());
            verify(refreshTokenService, never()).beforeNewLogin(any());
            verify(signInStepGate).decide(eq(user), eq(SignInRoute.TRUSTED_LINK), any());
        }

        @Test
        void trustedFinishIssuesTheTenDayToken() {
            common();
            JwtResponseDto ok = manager.issueTrustedLoginTokens(user, "inst-a", SecondStepLevel.DEVICE);
            assertEquals("link-access", ok.getAccessToken());
            verify(refreshTokenService).createRefreshToken("teacher", "VACADEMY-WEB-TRUSTED", SecondStepLevel.DEVICE);
        }

        @Test
        void generateTokenForLearnerIsUnaffected() {
            common();
            when(userRepository.findById("staff-1")).thenReturn(Optional.of(user));
            when(refreshTokenService.createRefreshToken(anyString(), any())).thenReturn(token());
            when(jwtService.generateToken(any(User.class), anyList(), anyList(), (String) any())).thenReturn("x");
            try {
                manager.generateTokenForUserByUserId("staff-1", "inst-a");
            } catch (RuntimeException ignored) {
                // Its own rules (such as refusing staff accounts) are not this test's concern.
            }
            verifyNoInteractions(signInStepGate);
        }
    }

    @Test
    void branchCopiesTheLevel() throws Exception {
        RefreshTokenService service = new RefreshTokenService();
        ReflectionTestUtils.setField(service, "perDevice", true);
        vacademy.io.common.auth.repository.RefreshTokenRepository repo =
                mock(vacademy.io.common.auth.repository.RefreshTokenRepository.class);
        JwtService jwt = mock(JwtService.class);
        when(jwt.generateRefreshToken(any(), any(), any())).thenReturn("minted");
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ReflectionTestUtils.setField(service, "refreshTokenRepository", repo);
        ReflectionTestUtils.setField(service, "jwtService", jwt);
        RefreshToken login = token();
        login.setUserInfo(staffUser());
        login.setSecondStep(SecondStepLevel.RECOVERY);
        assertEquals(SecondStepLevel.RECOVERY, service.branch(login).getSecondStep());
    }

    @Test
    void createRefreshTokenRecordsTheLevel() {
        RefreshTokenService service = new RefreshTokenService();
        ReflectionTestUtils.setField(service, "perDevice", true);
        vacademy.io.common.auth.repository.RefreshTokenRepository repo =
                mock(vacademy.io.common.auth.repository.RefreshTokenRepository.class);
        UserRepository users = mock(UserRepository.class);
        JwtService jwt = mock(JwtService.class);
        User user = staffUser();
        when(users.findByUsername("teacher")).thenReturn(Optional.of(user));
        when(repo.findAllByUserInfo(user)).thenReturn(List.of());
        when(jwt.generateRefreshToken(any(), any(), any())).thenReturn("minted");
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ReflectionTestUtils.setField(service, "refreshTokenRepository", repo);
        ReflectionTestUtils.setField(service, "userRepository", users);
        ReflectionTestUtils.setField(service, "jwtService", jwt);
        assertEquals(SecondStepLevel.ONE_TIME,
                service.createRefreshToken("teacher", "c", SecondStepLevel.ONE_TIME).getSecondStep());
        assertNull(service.createRefreshToken("teacher", "c").getSecondStep());
    }
}
