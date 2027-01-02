package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep2RequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Called by the ordinary create/edit flow (step 1 and step 2): validates the place, and refuses clashes
 * the institute blocks. Both calls run before anything is written.
 */
@Service
@RequiredArgsConstructor
public class ClassScheduleGuard {

    private final ClassTimetableRepository repository;
    private final ClassClashService clashService;
    private final ClassVenueService venueService;
    private final SessionScheduleRepository scheduleRepository;

    /** Where a class is held. A null mode is an ordinary online class. */
    public record Place(String mode, String venueId) {
    }

    /** The place this save leaves the class with. Older clients send neither field, which changes nothing. */
    public Place placeAfter(LiveSession session, LiveSessionStep1RequestDTO request) {
        String mode = session.getDeliveryMode();
        if (StringUtils.hasText(request.getDeliveryMode())) {
            DeliveryMode asked = DeliveryMode.of(request.getDeliveryMode());
            if (!asked.name().equalsIgnoreCase(request.getDeliveryMode())) {
                throw ClassVenueService.bad("Unknown class type: " + request.getDeliveryMode());
            }
            mode = asked == DeliveryMode.ONLINE ? null : asked.name();
        }
        if (!DeliveryMode.of(mode).hasRoom()) {
            return new Place(mode, null);
        }
        if (request.getVenueId() == null) {
            return new Place(mode, session.getVenueId());
        }
        if (!StringUtils.hasText(request.getVenueId())) {
            return new Place(mode, null);
        }
        if (!request.getVenueId().equals(session.getVenueId())) {
            venueService.requireOwn(request.getVenueId(), session.getInstituteId() != null
                    ? session.getInstituteId() : request.getInstituteId());
        }
        return new Place(mode, request.getVenueId());
    }

    /** Step 1 of an existing class: its new days and times must not clash. A new class is checked in step 2. */
    public void beforeEdit(LiveSession session, LiveSessionStep1RequestDTO request, Place place,
                           CustomUserDetails user) {
        if (!"LIVE".equalsIgnoreCase(session.getStatus()) || !applies(session)) {
            return;
        }
        List<ClassDate> dates = projectEdit(session, request, place, repository.findBySession(session.getId()),
                repository.findSeriesTeachers(session.getId()), LocalDate.now());
        clashService.enforce(session.getInstituteId(), dates, session.getId(), null,
                request.getClashOverrideReason(), user);
    }

    /** Bookings made by the system or a visitor have their own availability check and nobody to ask for a reason. */
    private boolean applies(LiveSession session) {
        return !StringUtils.hasText(session.getSource()) && !StringUtils.hasText(session.getBookingTypeId())
                && clashService.isEnforced(session.getInstituteId());
    }

    /** Step 2: with the teachers and batches this save leaves the class with. */
    public void beforePublish(LiveSession session, LiveSessionStep2RequestDTO request, List<String> teacherIds,
                              CustomUserDetails user) {
        if (!applies(session)) {
            return;
        }
        // Step 1 may have written in this same transaction (bulk create); plain SQL must see it.
        scheduleRepository.flush();
        LocalDate today = LocalDate.now();
        List<ClassDate> dates = new ArrayList<>();
        for (ClassDate d : repository.findBySession(session.getId())) {
            if (d.date().isBefore(today)) {
                continue;
            }
            Set<String> batches = new LinkedHashSet<>(d.batchIds());
            if (request.getPackageSessionIds() != null) {
                batches.addAll(request.getPackageSessionIds());
            }
            if (request.getDeletedPackageSessionIds() != null) {
                request.getDeletedPackageSessionIds().forEach(batches::remove);
            }
            List<String> teachers = d.teacherIds();
            if (teacherIds != null && !d.substituted()) {
                teachers = !teacherIds.isEmpty() ? teacherIds
                        : session.getCreatedByUserId() == null ? List.of() : List.of(session.getCreatedByUserId());
            }
            dates.add(with(d, d.date(), d.start(), d.end(), teachers, List.copyOf(batches)));
        }
        clashService.enforce(session.getInstituteId(), dates, session.getId(), null,
                request.getClashOverrideReason(), user);
    }

    /**
     * The upcoming dates a step-1 edit leads to, mirroring Step1Service: weekly rows give every such
     * weekday from tomorrow to the end date, a row with an id moves that one date, and a one-time class
     * takes the class's own start time.
     */
    static List<ClassDate> projectEdit(LiveSession session, LiveSessionStep1RequestDTO request, Place place,
                                       List<ClassDate> saved, List<String> seriesTeachers, LocalDate today) {
        Map<String, ClassDate> byId = saved.stream().collect(Collectors.toMap(ClassDate::scheduleId, d -> d));
        List<String> batches = saved.isEmpty() ? List.of() : saved.get(0).batchIds();
        DeliveryMode mode = DeliveryMode.of(place.mode());
        ClassDate series = new ClassDate(null, session.getId(), session.getInstituteId(), session.getTitle(),
                session.getSubject(), null, null, null,
                request.getTimeZone() != null ? request.getTimeZone() : session.getTimezone(), mode, place.venueId(), seriesTeachers, false, false, batches);
        List<ClassDate> result = new ArrayList<>();

        List<LiveSessionStep1RequestDTO.ScheduleDTO> rows = new ArrayList<>();
        if (request.getUpdatedSchedules() != null) {
            rows.addAll(request.getUpdatedSchedules());
        }
        if (request.getAddedSchedules() != null) {
            rows.addAll(request.getAddedSchedules());
        }
        for (LiveSessionStep1RequestDTO.ScheduleDTO row : rows) {
            ClassDate one = row.getId() == null ? null : byId.get(row.getId());
            if (one != null) {
                LocalTime start = row.getStartTime() == null ? one.start() : LocalTime.parse(row.getStartTime());
                result.add(atSeriesPlace(with(one, one.date(), start, end(start, row.getDuration(), one.end()),
                        one.teacherIds(), batches), series));
            } else if (row.getDay() != null && row.getStartTime() != null && request.getStartTime() != null
                    && request.getSessionEndDate() != null) {
                LocalTime start = LocalTime.parse(row.getStartTime());
                LocalDate first = request.getStartTime().toInstant().atZone(ZoneOffset.UTC).toLocalDate();
                first = first.isAfter(today) ? first : today.plusDays(1);
                LocalDate last = LocalDate.parse(request.getSessionEndDate());
                for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
                    if (!d.getDayOfWeek().name().equalsIgnoreCase(row.getDay())) {
                        continue;
                    }
                    LocalDate date = d;
                    ClassDate existing = saved.stream()
                            .filter(s -> s.date().equals(date) && s.start().equals(start)).findFirst().orElse(null);
                    LocalTime end = end(start, row.getDuration(), null);
                    result.add(existing == null ? with(series, date, start, end, seriesTeachers, batches)
                            : atSeriesPlace(with(existing, date, start, end, existing.teacherIds(), batches), series));
                }
            }
        }
        if (rows.isEmpty() && saved.size() == 1 && request.getStartTime() != null) {
            ZonedDateTime start = request.getStartTime().toInstant().atZone(ZoneOffset.UTC);
            LocalTime end = request.getLastEntryTime() == null ? saved.get(0).end()
                    : request.getLastEntryTime().toInstant().atZone(ZoneOffset.UTC).toLocalTime();
            result.add(atSeriesPlace(with(saved.get(0), start.toLocalDate(), start.toLocalTime(), end,
                    saved.get(0).teacherIds(), batches), series));
        }
        return result.stream().filter(d -> !d.date().isBefore(today)).toList();
    }

    /** A date with its own room keeps it; any other follows the series, whose room this edit may change. */
    private static ClassDate atSeriesPlace(ClassDate d, ClassDate series) {
        return d.placeChanged() ? d : new ClassDate(d.scheduleId(), d.sessionId(), d.instituteId(), d.title(),
                d.subject(), d.date(), d.start(), d.end(), series.timezone(), series.mode(), series.venueId(),
                d.teacherIds(), d.substituted(), false, d.batchIds());
    }

    private static LocalTime end(LocalTime start, String minutes, LocalTime fallback) {
        return StringUtils.hasText(minutes) ? start.plusMinutes(Long.parseLong(minutes)) : fallback;
    }

    private static ClassDate with(ClassDate d, LocalDate date, LocalTime start, LocalTime end, List<String> teachers,
                                  List<String> batches) {
        return new ClassDate(d.scheduleId(), d.sessionId(), d.instituteId(), d.title(), d.subject(), date, start, end,
                d.timezone(), d.mode(), d.venueId(), teachers, d.substituted(), d.placeChanged(), batches);
    }
}
