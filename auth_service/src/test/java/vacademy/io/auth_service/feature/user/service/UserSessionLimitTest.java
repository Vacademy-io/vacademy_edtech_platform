package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.entity.UserSession;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.repository.UserSessionRepository;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The concurrent session limit stops learners at sign-in, never staff of the institute. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserSessionLimitTest {

    @Mock UserSessionRepository sessionRepository;
    @Mock InstituteSettingsService settingsService;
    @Mock UserRepository userRepository;
    @Mock UserRoleRepository userRoleRepository;

    @InjectMocks UserSessionService userSessionService;

    private final User user = new User();

    @BeforeEach
    void oneSessionIsAlreadyOpen() {
        user.setId("u1");
        when(settingsService.getMaxActiveSessions("a")).thenReturn(1);
        when(sessionRepository.findActiveSessionsByUserIdAndInstituteId("u1", "a"))
                .thenReturn(List.of(new UserSession()));
        when(userRepository.findById("u1")).thenReturn(Optional.of(user));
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

    private boolean isRefused(UserRole... roles) {
        when(userRoleRepository.findByUser(user)).thenReturn(List.of(roles));
        return userSessionService.checkSessionLimit("u1", "a").isPresent();
    }

    @Test
    void learnersAndParentsAreLimited() {
        assertTrue(isRefused(role("STUDENT", "a", "ACTIVE")));
        assertTrue(isRefused(role("PARENT", "a", "ACTIVE")));
    }

    @Test
    void staffOfTheInstituteAreNotLimited() {
        assertFalse(isRefused(role("ADMIN", "a", "ACTIVE")));
        assertFalse(isRefused(role("Counsellor", "a", "INVITED")));
        assertFalse(isRefused(role("STUDENT", "a", "ACTIVE"), role("TEACHER", "a", "ACTIVE")));
    }

    @Test
    void staffElsewhereOrRevokedStaffAreLimitedAsLearners() {
        assertTrue(isRefused(role("STUDENT", "a", "ACTIVE"), role("ADMIN", "b", "ACTIVE")));
        assertTrue(isRefused(role("STUDENT", "a", "ACTIVE"), role("TEACHER", "a", "DISABLED")));
    }

    @Test
    void rolesAreNotLoadedUntilTheLimitIsReached() {
        when(settingsService.getMaxActiveSessions("a")).thenReturn(2);
        assertTrue(userSessionService.checkSessionLimit("u1", "a").isEmpty());
        when(settingsService.getMaxActiveSessions("a")).thenReturn(0);
        assertTrue(userSessionService.checkSessionLimit("u1", "a").isEmpty());
        verifyNoInteractions(userRepository, userRoleRepository);
    }
}
