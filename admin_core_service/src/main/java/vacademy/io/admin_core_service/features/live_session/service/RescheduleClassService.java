package vacademy.io.admin_core_service.features.live_session.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

        String oldDateText = oldDate.toString();
        String oldStartText = oldStart.toString();
        LocalDate previousOriginalDate = schedule.getOriginalMeetingDate() != null
                ? toLocalDate(schedule.getOriginalMeetingDate()) : null;

        if (previousOriginalDate == null) {
            schedule.setOriginalMeetingDate(java.sql.Date.valueOf(oldDate));
            schedule.setOriginalStartTime(Time.valueOf(oldStart));
        }
        schedule.setMeetingDate(java.sql.Date.valueOf(newDate));
        schedule.setStartTime(Time.valueOf(newStart));
        schedule.setLastEntryTime(Time.valueOf(newEnd));
        schedule.setRecurrenceKey(newDate.getDayOfWeek().name().toLowerCase());
        schedule.setRescheduledAt(new Date());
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
