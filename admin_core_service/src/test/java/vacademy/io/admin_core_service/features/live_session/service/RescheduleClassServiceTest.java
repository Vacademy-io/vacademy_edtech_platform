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
import static org.mockito.ArgumentMatchers.eq;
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
    @DisplayName("marks the row as moved and remembers where it was; a second move keeps the first original")
    void remembersTheOriginal() {
        service.reschedule(request(in5Days, "15:30", false), new CustomUserDetails());
        assertThat(schedule.getRescheduledAt()).isNotNull();
        assertThat(schedule.getOriginalMeetingDate().toString()).isEqualTo(in3Days.toString());
        assertThat(schedule.getOriginalStartTime()).isEqualTo(Time.valueOf("09:00:00"));

        service.reschedule(request(in5Days.plusDays(1), "11:00", false), new CustomUserDetails());
        assertThat(schedule.getOriginalMeetingDate().toString()).isEqualTo(in3Days.toString());
        assertThat(schedule.getOriginalStartTime()).isEqualTo(Time.valueOf("09:00:00"));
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
}
