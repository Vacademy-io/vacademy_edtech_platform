package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassClashService;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashResult;
import vacademy.io.admin_core_service.features.live_session.dto.RescheduleClashPreviewDTO;
import vacademy.io.admin_core_service.features.live_session.dto.RescheduleClassRequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.ScheduleNotification;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.ScheduleNotificationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.scheduler.LiveSessionNotificationProcessor;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RescheduleClassServiceTest {

    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private LiveSessionRepository sessionRepository;
    @Mock private ScheduleNotificationRepository scheduleNotificationRepository;
    @Mock private LiveSessionNotificationProcessor notificationProcessor;
    @Mock private LiveSessionVisibilityService visibilityService;
    @Mock private ClassClashService clashService;
    @Mock private ClassTimetableRepository timetableRepository;
    @InjectMocks private RescheduleClassService service;

    private final LocalDate in3Days = LocalDate.now().plusDays(3);
    private final LocalDate in5Days = LocalDate.now().plusDays(5);
    private SessionSchedule schedule;

    @BeforeEach
    void setUp() {
        LiveSession session = new LiveSession();
        session.setId("sess");
        schedule = new SessionSchedule();
        schedule.setId("sch");
        schedule.setSessionId("sess");
        schedule.setRecurrenceType("weekly");
        schedule.setRecurrenceKey(in3Days.getDayOfWeek().name().toLowerCase());
        schedule.setMeetingDate(java.sql.Date.valueOf(in3Days));
        schedule.setStartTime(Time.valueOf("09:00:00"));
        schedule.setLastEntryTime(Time.valueOf("09:15:00"));
        schedule.setStatus("LIVE");
        schedule.setProviderMeetingId("room-1");
        when(scheduleRepository.findById("sch")).thenReturn(Optional.of(schedule));
        when(sessionRepository.findById("sess")).thenReturn(Optional.of(session));
    }

    /** The date as the timetable reads it: teacher t1, batch b1, at its saved slot. */
    private ClassDate savedDate() {
        return new ClassDate("sch", "sess", "inst", "Class", null, in3Days, LocalTime.of(9, 0), LocalTime.of(9, 15),
                null, DeliveryMode.ONLINE, null, List.of("t1"), false, false, List.of("b1"));
    }

    @Test
    @DisplayName("an institute that blocks double bookings is asked first, with the new date and time")
    void blockedInstituteIsCheckedWithTheNewSlot() {
        when(clashService.isEnforced(any())).thenReturn(true);
        when(timetableRepository.findScheduleForMove("sch")).thenReturn(Optional.of(savedDate()));

        RescheduleClassRequestDTO r = request(in5Days, "15:30", false);
        r.setClashOverrideReason("combined class");
        service.reschedule(r, new CustomUserDetails());

        verify(clashService).enforceMove(any(), argThat(d -> d.date().equals(in5Days)
                && d.start().equals(LocalTime.of(15, 30)) && d.end().equals(LocalTime.of(15, 45))
                && d.teacherIds().equals(List.of("t1")) && d.batchIds().equals(List.of("b1"))),
                isNull(), eq("combined class"), any());
    }

    @Test
    @DisplayName("a refused clash leaves the date where it was")
    void refusedClashKeepsTheDate() {
        when(clashService.isEnforced(any())).thenReturn(true);
        when(timetableRepository.findScheduleForMove("sch")).thenReturn(Optional.of(savedDate()));
        doThrow(new VacademyException(HttpStatus.CONFLICT, "This clashes with another class"))
                .when(clashService).enforceMove(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> service.reschedule(request(in5Days, "15:30", false), new CustomUserDetails()))
                .isInstanceOf(VacademyException.class);
        assertThat(schedule.getMeetingDate().toString()).isEqualTo(in3Days.toString());
        assertThat(schedule.getRescheduledAt()).isNull();
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    @DisplayName("an institute that blocks nothing moves the date exactly as before, without any clash lookup")
    void noBlockingMeansNoLookup() {
        service.reschedule(request(in5Days, "15:30", false), new CustomUserDetails());
        verify(timetableRepository, never()).findScheduleForMove(any());
        verify(clashService, never()).enforceMove(any(), any(), any(), any(), any());
        verify(scheduleRepository).save(schedule);
    }

    @Test
    @DisplayName("bringing back a cancelled date is checked the same way")
    void cancelledDateIsCheckedToo() {
        schedule.setStatus("DELETED");
        LiveSession live = new LiveSession();
        live.setId("sess");
        live.setStatus("LIVE");
        when(sessionRepository.findById("sess")).thenReturn(Optional.of(live));
        when(clashService.isEnforced(any())).thenReturn(true);
        when(timetableRepository.findScheduleForMove("sch")).thenReturn(Optional.of(savedDate()));

        service.rescheduleCancelled(request(in5Days, "15:30", false), new CustomUserDetails());

        verify(clashService).enforceMove(any(), argThat(d -> d.date().equals(in5Days)), isNull(), isNull(), any());
    }

    @Test
    @DisplayName("the preview shows what the new slot runs into and saves nothing")
    void previewShowsClashes() {
        when(timetableRepository.findScheduleForMove("sch")).thenReturn(Optional.of(savedDate()));
        when(clashService.checkMove(any(), any())).thenReturn(new ClashResult(List.of(), true));

        RescheduleClashPreviewDTO preview = service.previewClashes(request(in5Days, "15:30", false),
                new CustomUserDetails());

        assertThat(preview.blocked()).isTrue();
        verify(clashService).checkMove(any(), argThat(d -> d.date().equals(in5Days)
                && d.start().equals(LocalTime.of(15, 30))));
        verify(scheduleRepository, never()).save(any());
        assertThat(schedule.getMeetingDate().toString()).isEqualTo(in3Days.toString());
    }

    private RescheduleClassRequestDTO request(LocalDate date, String time, boolean notify) {
        RescheduleClassRequestDTO r = new RescheduleClassRequestDTO();
        r.setScheduleId("sch");
        r.setMeetingDate(date.toString());
        r.setStartTime(time);
        r.setNotifyLearners(notify);
        return r;
    }

    @Test
    @DisplayName("moves one date to another day and time, keeping the class itself (id, room, length)")
    void movesTheDate() {
        service.reschedule(request(in5Days, "15:30", false), new CustomUserDetails());

        assertThat(schedule.getId()).isEqualTo("sch");
        assertThat(schedule.getProviderMeetingId()).isEqualTo("room-1");
        assertThat(schedule.getMeetingDate().toString()).isEqualTo(in5Days.toString());
        assertThat(schedule.getStartTime()).isEqualTo(Time.valueOf("15:30:00"));
        assertThat(schedule.getLastEntryTime()).isEqualTo(Time.valueOf("15:45:00"));
        assertThat(schedule.getRecurrenceKey()).isEqualTo(in5Days.getDayOfWeek().name().toLowerCase());
        verify(scheduleRepository).save(schedule);
    }

    @Test
    @DisplayName("marks the row as moved, also after a second move")
    void marksTheRowAsMoved() {
        service.reschedule(request(in5Days, "15:30", false), new CustomUserDetails());
        assertThat(schedule.getRescheduledAt()).isNotNull();
        assertThat(schedule.getMeetingDate().toString()).isEqualTo(in5Days.toString());

        service.reschedule(request(in5Days.plusDays(1), "11:00", false), new CustomUserDetails());
        assertThat(schedule.getRescheduledAt()).isNotNull();
        assertThat(schedule.getMeetingDate().toString()).isEqualTo(in5Days.plusDays(1).toString());
    }

    @Test
    @DisplayName("a longer class can be set in the same move")
    void changesLength() {
        RescheduleClassRequestDTO r = request(in3Days, "10:00", false);
        r.setDurationMinutes(60);
        service.reschedule(r, new CustomUserDetails());
        assertThat(schedule.getLastEntryTime()).isEqualTo(Time.valueOf("11:00:00"));
    }

    @Test
    @DisplayName("reminders that have not been sent move with the class; sent ones stay")
    void remindersMove() {
        ScheduleNotification pre = ScheduleNotification.builder().id("n1").scheduleId("sch").type("BEFORE_LIVE")
                .status("PENDING").triggerTime(LocalDateTime.of(in3Days, LocalTime.of(3, 0))).build();
        ScheduleNotification post = ScheduleNotification.builder().id("n2").scheduleId("sch").type("POST")
                .status("PENDING").triggerTime(LocalDateTime.of(in3Days, LocalTime.of(3, 45))).build();
        ScheduleNotification sent = ScheduleNotification.builder().id("n3").scheduleId("sch").type("BEFORE_LIVE")
                .status("SENT").triggerTime(LocalDateTime.of(in3Days, LocalTime.of(3, 0))).build();
        when(scheduleNotificationRepository.findByScheduleId("sch")).thenReturn(List.of(pre, post, sent));

        service.reschedule(request(in5Days, "10:00", false), new CustomUserDetails());

        assertThat(pre.getTriggerTime()).isEqualTo(LocalDateTime.of(in5Days, LocalTime.of(4, 0)));
        assertThat(post.getTriggerTime()).isEqualTo(LocalDateTime.of(in5Days, LocalTime.of(4, 45)));
        assertThat(sent.getTriggerTime()).isEqualTo(LocalDateTime.of(in3Days, LocalTime.of(3, 0)));
    }

    @Test
    @DisplayName("learners are emailed only when asked, with the old date and time")
    void notifiesOnlyWhenAsked() {
        service.reschedule(request(in5Days, "10:00", false), new CustomUserDetails());
        verify(notificationProcessor, never()).sendOnEditNotification(anyString(), any(), any(), any());

        service.reschedule(request(in5Days.plusDays(1), "10:00", true), new CustomUserDetails());
        // the second move reports where it was just before it, not the very first original
        verify(notificationProcessor).sendOnEditNotification(eq("sess"), any(), eq(in5Days.toString()),
                eq("10:00"));
    }

    @Test
    @DisplayName("refuses a class that has started, a one-time class, and a time that has passed")
    void refusesWhatItShould() {
        schedule.setMeetingDate(java.sql.Date.valueOf(LocalDate.now().minusDays(1)));
        assertThatThrownBy(() -> service.reschedule(request(in5Days, "10:00", false), new CustomUserDetails()))
                .isInstanceOf(VacademyException.class).hasMessageContaining("already started");

        schedule.setMeetingDate(java.sql.Date.valueOf(in3Days));
        schedule.setRecurrenceType("once");
        assertThatThrownBy(() -> service.reschedule(request(in5Days, "10:00", false), new CustomUserDetails()))
                .isInstanceOf(VacademyException.class).hasMessageContaining("one-time");

        schedule.setRecurrenceType("weekly");
        assertThatThrownBy(() -> service.reschedule(request(LocalDate.now().minusDays(1), "10:00", false),
                new CustomUserDetails())).isInstanceOf(VacademyException.class).hasMessageContaining("passed");
        verify(scheduleRepository, never()).save(any());
    }

    // ─── Bringing back a cancelled date ─────────────────────────────────────

    private LiveSession cancelledSetup() {
        LiveSession session = new LiveSession();
        session.setId("sess");
        session.setStatus("LIVE");
        when(sessionRepository.findById("sess")).thenReturn(Optional.of(session));
        LocalDate yesterday = LocalDate.now().minusDays(1);
        schedule.setMeetingDate(java.sql.Date.valueOf(yesterday));
        schedule.setRecurrenceKey(yesterday.getDayOfWeek().name().toLowerCase());
        schedule.setStartTime(Time.valueOf("09:00:00"));
        schedule.setLastEntryTime(Time.valueOf("09:15:00"));
        schedule.setStatus("DELETED");
        when(scheduleRepository.findBySessionId("sess")).thenReturn(List.of(schedule));
        return session;
    }

    @Test
    @DisplayName("a cancelled date comes back live at the new date and time, as the same class")
    void bringsBackCancelledDate() {
        cancelledSetup();

        String id = service.rescheduleCancelled(request(in5Days, "18:00", false), new CustomUserDetails()).getId();

        assertThat(id).isEqualTo("sch");
        assertThat(schedule.getStatus()).isEqualTo("LIVE");
        assertThat(schedule.getProviderMeetingId()).isEqualTo("room-1");
        assertThat(schedule.getMeetingDate().toString()).isEqualTo(in5Days.toString());
        assertThat(schedule.getStartTime()).isEqualTo(Time.valueOf("18:00:00"));
        assertThat(schedule.getLastEntryTime()).isEqualTo(Time.valueOf("18:15:00"));
        assertThat(schedule.getRecurrenceKey()).isEqualTo(in5Days.getDayOfWeek().name().toLowerCase());
        assertThat(schedule.getRescheduledAt()).isNotNull();
        verify(scheduleRepository).save(schedule);
    }

    @Test
    @DisplayName("reminders switched off by the cancel move with the class and come back on only if still ahead")
    void restoresReminders() {
        cancelledSetup();
        LocalDate yesterday = LocalDate.now().minusDays(1);
        ScheduleNotification pre = ScheduleNotification.builder().id("n1").scheduleId("sch").type("BEFORE_LIVE")
                .status("DISABLED").triggerTime(LocalDateTime.of(yesterday, LocalTime.of(3, 0))).build();
        ScheduleNotification created = ScheduleNotification.builder().id("n2").scheduleId("sch").type("ON_CREATE")
                .status("DISABLED").triggerTime(LocalDateTime.of(yesterday, LocalTime.of(3, 0))).build();
        // a shift that still lands in the past: 10 days back
        ScheduleNotification stale = ScheduleNotification.builder().id("n3").scheduleId("sch").type("BEFORE_LIVE")
                .status("DISABLED").triggerTime(LocalDateTime.of(yesterday.minusDays(10), LocalTime.of(3, 0))).build();
        when(scheduleNotificationRepository.findByScheduleId("sch")).thenReturn(List.of(pre, created, stale));

        service.rescheduleCancelled(request(in5Days, "09:00", false), new CustomUserDetails());

        assertThat(pre.getStatus()).isEqualTo("PENDING");
        assertThat(pre.getTriggerTime()).isEqualTo(LocalDateTime.of(in5Days, LocalTime.of(3, 0)));
        assertThat(created.getStatus()).isEqualTo("DISABLED");
        assertThat(stale.getStatus()).isEqualTo("DISABLED");
        verify(scheduleNotificationRepository).save(pre);
        verify(scheduleNotificationRepository, never()).save(created);
        verify(scheduleNotificationRepository, never()).save(stale);
    }

    @Test
    @DisplayName("learners are emailed about a brought-back date only when asked")
    void cancelledNotifiesOnlyWhenAsked() {
        cancelledSetup();
        service.rescheduleCancelled(request(in5Days, "10:00", false), new CustomUserDetails());
        verify(notificationProcessor, never()).sendOnEditNotification(anyString(), any(), any(), any());

        cancelledSetup();
        String yesterday = LocalDate.now().minusDays(1).toString();
        service.rescheduleCancelled(request(in5Days, "10:00", true), new CustomUserDetails());
        verify(notificationProcessor).sendOnEditNotification(eq("sess"), any(), eq(yesterday), eq("09:00"));
    }

    @Test
    @DisplayName("refuses a date that is not cancelled, a wholly deleted class, a passed time and a taken slot")
    void cancelledRefusesWhatItShould() {
        LiveSession session = cancelledSetup();

        schedule.setStatus("LIVE");
        assertThatThrownBy(() -> service.rescheduleCancelled(request(in5Days, "10:00", false),
                new CustomUserDetails())).isInstanceOf(VacademyException.class).hasMessageContaining("not cancelled");

        schedule.setStatus("DELETED");
        session.setStatus("DELETED");
        assertThatThrownBy(() -> service.rescheduleCancelled(request(in5Days, "10:00", false),
                new CustomUserDetails())).isInstanceOf(VacademyException.class).hasMessageContaining("whole class");

        session.setStatus("LIVE");
        assertThatThrownBy(() -> service.rescheduleCancelled(request(LocalDate.now().minusDays(1), "10:00", false),
                new CustomUserDetails())).isInstanceOf(VacademyException.class).hasMessageContaining("passed");

        SessionSchedule other = new SessionSchedule();
        other.setId("sch2");
        other.setSessionId("sess");
        other.setStatus("LIVE");
        other.setMeetingDate(java.sql.Date.valueOf(in5Days));
        other.setStartTime(Time.valueOf("10:00:00"));
        when(scheduleRepository.findBySessionId("sess")).thenReturn(List.of(schedule, other));
        assertThatThrownBy(() -> service.rescheduleCancelled(request(in5Days, "10:00", false),
                new CustomUserDetails())).isInstanceOf(VacademyException.class).hasMessageContaining("already runs");

        verify(scheduleRepository, never()).save(any());
    }
}
