package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassScheduleGuard;
import vacademy.io.admin_core_service.features.hr_attendance.entity.Holiday;
import vacademy.io.admin_core_service.features.hr_attendance.repository.HolidayRepository;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.ScheduleNotificationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Step1SkipHolidaysTest {

    @Mock private LiveSessionRepository sessionRepository;
    @Mock private ClassScheduleGuard classScheduleGuard;
    @Mock private SessionScheduleRepository scheduleRepository;
    @Mock private ScheduleNotificationRepository scheduleNotificationRepository;
    @Mock private WorkflowTriggerService workflowTriggerService;
    @Mock private LiveSessionInstructorService instructorService;
    @Mock private HolidayRepository holidayRepository;
    @InjectMocks private Step1Service service;

    /** Mondays from 4 January to 1 February 2027. */
    private List<String> datesCreated(Boolean skipHolidays) {
        LiveSessionStep1RequestDTO.ScheduleDTO monday = new LiveSessionStep1RequestDTO.ScheduleDTO();
        monday.setDay("MONDAY");
        monday.setStartTime("10:00:00");
        monday.setDuration("60");
        LiveSessionStep1RequestDTO request = new LiveSessionStep1RequestDTO();
        request.setInstituteId("i");
        request.setTitle("Physics");
        request.setStartTime(Timestamp.from(Instant.parse("2027-01-04T10:00:00Z")));
        request.setSessionEndDate("2027-02-01");
        request.setRecurrenceType("weekly");
        request.setAddedSchedules(List.of(monday));
        request.setSkipHolidays(skipHolidays);
        when(classScheduleGuard.placeAfter(any(), any())).thenReturn(new ClassScheduleGuard.Place("IN_PERSON", null));
        when(sessionRepository.save(any())).thenAnswer(call -> call.getArgument(0));

        service.step1AddService(request, new CustomUserDetails(), false);

        ArgumentCaptor<SessionSchedule> saved = ArgumentCaptor.forClass(SessionSchedule.class);
        verify(scheduleRepository, atLeastOnce()).save(saved.capture());
        return saved.getAllValues().stream().map(SessionSchedule::getMeetingDate).map(Date::toString)
                .map(String::valueOf).toList();
    }

    @Test
    void leavesOutHolidaysWhenAsked() {
        Holiday holiday = new Holiday();
        holiday.setDate(LocalDate.of(2027, 1, 18));
        when(holidayRepository.findClassHolidays("i", LocalDate.of(2027, 1, 4), LocalDate.of(2027, 2, 1)))
                .thenReturn(List.of(holiday));
        assertThat(datesCreated(true)).containsExactly("2027-01-04", "2027-01-11", "2027-01-25", "2027-02-01");
    }

    @Test
    void createsEveryDateForAnyoneWhoDoesNotAsk() {
        assertThat(datesCreated(null)).hasSize(5);
        verifyNoInteractions(holidayRepository);
    }
}
