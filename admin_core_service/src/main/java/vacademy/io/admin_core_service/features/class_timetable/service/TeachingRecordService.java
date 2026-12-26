package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Named;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeacherReport;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeacherSummary;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingCorrectionRequest;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingRecord;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TeachingStatus;
import vacademy.io.admin_core_service.features.class_timetable.dto.TeachingReportDtos.TimeBasis;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository.Correction;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository.PresentLog;
import vacademy.io.admin_core_service.features.class_timetable.repository.TeachingRecordRepository.StaffEvent;
import vacademy.io.admin_core_service.features.hr_payroll.service.HrMonthLockService;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionInstructorDTO;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionInstructorService;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionVisibilityScope;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionVisibilityService;
import vacademy.io.admin_core_service.features.live_session.util.ScheduleWindow;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Who taught which class and for how long. The teacher report and teaching pay both read this, so they
 * cannot disagree. A date's time goes to the teachers of that date, so a substitute gets it and the
 * teacher they stood in for does not; each of two teachers in one class gets all of it.
 */
@Service
@RequiredArgsConstructor
public class TeachingRecordService {

    private static final long MAX_RANGE_DAYS = 62;
    private static final int MAX_MINUTES = 24 * 60;
    /** Meet reports are sent the night after the class; past this one is not coming. */
    private static final Duration REPORT_WAIT = Duration.ofHours(24);
    /** A class opened long before its start was opened to set it up, not to teach it. */
    private static final Duration EARLIEST_ARRIVAL = Duration.ofHours(3);

    private final ClassTimetableRepository classes;
    private final TeachingRecordRepository repository;
    private final ClassSettingsService settingsService;
    private final LiveSessionInstructorService instructorService;
    private final LiveSessionVisibilityService visibilityService;
    private final InstituteAccessValidator validator;
    private final HrMonthLockService monthLock;
    private final TeacherReportRoleGrant roleGrant;

    /**
     * An admin, or a custom role whose Display Settings switch the report on, sees the teachers their role
     * may see; anyone else sees only themselves. Only an admin can correct a time.
     */
    public TeacherReport report(String instituteId, LocalDate from, LocalDate to, CustomUserDetails user) {
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw ClassVenueService.bad("Pick a range of at most " + MAX_RANGE_DAYS + " days");
        }
        boolean admin = validator.isInstituteAdminOrSuperAdmin(user);
        boolean seesOthers = admin || roleGrant.grants(instituteId, user.getUserId());
        List<TeachingRecord> records = records(instituteId, from, to);
        if (!seesOthers) {
            records = records.stream().filter(r -> r.teacher().id().equals(user.getUserId())).toList();
        } else {
            LiveSessionVisibilityScope scope = visibilityService.resolveScope(instituteId, user);
            if (scope.restricted()) {
                records = records.stream().filter(r -> r.teacher().id().equals(user.getUserId())
                        || scope.allowedUserIds().contains(r.teacher().id())).toList();
            }
        }
        int grace = settingsService.teacherGraceMinutes(instituteId);
        return new TeacherReport(grace, admin, summarise(records, grace), records);
    }

    /** Every teacher's record of every published class between two dates, both included. No access check. */
    public List<TeachingRecord> records(String instituteId, LocalDate from, LocalDate to) {
        return describe(classes.findPublished(instituteId, from, to), Instant.now());
    }

    List<TeachingRecord> describe(List<ClassDate> dates, Instant now) {
        Set<String> schedules = dates.stream().map(ClassDate::scheduleId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, String> replaced = repository.findReplaced(schedules);
        Set<String> teachers = dates.stream().flatMap(d -> d.teacherIds().stream()).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> people = new LinkedHashSet<>(teachers);
        people.addAll(replaced.values());
        Map<String, Named> names = new HashMap<>();
        for (LiveSessionInstructorDTO t : instructorService.toInstructorDetails(List.copyOf(people))) {
            names.put(t.getUserId(), new Named(t.getUserId(), t.getFullName()));
        }
        Map<String, List<StaffEvent>> events = repository.findStaffEvents(schedules).stream()
                .collect(Collectors.groupingBy(e -> key(e.scheduleId(), e.userId())));
        Map<String, PresentLog> logs = repository.findPresentLogs(schedules, teachers).stream()
                .collect(Collectors.toMap(l -> key(l.scheduleId(), l.userId()), l -> l, (a, b) -> a));
        Map<String, Instant> rollCalls = repository.findRollCallTimes(schedules);
        Map<String, Correction> corrections = repository.findCorrections(schedules).stream()
                .filter(c -> c.minutes() != null).collect(Collectors.toMap(c -> key(c.scheduleId(), c.userId()), c -> c));

        List<TeachingRecord> records = new ArrayList<>();
        for (ClassDate d : dates) {
            String covered = d.substituted() ? replaced.get(d.scheduleId()) : null;
            for (String teacherId : d.teacherIds()) {
                String key = key(d.scheduleId(), teacherId);
                records.add(record(d, named(names, teacherId), covered == null ? null : named(names, covered),
                        events.getOrDefault(key, List.of()), logs.get(key), rollCalls.get(d.scheduleId()),
                        corrections.get(key), now));
            }
            if (covered != null && !d.teacherIds().contains(covered)) {
                records.add(new TeachingRecord(d.scheduleId(), d.sessionId(), d.title(), d.subject(), d.date(),
                        d.start().toString(), d.end() == null ? null : d.end().toString(), zone(d), d.mode(),
                        named(names, covered), false, null, d.batchIds(), TeachingStatus.COVERED, scheduledMinutes(d),
                        null, null, null, null, null, null, null, null, false, null));
            }
        }
        return records;
    }

    private static TeachingRecord record(ClassDate d, Named teacher, Named covering, List<StaffEvent> all,
                                         PresentLog log, Instant rollCallAt, Correction correction, Instant now) {
        boolean over = !now.isBefore(d.endsAt());
        List<StaffEvent> events = all.stream()
                .filter(e -> !e.at().isBefore(d.startsAt().minus(EARLIEST_ARRIVAL))).toList();
        List<StaffEvent> reported = events.stream().filter(StaffEvent::reported).toList();
        Instant joinedAt = events.stream().filter(StaffEvent::in).map(StaffEvent::at).min(Comparator.naturalOrder()).orElse(null);
        Instant leftAt = leftAt(reported);

        TeachingStatus status = over ? TeachingStatus.NO_RECORD : TeachingStatus.UPCOMING;
        TimeBasis basis = null;
        Long seconds = null;
        if (over) {
            Long measured = log != null && log.seconds() != null ? log.seconds() : secondsInRoom(reported);
            if (correction != null) {
                seconds = correction.minutes() * 60L;
                basis = TimeBasis.CORRECTED;
            } else if (d.mode().hasRoom() && rollCallAt != null) {
                // Taught in a room: the roll shows it was held, and time online says nothing about it.
                seconds = scheduledMinutes(d) * 60;
                basis = TimeBasis.SCHEDULED;
            } else if (measured != null) {
                seconds = measured;
                basis = TimeBasis.MEASURED;
            } else if (log != null || joinedAt != null) {
                seconds = scheduledMinutes(d) * 60;
                basis = TimeBasis.SCHEDULED;
            }
            if (basis != null) {
                status = basis == TimeBasis.CORRECTED && seconds == 0 ? TeachingStatus.NOT_TAUGHT : TeachingStatus.TAUGHT;
            }
        }
        boolean pending = over && joinedAt != null && reported.isEmpty() && (log == null || log.seconds() == null)
                && now.isBefore(d.endsAt().plus(REPORT_WAIT));
        Long toEnd = over && leftAt != null && d.end() != null ? Duration.between(leftAt, d.endsAt()).toMinutes() : null;
        return new TeachingRecord(d.scheduleId(), d.sessionId(), d.title(), d.subject(), d.date(), d.start().toString(),
                d.end() == null ? null : d.end().toString(), zone(d), d.mode(), teacher, d.substituted(), covering,
                d.batchIds(), status, scheduledMinutes(d), seconds, basis, joinedAt, leftAt,
                joinedAt == null ? null : (int) Math.max(0, Duration.between(d.startsAt(), joinedAt).toMinutes()),
                toEnd == null ? null : (int) Math.max(0, toEnd), toEnd == null ? null : (int) Math.max(0, -toEnd),
                rollCallAt, pending, correction == null ? null : correction.reason());
    }

    /** The last time they left, unless the report has them coming back in after it. */
    private static Instant leftAt(List<StaffEvent> reported) {
        Instant out = reported.stream().filter(e -> !e.in()).map(StaffEvent::at).max(Comparator.naturalOrder()).orElse(null);
        Instant in = reported.stream().filter(StaffEvent::in).map(StaffEvent::at).max(Comparator.naturalOrder()).orElse(null);
        return out == null || (in != null && in.isAfter(out)) ? null : out;
    }

    /** Time between joins and leaves, counting a moment with two devices once; null when a leave is missing. */
    private static Long secondsInRoom(List<StaffEvent> reported) {
        List<StaffEvent> events = reported.stream()
                .sorted(Comparator.comparing(StaffEvent::at).thenComparing(e -> e.in() ? 0 : 1)).toList();
        long seconds = 0;
        int inside = 0;
        Instant since = null;
        for (StaffEvent e : events) {
            if (e.in()) {
                if (inside++ == 0) {
                    since = e.at();
                }
            } else if (inside > 0 && --inside == 0) {
                seconds += Duration.between(since, e.at()).getSeconds();
            }
        }
        return inside == 0 && seconds > 0 ? seconds : null;
    }

    static List<TeacherSummary> summarise(List<TeachingRecord> records, int graceMinutes) {
        Map<String, List<TeachingRecord>> byTeacher = records.stream()
                .collect(Collectors.groupingBy(r -> r.teacher().id(), LinkedHashMap::new, Collectors.toList()));
        return byTeacher.values().stream().map(own -> {
            List<TeachingRecord> over = own.stream().filter(r -> r.status() != TeachingStatus.COVERED
                    && r.status() != TeachingStatus.UPCOMING).toList();
            List<TeachingRecord> arrivals = over.stream().filter(r -> r.lateMinutes() != null).toList();
            return new TeacherSummary(own.get(0).teacher(), over.size(), count(over, TeachingStatus.TAUGHT),
                    count(over, TeachingStatus.NO_RECORD), count(own, TeachingStatus.UPCOMING),
                    count(own, TeachingStatus.COVERED),
                    (int) over.stream().filter(r -> r.substitute() && r.status() == TeachingStatus.TAUGHT).count(),
                    over.stream().mapToLong(TeachingRecord::scheduledMinutes).sum(),
                    Math.round(over.stream().mapToLong(r -> r.taughtSeconds() == null ? 0 : r.taughtSeconds()).sum() / 60.0),
                    arrivals.size(), (int) arrivals.stream().filter(r -> r.lateMinutes() <= graceMinutes).count());
        }).sorted(Comparator.comparing(s -> s.teacher().name() == null ? "" : s.teacher().name(),
                String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private static int count(List<TeachingRecord> records, TeachingStatus status) {
        return (int) records.stream().filter(r -> r.status() == status).count();
    }

    /** Admin only; refused once the month's payroll is processed. */
    public TeachingRecord correct(TeachingCorrectionRequest r, CustomUserDetails user) {
        ClassDate d = classes.findBySchedule(r.scheduleId() == null ? "" : r.scheduleId())
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
        validator.requireInstituteAdminOrSuperAdmin(user, d.instituteId());
        LiveSessionVisibilityScope scope = visibilityService.resolveScope(d.instituteId(), user);
        if (scope.restricted() && !scope.allowedUserIds().contains(r.userId())) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this teacher");
        }
        if (!d.teacherIds().contains(r.userId())) {
            throw ClassVenueService.bad("This person does not teach this class. Change the teacher of this date first");
        }
        if (Instant.now().isBefore(d.endsAt())) {
            throw ClassVenueService.bad("This class is not over yet");
        }
        if (r.minutes() != null && (r.minutes() < 0 || r.minutes() > MAX_MINUTES)) {
            throw ClassVenueService.bad("Check the minutes taught");
        }
        if (!StringUtils.hasText(r.reason())) {
            throw ClassVenueService.bad("Give a reason");
        }
        monthLock.requireUnlocked(d.instituteId(), d.date(), "change teaching time");
        repository.insertCorrection(UUID.randomUUID().toString(), d.instituteId(), d.scheduleId(), r.userId(),
                r.minutes(), ClassVenueService.cut(r.reason().trim(), 500), user.getUserId());
        return describe(List.of(d), Instant.now()).stream()
                .filter(x -> x.teacher().id().equals(r.userId())).findFirst().orElseThrow();
    }

    private static long scheduledMinutes(ClassDate d) {
        Long minutes = ScheduleWindow.minutes(d.start(), d.end());
        return minutes == null ? 0 : minutes;
    }

    private static String zone(ClassDate d) {
        return ClassTimetableRepository.zone(d.timezone()).getId();
    }

    private static Named named(Map<String, Named> names, String id) {
        return names.getOrDefault(id, new Named(id, null));
    }

    private static String key(String scheduleId, String userId) {
        return scheduleId + '|' + userId;
    }
}
