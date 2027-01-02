package vacademy.io.admin_core_service.features.live_session.provider.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.ResponseEntity;
import vacademy.io.admin_core_service.features.class_start.service.ClassStartService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.common.meeting.dto.CreateMeetingResponseDTO;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager.RoomState;
import vacademy.io.admin_core_service.features.live_session.provider.service.LiveSessionProviderService;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.service.ClassCheckinService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Date;
import java.sql.Time;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The timetable decides when a class is over, not its room closing (Nrithya, 30 Dec 2026). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BbbClassTimetableJoinTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Mock private LiveSessionProviderService providerService;
    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private LiveSessionRepository liveSessionRepository;
    @Mock private LiveSessionLogsRepository logsRepository;
    @Mock private ClassCheckinService checkinService;
    @Mock private ClassStartService classStartService;
    @Mock private BbbMeetingManager bbbMeetingManager;
    @Mock private InstituteRepository instituteRepository;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks private LiveSessionProviderController controller;

    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final SessionSchedule schedule = new SessionSchedule();

    @BeforeEach
    void setUp() {
        schedule.setId("sched-1");
        schedule.setSessionId("sess-1");
        schedule.setProviderMeetingId("old-room");
        schedule.setStatus("LIVE");
        classOn(LocalDate.now(IST).plusDays(1));
        LiveSession session = new LiveSession();
        session.setId("sess-1");
        session.setInstituteId("inst-1");
        session.setTimezone("Asia/Kolkata");
        when(scheduleRepository.findById("sched-1")).thenReturn(Optional.of(schedule));
        when(liveSessionRepository.findById("sess-1")).thenReturn(Optional.of(session));
        when(user.getUserId()).thenReturn("user-1");
        when(user.getFullName()).thenReturn("Riya");
        when(bbbMeetingManager.isMeetingRunning(any(), any(), any())).thenReturn(false);
        when(bbbMeetingManager.buildJoinUrlForUser(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(),
                any(), anyBoolean(), any(), any())).thenAnswer(i -> "https://bbb/" + i.getArgument(0));
        when(providerService.replaceEndedRoom(any(), any(), any())).thenReturn(CreateMeetingResponseDTO.builder()
                .providerMeetingId("new-room").justCreated(true).build());
    }

    private void classOn(LocalDate day) {
        schedule.setMeetingDate(Date.valueOf(day));
        schedule.setStartTime(Time.valueOf("19:30:00"));
        schedule.setLastEntryTime(Time.valueOf("20:30:00"));
    }

    private void room(RoomState state) {
        when(bbbMeetingManager.getRoomState("old-room", null)).thenReturn(state);
    }

    private ResponseEntity<Map<String, String>> join(String role) {
        return controller.joinBbbMeeting("sched-1", role, false, null, user);
    }

    private void noNewRoom() {
        verify(providerService, never()).replaceEndedRoom(any(), any(), any());
    }

    @Test
    @DisplayName("before its end, a class whose room closed opens a new room for the host with no question")
    void hostReopens() {
        room(RoomState.ENDED);
        assertEquals("https://bbb/new-room", join("MODERATOR").getBody().get("joinUrl"));
        verify(providerService).replaceEndedRoom(eq("sched-1"), eq("old-room"), any());
    }

    @Test
    @DisplayName("a room that is only empty is joined, never replaced")
    void emptyRoomIsJoined() {
        room(RoomState.OPEN);
        assertEquals("https://bbb/old-room", join("MODERATOR").getBody().get("joinUrl"));
        noNewRoom();
    }

    @Test
    @DisplayName("when the class server cannot be asked, the host is asked and no room is replaced")
    void unknownAsks() {
        room(RoomState.UNKNOWN);
        assertEquals("MEETING_ENDED", join("MODERATOR").getBody().get("status"));
        noNewRoom();
    }

    @Test
    @DisplayName("a learner before the end is told to wait, not that the class has ended")
    void learnerWaits() {
        ResponseEntity<Map<String, String>> answer = join("VIEWER");
        assertEquals(200, answer.getStatusCode().value());
        assertEquals("NOT_STARTED", answer.getBody().get("status"));
        noNewRoom();
    }

    @Test
    @DisplayName("after the end nothing changes: the host is asked, the learner is told it ended")
    void afterTheEnd() {
        classOn(LocalDate.now(IST).minusDays(1));
        assertEquals("MEETING_ENDED", join("MODERATOR").getBody().get("status"));
        ResponseEntity<Map<String, String>> learner = join("VIEWER");
        assertEquals(400, learner.getStatusCode().value());
        assertEquals("Meeting has ended", learner.getBody().get("error"));
        noNewRoom();
    }

    @Test
    @DisplayName("a running class is joined as before")
    void runningClass() {
        when(bbbMeetingManager.isMeetingRunning(any(), any(), any())).thenReturn(true);
        assertEquals("https://bbb/old-room", join("VIEWER").getBody().get("joinUrl"));
        assertEquals("https://bbb/old-room", join("MODERATOR").getBody().get("joinUrl"));
        verify(bbbMeetingManager, never()).getRoomState(any(), any());
        noNewRoom();
    }
}
