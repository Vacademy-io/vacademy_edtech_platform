package vacademy.io.admin_core_service.features.live_session.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository.ClassDate;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Clash;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassClashService;
import vacademy.io.admin_core_service.features.live_session.dto.RescheduleClashPreviewDTO;
import vacademy.io.admin_core_service.features.live_session.dto.RescheduleClassRequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.ScheduleNotification;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.enums.LiveSessionStatus;
import vacademy.io.admin_core_service.features.live_session.enums.NotificationStatusEnum;
import vacademy.io.admin_core_service.features.live_session.enums.NotificationTypeEnum;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.ScheduleNotificationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.scheduler.LiveSessionNotificationProcessor;
import vacademy.io.admin_core_service.features.live_session.util.SharedClassRoom;
import vacademy.io.admin_core_service.features.live_session.util.TimezoneNormalizer;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Time;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * Moves one date of a recurring class to another date or time without touching the rest of the
 * series. The row keeps its id, its meeting room, its attendance and its recordings; it is marked
 * so that a later edit of the whole series leaves it where the admin put it.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class RescheduleClassService {

    private final SessionScheduleRepository scheduleRepository;
    private final LiveSessionRepository sessionRepository;
    private final ScheduleNotificationRepository scheduleNotificationRepository;
    private final LiveSessionNotificationProcessor notificationProcessor;
    private final LiveSessionVisibilityService visibilityService;
    private final ClassClashService clashService;
    private final ClassTimetableRepository timetableRepository;

    @Transactional
    public SessionSchedule reschedule(RescheduleClassRequestDTO request, CustomUserDetails user) {
        if (request == null || isBlank(request.getScheduleId()) || isBlank(request.getMeetingDate())
                || isBlank(request.getStartTime())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "schedule_id, meeting_date and start_time are required");
        }
        SessionSchedule schedule = scheduleRepository.findById(request.getScheduleId())
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
        if (LiveSessionStatus.DELETED.name().equalsIgnoreCase(schedule.getStatus())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This class has been deleted");
        }
        LiveSession session = sessionRepository.findById(schedule.getSessionId())
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
        visibilityService.assertCanAccessSession(session.getId(), user);

        if (isOneTime(schedule)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "This is a one-time class. Edit it to change its date or time.");
        }

        ZoneId zone = zoneOf(session);
        LocalDate oldDate = toLocalDate(schedule.getMeetingDate());
        LocalTime oldStart = schedule.getStartTime().toLocalTime();
        LocalDateTime now = LocalDateTime.now(zone);
        if (!LocalDateTime.of(oldDate, oldStart).isAfter(now)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This class has already started");
        }

        LocalDate newDate;
        LocalTime newStart;
        try {
            newDate = LocalDate.parse(request.getMeetingDate().trim());
            newStart = LocalTime.parse(request.getStartTime().trim());
        } catch (Exception e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Invalid date or time");
        }
        if (!LocalDateTime.of(newDate, newStart).isAfter(now)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Pick a date and time that has not passed");
        }

        long minutes = request.getDurationMinutes() != null && request.getDurationMinutes() > 0
                ? request.getDurationMinutes()
                : currentLength(schedule);
        LocalTime oldEnd = oldStart.plusMinutes(currentLength(schedule));
        LocalTime newEnd = newStart.plusMinutes(minutes);
        String sharedWith = sharedRoomTarget(request, schedule, session, newDate, newStart, newEnd, user);
        guardClashes(session, schedule, newDate, newStart, newEnd, sharedWith, request.getClashOverrideReason(), user);

        String oldDateText = oldDate.toString();
        String oldStartText = oldStart.toString();
        schedule.setMeetingDate(java.sql.Date.valueOf(newDate));
        schedule.setStartTime(Time.valueOf(newStart));
        schedule.setLastEntryTime(Time.valueOf(newEnd));
        schedule.setRecurrenceKey(newDate.getDayOfWeek().name().toLowerCase());
        schedule.setRescheduledAt(new Date());
        // Set on every move: a date moved without "use that class's room" gets a room of its own again.
        schedule.setSharedRoomScheduleId(sharedWith);
        scheduleRepository.save(schedule);

        long startShift = Duration.between(LocalDateTime.of(oldDate, oldStart), LocalDateTime.of(newDate, newStart))
                .toMinutes();
        long endShift = Duration.between(LocalDateTime.of(oldDate, oldEnd), LocalDateTime.of(newDate, newEnd))
                .toMinutes();
        shiftPendingReminders(schedule.getId(), startShift, endShift);

        if (request.isNotifyLearners()) {
            notificationProcessor.sendOnEditNotification(session.getId(), List.of(schedule), oldDateText,
                    oldStartText);
        }
        log.info("rescheduled scheduleId={} sessionId={} {} {} -> {} {}", schedule.getId(), session.getId(),
                oldDateText, oldStartText, newDate, newStart);
        return schedule;
    }

    /**
     * Brings back one cancelled (deleted) date of a recurring class at a new date and time. The row
     * comes back as it was (id, meeting room, teacher and batches) and is marked as moved, so a later
     * edit of the whole series leaves it where the admin put it.
     *
     * <p>Only a date cancelled on its own can come back: when the whole series was deleted there is
     * no class left to add it to.
     */
    @Transactional
    public SessionSchedule rescheduleCancelled(RescheduleClassRequestDTO request, CustomUserDetails user) {
        if (request == null || isBlank(request.getScheduleId()) || isBlank(request.getMeetingDate())
                || isBlank(request.getStartTime())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "schedule_id, meeting_date and start_time are required");
        }
        SessionSchedule schedule = scheduleRepository.findById(request.getScheduleId())
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
        if (!LiveSessionStatus.DELETED.name().equalsIgnoreCase(schedule.getStatus())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This class is not cancelled");
        }
        LiveSession session = sessionRepository.findById(schedule.getSessionId())
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
        visibilityService.assertCanAccessSession(session.getId(), user);
        if (!LiveSessionStatus.LIVE.name().equalsIgnoreCase(session.getStatus())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "The whole class was deleted, so this date cannot be brought back. Create a new class instead.");
        }

        ZoneId zone = zoneOf(session);
        LocalDateTime now = LocalDateTime.now(zone);
        LocalDate newDate;
        LocalTime newStart;
        try {
            newDate = LocalDate.parse(request.getMeetingDate().trim());
            newStart = LocalTime.parse(request.getStartTime().trim());
        } catch (Exception e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Invalid date or time");
        }
        if (!LocalDateTime.of(newDate, newStart).isAfter(now)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Pick a date and time that has not passed");
        }
        boolean taken = scheduleRepository.findBySessionId(session.getId()).stream()
                .filter(s -> !s.getId().equals(schedule.getId()))
                .filter(s -> !LiveSessionStatus.DELETED.name().equalsIgnoreCase(s.getStatus()))
                .anyMatch(s -> s.getMeetingDate() != null && s.getStartTime() != null
                        && toLocalDate(s.getMeetingDate()).equals(newDate)
                        && s.getStartTime().toLocalTime().equals(newStart));
        if (taken) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This class already runs at that date and time");
        }

        long minutes = request.getDurationMinutes() != null && request.getDurationMinutes() > 0
                ? request.getDurationMinutes()
                : currentLength(schedule);
        LocalDate oldDate = schedule.getMeetingDate() != null ? toLocalDate(schedule.getMeetingDate()) : newDate;
        LocalTime oldStart = schedule.getStartTime() != null ? schedule.getStartTime().toLocalTime() : newStart;
        LocalTime oldEnd = oldStart.plusMinutes(currentLength(schedule));
        LocalTime newEnd = newStart.plusMinutes(minutes);
        String sharedWith = sharedRoomTarget(request, schedule, session, newDate, newStart, newEnd, user);
        guardClashes(session, schedule, newDate, newStart, newEnd, sharedWith, request.getClashOverrideReason(), user);

        String oldDateText = oldDate.toString();
        String oldStartText = oldStart.toString();
        schedule.setMeetingDate(java.sql.Date.valueOf(newDate));
        schedule.setStartTime(Time.valueOf(newStart));
        schedule.setLastEntryTime(Time.valueOf(newEnd));
        schedule.setRecurrenceKey(newDate.getDayOfWeek().name().toLowerCase());
        schedule.setRescheduledAt(new Date());
        // Set on every move: a date moved without "use that class's room" gets a room of its own again.
        schedule.setSharedRoomScheduleId(sharedWith);
        schedule.setStatus(LiveSessionStatus.LIVE.name());
        scheduleRepository.save(schedule);

        long startShift = Duration.between(LocalDateTime.of(oldDate, oldStart), LocalDateTime.of(newDate, newStart))
                .toMinutes();
        long endShift = Duration.between(LocalDateTime.of(oldDate, oldEnd), LocalDateTime.of(newDate, newEnd))
                .toMinutes();
        restoreReminders(schedule.getId(), startShift, endShift, LocalDateTime.now(java.time.ZoneOffset.UTC));

        if (request.isNotifyLearners()) {
            notificationProcessor.sendOnEditNotification(session.getId(), List.of(schedule), oldDateText,
                    oldStartText);
        }
        log.info("rescheduled cancelled scheduleId={} sessionId={} {} {} -> {} {}", schedule.getId(),
                session.getId(), oldDateText, oldStartText, newDate, newStart);
        return schedule;
    }

    /**
     * What moving this date to the asked time would run into: other classes of its teacher or its
     * batches at that time. Nothing is saved; the Move and Reschedule dialogs show it before saving.
     * Works for a cancelled date too.
     */
    @Transactional(readOnly = true)
    public RescheduleClashPreviewDTO previewClashes(RescheduleClassRequestDTO request, CustomUserDetails user) {
        if (request == null || isBlank(request.getScheduleId()) || isBlank(request.getMeetingDate())
                || isBlank(request.getStartTime())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "schedule_id, meeting_date and start_time are required");
        }
        SessionSchedule schedule = scheduleRepository.findById(request.getScheduleId())
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
        LiveSession session = sessionRepository.findById(schedule.getSessionId())
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Class not found"));
        visibilityService.assertCanAccessSession(session.getId(), user);
        LocalDate newDate;
        LocalTime newStart;
        try {
            newDate = LocalDate.parse(request.getMeetingDate().trim());
            newStart = LocalTime.parse(request.getStartTime().trim());
        } catch (Exception e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Invalid date or time");
        }
        long minutes = request.getDurationMinutes() != null && request.getDurationMinutes() > 0
                ? request.getDurationMinutes()
                : currentLength(schedule);
        LocalTime newEnd = newStart.plusMinutes(minutes);
        return timetableRepository.findScheduleForMove(schedule.getId())
                .map(date -> clashService.checkMove(session.getInstituteId(), movedTo(date, newDate, newStart, newEnd)))
                .map(result -> new RescheduleClashPreviewDTO(result.clashes(), result.blocked(),
                        result.clashes().stream().map(Clash::otherScheduleId).filter(Objects::nonNull).distinct()
                                .filter(id -> scheduleRepository.findById(id)
                                        .map(host -> shareProblem(schedule, session, host, newDate, newStart, newEnd) == null)
                                        .orElse(false))
                                .toList()))
                .orElseGet(() -> new RescheduleClashPreviewDTO(List.of(), false, List.of()));
    }

    /**
     * The date whose meeting room this one will use, when the admin chose "use that class's room" for a
     * slot where another class already runs. Null when not asked. Refused when that date cannot take it in.
     */
    private String sharedRoomTarget(RescheduleClassRequestDTO request, SessionSchedule schedule, LiveSession session,
                                    LocalDate newDate, LocalTime newStart, LocalTime newEnd, CustomUserDetails user) {
        if (isBlank(request.getJoinScheduleId())) {
            return null;
        }
        SessionSchedule host = scheduleRepository.findById(request.getJoinScheduleId().trim())
                .orElseThrow(() -> new VacademyException(HttpStatus.BAD_REQUEST, "The other class was not found"));
        String problem = shareProblem(schedule, session, host, newDate, newStart, newEnd);
        if (problem != null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, problem);
        }
        visibilityService.assertCanAccessSession(host.getSessionId(), user);
        return host.getId();
    }

    /** Why {@code host} cannot take in this date at the new slot; null when it can. */
    private String shareProblem(SessionSchedule schedule, LiveSession session, SessionSchedule host,
                                LocalDate newDate, LocalTime newStart, LocalTime newEnd) {
        LiveSession hostSession = sessionRepository.findById(host.getSessionId()).orElse(null);
        if (hostSession == null || !Objects.equals(hostSession.getInstituteId(), session.getInstituteId())) {
            return "The other class was not found";
        }
        if (!SharedClassRoom.isBbb(schedule.getLinkType(), session.getLinkType())) {
            return "Only Vacademy Meet classes can share a room";
        }
        if (scheduleRepository.existsBySharedRoomScheduleIdAndStatusNot(schedule.getId(),
                LiveSessionStatus.DELETED.name())) {
            return "Other class dates already use this class's room. Move them first.";
        }
        if (!SharedClassRoom.canHost(schedule.getId(), newDate, newStart, newEnd, host, sessionRepository)) {
            return "That class cannot share its room at this time";
        }
        return null;
    }

    /**
     * Moving into a slot the institute blocks (Settings: double bookings set to stop the save) needs an
     * admin's reason, as on create and edit. An institute that blocks nothing skips this entirely.
     */
    private void guardClashes(LiveSession session, SessionSchedule schedule, LocalDate newDate, LocalTime newStart,
                              LocalTime newEnd, String sharedWithScheduleId, String overrideReason,
                              CustomUserDetails user) {
        if (!clashService.isEnforced(session.getInstituteId())) {
            return;
        }
        timetableRepository.findScheduleForMove(schedule.getId())
                .map(date -> movedTo(date, newDate, newStart, newEnd))
                .ifPresent(moved -> clashService.enforceMove(session.getInstituteId(), moved, sharedWithScheduleId,
                        overrideReason, user));
    }

    /** The same date with its teachers and batches, at the new date and time. */
    private static ClassDate movedTo(ClassDate date, LocalDate newDate, LocalTime newStart, LocalTime newEnd) {
        return new ClassDate(date.scheduleId(), date.sessionId(), date.instituteId(), date.title(), date.subject(),
                newDate, newStart, newEnd, date.timezone(), date.mode(), date.venueId(), date.teacherIds(),
                date.substituted(), date.placeChanged(), date.batchIds());
    }

    /**
     * Cancelling a date switched its reminders off. They move with the class and come back on when
     * they are still ahead; one whose time has already gone stays off.
     */
    private void restoreReminders(String scheduleId, long startShift, long endShift, LocalDateTime nowUtc) {
        for (ScheduleNotification n : scheduleNotificationRepository.findByScheduleId(scheduleId)) {
            if (n.getTriggerTime() == null || !TIMED_REMINDERS.contains(n.getType())
                    || !NotificationStatusEnum.DISABLED.name().equals(n.getStatus())) {
                continue;
            }
            long shift = NotificationTypeEnum.POST.name().equals(n.getType()) ? endShift : startShift;
            LocalDateTime moved = n.getTriggerTime().plusMinutes(shift);
            if (!moved.isAfter(nowUtc)) {
                continue;
            }
            n.setTriggerTime(moved);
            n.setStatus(NotificationStatusEnum.PENDING.name());
            scheduleNotificationRepository.save(n);
        }
    }

    private static final java.util.Set<String> TIMED_REMINDERS = java.util.Set.of(
            NotificationTypeEnum.BEFORE_LIVE.name(),
            NotificationTypeEnum.ON_LIVE.name(),
            NotificationTypeEnum.POST.name());

    /** Reminders not sent yet move by the same amount as the class. */
    private void shiftPendingReminders(String scheduleId, long startShift, long endShift) {
        if (startShift == 0 && endShift == 0) {
            return;
        }
        for (ScheduleNotification n : scheduleNotificationRepository.findByScheduleId(scheduleId)) {
            if (n.getTriggerTime() == null || !NotificationStatusEnum.PENDING.name().equals(n.getStatus())) {
                continue;
            }
            long shift = NotificationTypeEnum.POST.name().equals(n.getType()) ? endShift : startShift;
            if (shift != 0) {
                n.setTriggerTime(n.getTriggerTime().plusMinutes(shift));
                scheduleNotificationRepository.save(n);
            }
        }
    }

    private static boolean isOneTime(SessionSchedule schedule) {
        String type = schedule.getRecurrenceType();
        return type == null || type.isBlank() || "once".equalsIgnoreCase(type) || "none".equalsIgnoreCase(type);
    }

    private static long currentLength(SessionSchedule schedule) {
        if (schedule.getLastEntryTime() == null || schedule.getStartTime() == null) {
            return 30;
        }
        long m = Duration.between(schedule.getStartTime().toLocalTime(), schedule.getLastEntryTime().toLocalTime())
                .toMinutes();
        return m > 0 ? m : 30;
    }

    private static ZoneId zoneOf(LiveSession session) {
        try {
            return ZoneId.of(TimezoneNormalizer.normalize(session.getTimezone()));
        } catch (Exception e) {
            return ZoneId.of(TimezoneNormalizer.DEFAULT_TIMEZONE);
        }
    }

    private static LocalDate toLocalDate(Date date) {
        if (date instanceof java.sql.Date) {
            return ((java.sql.Date) date).toLocalDate();
        }
        return date.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
