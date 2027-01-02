package vacademy.io.admin_core_service.features.live_session.provider.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.common.meeting.dto.CreateMeetingResponseDTO;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReplaceEndedRoomTest {

    @Mock private EntityManager entityManager;
    @Mock private SessionScheduleRepository scheduleRepository;
    @InjectMocks private LiveSessionProviderService service;

    /** Two hosts press Start together: the second must land in the first one's room, not make another. */
    @Test
    void secondHostJoinsTheRoomTheFirstOneMade() {
        SessionSchedule row = new SessionSchedule();
        row.setId("sched-1");
        row.setProviderMeetingId("old-room"); // the copy read before waiting for the lock
        when(entityManager.createNativeQuery(anyString())).thenReturn(mock(Query.class));
        when(scheduleRepository.findByIdForUpdate("sched-1")).thenReturn(Optional.of(row));
        doAnswer(i -> {
            row.setProviderMeetingId("new-room");
            return null;
        }).when(entityManager).refresh(any());

        CreateMeetingResponseDTO room = service.replaceEndedRoom("sched-1", "old-room", () -> {
            throw new AssertionError("a second room was made");
        });

        assertEquals("new-room", room.getProviderMeetingId());
        assertFalse(room.isJustCreated());
    }
}
