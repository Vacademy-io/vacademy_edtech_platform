package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.live_session.dto.BbbAnalyticsCallbackDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSessionInstructor;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.provider.security.LiveSessionJoinAuthorizer;
import vacademy.io.admin_core_service.features.live_session.repository.ClassCheckinEventRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionInstructorRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.meeting.dto.MeetingAttendeeDTO;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Saves when staff joined and left their classes, in {@code class_checkin_event}.
 *
 * <p>Every method is best effort and never throws: this is a record kept on the side, and a problem
 * here must not stop a teacher entering a class or a provider report being processed. Learner
 * attendance ({@code live_session_logs}) is not touched.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ClassCheckinService {

    public static final String PROVIDER_BBB = "BBB";
    public static final String PROVIDER_ZOOM = "ZOOM";
    public static final String PROVIDER_GOOGLE_MEET = "GOOGLE_MEET";

    private static final String STAFF = "STAFF";
    private static final String ONLINE_JOIN = "ONLINE_JOIN";
    private static final String PROVIDER_REPORT = "PROVIDER_REPORT";
    private static final String IN = "IN";
    private static final String OUT = "OUT";

    private final ClassCheckinEventRepository eventRepository;
    private final LiveSessionRepository liveSessionRepository;
    private final LiveSessionInstructorRepository instructorRepository;
    private final LiveSessionJoinAuthorizer joinAuthorizer;
    private final AuthService authService;

    /** Staff pressed start/join. The caller has already established that they are the class's host. */
    public void recordHostJoin(SessionSchedule schedule, String instituteId, String userId, String provider) {
        try {
            insert(schedule, instituteId, userId, ONLINE_JOIN, provider, IN, Instant.now().toString(), null);
        } catch (Exception e) {
            log.warn("[Checkin] Join not saved for scheduleId={}: {}", schedule.getId(), e.getMessage());
        }
    }

    /**
     * As {@link #recordHostJoin}, for a join whose role came from the client: nothing is saved unless
     * the caller really is this class's creator, teacher or institute staff.
     */
    public void recordHostJoinIfStaff(SessionSchedule schedule, CustomUserDetails user, String provider) {
        try {
            LiveSession session = liveSessionRepository.findById(schedule.getSessionId()).orElse(null);
            if (session == null || user == null) {
                return;
            }
            if (joinAuthorizer.isHost(user, session) || teacherIds(session).contains(user.getUserId())) {
                recordHostJoin(schedule, session.getInstituteId(), user.getUserId(), provider);
            }
        } catch (Exception e) {
            log.warn("[Checkin] Join not saved for scheduleId={}: {}", schedule.getId(), e.getMessage());
        }
    }

    /** Room join and leave times of staff, from BBB's end-of-class report. */
    public void recordBbbReport(SessionSchedule schedule, BbbAnalyticsCallbackDTO callback) {
        try {
            if (callback.getAttendees() == null || callback.getAttendees().isEmpty()) {
                return;
            }
            LiveSession session = liveSessionRepository.findById(schedule.getSessionId()).orElse(null);
            if (session == null) {
                return;
            }
            // The report's own "moderator" flag is not used: it repeats the role the client asked for.
            Set<String> staff = staffOf(session, schedule);
            // A class reopened after it ended is a new BBB meeting, possibly under the same meeting id.
            String meeting = StringUtils.hasText(callback.getInternalMeetingId())
                    ? callback.getInternalMeetingId() : callback.getMeetingId();
            for (BbbAnalyticsCallbackDTO.Attendee attendee : callback.getAttendees()) {
                if (!staff.contains(attendee.getExtUserId())) {
                    continue;
                }
                saveReported(schedule, session, attendee.getExtUserId(), PROVIDER_BBB, meeting, IN, times(attendee.getJoins()));
                saveReported(schedule, session, attendee.getExtUserId(), PROVIDER_BBB, meeting, OUT, times(attendee.getLeaves()));
            }
        } catch (Exception e) {
            log.warn("[Checkin] BBB report times not saved for scheduleId={}: {}", schedule.getId(), e.getMessage());
        }
    }

    /**
     * Room join and leave times of staff, from Zoom's participant report. Zoom knows people by email
     * only, so someone in the meeting under another email (a shared Zoom account) is not matched.
     */
    public void recordZoomReport(SessionSchedule schedule, List<MeetingAttendeeDTO> attendees) {
        try {
            if (attendees == null || attendees.stream().noneMatch(a -> StringUtils.hasText(a.getEmail()))) {
                return;
            }
            LiveSession session = liveSessionRepository.findById(schedule.getSessionId()).orElse(null);
            if (session == null) {
                return;
            }
            Map<String, String> staffByEmail = new HashMap<>();
            for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(staffOf(session, schedule)))) {
                if (StringUtils.hasText(u.getEmail())) {
                    staffByEmail.put(u.getEmail().trim().toLowerCase(), u.getId());
                }
            }
            for (MeetingAttendeeDTO a : attendees) {
                String userId = a.getEmail() == null ? null : staffByEmail.get(a.getEmail().trim().toLowerCase());
                if (userId == null) {
                    continue;
                }
                String meeting = schedule.getProviderMeetingId();
                saveReported(schedule, session, userId, PROVIDER_ZOOM, meeting, IN, single(a.getJoinTime()));
                saveReported(schedule, session, userId, PROVIDER_ZOOM, meeting, OUT, single(a.getLeaveTime()));
            }
        } catch (Exception e) {
            log.warn("[Checkin] Zoom report times not saved for scheduleId={}: {}", schedule.getId(), e.getMessage());
        }
    }

    private void saveReported(SessionSchedule schedule, LiveSession session, String userId, String provider,
                              String meeting, String direction, List<String> times) {
        for (String time : times) {
            try {
                String at = OffsetDateTime.parse(time).toInstant().toString();
                insert(schedule, session.getInstituteId(), userId, PROVIDER_REPORT, provider, direction, at,
                        String.join("|", schedule.getId(), String.valueOf(meeting), userId, direction, at));
            } catch (Exception e) {
                log.warn("[Checkin] Skipped a {} time '{}' for scheduleId={}: {}",
                        provider, time, schedule.getId(), e.getMessage());
            }
        }
    }

    private void insert(SessionSchedule schedule, String instituteId, String userId, String source,
                        String provider, String direction, String occurredAt, String externalId) {
        if (!StringUtils.hasText(instituteId) || !StringUtils.hasText(userId)) {
            return;
        }
        eventRepository.insertIfNew(UUID.randomUUID().toString(), instituteId, userId, STAFF, source, provider,
                direction, occurredAt, externalId, schedule.getSessionId(), schedule.getId());
    }

    /** The class's teachers, plus any staff member who pressed start/join for this date. */
    private Set<String> staffOf(LiveSession session, SessionSchedule schedule) {
        Set<String> ids = teacherIds(session);
        ids.addAll(eventRepository.findStaffUserIdsBySchedule(schedule.getId()));
        return ids;
    }

    /** No teacher row means the creator teaches it, the rule {@link LiveSessionInstructorService} sets. */
    private Set<String> teacherIds(LiveSession session) {
        Set<String> ids = new HashSet<>();
        for (LiveSessionInstructor row : instructorRepository.findBySessionIdAndStatus(session.getId(), "ACTIVE")) {
            ids.add(row.getUserId());
        }
        if (ids.isEmpty() && session.getCreatedByUserId() != null) {
            ids.add(session.getCreatedByUserId());
        }
        return ids;
    }

    private static List<String> times(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            array.forEach(node -> out.add(node.asText()));
        }
        return out;
    }

    private static List<String> single(String time) {
        return StringUtils.hasText(time) ? List.of(time) : List.of();
    }
}
