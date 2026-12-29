package vacademy.io.admin_core_service.features.live_session.controller;


import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsGetSessions;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionByIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionDetailsBySessionIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.GroupedSessionsByDateDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerDisplaySettingsFlags;
import vacademy.io.admin_core_service.features.live_session.dto.LearnerPastSessionsResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionListDTO;
import vacademy.io.admin_core_service.features.live_session.dto.SessionSearchRequest;
import vacademy.io.admin_core_service.features.live_session.dto.SessionSearchResponse;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbStoredHostLink;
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

    // Leaves the generic Vacademy Meet host link out for a class that hides students from its host.
    // Optional: without it every stored link is returned, as before.
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private BbbStoredHostLink bbbStoredHostLink;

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
        // Asked before the cached service call: the cache keeps a list by what was asked for, not by who asks.
        ListScope scope = learnerListScope("getSessions.learnerLive", user, userId, batchId);
        if (scope == ListScope.NOTHING) {
            return ResponseEntity.ok(List.of());
        }
        // Checked outside the cached service call so flipping the setting
        // takes effect without waiting out the 2-minute server cache.
        boolean learnerVisibleOnly = attendanceOnlyModeService.hidesLearnerSessions(batchId, instituteId);
        return ResponseEntity.ok(getLiveSessionService.getLiveAndUpcomingSessionsForUserAndBatch(
                scope == ListScope.WITHOUT_BATCH ? null : batchId, userId, instituteId, page, size, startDate, endDate, user, learnerVisibleOnly));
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
        ListScope scope = learnerListScope("getSessions.learnerPast", user, userId, batchId);
        if (scope == ListScope.NOTHING) {
            return ResponseEntity.ok(noPastSessions(page, size));
        }
        // The display settings are those of the batch's institute, then of the learner's
        // enrolment: an institute the request names is used when it is that institute, and
        // otherwise left out, so that the service finds it in that order.
        String institute = instituteId;
        if (StringUtils.hasText(instituteId)
                && !readRule.allows("getSessions.learnerPast.institute", "other_institute", user,
                        () -> readTests.namesInstituteOfBatchOrLearner(user, instituteId, userId, batchId))) {
            institute = null;
        }
        return ResponseEntity.ok(learnerPastSessionService.getPastSessions(
                scope == ListScope.WITHOUT_BATCH ? null : batchId, userId, institute, page, size, startDate, endDate,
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
        GetSessionByIdService.SessionDetailsResponse details = getSessionByIdService.getFullSessionDetails(sessionId);
        withoutHiddenHostLinks(details, sessionId);
        return ResponseEntity.ok(details);
    }

    /** Drops each date's generic Vacademy Meet host link when the class hides students from its host. */
    private void withoutHiddenHostLinks(GetSessionByIdService.SessionDetailsResponse details, String sessionId) {
        if (bbbStoredHostLink == null || details == null || details.getSchedule() == null
                || details.getSchedule().getAddedSchedules() == null) {
            return;
        }
        BbbStoredHostLink.ForSession check = bbbStoredHostLink.forSession(sessionId);
        for (GetSessionByIdResponseDTO.ScheduleItem item : details.getSchedule().getAddedSchedules()) {
            if (item != null) {
                item.setProviderHostUrl(check.visibleOrNull(item.getProviderHostUrl(), item.getLinkType()));
            }
        }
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
        if (details != null && details.getProviderHostUrl() != null) {
            if (!readRule.allows("getSessions.bySchedule.hostLink", "not_staff", user,
                    () -> readTests.staffOf(user, institute))) {
                details = GuestController.withoutHostLink(details);
            } else if (bbbStoredHostLink != null && readTests.staffOf(user, institute)) {
                // Real staff only (allows() also passes everyone while reads are only logged), so
                // learners opening a class add no queries; staffOf reads the token and header only.
                // Reads the date itself: details.linkType is the class's type, and a date can have its own.
                details.setProviderHostUrl(bbbStoredHostLink.visibleOrNullForSchedule(
                        details.getProviderHostUrl(), details.getScheduleId(), null));
            }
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

    /** What a learner list is read for: the request as it is, the person alone, or nothing. */
    private enum ListScope { AS_ASKED, WITHOUT_BATCH, NOTHING }

    /**
     * How far a learner list goes on for this caller; for {@code NOTHING} the route gives its empty
     * answer. The caller asks for their own classes or those of a child linked to them, or is staff
     * of the batch's institute (reason not_own); and when a batch is named, the person asked for
     * holds a live membership in it, or the caller is staff of its institute (reason not_member).
     * Without that membership the batch is left out: the classes the person was added to themselves
     * stay, and with no person named there is nothing left to list. The batch is asked about only
     * for a caller the first part lets through: one line for a request.
     */
    private ListScope learnerListScope(String route, CustomUserDetails user, String userId, String batchId) {
        boolean[] ownChildOrStaff = {true};
        if (!readRule.allows(route, "not_own", user,
                () -> ownChildOrStaff[0] = readTests.ownChildOrBatchStaff(user, userId, batchId))) {
            return ListScope.NOTHING;
        }
        if (!ownChildOrStaff[0]
                || readRule.allows(route, "not_member", user, () -> readTests.inBatchOrBatchStaff(user, userId, batchId))) {
            return ListScope.AS_ASKED;
        }
        return StringUtils.hasText(userId) ? ListScope.WITHOUT_BATCH : ListScope.NOTHING;
    }

    /** The answer of the past list when there is nothing to show: no classes and every display flag off. */
    private static LearnerPastSessionsResponseDTO noPastSessions(int page, Integer size) {
        return LearnerPastSessionsResponseDTO.empty(
                LearnerPastSessionsResponseDTO.DisplayFlagsDTO.from(LearnerDisplaySettingsFlags.allOff()),
                Math.max(page, 0), size == null || size <= 0 ? 20 : size);
    }
}
