package vacademy.io.admin_core_service.features.hr_teaching.service;

import lombok.Builder;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingRecord;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingStatus;
import vacademy.io.admin_core_service.features.class_timetable.service.TeachingRecordService;
import vacademy.io.admin_core_service.features.hr_employee.entity.EmployeeProfile;
import vacademy.io.admin_core_service.features.hr_teaching.dto.TeachingDayDTO;
import vacademy.io.admin_core_service.features.hr_teaching.dto.TeachingEmployeeSummaryDTO;
import vacademy.io.admin_core_service.features.hr_teaching.dto.TeachingOccurrenceDTO;
import vacademy.io.admin_core_service.features.hr_teaching.dto.TeachingSummaryResponseDTO;
import vacademy.io.admin_core_service.features.hr_teaching.repository.HrTeachingEmployeeRepository;
import vacademy.io.common.auth.entity.User;
import vacademy.io.admin_core_service.features.hr_employee.service.HrUserDirectory;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Phase F2 "LMS teaching → pay" — the shared read model, one month of {@link TeachingRecordService}
 * per teacher. A class counts for whoever teaches that date, a substitute included, and the time is the
 * same one the teacher report shows.
 */
@Service
public class TeachingActivityService {

    @Autowired
    private TeachingRecordService teachingRecordService;

    @Autowired
    private HrTeachingEmployeeRepository employeeRepository;

    @Autowired
    private HrUserDirectory hrUserDirectory;

    /** In-memory occurrence, converted once from the native projection. */
    @Getter
    @Builder
    public static class Occurrence {
        private final String teacherUserId;
        private final String sessionId;
        private final String sessionTitle;
        private final String subject;
        private final String scheduleId;
        private final LocalDate date;
        private final LocalTime startTime;
        private final LocalTime lastEntryTime;
        private final boolean attendanceRecorded;
        private final long taughtSeconds;
        private final long scheduledMinutes;
    }

    /** A month of teaching activity: teacher userId → occurrences, plus profile matches. */
    @Getter
    @Builder
    public static class MonthActivity {
        private final Map<String, List<Occurrence>> byTeacherUserId;
        /** teacher userId → EmployeeProfile, only for teachers that HAVE a profile. */
        private final Map<String, EmployeeProfile> profileByUserId;
        /** teacher userId → display name (buildUserNameMap pattern). */
        private final Map<String, String> nameByUserId;
    }

    public static void validateMonthYear(Integer month, Integer year) {
        if (month == null || month < 1 || month > 12
                || year == null || year < 2000 || year > 2100) {
            throw new VacademyException("Valid month (1-12) and year are required");
        }
    }

    @Transactional(readOnly = true)
    public MonthActivity loadMonthActivity(String instituteId, int month, int year) {
        YearMonth yearMonth = YearMonth.of(year, month);
        Map<String, List<Occurrence>> byTeacher = teachingRecordService
                .records(instituteId, yearMonth.atDay(1), yearMonth.atEndOfMonth()).stream()
                .filter(r -> r.status() != TeachingStatus.COVERED)
                .map(TeachingActivityService::toOccurrence)
                .collect(Collectors.groupingBy(Occurrence::getTeacherUserId, LinkedHashMap::new, Collectors.toList()));

        List<String> teacherUserIds = new ArrayList<>(byTeacher.keySet());
        Map<String, EmployeeProfile> profileByUserId = teacherUserIds.isEmpty()
                ? Map.of()
                : employeeRepository.findByInstituteIdAndUserIdIn(instituteId, teacherUserIds).stream()
                        .collect(Collectors.toMap(EmployeeProfile::getUserId, Function.identity(), (a, b) -> a));

        return MonthActivity.builder()
                .byTeacherUserId(byTeacher)
                .profileByUserId(profileByUserId)
                .nameByUserId(buildUserNameMap(teacherUserIds))
                .build();
    }

    @Transactional(readOnly = true)
    public TeachingSummaryResponseDTO buildSummary(String instituteId, int month, int year,
                                                   String onlyTeacherUserId) {
        MonthActivity activity = loadMonthActivity(instituteId, month, year);

        List<TeachingEmployeeSummaryDTO> teachers = new ArrayList<>();
        for (Map.Entry<String, List<Occurrence>> entry : activity.getByTeacherUserId().entrySet()) {
            String userId = entry.getKey();
            if (onlyTeacherUserId != null && !onlyTeacherUserId.equals(userId)) {
                continue;
            }
            teachers.add(toEmployeeSummary(userId, entry.getValue(),
                    activity.getProfileByUserId().get(userId),
                    activity.getNameByUserId().getOrDefault(userId, "Unknown")));
        }
        teachers.sort(Comparator.comparing(t -> t.getEmployeeName() == null ? "" : t.getEmployeeName(),
                String.CASE_INSENSITIVE_ORDER));

        return TeachingSummaryResponseDTO.builder()
                .instituteId(instituteId)
                .month(month)
                .year(year)
                .teachers(teachers)
                .build();
    }

    public static int countSessionsWithAttendance(List<Occurrence> occurrences) {
        return (int) occurrences.stream().filter(Occurrence::isAttendanceRecorded).count();
    }

    public static long totalTaughtSeconds(List<Occurrence> occurrences) {
        return occurrences.stream().mapToLong(Occurrence::getTaughtSeconds).sum();
    }

    public static long secondsToRoundedMinutes(long seconds) {
        return Math.round(seconds / 60.0);
    }

    private TeachingEmployeeSummaryDTO toEmployeeSummary(String userId, List<Occurrence> occurrences,
                                                         EmployeeProfile profile, String name) {
        Map<LocalDate, List<Occurrence>> byDate = occurrences.stream()
                .collect(Collectors.groupingBy(Occurrence::getDate, TreeMap::new, Collectors.toList()));

        List<TeachingDayDTO> days = new ArrayList<>();
        for (Map.Entry<LocalDate, List<Occurrence>> dayEntry : byDate.entrySet()) {
            List<Occurrence> dayOccurrences = dayEntry.getValue();
            days.add(TeachingDayDTO.builder()
                    .date(dayEntry.getKey())
                    .sessionsScheduled(dayOccurrences.size())
                    .sessionsWithAttendance(countSessionsWithAttendance(dayOccurrences))
                    .taughtMinutes(secondsToRoundedMinutes(totalTaughtSeconds(dayOccurrences)))
                    .occurrences(dayOccurrences.stream().map(this::toOccurrenceDTO)
                            .collect(Collectors.toList()))
                    .build());
        }

        return TeachingEmployeeSummaryDTO.builder()
                .employeeId(profile != null ? profile.getId() : null)
                .userId(userId)
                .employeeName(name)
                .employeeCode(profile != null ? profile.getEmployeeCode() : null)
                .noEmployeeProfile(profile == null)
                .sessionsScheduled(occurrences.size())
                .sessionsWithAttendance(countSessionsWithAttendance(occurrences))
                .totalTaughtMinutes(secondsToRoundedMinutes(totalTaughtSeconds(occurrences)))
                .days(days)
                .build();
    }

    private TeachingOccurrenceDTO toOccurrenceDTO(Occurrence o) {
        return TeachingOccurrenceDTO.builder()
                .scheduleId(o.getScheduleId())
                .sessionId(o.getSessionId())
                .sessionTitle(o.getSessionTitle())
                .subject(o.getSubject())
                .startTime(o.getStartTime())
                .lastEntryTime(o.getLastEntryTime())
                .attendanceRecorded(o.isAttendanceRecorded())
                .taughtMinutes(secondsToRoundedMinutes(o.getTaughtSeconds()))
                .scheduledMinutes(o.getScheduledMinutes())
                .build();
    }

    private static Occurrence toOccurrence(TeachingRecord r) {
        return Occurrence.builder()
                .teacherUserId(r.teacher().id())
                .sessionId(r.sessionId())
                .sessionTitle(r.title())
                .subject(r.subject())
                .scheduleId(r.scheduleId())
                .date(r.date())
                .startTime(LocalTime.parse(r.startTime()))
                .lastEntryTime(r.endTime() == null ? null : LocalTime.parse(r.endTime()))
                .attendanceRecorded(r.status() == TeachingStatus.TAUGHT)
                .taughtSeconds(r.taughtSeconds() == null ? 0 : r.taughtSeconds())
                .scheduledMinutes(r.scheduledMinutes())
                .build();
    }

    /** Same pattern as hr_attendance AttendanceService.buildUserNameMap. */
    private Map<String, String> buildUserNameMap(List<String> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<User> users = hrUserDirectory.findByIdIn(userIds);
        return users.stream()
                .collect(Collectors.toMap(
                        User::getId,
                        u -> u.getFullName() != null ? u.getFullName() : u.getUsername(),
                        (a, b) -> a
                ));
    }
}
