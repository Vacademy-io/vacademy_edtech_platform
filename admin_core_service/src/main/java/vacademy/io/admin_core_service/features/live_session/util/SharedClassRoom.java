package vacademy.io.admin_core_service.features.live_session.util;

import lombok.extern.slf4j.Slf4j;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Date;
import java.util.Optional;

/**
 * A class date moved into the slot of another class can use that class's meeting room (the Move /
 * Reschedule dialog: "use that class's room"). Its learners keep their own class: their card, reminders
 * and attendance stay on this date; only the BBB room is the other class's.
 *
 * <p>Every check falls back to the date's own room, so a link that no longer holds (the other date was
 * cancelled or moved to another time, its class deleted or no longer a Vacademy Meet class) simply turns
 * the date back into a class of its own. Dates without a link (all of them before this existed) are
 * returned as they are, with no lookup at all.
 */
@Slf4j
public final class SharedClassRoom {

    private static final long DEFAULT_MINUTES = 30;

    private SharedClassRoom() {
    }

    /** The date whose meeting room this date uses: the class it was moved into, else its own. */
    public static SessionSchedule roomOf(SessionSchedule schedule, SessionScheduleRepository schedules,
                                         LiveSessionRepository sessions) {
        if (schedule == null || isBlank(schedule.getSharedRoomScheduleId())) {
            return schedule;
        }
        try {
            Optional<SessionSchedule> host = schedules.findById(schedule.getSharedRoomScheduleId());
            if (host.isPresent() && canHost(schedule.getId(), toLocalDate(schedule.getMeetingDate()),
                    toLocalTime(schedule.getStartTime()), toLocalTime(schedule.getLastEntryTime()), host.get(),
                    sessions)) {
                return host.get();
            }
            log.info("[BBB] shared room no longer usable; scheduleId={} sharedRoomScheduleId={}",
                    schedule.getId(), schedule.getSharedRoomScheduleId());
        } catch (Exception e) {
            log.warn("[BBB] shared room lookup failed; scheduleId={}: {}", schedule.getId(), e.getMessage());
        }
        return schedule;
    }

    /**
     * {@code host} can take in the date {@code guestId} at the given slot: another date, not cancelled,
     * not itself in someone else's room, of a live Vacademy Meet class, on the same day and at an
     * overlapping time.
     */
    public static boolean canHost(String guestId, LocalDate date, LocalTime start, LocalTime end,
                                  SessionSchedule host, LiveSessionRepository sessions) {
        if (host == null || host.getId() == null || host.getId().equals(guestId)) {
            return false;
        }
        if ("DELETED".equalsIgnoreCase(host.getStatus()) || !isBlank(host.getSharedRoomScheduleId())) {
            return false;
        }
        LocalDate hostDate = toLocalDate(host.getMeetingDate());
        LocalTime hostStart = toLocalTime(host.getStartTime());
        if (date == null || start == null || hostDate == null || hostStart == null
                || !overlaps(date, start, end, hostDate, hostStart, toLocalTime(host.getLastEntryTime()))) {
            return false;
        }
        LiveSession hostSession = sessions.findById(host.getSessionId()).orElse(null);
        return hostSession != null && "LIVE".equalsIgnoreCase(hostSession.getStatus())
                && isBbb(host.getLinkType(), hostSession.getLinkType());
    }

    /** A Vacademy Meet (BBB) class: the date's own link type, else its class's. */
    public static boolean isBbb(String scheduleLinkType, String sessionLinkType) {
        String type = isBlank(scheduleLinkType) ? sessionLinkType : scheduleLinkType;
        return type != null && ("bbb".equalsIgnoreCase(type.trim()) || "bbb_meeting".equalsIgnoreCase(type.trim()));
    }

    static boolean overlaps(LocalDate dateA, LocalTime startA, LocalTime endA,
                            LocalDate dateB, LocalTime startB, LocalTime endB) {
        LocalDateTime fromA = dateA.atTime(startA);
        LocalDateTime fromB = dateB.atTime(startB);
        return fromA.isBefore(until(dateB, startB, endB)) && fromB.isBefore(until(dateA, startA, endA));
    }

    /** No end counts as half an hour; an end before the start is the next day. */
    private static LocalDateTime until(LocalDate date, LocalTime start, LocalTime end) {
        if (end == null || end.equals(start)) {
            return date.atTime(start).plusMinutes(DEFAULT_MINUTES);
        }
        return date.plusDays(end.isBefore(start) ? 1 : 0).atTime(end);
    }

    private static LocalDate toLocalDate(Date date) {
        if (date == null) {
            return null;
        }
        if (date instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        return date.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate();
    }

    private static LocalTime toLocalTime(java.sql.Time time) {
        return time == null ? null : time.toLocalTime();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
