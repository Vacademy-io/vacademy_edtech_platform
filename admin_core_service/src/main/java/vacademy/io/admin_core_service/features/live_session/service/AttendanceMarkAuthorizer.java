package vacademy.io.admin_core_service.features.live_session.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.live_session.dto.MarkAttendanceRequestDTO;
import vacademy.io.admin_core_service.features.live_session.provider.security.LiveSessionJoinAuthorizer;
import vacademy.io.admin_core_service.features.live_session.provider.support.ScheduleConflicts;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository.MarkContext;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * Decides whose attendance a "mark me present" request may record.
 *
 * <p>A signed-in person marks only themselves; a guest only the registration they hold for that
 * class; and both only around the time of the class. Staff mark other people through
 * {@code /admin-mark-attendance}, which has its own check.
 *
 * <p>A refusal never keeps anyone out of a class: the learner app opens it whether or not the mark
 * was accepted.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AttendanceMarkAuthorizer {

    static final String USER = "USER";
    static final String EXTERNAL_USER = "EXTERNAL_USER";

    /** Early waiting rooms and classes that overrun. */
    private static final Duration SLACK = Duration.ofHours(12);
    /** Wider when the class has no usable time zone and its clock time may be off by half a day. */
    private static final Duration SLACK_UNKNOWN_ZONE = Duration.ofHours(26);

    private final SessionScheduleRepository scheduleRepository;
    private final SessionGuestRegistrationRepository registrationRepository;
    private final LiveSessionJoinAuthorizer joinAuthorizer;

    Clock clock = Clock.systemUTC();

    /** The attendance row a request may write. */
    public record Mark(String sessionId, String scheduleId, String sourceType, String sourceId) {
    }

    /** Who a signed-in caller may mark: themselves, or their guest registration for a public class. */
    public Mark forSignedInUser(MarkAttendanceRequestDTO request, CustomUserDetails user) {
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Please sign in to mark attendance");
        }
        String userId = user.getUserId();
        String requestedId = request.getUserSourceId();
        if (EXTERNAL_USER.equals(request.getUserSourceType()) && StringUtils.hasText(requestedId)
                && !userId.equals(requestedId)) {
            return forGuest(request);
        }
        if (StringUtils.hasText(requestedId) && !userId.equals(requestedId)) {
            throw refused(request, userId, "other_user", "You can only mark your own attendance");
        }

        MarkContext context = context(request, userId);
        boolean allowed = context.getBelongs()
                || "public".equalsIgnoreCase(context.getAccessLevel())
                || joinAuthorizer.isStaffOfInstitute(user, context.getInstituteId());
        if (!allowed) {
            throw refused(request, userId, "not_in_class", "You are not part of this class");
        }
        return new Mark(context.getSessionId(), request.getScheduleId(), USER, userId);
    }

    /** The guest's own registration, which must be for this class. */
    public Mark forGuest(MarkAttendanceRequestDTO request) {
        String registrationId = request.getUserSourceId();
        MarkContext context = context(request, "");
        boolean registered = StringUtils.hasText(registrationId)
                && registrationRepository.findById(registrationId)
                        .filter(r -> context.getSessionId().equals(r.getSessionId()))
                        .isPresent();
        if (!registered) {
            throw refused(request, registrationId, "not_registered", "This registration is not for this class");
        }
        return new Mark(context.getSessionId(), request.getScheduleId(), EXTERNAL_USER, registrationId);
    }

    private MarkContext context(MarkAttendanceRequestDTO request, String userId) {
        MarkContext context = StringUtils.hasText(request.getScheduleId())
                ? scheduleRepository.findMarkContext(request.getScheduleId(), userId).orElse(null)
                : null;
        if (context == null || !context.getSessionId().equals(request.getSessionId())) {
            throw refused(request, userId, "wrong_class", HttpStatus.NOT_FOUND, "Class not found");
        }
        if ("IN_PERSON".equals(context.getDeliveryMode())) {
            throw refused(request, userId, "in_person", "The teacher marks attendance for this class");
        }
        if (!isAroundClassTime(context)) {
            throw refused(request, userId, "wrong_time", "Attendance for this class is closed");
        }
        return context;
    }

    private boolean isAroundClassTime(MarkContext context) {
        if (context.getMeetingDate() == null || context.getStartTime() == null) {
            return true;
        }
        ZoneId zone = null;
        try {
            zone = StringUtils.hasText(context.getTimezone()) ? ZoneId.of(context.getTimezone().trim()) : null;
        } catch (Exception e) {
            log.debug("Unusable class time zone '{}'", context.getTimezone());
        }
        Duration slack = zone == null ? SLACK_UNKNOWN_ZONE : SLACK;
        if (zone == null) {
            zone = ScheduleConflicts.DEFAULT_ZONE;
        }
        LocalTime startTime = LocalTime.parse(context.getStartTime());
        LocalDateTime start = LocalDate.parse(context.getMeetingDate()).atTime(startTime);
        LocalDateTime end = start;
        if (context.getEndTime() != null) {
            LocalTime endTime = LocalTime.parse(context.getEndTime());
            end = start.toLocalDate().atTime(endTime);
            if (endTime.isBefore(startTime)) {
                end = end.plusDays(1); // runs past midnight, as in ScheduleWindow
            }
        }
        Instant now = clock.instant();
        return !now.isBefore(start.atZone(zone).toInstant().minus(slack))
                && !now.isAfter(end.atZone(zone).toInstant().plus(slack));
    }

    private static VacademyException refused(MarkAttendanceRequestDTO request, String who, String reason,
                                             String message) {
        return refused(request, who, reason, HttpStatus.FORBIDDEN, message);
    }

    private static VacademyException refused(MarkAttendanceRequestDTO request, String who, String reason,
                                             HttpStatus status, String message) {
        log.warn("live.attendance.denied sessionId={} scheduleId={} caller={} reason={}",
                request.getSessionId(), request.getScheduleId(), who, reason);
        return new VacademyException(status, message);
    }
}
