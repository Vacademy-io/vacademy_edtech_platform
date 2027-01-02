package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassScheduleGuard;
import vacademy.io.admin_core_service.features.hr_attendance.repository.HolidayRepository;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.ScheduleNotification;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.ScheduleNotificationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Changing the time of a weekly slot must move the classes that have not started, in place.
 * It used to delete every upcoming class of the slot and create them again (new ids, new meeting
 * rooms), then fail on the ids it had just deleted.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Step1TimeEditInPlaceTest {

    @Mock private LiveSessionRepository sessionRepository;
    @Mock private ClassScheduleGuard classScheduleGuard;
    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private ScheduleNotificationRepository scheduleNotificationRepository;
    @Mock private WorkflowTriggerService workflowTriggerService;
    @Mock private LiveSessionInstructorService instructorService;
    @Mock private HolidayRepository holidayRepository;
    @InjectMocks private Step1Service service;

    private static final LocalDate TODAY = LocalDate.now();
    private final LocalDate past = TODAY.minusWeeks(2);
    private final LocalDate nextA = TODAY.plusWeeks(1);
    private final LocalDate nextB = TODAY.plusWeeks(2);

    private SessionSchedule pastRow;
    private SessionSchedule rowA;
    private SessionSchedule rowB;

    private SessionSchedule row(String id, LocalDate date) {
        SessionSchedule s = new SessionSchedule();
        s.setId(id);
        s.setSessionId("sess");
        s.setRecurrenceType("weekly");
        s.setRecurrenceKey(date.getDayOfWeek().name().toLowerCase());
        s.setMeetingDate(java.util.Date.from(date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()));
        s.setStartTime(Time.valueOf("09:00:00"));
        s.setLastEntryTime(Time.valueOf("09:15:00"));
        s.setStatus("LIVE");
        s.setProviderMeetingId("room-" + id);
        s.setCustomMeetingLink("https://meet.vacademy.io/bigbluebutton/api/join?meetingID=room-" + id);
        s.setLinkType("bbb");
        when(scheduleRepository.findById(id)).thenReturn(Optional.of(s));
        when(scheduleRepository.existsById(id)).thenReturn(true);
        return s;
    }

    @BeforeEach
    void setUp() {
        LiveSession session = new LiveSession();
        session.setId("sess");
        session.setLinkType("bbb");
        when(sessionRepository.findById("sess")).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenAnswer(c -> c.getArgument(0));
        when(classScheduleGuard.placeAfter(any(), any()))
                .thenReturn(new ClassScheduleGuard.Place("ONLINE", null));
        pastRow = row("past", past);
        rowA = row("a", nextA);
        rowB = row("b", nextB);
        when(scheduleRepository.findBySessionId("sess")).thenReturn(List.of(pastRow, rowA, rowB));
    }

    private LiveSessionStep1RequestDTO.ScheduleDTO slot(String id, String time) {
        LiveSessionStep1RequestDTO.ScheduleDTO d = new LiveSessionStep1RequestDTO.ScheduleDTO();
        d.setId(id);
        d.setDay(nextA.getDayOfWeek().name());
        d.setStartTime(time);
        d.setDuration("15");
        // The form sends one link per weekday: the first class's, for every class of that weekday.
        d.setLink("https://meet.vacademy.io/bigbluebutton/api/join?meetingID=room-past");
        return d;
    }

    /** What the edit form sends after the slot is moved from 09:00 to 10:00. */
    private LiveSessionStep1RequestDTO movedTo10() {
        LiveSessionStep1RequestDTO r = new LiveSessionStep1RequestDTO();
        r.setSessionId("sess");
        r.setInstituteId("i");
        r.setTitle("CTP");
        r.setRecurrenceType("weekly");
        r.setLinkType("bbb");
        r.setStartTime(Timestamp.from(Instant.parse(past + "T10:00:00Z")));
        r.setLastEntryTime(Timestamp.from(Instant.parse(past + "T10:15:00Z")));
        r.setSessionEndDate(nextB.toString());
        r.setUpdatedSchedules(List.of(slot("past", "10:00:00"), slot("a", "10:00:00"), slot("b", "10:00:00")));
        r.setAddedSchedules(List.of(slot(null, "10:00:00")));
        return r;
    }

    @Test
    @DisplayName("a time change moves the upcoming classes in place: nothing deleted, nothing recreated")
    void movesUpcomingClassesInPlace() {
        service.step1AddService(movedTo10(), new CustomUserDetails(), false);

        assertThat(rowA.getStartTime()).isEqualTo(Time.valueOf("10:00:00"));
        assertThat(rowA.getLastEntryTime()).isEqualTo(Time.valueOf("10:15:00"));
        assertThat(rowB.getStartTime()).isEqualTo(Time.valueOf("10:00:00"));
        verify(scheduleRepository, never()).deleteAllById(anyList());
        verify(scheduleRepository, never()).deleteById(anyString());
        // each class keeps its own meeting room
        assertThat(rowA.getProviderMeetingId()).isEqualTo("room-a");
        assertThat(rowA.getCustomMeetingLink()).contains("room-a");
        // nothing new was created (every date in range already has a class)
        ArgumentCaptor<SessionSchedule> saved = ArgumentCaptor.forClass(SessionSchedule.class);
        verify(scheduleRepository, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues()).allMatch(s -> s.getId() != null);
        // in particular, no past week is filled in at the new time
        verify(scheduleRepository, never()).save(org.mockito.ArgumentMatchers.argThat(
                (SessionSchedule s) -> s.getId() == null));
    }

    @Test
    @DisplayName("a class that already took place keeps the time it was held at")
    void pastClassKeepsItsTime() {
        service.step1AddService(movedTo10(), new CustomUserDetails(), false);
        assertThat(pastRow.getStartTime()).isEqualTo(Time.valueOf("09:00:00"));
    }

    @Test
    @DisplayName("reminders that have not been sent move with the class")
    void pendingRemindersMoveWithTheClass() {
        ScheduleNotification before = ScheduleNotification.builder().id("n1").scheduleId("a").type("BEFORE_LIVE")
                .status("PENDING").triggerTime(LocalDateTime.of(nextA, java.time.LocalTime.of(3, 15))).build();
        ScheduleNotification after = ScheduleNotification.builder().id("n2").scheduleId("a").type("POST")
                .status("PENDING").triggerTime(LocalDateTime.of(nextA, java.time.LocalTime.of(3, 45))).build();
        ScheduleNotification sent = ScheduleNotification.builder().id("n3").scheduleId("a").type("BEFORE_LIVE")
                .status("SENT").triggerTime(LocalDateTime.of(nextA, java.time.LocalTime.of(3, 15))).build();
        when(scheduleNotificationRepository.findByScheduleId("a")).thenReturn(List.of(before, after, sent));

        service.step1AddService(movedTo10(), new CustomUserDetails(), false);

        assertThat(before.getTriggerTime()).isEqualTo(LocalDateTime.of(nextA, java.time.LocalTime.of(4, 15)));
        assertThat(after.getTriggerTime()).isEqualTo(LocalDateTime.of(nextA, java.time.LocalTime.of(4, 45)));
        assertThat(sent.getTriggerTime()).isEqualTo(LocalDateTime.of(nextA, java.time.LocalTime.of(3, 15)));
    }

    @Test
    @DisplayName("a date that was moved on its own is left where it is by a series edit")
    void movedDateSurvivesSeriesEdit() {
        SessionSchedule moved = row("moved", nextA.plusDays(1));
        moved.setRescheduledAt(new java.util.Date());
        moved.setStartTime(Time.valueOf("15:30:00"));
        moved.setLastEntryTime(Time.valueOf("15:45:00"));
        when(scheduleRepository.findBySessionId("sess")).thenReturn(List.of(pastRow, rowA, rowB, moved));
        LiveSessionStep1RequestDTO r = movedTo10();
        r.setUpdatedSchedules(List.of(slot("past", "10:00:00"), slot("a", "10:00:00"), slot("b", "10:00:00"),
                slot("moved", "10:00:00")));

        service.step1AddService(r, new CustomUserDetails(), false);

        assertThat(moved.getStartTime()).isEqualTo(Time.valueOf("15:30:00"));
        verify(scheduleRepository, never()).deleteAllById(anyList());
        verify(scheduleRepository, never()).deleteById(anyString());
        assertThat(rowA.getStartTime()).isEqualTo(Time.valueOf("10:00:00"));
    }
}
