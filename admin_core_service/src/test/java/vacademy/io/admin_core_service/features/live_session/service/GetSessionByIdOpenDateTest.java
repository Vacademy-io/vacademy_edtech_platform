package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.institute_pulse.dto.BbbRunningMeetingDTO;
import vacademy.io.admin_core_service.features.institute_pulse.service.BbbLiveMeetingCache;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Which date the public class link opens. */
@ExtendWith(MockitoExtension.class)
class GetSessionByIdOpenDateTest {

    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private BbbLiveMeetingCache bbbLiveMeetingCache;
    @InjectMocks private GetSessionByIdService service;

    private void justEnded(String id) {
        when(scheduleRepository.findJustEndedScheduleIdBySessionId(eq("s"), anyInt())).thenReturn(id);
    }

    @Test
    @DisplayName("a class still running past its end time stays open to guests")
    void overrunningClassIsReturned() {
        justEnded("today");
        when(bbbLiveMeetingCache.forSchedule("today")).thenReturn(Optional.of(mock(BbbRunningMeetingDTO.class)));

        assertEquals("today", service.findEarliestSchedule("s"));
    }

    @Test
    @DisplayName("a class that really ended gives way to the next date")
    void endedClassGivesNextDate() {
        justEnded("today");
        when(bbbLiveMeetingCache.forSchedule("today")).thenReturn(Optional.empty());
        when(scheduleRepository.findEarliestScheduleIdBySessionId("s")).thenReturn("next-week");

        assertEquals("next-week", service.findEarliestSchedule("s"));
    }

    @Test
    @DisplayName("no date left: null, which the page shows as ended")
    void noDateLeft() {
        assertNull(service.findEarliestSchedule("s"));
    }
}
