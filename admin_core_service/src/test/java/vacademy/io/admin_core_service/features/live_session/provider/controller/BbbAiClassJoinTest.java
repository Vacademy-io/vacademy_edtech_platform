package vacademy.io.admin_core_service.features.live_session.provider.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager;
import vacademy.io.admin_core_service.features.live_session.provider.security.LiveSessionJoinAuthorizer;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbAiClassTokenService;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.class_start.service.ClassStartService;
import vacademy.io.admin_core_service.features.live_session.service.ClassCheckinService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.institute.entity.Institute;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The AI teacher in a meeting: who may run the class is decided by the server. The role in the request is
 * whatever the browser sent, and staff read what learners write to the AI in private.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BbbAiClassJoinTest {

    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private LiveSessionRepository liveSessionRepository;
    @Mock private LiveSessionLogsRepository logsRepository;
    @Mock private ClassCheckinService checkinService;
    @Mock private ClassStartService classStartService;
    @Mock private BbbMeetingManager bbbMeetingManager;
    @Mock private BbbAiClassTokenService aiClassTokenService;
    @Mock private LiveSessionJoinAuthorizer joinAuthorizer;
    @Mock private InstituteAccessValidator instituteAccessValidator;
    @Mock private InstituteRepository instituteRepository;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks private LiveSessionProviderController controller;

    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final LiveSession session = new LiveSession();
    private final SessionSchedule schedule = new SessionSchedule();
    private final Institute institute = new Institute();

    @BeforeEach
    void setUp() {
        schedule.setId("sched-1");
        schedule.setSessionId("sess-1");
        schedule.setProviderMeetingId("meet-1");
        schedule.setStatus("LIVE");
        when(scheduleRepository.findById("sched-1")).thenReturn(Optional.of(schedule));
        session.setId("sess-1");
        session.setInstituteId("inst-1");
        when(liveSessionRepository.findById("sess-1")).thenReturn(Optional.of(session));
        when(user.getUserId()).thenReturn("user-1");
        when(user.getFullName()).thenReturn("Riya");
        when(bbbMeetingManager.isMeetingRunning(any(), any(), any())).thenReturn(true);
        when(aiClassTokenService.joinParams(any(), any(), any(), any(), any()))
                .thenReturn(Map.of("userdata-vacademy_ai_class", "t"));
        when(instituteRepository.findById("inst-1")).thenReturn(Optional.of(institute));
        learner(true);
        staffOfTheInstitute(false);
        when(bbbMeetingManager.buildJoinUrlForUser(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(),
                any(), anyBoolean(), any(), any())).thenReturn("https://bbb/join");
    }

    private void joinAs(String role, String config) {
        session.setBbbConfigJson(config);
        assertEquals("https://bbb/join",
                controller.joinBbbMeeting("sched-1", role, false, null, user).getBody().get("joinUrl"));
    }

    private void ticketFor(boolean staff, String... namesKeptFrom) {
        verify(aiClassTokenService).joinParams(any(), eq("sched-1"), eq("inst-1"),
                eq(new BbbAiClassTokenService.Joiner("user-1", "Riya", staff, false)), eq(List.of(namesKeptFrom)));
    }

    private void learner(boolean yes) {
        when(joinAuthorizer.isLearnerOf(any(), any())).thenReturn(yes);
    }

    private void staffOfTheInstitute(boolean yes) {
        when(instituteAccessValidator.isStaffOfInstitute(user, "inst-1")).thenReturn(yes);
    }

    @SuppressWarnings("unchecked")
    private Object[] linkCarried() {
        ArgumentCaptor<Boolean> micOff = ArgumentCaptor.forClass(Boolean.class);
        ArgumentCaptor<Map<String, String>> ai = ArgumentCaptor.forClass(Map.class);
        verify(bbbMeetingManager).buildJoinUrlForUser(any(), any(), any(), any(), any(), any(), micOff.capture(),
                any(), anyBoolean(), any(), anyBoolean(), any(), ai.capture());
        return new Object[] {micOff.getValue(), ai.getValue()};
    }

    @Test
    @DisplayName("staff who join as the host run the class")
    void staffHost() {
        staffOfTheInstitute(true);
        learner(false);
        joinAs("MODERATOR", "{\"ai_class\":\"TEACHER\"}");
        ticketFor(true);
        assertEquals(false, linkCarried()[0]);
    }

    @Test
    @DisplayName("a learner whose browser asks to be the host is still a learner in the AI class")
    void askingToBeHostIsNotEnough() {
        // Not even with the TEACHER role (an institute may give it to every learner), nor for whoever made the class.
        when(joinAuthorizer.isHost(user, session)).thenReturn(true);
        joinAs("MODERATOR", "{\"ai_class\":\"TEACHER\"}");
        ticketFor(false);
    }

    @Test
    @DisplayName("somebody who is not in the class comes into the meeting as before, without the AI")
    void notInTheClass() {
        learner(false);
        joinAs("VIEWER", "{\"ai_class\":\"TEACHER\"}");
        verify(aiClassTokenService, never()).joinParams(any(), any(), any(), any(), any());
        assertEquals(Map.of(), linkCarried()[1]);
    }

    @Test
    @DisplayName("a date held in another class's room: enrolled in the class they opened is enough, and either class's wish about names counts")
    void movedDate() {
        java.sql.Date day = java.sql.Date.valueOf(java.time.LocalDate.now().plusDays(1));
        SessionSchedule moved = new SessionSchedule();
        for (SessionSchedule s : List.of(schedule, moved)) {
            s.setStatus("LIVE");
            s.setLinkType("bbb");
            s.setMeetingDate(day);
            s.setStartTime(java.sql.Time.valueOf("20:30:00"));
            s.setLastEntryTime(java.sql.Time.valueOf("21:30:00"));
        }
        moved.setId("moved-1");
        moved.setSessionId("sess-2");
        moved.setSharedRoomScheduleId("sched-1");
        when(scheduleRepository.findById("moved-1")).thenReturn(Optional.of(moved));
        LiveSession own = new LiveSession();
        own.setId("sess-2");
        own.setStatus("LIVE");
        own.setInstituteId("inst-1");
        own.setBbbConfigJson("{\"hide_user_list\":true}");
        session.setStatus("LIVE");
        session.setBbbConfigJson("{\"ai_class\":\"TEACHER\"}");
        when(liveSessionRepository.findById("sess-2")).thenReturn(Optional.of(own));
        when(joinAuthorizer.isLearnerOf(user, session)).thenReturn(false);
        when(joinAuthorizer.isLearnerOf(user, own)).thenReturn(true);
        controller.joinBbbMeeting("moved-1", "VIEWER", false, null, user);
        ticketFor(false, "class");
    }

    @Test
    @DisplayName("names the meeting hides are hidden in the AI class too: from each other, and from a host who may not see them")
    void hiddenNames() {
        joinAs("VIEWER", "{\"ai_class\":\"TEACHER\",\"hide_user_list\":true,\"host_show_participant_list\":false}");
        ticketFor(false, "class", "staff");
    }

    @Test
    @DisplayName("the institute's own setting about its hosts counts where the class says nothing")
    void hiddenNamesByTheInstitute() {
        institute.setSetting("{\"setting\":{\"LIVE_SESSION_SETTING\":{\"data\":{\"defaultBbbHostShowParticipantList\":false}}}}");
        joinAs("VIEWER", "{\"ai_class\":\"TEACHER\"}");
        ticketFor(false, "staff");
    }

    @Test
    @DisplayName("staff who open the class as a viewer see it as a learner does")
    void staffAsViewer() {
        staffOfTheInstitute(true);
        learner(false);
        joinAs("VIEWER", "{\"ai_class\":\"AI\"}");
        ticketFor(false);
        Object[] link = linkCarried();
        assertEquals(false, link[0]); // only what the class itself chose: the link sorts out the rest (BbbJoinUrlAudioTest)
        assertEquals(Map.of("userdata-vacademy_ai_class", "t"), link[1]);
    }

    @Test
    @DisplayName("a class without the AI is joined as before, and no ticket is made")
    void withoutAi() {
        joinAs("MODERATOR", "{\"activeness_score\":false}");
        verify(aiClassTokenService, never()).joinParams(any(), any(), any(), any(), any());
        Object[] link = linkCarried();
        assertEquals(false, link[0]);
        assertEquals(Map.of(), link[1]);
    }

    @Test
    @DisplayName("trouble making the ticket never keeps anybody out of the class")
    void ticketTrouble() {
        when(joinAuthorizer.isLearnerOf(any(), any())).thenThrow(new RuntimeException("database down"));
        joinAs("MODERATOR", "{\"ai_class\":\"AI\"}");
        Object[] link = linkCarried();
        assertEquals(false, link[0]);
        assertEquals(Map.of(), link[1]);
    }
}
