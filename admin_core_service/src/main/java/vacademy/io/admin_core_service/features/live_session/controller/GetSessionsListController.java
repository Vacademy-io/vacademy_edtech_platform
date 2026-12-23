package vacademy.io.admin_core_service.features.live_session.controller;


import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsGetSessions;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionDetailsBySessionIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.GroupedSessionsByDateDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerPastSessionsResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionListDTO;
import vacademy.io.admin_core_service.features.live_session.dto.SessionSearchRequest;
import vacademy.io.admin_core_service.features.live_session.dto.SessionSearchResponse;
import vacademy.io.admin_core_service.features.live_session.service.GetLiveSessionService;
import vacademy.io.admin_core_service.features.live_session.service.GetSessionByIdService;
import vacademy.io.admin_core_service.features.live_session.service.LearnerPastSessionService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionAttendanceOnlyModeService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionVisibilityService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.admin_core_service.config.cache.ClientCacheable;
import vacademy.io.admin_core_service.config.cache.CacheScope;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/get-sessions")
@RequiredArgsConstructor
public class GetSessionsListController {

    private final GetLiveSessionService getLiveSessionService;
    private final GetSessionByIdService getSessionByIdService;
    private final LearnerPastSessionService learnerPastSessionService;
    private final LiveSessionVisibilityService visibilityService;
    private final LiveSessionAttendanceOnlyModeService attendanceOnlyModeService;
    private final vacademy.io.admin_core_service.features.class_start.service.ClassStartService classStartService;
    private final ReadRule readRule;
    private final ReadTestsGetSessions readTests;

    @GetMapping("/live")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE, varyHeaders = {"X-Institute-Id", "X-User-Id"})
    ResponseEntity<List<LiveSessionListDTO>> getLiveSessions(@RequestParam("instituteId") String instituteId , @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("getSessions.live", "not_staff", user, () -> readTests.staffOf(user, instituteId));
        return ResponseEntity.ok( getLiveSessionService.getLiveSession( instituteId , user));
    }

    @GetMapping("/upcoming")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE, varyHeaders = {"X-Institute-Id", "X-User-Id"})
    ResponseEntity<List<GroupedSessionsByDateDTO>> getUpcomingSessions(@RequestParam("instituteId") String instituteId , @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("getSessions.upcoming", "not_staff", user, () -> readTests.staffOf(user, instituteId));
        return ResponseEntity.ok( getLiveSessionService.getUpcomingSession( instituteId , user));
    }
    @GetMapping("/past")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE, varyHeaders = {"X-Institute-Id", "X-User-Id"})
    ResponseEntity<List<GroupedSessionsByDateDTO>> getPreviousSessions(@RequestParam("instituteId") String instituteId , @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("getSessions.past", "not_staff", user, () -> readTests.staffOf(user, instituteId));
        return ResponseEntity.ok( getLiveSessionService.getPreviousSession( instituteId , user));
    }
    @GetMapping("/draft")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE, varyHeaders = {"X-Institute-Id", "X-User-Id"})
    ResponseEntity<List<LiveSessionListDTO>> getDraftedSessions(@RequestParam("instituteId") String instituteId , @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("getSessions.draft", "not_staff", user, () -> readTests.staffOf(user, instituteId));
        return ResponseEntity.ok( getLiveSessionService.getDraftedSession( instituteId , user));
    }

    @GetMapping("/learner/live-and-upcoming")
    @ClientCacheable(maxAgeSeconds = 30, scope = CacheScope.PRIVATE, varyHeaders = {"X-User-Id"})
    ResponseEntity<List<GroupedSessionsByDateDTO>> getLiveAndUpcomingSessions(
            @RequestParam(required = false, name = "batchId") String batchId,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "instituteId", required = false) String instituteId,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false) Integer size,
            @RequestParam(value = "startDate", required = false) String startDate,
            @RequestParam(value = "endDate", required = false) String endDate,
            @RequestAttribute("user") CustomUserDetails user) {
        // Checked outside the cached service call so flipping the setting
        // takes effect without waiting out the 2-minute server cache.
        boolean learnerVisibleOnly = attendanceOnlyModeService.hidesLearnerSessions(batchId, instituteId);
        return ResponseEntity.ok(getLiveSessionService.getLiveAndUpcomingSessionsForUserAndBatch(
                batchId, userId, instituteId, page, size, startDate, endDate, user, learnerVisibleOnly));
    }

    /**
     * Learner "Past Sessions" — see docs/LIVE_CLASS_PAST_SESSIONS_AND_CONTENT_LINKING_PLAN.md
     * section A2. Institute-governed via LIVE_SESSION_SETTING's learnerDisplay
     * flags (enforced server-side in LearnerPastSessionService, not just the
     * FE): the master flag gates the whole query; recordings/attendance/activity
     * are each independently gated and omitted from the response when off.
     * Deliberately NOT @ClientCacheable — recordings land asynchronously and a
     * stale "no recording yet" response is a support headache.
     */
    @GetMapping("/learner/past")
    ResponseEntity<LearnerPastSessionsResponseDTO> getPastSessionsForLearner(
            @RequestParam(required = false, name = "batchId") String batchId,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "instituteId", required = false) String instituteId,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false) Integer size,
            @RequestParam(value = "startDate", required = false) String startDate,
            @RequestParam(value = "endDate", required = false) String endDate,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(learnerPastSessionService.getPastSessions(
                batchId, userId, instituteId, page, size, startDate, endDate,
                user == null ? null : user.getUserId()));
    }

    @GetMapping("/by-user-id")
    @ClientCacheable(maxAgeSeconds = 30, scope = CacheScope.PRIVATE, varyHeaders = {"X-User-Id"})
    ResponseEntity<List<GroupedSessionsByDateDTO>> getLiveAndUpcomingSessionsForUser(@RequestParam("userId") String userId , @RequestAttribute("user") CustomUserDetails user){
        return ResponseEntity.ok(getLiveSessionService.getLiveAndUpcomingSessionsForUser(userId,user));
    }

    @GetMapping("/by-session-id")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE)
    ResponseEntity<GetSessionByIdService.SessionDetailsResponse> getSessionById(@RequestParam("sessionId") String sessionId , @RequestAttribute("user") CustomUserDetails user){
        // The payload of the edit screen, with the organiser's start link of every date: for staff of the class's institute.
        readRule.require("getSessions.bySession", "not_staff", user, () -> readTests.staffOfLiveSession(user, sessionId));
        // Role-based visibility is enforced here too, not just in the lists
        // (V524) -- otherwise anyone holding a session URL could open a session
        // their role was configured not to see.
        visibilityService.assertCanAccessSession(sessionId, user);
        return ResponseEntity.ok(getSessionByIdService.getFullSessionDetails(sessionId));
    }

    @GetMapping("/by-schedule-id")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE)
    ResponseEntity<GetSessionDetailsBySessionIdResponseDTO> getSessionByScheduleId(@RequestParam("scheduleId") String scheduleId , @RequestAttribute("user") CustomUserDetails user){
        // Carries the meeting link, so a class before the learner's first class day is refused here too.
        classStartService.assertStarted(scheduleId, user.getUserId());
        GetSessionDetailsBySessionIdResponseDTO details = getSessionByIdService.getSessionByScheduleId(scheduleId);
        // The institute comes from the class that was read: a member of it gets the class, and
        // only its staff the organiser's start link.
        String institute = details == null ? null : details.getInstituteId();
        readRule.require("getSessions.bySchedule", "not_member", user, () -> readTests.memberOf(user, institute));
        if (details != null && details.getProviderHostUrl() != null
                && !readRule.allows("getSessions.bySchedule.hostLink", "not_staff", user,
                        () -> readTests.staffOf(user, institute))) {
            details = GuestController.withoutHostLink(details);
        }
        return ResponseEntity.ok(details);
    }

    @PostMapping("/search")
    @ClientCacheable(maxAgeSeconds = 30, scope = CacheScope.PRIVATE, varyHeaders = {"X-Institute-Id"})
    ResponseEntity<SessionSearchResponse> searchSessions(
            @Valid @RequestBody SessionSearchRequest request,
            @RequestAttribute("user") CustomUserDetails user) {
        if (Boolean.TRUE.equals(request.getAssignedToMe())) {
            // ANDed with the role visibility scope, so it can only narrow the result.
            request.setInstructorUserIds(List.of(user.getUserId()));
        }
        return ResponseEntity.ok(getLiveSessionService.searchSessions(request, user));
    }
}
