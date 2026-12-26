package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.*;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.RosterRow;
import vacademy.io.admin_core_service.features.live_session.client.LiveSessionUserDirectoryClient;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionInstructorDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionListDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionVisibilityScope;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.scheduler.LiveSessionNotificationProcessor;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionInstructorService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionVisibilityService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The timetable, changes to a single date, and roll call. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ClassTimetableService {

    private static final long MAX_RANGE_DAYS = 62;
    private static final int MAX_LATE_MINUTES = 600;

    private final ClassTimetableRepository repository;
    private final ClassClashService clashService;
    private final ClassVenueService venueService;
    private final LiveSessionInstructorService instructorService;
    private final LiveSessionVisibilityService visibilityService;
    private final LiveSessionUserDirectoryClient directory;
    private final LiveSessionRepository liveSessionRepository;
    private final LiveSessionNotificationProcessor notifications;
    private final InstituteAccessValidator validator;

    // ------------------------------------------------------------------ timetable

    /** Classes between two dates of one teacher (the caller when nothing is asked for), room or batch. */
    public List<TimetableClass> timetable(String instituteId, LocalDate from, LocalDate to, String teacherId,
                                          String venueId, String batchId, CustomUserDetails user) {
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw ClassVenueService.bad("Pick a range of at most " + MAX_RANGE_DAYS + " days");
        }
        boolean mine = !StringUtils.hasText(teacherId) && !StringUtils.hasText(venueId) && !StringUtils.hasText(batchId);
        String teacher = mine ? user.getUserId() : teacherId;
        List<ClassDate> dates = repository.findPublished(instituteId, from, to).stream()
                .filter(d -> !StringUtils.hasText(teacher) || d.teacherIds().contains(teacher))
                .filter(d -> !StringUtils.hasText(venueId) || venueId.equals(d.venueId()))
                .filter(d -> !StringUtils.hasText(batchId) || d.batchIds().contains(batchId))
                .toList();
        if (!user.getUserId().equals(teacher)) {
            // The institute may limit whose classes a role sees; a person always sees their own.
            LiveSessionVisibilityScope scope = visibilityService.resolveScope(instituteId, user);
            if (scope.restricted()) {
                dates = dates.stream().filter(d -> d.teacherIds().stream().anyMatch(scope.allowedUserIds()::contains))
                        .toList();
            }
        }
        return describe(dates);
    }

    private List<TimetableClass> describe(List<ClassDate> dates) {
        Map<String, Venue> venues = repository.findVenuesByIds(ids(dates, d -> d.venueId() == null ? List.of() : List.of(d.venueId())));
        Map<String, Named> batches = repository.findBatchNames(ids(dates, ClassDate::batchIds));
        Map<String, Named> teachers = instructorService.toInstructorDetails(List.copyOf(ids(dates, ClassDate::teacherIds)))
                .stream().collect(Collectors.toMap(LiveSessionInstructorDTO::getUserId,
                        t -> new Named(t.getUserId(), t.getFullName())));
        Set<String> marked = new HashSet<>(repository.findSchedulesWithRollCall(ids(dates, d -> List.of(d.scheduleId()))));
        return dates.stream().map(d -> new TimetableClass(d.scheduleId(), d.sessionId(), d.title(), d.subject(), d.date(),
                d.start().toString(), d.end() == null ? null : d.end().toString(),
                ClassTimetableRepository.zone(d.timezone()).getId(), d.mode(), venues.get(d.venueId()),
                named(d.teacherIds(), teachers), d.substituted(), named(d.batchIds(), batches),
                marked.contains(d.scheduleId()))).toList();
    }

    private static Set<String> ids(List<ClassDate> dates, Function<ClassDate, List<String>> of) {
        return dates.stream().flatMap(d -> of.apply(d).stream()).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static List<Named> named(List<String> ids, Map<String, Named> names) {
        return ids.stream().map(id -> names.getOrDefault(id, new Named(id, null))).toList();
    }

    // ------------------------------------------------------------------ clash check before saving

    public ClashResult checkClashes(ClashCheckRequest r) {
        if (r.slots() == null || r.slots().isEmpty()) {
            return StringUtils.hasText(r.sessionId()) ? checkSavedClass(r) : new ClashResult(List.of(), false);
        }
        if (r.slots().size() > 1000) {
            throw ClassVenueService.bad("Too many dates to check at once");
        }
        List<ClassDate> dates = r.slots().stream().map(s -> new ClassDate(s.scheduleId(), r.sessionId(), r.instituteId(),
                null, null, s.date(), LocalTime.parse(s.startTime()),
                StringUtils.hasText(s.endTime()) ? LocalTime.parse(s.endTime()) : null, r.timezone(),
                DeliveryMode.of(null), StringUtils.hasText(r.venueId()) ? r.venueId() : null, orEmpty(r.teacherUserIds()),
                false, false, orEmpty(r.batchIds()))).toList();
        return clashService.check(r.instituteId(), dates, r.sessionId(), null);
    }

    /** The upcoming saved dates of a class, with the teachers and batches about to be saved for it. */
    private ClashResult checkSavedClass(ClashCheckRequest r) {
        List<ClassDate> dates = repository.findBySession(r.sessionId()).stream()
                .filter(d -> r.instituteId().equals(d.instituteId()) && !d.date().isBefore(LocalDate.now()))
                .map(d -> new ClassDate(d.scheduleId(), d.sessionId(), d.instituteId(), d.title(), d.subject(), d.date(),
                        d.start(), d.end(), d.timezone(), d.mode(), d.venueId(),
                        r.teacherUserIds() == null || d.substituted() ? d.teacherIds() : r.teacherUserIds(),
                        d.substituted(), d.placeChanged(), r.batchIds() == null ? d.batchIds() : r.batchIds()))
                .toList();
        return clashService.check(r.instituteId(), dates, r.sessionId(), null);
    }

    private static List<String> orEmpty(List<String> list) {
        return list == null ? List.of() : list;
    }

    // ------------------------------------------------------------------ one date

    @Transactional
    public TimetableClass changeDate(String scheduleId, DateChangeRequest r, CustomUserDetails user) {
        ClassDate now = requireDate(scheduleId);
        requireSeriesAccess(now, user);
        if (now.date().isBefore(LocalDate.now(ClassTimetableRepository.zone(now.timezone())))
                && !validator.isInstituteAdminOrSuperAdmin(user)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "Only an admin can change a class that is over");
        }

        String[] own = repository.findDatePlace(scheduleId);
        String mode = r.deliveryMode() == null ? own[0] : blankToNull(r.deliveryMode());
        String venueId = r.venueId() == null ? own[1] : blankToNull(r.venueId());
        if (mode != null && !DeliveryMode.of(mode).name().equals(mode)) {
            throw ClassVenueService.bad("Unknown class type: " + mode);
        }
        if (StringUtils.hasText(r.venueId())) {
            venueService.requireOwn(r.venueId(), now.instituteId());
        }
        if (r.deliveryMode() != null || r.venueId() != null) {
            repository.updateDatePlace(scheduleId, mode, venueId);
        }
        if (r.teacherUserIds() != null) {
            changeTeachers(now, r, user);
        }
        ClassDate changed = requireDate(scheduleId);
        if (StringUtils.hasText(r.venueId()) && !changed.mode().hasRoom()) {
            throw ClassVenueService.bad("An online class has no room. Change it to in person first");
        }
        // Inside this transaction: a refused clash undoes the change.
        clashService.enforce(changed.instituteId(), List.of(changed), changed.sessionId(), scheduleId,
                r.clashOverrideReason(), user);
        return describe(List.of(changed)).get(0);
    }

    private void changeTeachers(ClassDate now, DateChangeRequest r, CustomUserDetails user) {
        Set<String> wanted = r.teacherUserIds().stream().filter(StringUtils::hasText)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> series = repository.findSeriesTeachers(now.sessionId());
        if (wanted.equals(new HashSet<>(series))) {
            wanted.clear(); // back to normal
        }
        if (!wanted.isEmpty()) {
            Set<String> staff = directory.findInstituteStaff(now.instituteId(), null).stream()
                    .map(LiveSessionUserDirectoryClient.DirectoryUser::id).collect(Collectors.toSet());
            if (!staff.containsAll(wanted)) {
                throw ClassVenueService.bad("Pick a teacher from this institute");
            }
        }
        List<String> covered = series.stream().filter(id -> !wanted.contains(id)).toList();
        repository.replaceDateTeachers(now.scheduleId(), wanted, covered.size() == 1 ? covered.get(0) : null,
                ClassVenueService.cut(r.reason(), 500), user.getUserId());
    }

    /** Upcoming dates of a series with their own teacher or place, to warn before they are recreated. */
    public List<ChangedDate> changedDates(String sessionId, CustomUserDetails user) {
        List<ClassDate> dates = repository.findBySession(sessionId);
        if (dates.isEmpty()) {
            return List.of();
        }
        requireSeriesAccess(dates.get(0), user);
        return dates.stream().filter(d -> !d.date().isBefore(LocalDate.now()) && (d.substituted() || d.placeChanged()))
                .map(d -> new ChangedDate(d.scheduleId(), d.date(), d.start().toString(), d.substituted(), d.placeChanged()))
                .toList();
    }

    // ------------------------------------------------------------------ roll call

    public RollCall rollCall(String scheduleId, CustomUserDetails user) {
        ClassDate c = requireDate(scheduleId);
        requireTeacherOrSeriesAccess(c, user);
        List<RollCallEntry> entries = repository.findRoster(c.sessionId(), scheduleId).stream()
                .map(r -> new RollCallEntry(r.userId(), r.name(), statusOf(r),
                        "PRESENT".equals(r.status()) ? r.lateMinutes() : null, null)).toList();
        TimetableClass details = describe(List.of(c)).get(0);
        return new RollCall(details, details.rollCallTaken(), entries);
    }

    private static RollCallStatus statusOf(RosterRow r) {
        if ("PRESENT".equals(r.status())) {
            return r.lateMinutes() != null ? RollCallStatus.LATE : RollCallStatus.PRESENT;
        }
        if ("ABSENT".equals(r.status())) {
            return "LEAVE".equals(r.absenceReason()) ? RollCallStatus.LEAVE : RollCallStatus.ABSENT;
        }
        return null;
    }

    public RollCall saveRollCall(String scheduleId, RollCallSaveRequest request, CustomUserDetails user) {
        ClassDate c = requireDate(scheduleId);
        requireTeacherOrSeriesAccess(c, user);
        if (c.date().isAfter(LocalDate.now(ClassTimetableRepository.zone(c.timezone())))) {
            throw ClassVenueService.bad("This class has not happened yet");
        }
        Map<String, RosterRow> roster = repository.findRoster(c.sessionId(), scheduleId).stream()
                .collect(Collectors.toMap(RosterRow::userId, r -> r));
        List<RollCallEntry> entries = request == null || request.entries() == null ? List.of()
                : request.entries().stream().filter(e -> e.status() != null).toList();
        for (RollCallEntry e : entries) {
            if (!roster.containsKey(e.userId())) {
                throw ClassVenueService.bad("A student in this list is not in this class. Reload and try again");
            }
            if (e.status() == RollCallStatus.LATE && e.lateMinutes() != null
                    && (e.lateMinutes() < 0 || e.lateMinutes() > MAX_LATE_MINUTES)) {
                throw ClassVenueService.bad("Check the minutes late");
            }
        }
        List<RollCallEntry> toTell = new ArrayList<>();
        for (RollCallEntry e : entries) {
            boolean here = e.status() == RollCallStatus.PRESENT || e.status() == RollCallStatus.LATE;
            String status = here ? "PRESENT" : "ABSENT";
            repository.saveRollCallMark(UUID.randomUUID().toString(), c, e.userId(), status,
                    e.status() == RollCallStatus.LATE ? Integer.valueOf(e.lateMinutes() == null ? 0 : e.lateMinutes()) : null,
                    e.status() == RollCallStatus.LEAVE ? "LEAVE" : null, ClassVenueService.cut(e.note(), 500),
                    user.getUserId());
            // As the existing attendance sheet: only a change is told, and an agreed leave is no news.
            if (!status.equals(roster.get(e.userId()).status()) && e.status() != RollCallStatus.LEAVE) {
                toTell.add(e);
            }
        }
        for (RollCallEntry e : toTell) {
            try {
                notifications.sendAttendanceNotification(c.sessionId(), e.userId(),
                        e.status() == RollCallStatus.ABSENT ? "ABSENT" : "PRESENT");
            } catch (Exception ex) {
                log.warn("class_timetable.roll_call.notify_failed scheduleId={}: {}", scheduleId, ex.getMessage());
            }
        }
        return rollCall(scheduleId, user);
    }

    // ------------------------------------------------------------------ learner lists

    /**
     * Adds mode and room to learner cards, and the substitute's name on the dates that have one. Plain
     * online classes are left untouched. Never throws: the list matters more than the room.
     */
    public void addPlaces(Collection<LiveSessionListDTO> classes) {
        try {
            Map<String, ClassDate> special = repository.findSpecial(classes.stream().map(LiveSessionListDTO::getScheduleId)
                            .filter(StringUtils::hasText).collect(Collectors.toSet()))
                    .stream().collect(Collectors.toMap(ClassDate::scheduleId, d -> d));
            if (special.isEmpty()) {
                return;
            }
            List<ClassDate> dates = List.copyOf(special.values());
            Map<String, Venue> venues = repository.findVenuesByIds(ids(dates, d -> d.venueId() == null ? List.of() : List.of(d.venueId())));
            Map<String, LiveSessionInstructorDTO> covering = instructorService.toInstructorDetails(List.copyOf(
                            ids(dates, d -> d.substituted() ? d.teacherIds() : List.of())))
                    .stream().collect(Collectors.toMap(LiveSessionInstructorDTO::getUserId, t -> t));
            for (LiveSessionListDTO dto : classes) {
                ClassDate d = special.get(dto.getScheduleId());
                if (d == null) {
                    continue;
                }
                if (d.mode().hasRoom()) {
                    dto.setDeliveryMode(d.mode().name());
                    dto.setPlace(LiveSessionListDTO.PlaceInfo.of(venues.get(d.venueId())));
                }
                if (d.substituted()) {
                    dto.setInstructors(d.teacherIds().stream().map(covering::get)
                            .filter(Objects::nonNull).toList());
                    dto.setSubstituteTeacher(true);
                }
            }
        } catch (Exception e) {
            log.warn("class_timetable.places_failed: {}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ access

    private ClassDate requireDate(String scheduleId) {
        return repository.findBySchedule(scheduleId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
    }

    private void requireSeriesAccess(ClassDate c, CustomUserDetails user) {
        validator.requireInstituteStaffOrSuperAdmin(user, c.instituteId());
        if (!visibilityService.canAccess(liveSessionRepository.findById(c.sessionId()).orElse(null), user)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this class");
        }
    }

    /** A substitute may take the roll even when their role only sees its own classes. */
    private void requireTeacherOrSeriesAccess(ClassDate c, CustomUserDetails user) {
        validator.requireInstituteStaffOrSuperAdmin(user, c.instituteId());
        if (!c.teacherIds().contains(user.getUserId())) {
            requireSeriesAccess(c, user);
        }
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s : null;
    }
}
