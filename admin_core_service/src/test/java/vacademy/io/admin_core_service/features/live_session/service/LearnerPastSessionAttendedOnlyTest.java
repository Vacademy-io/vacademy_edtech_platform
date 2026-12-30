package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerDisplaySettingsFlags;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerPastSessionDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerPastSessionsResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerRecordingDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSessionLogs;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionContentLinkRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.slide.repository.DocumentSlideRepository;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.admin_core_service.features.slide.repository.VideoSlideRepository;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * "Recordings only for learners who attended": a recording stays only on classes where the
 * learner's attendance is PRESENT; everyone else keeps the class card without it.
 */
class LearnerPastSessionAttendedOnlyTest {

    private static final String LEARNER = "learner-1";

    private LiveSessionLogsRepository logs;
    private LiveSessionRepository sessions;
    private LearnerPastSessionService service;

    @BeforeEach
    void setUp() {
        logs = mock(LiveSessionLogsRepository.class);
        sessions = mock(LiveSessionRepository.class);
        service = new LearnerPastSessionService(
                sessions, logs, mock(LiveSessionContentLinkRepository.class),
                mock(SlideRepository.class), mock(VideoSlideRepository.class), mock(DocumentSlideRepository.class),
                mock(LiveSessionLearnerDisplaySettingsService.class), mock(PackageSessionRepository.class),
                mock(StudentSessionInstituteGroupMappingRepository.class), mock(LiveSessionInstructorService.class),
                mock(LearnerPublicSessionVisibilityService.class), mock(LiveSessionAttendanceOnlyModeService.class),
                new ObjectMapper(),
                new vacademy.io.admin_core_service.features.learner_study_library.util.LearnerPeopleAnswer());
    }

    private static LearnerPastSessionDTO classWithRecording(String scheduleId) {
        List<LearnerRecordingDTO> recordings = new ArrayList<>();
        recordings.add(LearnerRecordingDTO.builder().recordingId("rec-" + scheduleId).build());
        return LearnerPastSessionDTO.builder().scheduleId(scheduleId).recordings(recordings).build();
    }

    private static LiveSessionLogs mark(String scheduleId, String userId, String status) {
        return LiveSessionLogs.builder().scheduleId(scheduleId).userSourceId(userId).status(status).build();
    }

    private static LearnerPastSessionsResponseDTO page(boolean attendedOnly, LearnerPastSessionDTO... classes) {
        LearnerDisplaySettingsFlags flags = new LearnerDisplaySettingsFlags(true, true, true, false, false, false, attendedOnly);
        return LearnerPastSessionsResponseDTO.builder()
                .displayFlags(LearnerPastSessionsResponseDTO.DisplayFlagsDTO.from(flags))
                .content(new ArrayList<>(List.of(classes)))
                .build();
    }

    @Test
    @DisplayName("rule on: present keeps the recording; absent and unmarked lose it and are flagged")
    void keepsOnlyAttendedRecordings() {
        when(logs.findAttendanceLogsForScheduleIdsAndUser(anyList(), eq(LEARNER)))
                .thenReturn(List.of(mark("s-present", LEARNER, "PRESENT"), mark("s-absent", LEARNER, "ABSENT")));
        LearnerPastSessionsResponseDTO out = page(true,
                classWithRecording("s-present"), classWithRecording("s-absent"), classWithRecording("s-unmarked"));

        service.restrictToAttended(out, LEARNER, LEARNER);

        assertEquals(1, out.getContent().get(0).getRecordings().size());
        assertNull(out.getContent().get(0).getRecordingForAttendeesOnly());
        assertTrue(out.getContent().get(1).getRecordings().isEmpty());
        assertEquals(Boolean.TRUE, out.getContent().get(1).getRecordingForAttendeesOnly());
        assertTrue(out.getContent().get(2).getRecordings().isEmpty());
        assertEquals(Boolean.TRUE, out.getContent().get(2).getRecordingForAttendeesOnly());
    }

    @Test
    @DisplayName("rule off: every recording stays and attendance is never read")
    void ruleOffChangesNothing() {
        LearnerPastSessionsResponseDTO out = page(false, classWithRecording("s-1"));

        service.restrictToAttended(out, LEARNER, LEARNER);

        assertEquals(1, out.getContent().get(0).getRecordings().size());
        verify(logs, never()).findAttendanceLogsForScheduleIdsAndUser(anyList(), eq(LEARNER));
    }

    @Test
    @DisplayName("the flag only bites when recordings are shown at all")
    void flagNeedsRecordingsOn() {
        LearnerDisplaySettingsFlags recordingsOff = new LearnerDisplaySettingsFlags(true, false, true, false, false, false, true);
        assertFalse(LearnerPastSessionsResponseDTO.DisplayFlagsDTO.from(recordingsOff).isRecordingsAttendedOnly());
        assertFalse(LearnerPastSessionsResponseDTO.DisplayFlagsDTO.from(LearnerDisplaySettingsFlags.allOff())
                .isRecordingsAttendedOnly());
    }

    @Test
    @DisplayName("asking for another learner's page needs the caller to have attended too")
    void otherUsersPageNeedsCallerAttendance() {
        when(logs.findAttendanceLogsForScheduleIdsAndUser(anyList(), eq(LEARNER)))
                .thenReturn(List.of(mark("s-1", LEARNER, "PRESENT")));
        when(logs.findAttendanceLogsForScheduleIdsAndUser(anyList(), eq("someone-else")))
                .thenReturn(List.of());
        LearnerPastSessionsResponseDTO out = page(true, classWithRecording("s-1"));

        service.restrictToAttended(out, LEARNER, "someone-else");

        assertTrue(out.getContent().get(0).getRecordings().isEmpty());
    }

    @Test
    @DisplayName("a class the AI teacher gave is marked when it was kept, and trouble finding out never costs the page")
    void aiClassesToWatchAgain() {
        List<LearnerPastSessionDTO> content = List.of(classWithRecording("s-1"),
                LearnerPastSessionDTO.builder().scheduleId("s-ai").build());
        when(sessions.findAiClassesToWatchAgain(List.of("s-1", "s-ai"))).thenReturn(List.of("s-ai"));
        service.markAiRecordings(content);
        assertNull(content.get(0).getAiRecording());
        assertEquals(Boolean.TRUE, content.get(1).getAiRecording());

        when(sessions.findAiClassesToWatchAgain(anyList())).thenThrow(new RuntimeException("no such table"));
        service.markAiRecordings(List.of(classWithRecording("s-2")));
        service.markAiRecordings(List.of()); // and an empty page asks nothing
        verify(sessions, never()).findAiClassesToWatchAgain(List.of());
    }

    @Test
    @DisplayName("the AI teacher's class follows the same rule as any other recording")
    void aiClassNeedsAttendanceToo() {
        when(logs.findAttendanceLogsForScheduleIdsAndUser(anyList(), eq(LEARNER)))
                .thenReturn(List.of(mark("s-present", LEARNER, "PRESENT"), mark("s-absent", LEARNER, "ABSENT")));
        LearnerPastSessionsResponseDTO out = page(true, aiClass("s-present"), aiClass("s-absent"));

        service.restrictToAttended(out, LEARNER, LEARNER);

        assertEquals(Boolean.TRUE, out.getContent().get(0).getAiRecording());
        assertNull(out.getContent().get(1).getAiRecording());
        assertEquals(Boolean.TRUE, out.getContent().get(1).getRecordingForAttendeesOnly());
    }

    private static LearnerPastSessionDTO aiClass(String scheduleId) {
        return LearnerPastSessionDTO.builder().scheduleId(scheduleId).recordings(List.of()).aiRecording(true).build();
    }

    @Test
    @DisplayName("no user id: nobody counts as attended, so no recording is shown")
    void noUserHidesRecordings() {
        LearnerPastSessionsResponseDTO out = page(true, classWithRecording("s-1"));

        service.restrictToAttended(out, null, null);

        assertTrue(out.getContent().get(0).getRecordings().isEmpty());
    }
}
