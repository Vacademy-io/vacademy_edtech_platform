package vacademy.io.admin_core_service.features.class_timetable.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.CancelDayRequest;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.hr_attendance.entity.Holiday;
import vacademy.io.admin_core_service.features.hr_attendance.repository.HolidayRepository;
import vacademy.io.admin_core_service.features.live_session.service.GetLiveSessionService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClassHolidayServiceTest {

    private static final LocalDate DAY = LocalDate.now().plusDays(10);

    @Mock private HolidayRepository holidayRepository;
    @Mock private ClassTimetableRepository repository;
    @Mock private GetLiveSessionService liveSessionService;
    @InjectMocks private ClassHolidayService service;

    private final CustomUserDetails user = new CustomUserDetails();

    private static Holiday holiday(LocalDate date) {
        Holiday h = new Holiday();
        h.setDate(date);
        h.setName("Diwali");
        return h;
    }

    private static ClassDate classOn(LocalDate date, String scheduleId) {
        ClassDate c = mock(ClassDate.class);
        org.mockito.Mockito.lenient().when(c.date()).thenReturn(date);
        org.mockito.Mockito.lenient().when(c.scheduleId()).thenReturn(scheduleId);
        return c;
    }

    @Test
    void countsTheClassesStillPlannedOnEachHoliday() {
        List<ClassDate> classes = List.of(classOn(DAY, "a"), classOn(DAY, "b"), classOn(DAY.plusDays(1), "c"));
        when(holidayRepository.findClassHolidays("i", DAY, DAY.plusDays(5)))
                .thenReturn(List.of(holiday(DAY), holiday(DAY.plusDays(2))));
        when(repository.findPublished("i", DAY, DAY.plusDays(2))).thenReturn(classes);

        assertThat(service.list("i", DAY, DAY.plusDays(5))).extracting("classes").containsExactly(2, 0);
    }

    @Test
    void cancelsEveryClassOfTheDay() {
        List<ClassDate> classes = List.of(classOn(DAY, "a"), classOn(DAY, "b"));
        when(holidayRepository.findClassHolidays("i", DAY, DAY)).thenReturn(List.of(holiday(DAY)));
        when(repository.findPublished("i", DAY, DAY)).thenReturn(classes);

        assertThat(service.cancelClasses(new CancelDayRequest("i", DAY, false), user)).isEqualTo(2);
        verify(liveSessionService).deleteLiveSessions(List.of("a", "b"), "schedule", false, user);
    }

    @Test
    void refusesAnOrdinaryDayAndADayThatIsOver() {
        when(holidayRepository.findClassHolidays(any(), any(), any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.cancelClasses(new CancelDayRequest("i", DAY, false), user))
                .isInstanceOf(VacademyException.class);
        assertThatThrownBy(() -> service.cancelClasses(
                new CancelDayRequest("i", LocalDate.now().minusDays(2), false), user))
                .isInstanceOf(VacademyException.class);
        verifyNoInteractions(liveSessionService);
    }
}
