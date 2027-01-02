package vacademy.io.auth_service.feature.analytics.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.common.auth.repository.UserSessionRepository;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StudentLoginStatsAccessTest {

    private static final LocalDate DAY = LocalDate.of(2026, 1, 5);

    private final UserSessionRepository sessions = mock(UserSessionRepository.class);
    private final ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
    private final StudentAnalyticsInternalController controller =
            new StudentAnalyticsInternalController(sessions, clients);

    @Test
    void aCallWithoutASignatureReadsNothing() {
        VacademyException refused = catchThrowableOfType(
                () -> controller.getStudentLoginStats("u1", DAY, DAY, new MockHttpServletRequest()),
                VacademyException.class);

        assertThat(refused.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(sessions);
    }

    @Test
    void aSignedCallIsAnswered() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientName", "admin_core_service");
        request.addHeader("Signature", "signature");
        when(clients.validateClient("admin_core_service", "signature")).thenReturn(true);
        when(sessions.countTotalLoginsByUserAndDateRange(eq("u1"), any(), any())).thenReturn(3L);

        assertThat(controller.getStudentLoginStats("u1", DAY, DAY, request).getBody().getTotalLogins()).isEqualTo(3);
    }
}
