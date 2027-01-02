package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.CancelDayRequest;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClassHoliday;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.hr_attendance.entity.Holiday;
import vacademy.io.admin_core_service.features.hr_attendance.repository.HolidayRepository;
import vacademy.io.admin_core_service.features.live_session.service.GetLiveSessionService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The institute's holidays as classes see them. The calendar itself is the one HR keeps. */
@Service
@RequiredArgsConstructor
public class ClassHolidayService {

    private static final int MAX_DAYS = 400;

    private final HolidayRepository holidayRepository;
    private final ClassTimetableRepository repository;
    private final GetLiveSessionService liveSessionService;

    public List<ClassHoliday> list(String instituteId, LocalDate from, LocalDate to) {
        if (to.isBefore(from) || from.plusDays(MAX_DAYS).isBefore(to)) {
            throw ClassVenueService.bad("Choose up to " + MAX_DAYS + " days");
        }
        List<Holiday> holidays = holidayRepository.findClassHolidays(instituteId, from, to);
        if (holidays.isEmpty()) {
            return List.of();
        }
        Map<LocalDate, Long> classes = repository.findPublished(instituteId, holidays.get(0).getDate(),
                        holidays.get(holidays.size() - 1).getDate()).stream()
                .collect(Collectors.groupingBy(ClassDate::date, Collectors.counting()));
        return holidays.stream().map(h -> new ClassHoliday(h.getDate(), h.getName(),
                classes.getOrDefault(h.getDate(), 0L).intValue())).toList();
    }

    /** Cancels every class on a holiday, the same way deleting each of them would. Returns how many. */
    public int cancelClasses(CancelDayRequest request, CustomUserDetails user) {
        LocalDate date = request.date();
        if (date == null || date.isBefore(LocalDate.now())) {
            throw ClassVenueService.bad("Only today's or later classes can be cancelled");
        }
        if (holidayRepository.findClassHolidays(request.instituteId(), date, date).isEmpty()) {
            throw ClassVenueService.bad("That day is not a holiday for classes");
        }
        List<String> ids = repository.findPublished(request.instituteId(), date, date).stream()
                .map(ClassDate::scheduleId).toList();
        if (!ids.isEmpty()) {
            liveSessionService.deleteLiveSessions(ids, "schedule", request.notifyStudents(), user);
        }
        return ids.size();
    }
}
