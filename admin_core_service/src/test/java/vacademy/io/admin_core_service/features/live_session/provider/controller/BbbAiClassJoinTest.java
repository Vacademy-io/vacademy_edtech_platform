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
    @Spy private ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks private LiveSessionProviderController controller;

    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final LiveSession session = new LiveSession();

    @BeforeEach
    void setUp() {
        SessionSchedule schedule = new SessionSchedule();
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
        when(aiClassTokenService.joinParams(any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Map.of("userdata-vacademy_ai_class", "t"));
        when(bbbMeetingManager.buildJoinUrlForUser(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(),
                any(), anyBoolean(), any(), any())).thenReturn("https://bbb/join");
    }

    private void joinAs(String role, String config) {
        session.setBbbConfigJson(config);
        assertEquals("https://bbb/join",
                controller.joinBbbMeeting("sched-1", role, false, null, user).getBody().get("joinUrl"));
    }

    private void ticketFor(boolean staff) {
        verify(aiClassTokenService).joinParams(any(), eq("sched-1"), eq("inst-1"), eq("user-1"), eq("Riya"), eq(staff));
    }

    @SuppressWarnings("unchecked")
    private Object[] linkCarried() {
        ArgumentCaptor<Boolean> micLocked = ArgumentCaptor.forClass(Boolean.class);
        ArgumentCaptor<Map<String, String>> ai = ArgumentCaptor.forClass(Map.class);
        verify(bbbMeetingManager).buildJoinUrlForUser(any(), any(), any(), any(), any(), any(), micLocked.capture(),
                any(), anyBoolean(), any(), anyBoolean(), any(), ai.capture());
        return new Object[] {micLocked.getValue(), ai.getValue()};
    }

    @Test
    @DisplayName("staff who join as the host run the class")
    void staffHost() {
        when(joinAuthorizer.isHost(user, session)).thenReturn(true);
        joinAs("MODERATOR", "{\"ai_class\":\"TEACHER\"}");
        ticketFor(true);
        assertEquals(false, linkCarried()[0]);
    }

    @Test
    @DisplayName("a learner whose browser asks to be the host is still a learner in the AI class")
    void askingToBeHostIsNotEnough() {
        when(joinAuthorizer.isHost(user, session)).thenReturn(false);
        joinAs("MODERATOR", "{\"ai_class\":\"TEACHER\"}");
        ticketFor(false);
    }

    @Test
    @DisplayName("staff who open the class as a viewer see it as a learner does")
    void staffAsViewer() {
        when(joinAuthorizer.isHost(user, session)).thenReturn(true);
        joinAs("VIEWER", "{\"ai_class\":\"AI\"}");
        ticketFor(false);
        Object[] link = linkCarried();
        assertEquals(true, link[0]);
        assertEquals(Map.of("userdata-vacademy_ai_class", "t"), link[1]);
    }

    @Test
    @DisplayName("a class without the AI is joined as before, and no ticket is made")
    void withoutAi() {
        joinAs("MODERATOR", "{\"activeness_score\":false}");
        verify(aiClassTokenService, never()).joinParams(any(), any(), any(), any(), any(), anyBoolean());
        Object[] link = linkCarried();
        assertEquals(false, link[0]);
        assertEquals(Map.of(), link[1]);
    }

    @Test
    @DisplayName("trouble making the ticket never keeps anybody out of the class")
    void ticketTrouble() {
        when(joinAuthorizer.isHost(any(), any())).thenThrow(new RuntimeException("auth down"));
        joinAs("MODERATOR", "{\"ai_class\":\"AI\"}");
        Object[] link = linkCarried();
        assertEquals(false, link[0]);
        assertEquals(Map.of(), link[1]);
    }
}
