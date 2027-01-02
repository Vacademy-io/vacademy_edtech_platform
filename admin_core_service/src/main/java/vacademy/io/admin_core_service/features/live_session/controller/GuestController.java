package vacademy.io.admin_core_service.features.live_session.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionDetailsBySessionIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.MarkAttendanceRequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionGuestRegistration;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.util.SharedClassRoom;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbAiClassTokenService;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.service.GetSessionByIdService;
import vacademy.io.admin_core_service.features.live_session.service.LIveSessionAttendanceService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;


@RestController
@RequestMapping("/admin-core-service/live-session/guest")
@RequiredArgsConstructor
@Slf4j
public class GuestController {

    @Autowired
    private GetSessionByIdService getSessionByIdService;

    @Autowired
    private LIveSessionAttendanceService lIveSessionAttendanceService;

    @Autowired
    private BbbMeetingManager bbbMeetingManager;

    @Autowired
    private BbbAiClassTokenService aiClassTokenService;

    @Autowired
    private SessionScheduleRepository scheduleRepository;

    @Autowired
    private LiveSessionLogsRepository liveSessionLogsRepository;

    @Autowired
    private SessionGuestRegistrationRepository guestRegistrationRepository;

    @Autowired
    private LiveSessionRepository liveSessionRepository;

    @Autowired
    private vacademy.io.admin_core_service.features.institute.repository.InstituteRepository instituteRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private vacademy.io.admin_core_service.core.security.OpenRouteGuard openRouteGuard;

    @Autowired
    private vacademy.io.admin_core_service.features.live_session.service.LiveSessionPaymentService liveSessionPaymentService;

    @Autowired
    private vacademy.io.admin_core_service.core.security.ReadRule readRule;

    @Autowired
    private vacademy.io.admin_core_service.core.security.ReadTestsB2 readTests;

    /**
     * Open schedule → session resolution. Lets a guest page that only knows the
     * scheduleId (embed / waiting-room deep links) find the parent session so it
     * can bounce an unidentified visitor to the public registration page — the
     * place that recovers identity (email/phone + OTP) — instead of dead-ending
     * on the paid-access 403. Returns only the id, no gated details.
     */
    @GetMapping("/session-id-by-schedule-id")
    ResponseEntity<Map<String, String>> getSessionIdByScheduleId(
            @RequestParam("scheduleId") String scheduleId) {
        SessionSchedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new VacademyException("Schedule not found: " + scheduleId));
        return ResponseEntity.ok(Map.of("sessionId", schedule.getSessionId()));
    }

    @GetMapping("/get-session-by-schedule-id")
    ResponseEntity<GetSessionDetailsBySessionIdResponseDTO> getSessionByScheduleIdForGuestUser(
            @RequestParam("scheduleId") String scheduleId,
            @RequestParam(value = "registrationId", required = false) String registrationId) {
        SessionSchedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new VacademyException("Schedule not found: " + scheduleId));
        ensurePaidAccess(schedule.getSessionId(), registrationId);
        ensureGuestsAllowed(GUEST_SESSION_ROUTE, schedule.getSessionId());
        return ResponseEntity.ok(withoutHostLink(getSessionByIdService.getSessionByScheduleIdForGuestUser(scheduleId)));
    }

    static final String GUEST_SESSION_ROUTE = "/live-session/guest/get-session-by-schedule-id";
    static final String GUEST_BBB_JOIN_ROUTE = "/live-session/guest/bbb-join";

    /**
     * The provider host URL is the organiser's start link (Zoom start_url, BBB moderator join,
     * Zoho start link). The guest page reads it only for Zoho classes, where it is the embed
     * source, so it is dropped for every other kind of class.
     */
    static GetSessionDetailsBySessionIdResponseDTO withoutHostLink(GetSessionDetailsBySessionIdResponseDTO details) {
        if (details == null) {
            return null;
        }
        String linkType = details.getLinkType() == null ? "" : details.getLinkType().trim().toLowerCase(java.util.Locale.ROOT);
        if (!linkType.startsWith("zoho")) {
            details.setProviderHostUrl(null);
        }
        return details;
    }

    /**
     * Guests (no sign-in) may open only classes the institute made public
     * (live_session.access_level = public). Staged by security.open-routes.mode. A signed-in
     * caller who belongs to the class's institute is not checked here; any other signed-in caller
     * is checked like a guest when security.reads.mode is enforce.
     */
    private void ensureGuestsAllowed(String route, String sessionId) {
        if (openRouteGuard == null || sessionId == null) {
            return;
        }
        vacademy.io.common.auth.model.CustomUserDetails signedIn = openRouteGuard.signedInUser();
        if (signedIn != null && opensWithoutTheGuestTest(route, signedIn, sessionId)) {
            return;
        }
        LiveSession session;
        try {
            session = liveSessionRepository.findById(sessionId).orElse(null);
        } catch (Exception e) {
            log.warn("[Guest] Session lookup failed for {}: {}", sessionId, e.getMessage());
            return;
        }
        if (session == null) {
            return;
        }
        if (!isPublic(session)) {
            openRouteGuard.refuseOrLog(route, "session_not_public", session.getInstituteId());
        }
    }

    @PostMapping("/mark-attendance")
    public ResponseEntity<String> markAttendanceForGuest(@RequestBody MarkAttendanceRequestDTO request ) {
        lIveSessionAttendanceService.markAttendanceForGuest(request);
        return ResponseEntity.ok("Attendance marked successfully.");
    }

    /**
     * GET /admin-core-service/live-session/guest/bbb-join
     * ?scheduleId=xxx&registrationId=yyy[&guestName=John]
     *
     * Public (no auth) BBB join for guest/public sessions.
     * The moderator (admin) must have started the meeting first.
     * Returns a personalized BBB join URL for the guest viewer.
     *
     * A registered guest joins under the name they typed on the registration
     * form, with the registration id as BBB userID — so the analytics callback
     * and the guest attendance report both land on one EXTERNAL_USER row.
     * guestName is only the fallback for a visitor with no registration.
     */
    @GetMapping("/bbb-join")
    public ResponseEntity<Map<String, String>> guestBbbJoin(
            @RequestParam String scheduleId,
            @RequestParam(defaultValue = "Guest") String guestName,
            @RequestParam(value = "registrationId", required = false) String registrationId) {

        SessionSchedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new VacademyException("Schedule not found: " + scheduleId));
        ensurePaidAccess(schedule.getSessionId(), registrationId);
        ensureGuestsAllowed(GUEST_BBB_JOIN_ROUTE, schedule.getSessionId());

        // A date moved into another class's slot can use that class's meeting room; the guest's
        // attendance stays on this date. Without such a link `room` is `schedule` itself.
        SessionSchedule room = SharedClassRoom.roomOf(schedule, scheduleRepository, liveSessionRepository);
        String providerMeetingId = room.getProviderMeetingId();

        // Guest cannot create meetings — moderator (admin) must start the meeting first
        if (providerMeetingId == null || providerMeetingId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Meeting has not started yet. Please wait for the host to start the class."));
        }

        // Check if meeting is running — guests can only join running meetings. Ask the server the
        // class was created on, as the signed-in join does: the platform-level config holds its own
        // copy of the BBB secret, and a stale copy makes every running class look ended.
        String bbbServerId = room.getBbbServerId();
        boolean isRunning = bbbMeetingManager.isMeetingRunning(providerMeetingId, null, bbbServerId);
        if (!isRunning) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Meeting has not started yet or has ended",
                    "meetingId", providerMeetingId));
        }

        Optional<SessionGuestRegistration> registration =
                findRegistration(schedule.getSessionId(), registrationId);
        String displayName = registration
                .flatMap(reg -> registrantName(reg.getId()))
                .orElse(guestName);
        // Unregistered visitor: anonymous one-off identity, as before.
        String userSourceType = registration.isPresent() ? "EXTERNAL_USER" : "GUEST";
        String guestId = registration.map(SessionGuestRegistration::getId)
                .orElseGet(() -> "guest-" + UUID.randomUUID().toString().substring(0, 8));

        Map<String, Object> bbbConfig = guestBbbConfig(room.getSessionId());
        boolean hideWhiteboard = Boolean.TRUE.equals(bbbConfig.get("hide_whiteboard_on_join"));
        Map<String, String> aiClass = aiClassParams(bbbConfig, room, schedule, guestId, displayName);
        String joinUrl = aiClass.isEmpty()
                ? bbbMeetingManager.buildJoinUrlForUser(
                        providerMeetingId, displayName, guestId, "VIEWER", null, bbbServerId, null, null, hideWhiteboard)
                : bbbMeetingManager.buildJoinUrlForUser(
                        providerMeetingId, displayName, guestId, "VIEWER", null, bbbServerId, null, null, hideWhiteboard,
                        null, true, null, aiClass);

        markGuestBbbAttendance(schedule.getSessionId(), scheduleId, userSourceType, guestId,
                displayName, providerMeetingId);

        return ResponseEntity.ok(Map.of(
                "joinUrl", joinUrl,
                "meetingId", providerMeetingId));
    }

    /**
     * What a visitor's join link carries for the AI teacher in this meeting: they are in her class like any
     * learner, never as its staff, and marked as somebody nobody checked. The registration id is given to
     * whoever knows the email or phone number it was made with, so it must not open what is private in it.
     */
    private Map<String, String> aiClassParams(Map<String, Object> bbbConfig, SessionSchedule room, SessionSchedule opened,
            String guestId, String displayName) {
        if (BbbAiClassTokenService.modeOf(bbbConfig) == null) {
            return Map.of();
        }
        try {
            String instituteId = liveSessionRepository.findById(room.getSessionId()).map(LiveSession::getInstituteId).orElse(null);
            if (instituteId == null) {
                return Map.of();
            }
            Map<String, Object> own = room.getSessionId().equals(opened.getSessionId()) ? bbbConfig
                    : guestBbbConfig(opened.getSessionId());
            String setting = instituteRepository.findById(instituteId)
                    .map(vacademy.io.common.institute.entity.Institute::getSetting).orElse(null);
            return aiClassTokenService.joinParams(bbbConfig, room.getId(), instituteId,
                    new BbbAiClassTokenService.Joiner(guestId, displayName, false, true),
                    BbbAiClassTokenService.namesKeptFrom(bbbConfig, own, setting));
        } catch (Exception e) {
            // The class goes on without the AI rather than nobody getting in.
            log.warn("[BBB Guest] AI class link not made for scheduleId={}: {}", room.getId(), e.getMessage());
            return Map.of();
        }
    }

    /**
     * Paid-session gate for the open guest endpoints: when the session carries a
     * fee, the caller must present the registration id it received on
     * register-and-pay, and that registration must be PAID. Free sessions are
     * unaffected (registrationId stays optional for backward compatibility).
     */
    private void ensurePaidAccess(String sessionId, String registrationId) {
        if (!liveSessionPaymentService.isRegistrationCleared(sessionId, registrationId)) {
            throw new VacademyException(org.springframework.http.HttpStatus.FORBIDDEN,
                    "This session requires payment. Please complete your payment to join");
        }
    }

    /**
     * The registration behind registrationId, only if it belongs to this session.
     * Fail-soft: a lookup error degrades to the anonymous identity rather than
     * blocking the join — the meeting is running and the learner is waiting.
     */
    private Optional<SessionGuestRegistration> findRegistration(String sessionId, String registrationId) {
        if (registrationId == null || registrationId.isBlank()) {
            return Optional.empty();
        }
        try {
            return guestRegistrationRepository.findById(registrationId)
                    .filter(reg -> sessionId.equals(reg.getSessionId()));
        } catch (Exception e) {
            log.warn("[BBB Guest] Registration lookup failed for {}: {}", registrationId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * The session's bbb_config; empty when missing or unreadable (whiteboard open, no AI),
     * as before those options existed.
     */
    private Map<String, Object> guestBbbConfig(String sessionId) {
        if (sessionId == null) {
            return Map.of();
        }
        try {
            String json = liveSessionRepository.findById(sessionId)
                    .map(LiveSession::getBbbConfigJson)
                    .orElse(null);
            if (json == null || json.isBlank()) {
                return Map.of();
            }
            Map<String, Object> cfg = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
            return cfg != null ? cfg : Map.of();
        } catch (Exception e) {
            log.warn("[BBB] Failed to read bbb config for guest join, session {}: {}", sessionId, e.getMessage());
            return Map.of();
        }
    }

    /** Trimmed registration-form name, empty when absent/blank or if the lookup fails. */
    private Optional<String> registrantName(String registrationId) {
        try {
            Optional<String> name = guestRegistrationRepository.findRegistrantNameByRegistrationId(registrationId)
                    .map(String::trim)
                    .filter(n -> !n.isEmpty());
            if (name.isEmpty()) {
                return name;
            }
            // Forms that ask for first and last name separately: "First Last" (never doubled
            // when the name field already holds the whole name).
            Optional<String> last = guestRegistrationRepository.findRegistrantLastNameByRegistrationId(registrationId)
                    .map(String::trim)
                    .filter(n -> !n.isEmpty());
            return last.isEmpty() ? name : Optional.of(
                    vacademy.io.admin_core_service.features.name_split.NameParts.composeOnce(name.get(), last.get()));
        } catch (Exception e) {
            log.warn("[BBB Guest] Name lookup failed for registration {}: {}", registrationId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Upsert rather than save: a registered guest may already hold an
     * EXTERNAL_USER row for this schedule from the waiting-room mark, and the
     * V415 unique index would reject a second insert for the same source id.
     */
    private void markGuestBbbAttendance(String sessionId, String scheduleId, String userSourceType,
                                         String guestId, String guestName, String providerMeetingId) {
        try {
            liveSessionLogsRepository.upsertBbbJoinAttendance(
                    UUID.randomUUID().toString(),
                    sessionId,
                    scheduleId,
                    userSourceType,
                    guestId,
                    guestName + " | role=VIEWER | guest=true",
                    java.time.Instant.now().toString(),
                    providerMeetingId);
        } catch (Exception e) {
            log.warn("[BBB Guest] Failed to mark attendance: {}", e.getMessage());
        }
    }

    private static boolean isPublic(LiveSession session) {
        return "public".equalsIgnoreCase(session.getAccessLevel() == null ? "" : session.getAccessLevel().trim());
    }

    /**
     * Whether a signed-in caller opens the class without the test for guests: a learner or staff
     * member of the class's institute, or a platform super admin. A public class and a class that
     * is not on record pass too, as a guest opens those. One read of the class by its id.
     */
    private boolean opensWithoutTheGuestTest(String route, vacademy.io.common.auth.model.CustomUserDetails signedIn,
                                             String sessionId) {
        String read = GUEST_BBB_JOIN_ROUTE.equals(route) ? "liveSession.guestBbbJoin" : "liveSession.guestSession";
        return readRule.allows(read, "not_member", signedIn, () -> {
            LiveSession session = liveSessionRepository.findById(sessionId).orElse(null);
            return session == null || isPublic(session)
                    || readTests.isMemberOfInstitute(signedIn, session.getInstituteId());
        });
    }
}
