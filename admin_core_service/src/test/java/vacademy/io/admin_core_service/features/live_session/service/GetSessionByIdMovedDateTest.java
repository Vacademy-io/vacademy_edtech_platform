package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionByIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.ScheduleDTO;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionNotificationConfigRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionParticipantRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.ScheduleNotificationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A date moved on its own stays in the schedule list (the session page still shows its
 * recordings and attendance) but is flagged, and it must not stretch the series' own end date.
 */
@ExtendWith(MockitoExtension.class)
class GetSessionByIdMovedDateTest {

    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private ScheduleNotificationRepository notificationRepository;
    @Mock private SessionGuestRegistrationRepository guestRepository;
    @Mock private LiveSessionParticipantRepository participantRepository;
    @Mock private CustomFieldRepository customFieldRepository;
    @Mock private LiveSessionRepository liveSessionRepository;
    @Mock private PackageSessionRepository packageSessionRepository;
    @Mock private LiveSessionNotificationConfigRepository notificationConfigRepository;
    @InjectMocks private GetSessionByIdService service;

    private static ScheduleDTO row(String id, LocalDate date, boolean moved) {
        ScheduleDTO r = mock(ScheduleDTO.class);
        when(r.getScheduleId()).thenReturn(id);
        when(r.getMeetingDate()).thenReturn(date);
        when(r.getScheduleStartTime()).thenReturn(LocalTime.of(9, 0));
        when(r.getScheduleLastEntryTime()).thenReturn(LocalTime.of(10, 0));
        when(r.getRescheduled()).thenReturn(moved);
        return r;
    }

    @Test
    @DisplayName("moved rows are listed with a flag and do not change the series end date")
    void movedRowIsFlaggedAndKeepsSeriesEnd() {
        LocalDate d1 = LocalDate.of(2027, 1, 4);
        LocalDate d2 = LocalDate.of(2027, 1, 11);
        LocalDate movedTo = LocalDate.of(2027, 3, 1); // well after the series ends
        List<ScheduleDTO> rows = List.of(row("a", d1, false), row("b", d2, false), row("m", movedTo, true));
        when(scheduleRepository.findSchedulesBySessionId("s")).thenReturn(rows);

        GetSessionByIdResponseDTO dto = service.getScheduleDetails("s");

        assertEquals(3, dto.getAddedSchedules().size());
        assertTrue(dto.getAddedSchedules().get(2).getRescheduled());
        assertFalse(dto.getAddedSchedules().get(0).getRescheduled());
        assertEquals(d2, dto.getSessionEndDate());
    }

    @Test
    @DisplayName("when every remaining date was moved the list still loads")
    void allMoved() {
        LocalDate d = LocalDate.of(2027, 2, 2);
        List<ScheduleDTO> rows = List.of(row("m", d, true));
        when(scheduleRepository.findSchedulesBySessionId("s")).thenReturn(rows);

        GetSessionByIdResponseDTO dto = service.getScheduleDetails("s");

        assertEquals(1, dto.getAddedSchedules().size());
        assertEquals(d, dto.getSessionEndDate());
    }
}
