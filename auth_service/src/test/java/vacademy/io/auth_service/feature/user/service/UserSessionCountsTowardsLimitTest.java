package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.common.auth.entity.UserSession;
import vacademy.io.common.auth.repository.UserSessionRepository;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserSessionCountsTowardsLimitTest {

    @Test
    void onlyAnInstituteWithALimitCounts() {
        UserSessionRepository sessions = mock(UserSessionRepository.class);
        InstituteSettingsService settings = mock(InstituteSettingsService.class);
        UserSessionService service = mock(UserSessionService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "sessionRepository", sessions);
        ReflectionTestUtils.setField(service, "settingsService", settings);
        when(settings.getMaxActiveSessions("limited")).thenReturn(2);
        when(sessions.findBySessionTokenAndIsActive("jwt_session_a", true))
                .thenReturn(List.of(UserSession.builder().instituteId("open").build()));
        when(sessions.findBySessionTokenAndIsActive("jwt_session_b", true))
                .thenReturn(List.of(UserSession.builder().instituteId("limited").build()));

        assertFalse(service.countsTowardsLimit(null));
        assertFalse(service.countsTowardsLimit("a"));
        assertFalse(service.countsTowardsLimit("none"));
        assertTrue(service.countsTowardsLimit("b"));
    }
}
