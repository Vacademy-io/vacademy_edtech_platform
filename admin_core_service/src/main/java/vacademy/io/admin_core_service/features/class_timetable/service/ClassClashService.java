package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Clash;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashKind;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashPolicy;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashResult;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Named;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionInstructorService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Finds a teacher, room or batch booked for two classes at once. Real instants are compared, so classes
 * in different time zones and classes past midnight are handled. Two batches in one class is not a clash.
 */
@Service
@RequiredArgsConstructor
public class ClassClashService {

    /** Enough to see the pattern in a weekly series; the rest would repeat it. */
    private static final int MAX_CLASHES = 100;

    private final ClassTimetableRepository repository;
    private final ClassSettingsService settingsService;
    private final LiveSessionInstructorService instructorService;
    private final InstituteAccessValidator validator;

    /**
     * Clashes of {@code dates} with other published classes, for the kinds the institute checks.
     *
     * @param excludeSessionId  the class being edited, whose own saved dates do not count; may be null
     * @param excludeScheduleId the single date being changed; may be null
     */
    public ClashResult check(String instituteId, List<ClassDate> dates, String excludeSessionId,
                             String excludeScheduleId) {
        return check(instituteId, dates, excludeSessionId, excludeScheduleId, settingsService.clashPolicy(instituteId));
    }

    private ClashResult check(String instituteId, List<ClassDate> dates, String excludeSessionId,
                              String excludeScheduleId, Map<ClashKind, ClashPolicy> policy) {
        Set<ClashKind> kinds = policy.entrySet().stream().filter(e -> e.getValue() != ClashPolicy.OFF)
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        if (kinds.isEmpty() || dates.isEmpty()) {
            return new ClashResult(List.of(), false);
        }
        // A day either side: another time zone, or a class that started before midnight.
        LocalDate from = dates.stream().map(ClassDate::date).min(LocalDate::compareTo).orElseThrow().minusDays(1);
        LocalDate to = dates.stream().map(ClassDate::date).max(LocalDate::compareTo).orElseThrow().plusDays(1);
        Map<LocalDate, List<ClassDate>> others = repository.findPublished(instituteId, from, to).stream()
                .filter(o -> !o.sessionId().equals(excludeSessionId) && !o.scheduleId().equals(excludeScheduleId))
                .collect(Collectors.groupingBy(ClassDate::date));

        List<Clash> found = new ArrayList<>();
        for (ClassDate mine : dates) {
            for (int day = -1; day <= 1; day++) {
                for (ClassDate other : others.getOrDefault(mine.date().plusDays(day), List.of())) {
                    if (mine.startsAt().isBefore(other.endsAt()) && other.startsAt().isBefore(mine.endsAt())) {
                        addShared(found, kinds, mine, other);
                    }
                }
            }
            if (found.size() >= MAX_CLASHES) {
                break;
            }
        }
        boolean blocked = found.stream().anyMatch(c -> policy.get(c.kind()) == ClashPolicy.BLOCK);
        return new ClashResult(withNames(found), blocked);
    }

    /** False for every institute that has not chosen to block something, which is the default. */
    public boolean isEnforced(String instituteId) {
        return settingsService.clashPolicy(instituteId).containsValue(ClashPolicy.BLOCK);
    }

    /**
     * Refuses a save the institute blocks. An admin may save anyway by giving a reason, which is kept.
     * Costs one settings read for an institute that blocks nothing.
     */
    public void enforce(String instituteId, List<ClassDate> dates, String sessionId, String excludeScheduleId,
                        String overrideReason, CustomUserDetails user) {
        Map<ClashKind, ClashPolicy> policy = settingsService.clashPolicy(instituteId);
        policy.replaceAll((kind, p) -> p == ClashPolicy.BLOCK ? p : ClashPolicy.OFF);
        ClashResult result = check(instituteId, dates, excludeScheduleId == null ? sessionId : null,
                excludeScheduleId, policy);
        if (!result.blocked()) {
            return;
        }
        refuseOrRecord(instituteId, sessionId, excludeScheduleId, result.clashes(), overrideReason, user);
    }

    /**
     * Clashes of one class date being moved (Move this date, or a cancelled date brought back). The
     * teacher and the batches are always looked at, so the admin sees a class already in that slot even
     * where the institute checks nothing; {@code blocked} still follows the institute's own policy, as on
     * create and edit.
     */
    public ClashResult checkMove(String instituteId, ClassDate moved) {
        Map<ClashKind, ClashPolicy> policy = settingsService.clashPolicy(instituteId);
        policy.replaceAll((kind, p) -> kind != ClashKind.ROOM && p == ClashPolicy.OFF ? ClashPolicy.WARN : p);
        return check(instituteId, List.of(moved), null, moved.scheduleId(), policy);
    }

    /**
     * Refuses moving a date into a slot the institute blocks, as {@link #enforce} does for create and
     * edit. The class whose room the date will use ({@code sharedWithScheduleId}) is not a clash.
     */
    public void enforceMove(String instituteId, ClassDate moved, String sharedWithScheduleId, String overrideReason,
                            CustomUserDetails user) {
        Map<ClashKind, ClashPolicy> policy = settingsService.clashPolicy(instituteId);
        policy.replaceAll((kind, p) -> p == ClashPolicy.BLOCK ? p : ClashPolicy.OFF);
        List<Clash> clashes = check(instituteId, List.of(moved), null, moved.scheduleId(), policy).clashes()
                .stream().filter(c -> sharedWithScheduleId == null || !sharedWithScheduleId.equals(c.otherScheduleId()))
                .toList();
        if (clashes.isEmpty()) {
            return;
        }
        refuseOrRecord(instituteId, moved.sessionId(), moved.scheduleId(), clashes, overrideReason, user);
    }

    /** A blocked save: refused without a reason, else allowed for an admin and the reason kept. */
    private void refuseOrRecord(String instituteId, String sessionId, String scheduleId, List<Clash> clashes,
                                String overrideReason, CustomUserDetails user) {
        String text = clashes.stream().limit(3).map(ClassClashService::describe)
                .collect(Collectors.joining("; "));
        if (clashes.size() > 3) {
            text += "; and " + (clashes.size() - 3) + " more";
        }
        if (!StringUtils.hasText(overrideReason)) {
            throw new VacademyException(HttpStatus.CONFLICT, "This clashes with another class: " + text);
        }
        if (!validator.isInstituteAdminOrSuperAdmin(user)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "Only an admin can save a class that clashes: " + text);
        }
        repository.insertClashOverride(UUID.randomUUID().toString(), instituteId, sessionId, scheduleId,
                user.getUserId(), ClassVenueService.cut(overrideReason, 500), text);
    }

    private static String describe(Clash c) {
        String what = switch (c.kind()) {
            case TEACHER -> "teacher ";
            case ROOM -> "room ";
            case BATCH -> "batch ";
        };
        return what + c.resource().name() + " on " + c.date() + " at " + c.startTime() + " (" + c.otherTitle() + ", "
                + c.otherStartTime() + (c.otherEndTime() == null ? "" : " to " + c.otherEndTime()) + ")";
    }

    private static void addShared(List<Clash> found, Set<ClashKind> kinds, ClassDate mine, ClassDate other) {
        if (kinds.contains(ClashKind.TEACHER)) {
            shared(mine.teacherIds(), other.teacherIds()).forEach(id -> found.add(clash(ClashKind.TEACHER, id, mine, other)));
        }
        if (kinds.contains(ClashKind.ROOM) && mine.venueId() != null && mine.venueId().equals(other.venueId())) {
            found.add(clash(ClashKind.ROOM, mine.venueId(), mine, other));
        }
        if (kinds.contains(ClashKind.BATCH)) {
            shared(mine.batchIds(), other.batchIds()).forEach(id -> found.add(clash(ClashKind.BATCH, id, mine, other)));
        }
    }

    private static Collection<String> shared(List<String> a, List<String> b) {
        Set<String> both = new HashSet<>(a);
        both.retainAll(b);
        return both;
    }

    private static Clash clash(ClashKind kind, String id, ClassDate mine, ClassDate other) {
        return new Clash(kind, new Named(id, null), mine.date(), mine.start().toString(),
                mine.end() == null ? null : mine.end().toString(), other.sessionId(), other.scheduleId(), other.title(),
                other.start().toString(), other.end() == null ? null : other.end().toString());
    }

    private List<Clash> withNames(List<Clash> clashes) {
        if (clashes.isEmpty()) {
            return clashes;
        }
        Map<String, String> names = new LinkedHashMap<>();
        repository.findVenuesByIds(ids(clashes, ClashKind.ROOM)).values().forEach(v -> names.put(v.id(), v.name()));
        repository.findBatchNames(ids(clashes, ClashKind.BATCH)).values().forEach(b -> names.put(b.id(), b.name()));
        instructorService.toInstructorDetails(ids(clashes, ClashKind.TEACHER))
                .forEach(t -> names.put(t.getUserId(), t.getFullName()));
        return clashes.stream().map(c -> new Clash(c.kind(),
                new Named(c.resource().id(), Objects.requireNonNullElse(names.get(c.resource().id()), "")),
                c.date(), c.startTime(), c.endTime(), c.otherSessionId(), c.otherScheduleId(), c.otherTitle(),
                c.otherStartTime(), c.otherEndTime())).toList();
    }

    private static List<String> ids(List<Clash> clashes, ClashKind kind) {
        return clashes.stream().filter(c -> c.kind() == kind).map(c -> c.resource().id()).distinct().toList();
    }
}
