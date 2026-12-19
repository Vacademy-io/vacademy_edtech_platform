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
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.service.TrustedLoginEligibility;
import vacademy.io.auth_service.feature.login_link.service.LoginCodeService;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Username-only trusted login (join links): accounts with staff/admin access or super-admins
 * are refused only while security.trusted-login.block-staff-accounts is on, and logged either way.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LearnerAuthManagerTrustedLoginTest {

    @Mock UserRepository userRepository;
    @Mock RefreshTokenService refreshTokenService;
    @Mock UserPermissionRepository userPermissionRepository;
    @Mock JwtService jwtService;
    @Mock LoginCodeService loginCodeService;
    @Mock TrustedLoginEligibility eligibility;
    @Mock vacademy.io.auth_service.feature.user.service.UserSessionService sessions;
    @Mock vacademy.io.common.auth.repository.UserRoleRepository userRoleRepository;

    @InjectMocks LearnerAuthManager manager;

    private ListAppender<ILoggingEvent> logs;
    private final Logger managerLog = (Logger) LoggerFactory.getLogger(LearnerAuthManager.class);

    private final User account = account();

    private static User account() {
        Role role = new Role();
        role.setName("STUDENT");
        UserRole studentRole = new UserRole();
        studentRole.setRole(role);
        studentRole.setStatus("ACTIVE");
        studentRole.setInstituteId("inst-9");
        User user = User.builder().id("u-1").username("asha").build();
        user.setRoles(new HashSet<>(List.of(studentRole)));
        return user;
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(manager, "trustedLoginEnabled", true);
        ReflectionTestUtils.setField(manager, "trustedLoginEligibility", eligibility);
        when(userRepository.findByUsername("asha")).thenReturn(Optional.of(account));
        when(loginCodeService.anyInstituteRequiresCode(anyString(), any(), any())).thenReturn(false);
        when(userPermissionRepository.findByUserId(any())).thenReturn(List.of());
        when(jwtService.generateToken(any(User.class), anyList(), anyList(), anyInt(), any())).thenReturn("access");
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setToken("refresh");
        when(refreshTokenService.createRefreshToken(any(), any())).thenReturn(refreshToken);

        logs = new ListAppender<>();
        logs.start();
        managerLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        managerLog.detachAppender(logs);
    }

    private void blockStaff(boolean on) {
        ReflectionTestUtils.setField(manager, "trustedLoginBlockStaffAccounts", on);
    }

    private JwtResponseDto login() {
        return manager.loginByUsernameTrusted("asha", null, null, "LIVE_CLASS", "203.0.113.9");
    }

    private List<String> wouldBlockLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("TRUSTED_LOGIN_WOULD_BLOCK")).toList();
    }

    private static UserRole role(String name, String status) {
        Role role = new Role();
        role.setName(name);
        UserRole userRole = new UserRole();
        userRole.setRole(role);
        userRole.setStatus(status);
        userRole.setInstituteId("inst-other");
        return userRole;
    }

    private Object tokenForLearner(UserRole... extra) {
        List<UserRole> roles = new java.util.ArrayList<>(account.getRoles());
        roles.addAll(List.of(extra));
        when(userRepository.findById("u-1")).thenReturn(Optional.of(account));
        when(userRoleRepository.findFirstByUserIdAndInstituteIdAndRoleNamesAndStatuses(any(), any(), any(), any()))
                .thenReturn(Optional.of(account.getRoles().iterator().next()));
        when(userRoleRepository.findByUser(account)).thenReturn(roles);
        when(jwtService.generateToken(any(User.class), anyList(), anyList(), (String) any())).thenReturn("access");
        return manager.generateTokenForUserByUserId("u-1", "inst-9");
    }

    @Test
    void aTokenForALearnerIsNotMadeForSomeoneWhoIsAlsoStaff() {
        for (String staff : List.of("ADMIN", "TEACHER", "Front Desk")) {
            VacademyException refused = assertThrows(VacademyException.class, () -> tokenForLearner(role(staff, "ACTIVE")));
            assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        }
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
        org.junit.jupiter.api.Assertions.assertNotNull(tokenForLearner(role("PARENT", "ACTIVE"), role("ADMIN", "DELETED")));
    }

    @Test
    void learnerIsSignedInWithTheSwitchOn() {
        blockStaff(true);
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of());

        JwtResponseDto tokens = login();

        assertEquals("access", tokens.getAccessToken());
        assertEquals("refresh", tokens.getRefreshToken());
        assertEquals(List.of(), wouldBlockLines());
    }

    @Test
    void staffAccountIsRefusedWithTheSwitchOn() {
        blockStaff(true);
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of("ADMIN"));

        VacademyException refused = assertThrows(VacademyException.class, this::login);

        assertEquals(HttpStatus.UNAUTHORIZED, refused.getStatus());
        assertEquals("This login link is invalid or has expired.", refused.getMessage());
        verify(refreshTokenService, never()).beforeNewLogin(any());
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
        assertEquals(List.of("TRUSTED_LOGIN_WOULD_BLOCK: user=u-1 roles=[ADMIN] enforced=true"), wouldBlockLines());
    }

    @Test
    void staffAccountIsSignedInAsTodayWithTheSwitchOffButLogged() {
        blockStaff(false);
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of("ADMIN", "SUPER_ADMIN"));

        JwtResponseDto tokens = login();

        assertEquals("access", tokens.getAccessToken());
        assertEquals("refresh", tokens.getRefreshToken());
        verify(refreshTokenService).beforeNewLogin(account);
        assertEquals(List.of("TRUSTED_LOGIN_WOULD_BLOCK: user=u-1 roles=[ADMIN, SUPER_ADMIN] enforced=false"),
                wouldBlockLines());
        ILoggingEvent line = logs.list.stream()
                .filter(e -> e.getFormattedMessage().startsWith("TRUSTED_LOGIN_WOULD_BLOCK")).findFirst().orElseThrow();
        assertEquals(ch.qos.logback.classic.Level.INFO, line.getLevel());
        assertTrue(!line.getFormattedMessage().contains("asha"), "only the user id is logged");
    }

    @Test
    void failedCheckChangesNothingWithTheSwitchOff() {
        blockStaff(false);
        when(eligibility.nonLearnerAccess(account)).thenThrow(new RuntimeException("db down"));

        assertEquals("access", login().getAccessToken());
    }

    @Test
    void failedCheckStillSignsInWithTheSwitchOn() {
        blockStaff(true);
        when(eligibility.nonLearnerAccess(account)).thenThrow(new RuntimeException("db down"));

        assertEquals("access", login().getAccessToken());
        assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR
                && e.getFormattedMessage().startsWith("TRUSTED_LOGIN_ELIGIBILITY_CHECK_FAILED: user=u-1 enforced=true")));
    }

    @Test
    void switchDefaultsToOff() throws Exception {
        LearnerAuthManager fresh = new LearnerAuthManager();
        assertEquals(false, ReflectionTestUtils.getField(fresh, "trustedLoginBlockStaffAccounts"));
        var field = LearnerAuthManager.class.getDeclaredField("trustedLoginBlockStaffAccounts");
        assertEquals("${security.trusted-login.block-staff-accounts:false}",
                field.getAnnotation(org.springframework.beans.factory.annotation.Value.class).value());
    }

    // ── Links without a login code: grace window ─────────────────────────────

    private void codelessUntil(String lastDay, String today) {
        ReflectionTestUtils.setField(manager, "trustedLoginCodelessUntil", lastDay);
        manager.trustedLoginClock = java.time.Clock.fixed(java.time.Instant.parse(today + "T12:00:00Z"),
                java.time.ZoneOffset.UTC);
    }

    private List<String> codelessLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("TRUSTED_LOGIN_CODELESS")).toList();
    }

    @Test
    void linkWithoutCodeSignsInAndIsLoggedWhenNoEndIsSet() {
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of());
        codelessUntil("", "2027-03-01");

        assertEquals("access", login().getAccessToken());
        assertEquals(List.of("TRUSTED_LOGIN_CODELESS: allowed=true user=u-1 instituteId=null route=LIVE_CLASS until=-"),
                codelessLines());
    }

    @Test
    void linkWithoutCodeSignsInThroughTheLastDay() {
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of());
        codelessUntil("2026-12-31", "2026-12-31");

        assertEquals("access", login().getAccessToken());
        assertEquals(List.of("TRUSTED_LOGIN_CODELESS: allowed=true user=u-1 instituteId=null route=LIVE_CLASS until=2026-12-31"),
                codelessLines());
    }

    @Test
    void linkWithoutCodeIsRefusedAfterTheLastDay() {
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of());
        codelessUntil("2026-12-31", "2027-01-01");

        VacademyException refused = assertThrows(VacademyException.class, this::login);

        assertEquals(HttpStatus.UNAUTHORIZED, refused.getStatus());
        assertEquals("This login link is invalid or has expired.", refused.getMessage());
        verify(userRepository, never()).findByUsername(any());
        verify(refreshTokenService, never()).createRefreshToken(any(), any());
        assertEquals(1, codelessLines().size());
        assertTrue(codelessLines().get(0).startsWith("TRUSTED_LOGIN_CODELESS: allowed=false"));
    }

    @Test
    void anUnreadableEndDateKeepsLinksWithoutCodeWorking() {
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of());
        codelessUntil("31-12-2026", "2027-06-01");

        assertEquals("access", login().getAccessToken());
    }

    @Test
    void codeIsHonouredForAnInstituteThatDoesNotRequireCodes() {
        codelessUntil("2026-12-31", "2027-01-01");
        when(loginCodeService.instituteOf("good-code-0123456789")).thenReturn(Optional.of("inst-1"));
        when(loginCodeService.requiresCode("inst-1")).thenReturn(false);
        when(loginCodeService.redeem("good-code-0123456789", null, null, "203.0.113.9")).thenReturn(Optional.of(account));

        JwtResponseDto tokens = manager.loginByUsernameTrusted(null, null, "good-code-0123456789", null, "203.0.113.9");

        assertEquals("access", tokens.getAccessToken());
        assertEquals(List.of(), codelessLines());
        verify(sessions).createSession("u-1", "inst-1", "access", "WEB");
    }

    @Test
    void aCodeThatNoLongerWorksIsRefused() {
        when(loginCodeService.instituteOf("old-code-0123456789")).thenReturn(Optional.of("inst-1"));
        when(loginCodeService.redeem(any(), any(), any(), any())).thenReturn(Optional.empty());

        VacademyException refused = assertThrows(VacademyException.class,
                () -> manager.loginByUsernameTrusted("asha", null, "old-code-0123456789", null, "203.0.113.9"));

        assertEquals(HttpStatus.UNAUTHORIZED, refused.getStatus());
    }

    @Test
    void aLinkThatNamesNoInstituteRecordsTheSessionAtTheLearnersOwn() {
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of());
        login();
        verify(sessions).createSession("u-1", "inst-9", "access", "WEB");
    }

    @Test
    void anUnknownCodeFallsBackToTheUsernameLink() {
        when(eligibility.nonLearnerAccess(account)).thenReturn(List.of());
        when(loginCodeService.instituteOf(any())).thenReturn(Optional.empty());

        assertEquals("access", manager.loginByUsernameTrusted("asha", null, "unknown-code-012345", "LIVE_CLASS",
                "203.0.113.9").getAccessToken());
        assertEquals(1, codelessLines().size());
    }
}
