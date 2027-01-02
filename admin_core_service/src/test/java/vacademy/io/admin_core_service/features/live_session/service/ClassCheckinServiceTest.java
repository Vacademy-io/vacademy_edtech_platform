package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.live_session.dto.BbbAnalyticsCallbackDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSessionInstructor;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.provider.security.LiveSessionJoinAuthorizer;
import vacademy.io.admin_core_service.features.live_session.repository.ClassCheckinEventRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionInstructorRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.meeting.dto.MeetingAttendeeDTO;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClassCheckinServiceTest {

    private final ClassCheckinEventRepository events = mock(ClassCheckinEventRepository.class);
    private final LiveSessionRepository sessions = mock(LiveSessionRepository.class);
    private final LiveSessionInstructorRepository instructors = mock(LiveSessionInstructorRepository.class);
    private final LiveSessionJoinAuthorizer authorizer = mock(LiveSessionJoinAuthorizer.class);
    private final AuthService auth = mock(AuthService.class);
    private final ClassCheckinService service =
            new ClassCheckinService(events, sessions, instructors, authorizer, auth);

    private final SessionSchedule schedule =
            SessionSchedule.builder().id("sch").sessionId("ses").providerMeetingId("zm").build();
    private final List<String> saved = new ArrayList<>();
    private final List<String> externalIds = new ArrayList<>();

    @BeforeEach
    void creatorIsTheTeacher() {
        when(sessions.findById("ses")).thenReturn(Optional.of(
                LiveSession.builder().id("ses").instituteId("inst").createdByUserId("teacher").build()));
        when(events.insertIfNew(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(i -> {
                    saved.add(i.getArgument(2) + " " + i.getArgument(4) + " " + i.getArgument(6) + " " + i.getArgument(7));
                    externalIds.add(i.getArgument(8));
                    return 1;
                });
    }

    private static CustomUserDetails user(String id) {
        CustomUserDetails u = mock(CustomUserDetails.class);
        when(u.getUserId()).thenReturn(id);
        return u;
    }

    /** The shape BBB's bbbevents gem produces. */
    private static BbbAnalyticsCallbackDTO report(String teacherJoins) throws Exception {
        return new ObjectMapper().readValue("""
                {"version":"1.0","meeting_id":"m","internal_meeting_id":"m-123","data":{"duration":3600,"attendees":[
                  {"ext_user_id":"teacher","name":"T","moderator":true,"duration":3000,"joins":%s,
                   "leaves":["2026-12-10T10:20:00.000+05:30","2026-12-10T11:00:00.000+05:30"],
                   "sessions":[{"joins":[],"lefts":[]}]},
                  {"ext_user_id":"learner","name":"L","moderator":true,"duration":100,
                   "joins":["2026-12-10T10:00:00.000+05:30"],"leaves":["2026-12-10T11:00:00.000+05:30"]}]}}
                """.formatted(teacherJoins), BbbAnalyticsCallbackDTO.class);
    }

    @Test
    void bbbReport_keepsEveryJoinAndLeaveOfTheTeacher_andNobodyElse() throws Exception {
        service.recordBbbReport(schedule, report(
                "[\"2026-12-10T10:05:00.000+05:30\",\"2026-12-10T10:30:00.000+05:30\"]"));
        assertEquals(List.of(
                "teacher PROVIDER_REPORT IN 2026-12-10T04:35:00Z",
                "teacher PROVIDER_REPORT IN 2026-12-10T05:00:00Z",
                "teacher PROVIDER_REPORT OUT 2026-12-10T04:50:00Z",
                "teacher PROVIDER_REPORT OUT 2026-12-10T05:30:00Z"), saved);
    }

    @Test
    void sameReportTwice_reusesTheSameEventIds() throws Exception {
        String joins = "[\"2026-12-10T10:05:00.000+05:30\"]";
        service.recordBbbReport(schedule, report(joins));
        List<String> first = List.copyOf(externalIds);
        externalIds.clear();
        service.recordBbbReport(schedule, report(joins));
        assertEquals(first, externalIds);
        assertEquals(3, first.stream().distinct().count());
    }

    @Test
    void unexpectedReportShapeIsSkippedQuietly() throws Exception {
        service.recordBbbReport(schedule, report("{\"odd\":1}"));
        service.recordBbbReport(schedule, report("[\"not a time\"]"));
        assertTrue(saved.stream().noneMatch(s -> s.contains(" IN ")));
    }

    @Test
    void assignedTeacherAndAColleagueWhoCovered_areBothStaff() throws Exception {
        when(instructors.findBySessionIdAndStatus("ses", "ACTIVE")).thenReturn(List.of(
                LiveSessionInstructor.builder().sessionId("ses").userId("someone").status("ACTIVE").build()));
        service.recordBbbReport(schedule, report("[]"));
        assertEquals(List.of(), saved); // the creator only scheduled it

        when(events.findStaffUserIdsBySchedule("sch")).thenReturn(List.of("teacher"));
        service.recordBbbReport(schedule, report("[]"));
        assertEquals(2, saved.size());
    }

    @Test
    void aLearnerAskingToJoinAsModeratorIsNotRecorded() {
        service.recordHostJoinIfStaff(schedule, user("learner"), "BBB");
        assertEquals(List.of(), saved);
        service.recordHostJoinIfStaff(schedule, user("teacher"), "BBB");
        assertEquals(1, saved.size());
        assertTrue(saved.get(0).startsWith("teacher ONLINE_JOIN IN "));
    }

    @Test
    void zoomReport_matchesStaffByEmail() {
        when(auth.getUsersFromAuthServiceByUserIds(List.of("teacher"))).thenReturn(List.of(
                UserDTO.builder().id("teacher").email("T@School.in").build()));
        service.recordZoomReport(schedule, List.of(
                MeetingAttendeeDTO.builder().email("t@school.in")
                        .joinTime("2026-12-10T04:35:00Z").leaveTime("2026-12-10T05:30:00Z").build(),
                MeetingAttendeeDTO.builder().email("kid@x.in").joinTime("2026-12-10T04:35:00Z").build(),
                MeetingAttendeeDTO.builder().name("no email").build()));
        assertEquals(List.of("teacher PROVIDER_REPORT IN 2026-12-10T04:35:00Z",
                "teacher PROVIDER_REPORT OUT 2026-12-10T05:30:00Z"), saved);
    }

    @Test
    void aFailureHereNeverReachesTheJoin() {
        when(events.insertIfNew(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("db down"));
        when(sessions.findById("ses")).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> service.recordHostJoin(schedule, "inst", "teacher", "ZOOM"));
        assertDoesNotThrow(() -> service.recordHostJoinIfStaff(schedule, user("teacher"), "BBB"));
        assertDoesNotThrow(() -> service.recordBbbReport(schedule, report("[]")));
    }
}
