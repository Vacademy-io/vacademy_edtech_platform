package vacademy.io.admin_core_service.features.live_session.provider.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.live_session.dto.BbbAnalyticsCallbackDTO;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.service.ClassCheckinService;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BbbReportRefusalTest {

    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private LiveSessionRepository liveSessionRepository;
    @Mock private LiveSessionLogsRepository logsRepository;
    @Mock private ClassCheckinService checkinService;
    @Mock private BbbMeetingManager bbbMeetingManager;
    @InjectMocks private LiveSessionProviderController controller;

    @Test
    void anUnsignedReportChangesNothing() {
        SessionSchedule schedule = new SessionSchedule();
        schedule.setId("sch");
        schedule.setSessionId("ses");
        when(scheduleRepository.findById("sch")).thenReturn(Optional.of(schedule));
        when(liveSessionRepository.findById("ses")).thenReturn(Optional.empty());
        when(bbbMeetingManager.sharedSecrets(null)).thenReturn(Set.of("secret"));

        assertThat(controller.bbbAnalyticsCallback("sch", null, new BbbAnalyticsCallbackDTO()).getStatusCode().value())
                .isEqualTo(401);
        verifyNoInteractions(logsRepository, checkinService);
        verify(scheduleRepository, never()).save(any());
    }
}
