package vacademy.io.admin_core_service.features.call_intelligence.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.call_intelligence.core.CallIntelligenceEnqueueService;
import vacademy.io.admin_core_service.features.call_intelligence.core.CallIntelligenceQueryService;
import vacademy.io.admin_core_service.features.call_intelligence.dto.CallIntelligenceAnalyticsDto;
import vacademy.io.admin_core_service.features.call_intelligence.dto.CallIntelligenceCoachingDto;
import vacademy.io.admin_core_service.features.call_intelligence.dto.CallIntelligenceDto;
import vacademy.io.admin_core_service.features.call_intelligence.dto.CallTranscriptDto;
import vacademy.io.admin_core_service.features.telephony.core.CallCentreScope;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/**
 * Read APIs for Call Intelligence: per-call detail, per-lead history, and the
 * per-counsellor / per-team roll-ups behind the dashboards. Team scope is derived
 * from the acting user's reporting line, so a sales head only sees their own team.
 *
 * <p>Access (2026-12-03; before this only the token was checked, so anyone signed in
 * with a call id could read its transcript): per-call routes need staff of the
 * call's institute; the lead route returns only the caller's institute's rows;
 * team routes need staff of the named institute; a counsellor's analytics are
 * open to themselves and to staff whose team view includes them. Platform super
 * admins pass everywhere. The institute is the {@code clientId} header every
 * dashboard request carries.
 */
@RestController
@RequestMapping("/admin-core-service/call-intelligence")
@RequiredArgsConstructor
public class CallIntelligenceController {

    private final CallIntelligenceQueryService queryService;
    private final CallIntelligenceEnqueueService enqueueService;
    private final InstituteAccessValidator access;
    private final CallCentreScope callCentreScope;

    /** Staff of the call's institute, and of its centre when they are limited to centres; 404 when unknown. */
    private void requireStaffOfCall(String callLogId, CustomUserDetails user) {
        String instituteId = queryService.instituteOfCall(callLogId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        callCentreScope.requireCall(instituteId, user.getUserId(), callLogId);
    }

    /** Staff of the caller's current institute, which may see {@code target}. */
    private void requireMayViewCounsellor(String clientId, String target, CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, clientId);
        if (access.isPlatformSuperAdmin(user)) return;
        if (!queryService.mayViewCounsellor(clientId, user.getUserId(), target)) {
            throw new ResponseStatusException(FORBIDDEN);
        }
    }

    /** Intelligence for a single call (by the universal call_log id). */
    @GetMapping("/call/{callLogId}")
    public ResponseEntity<CallIntelligenceDto> getByCall(@PathVariable String callLogId,
                                                         @RequestAttribute("user") CustomUserDetails user) {
        requireStaffOfCall(callLogId, user);
        return queryService.getByCallLogId(callLogId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Full transcript (source language + English) for a single call. */
    @GetMapping("/call/{callLogId}/transcript")
    public ResponseEntity<CallTranscriptDto> getTranscript(@PathVariable String callLogId,
                                                           @RequestAttribute("user") CustomUserDetails user) {
        requireStaffOfCall(callLogId, user);
        return queryService.getTranscript(callLogId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * On-demand (re)analysis for a call: queues it for transcription + analysis now,
     * bypassing the source/min-duration gates (the user asked for this specific call).
     * Used by the panel's "Analyze" / "Re-analyze" action for old or failed calls.
     */
    @PostMapping("/call/{callLogId}/analyze")
    public ResponseEntity<Map<String, String>> analyze(@PathVariable String callLogId,
                                                       @RequestAttribute("user") CustomUserDetails user) {
        requireStaffOfCall(callLogId, user);
        String result = enqueueService.triggerManual(callLogId);
        return switch (result) {
            case "QUEUED" -> ResponseEntity.ok(Map.of("status", "QUEUED"));
            case "NOT_FOUND" -> ResponseEntity.notFound().build();
            // 409: a recording is required, or the feature is off for this institute.
            default -> ResponseEntity.status(409).body(Map.of("status", result));
        };
    }

    /** All analyzed calls for a lead (one lead, possibly many counsellors/attempts). */
    @GetMapping("/lead/{responseId}")
    public ResponseEntity<List<CallIntelligenceDto>> getByLead(
            @PathVariable String responseId,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, clientId);
        List<CallIntelligenceDto> calls = queryService.getByResponseId(responseId, clientId);
        Set<String> hidden = callCentreScope.hidden(clientId, user.getUserId(),
                calls.stream().map(CallIntelligenceDto::getCallLogId).filter(Objects::nonNull).toList());
        return ResponseEntity.ok(calls.stream().filter(c -> !hidden.contains(c.getCallLogId())).toList());
    }

    /** Roll-up for one counsellor over a date window (defaults to last 30 days). */
    @GetMapping("/analytics/counsellor")
    public ResponseEntity<CallIntelligenceAnalyticsDto> counsellorAnalytics(
            @RequestParam(value = "counsellorUserId", required = false) String counsellorUserId,
            @RequestParam(value = "from", required = false) Long fromMillis,
            @RequestParam(value = "to", required = false) Long toMillis,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestAttribute("user") CustomUserDetails user) {
        // Default to the acting user when no counsellor is specified ("my calls").
        String target = (counsellorUserId != null && !counsellorUserId.isBlank())
                ? counsellorUserId : (user == null ? null : user.getUserId());
        requireMayViewCounsellor(clientId, target, user);
        return ResponseEntity.ok(queryService.counsellorAnalytics(target, fromMillis, toMillis));
    }

    /**
     * Coaching insights for one counsellor — what they can improve, aggregated from
     * their calls' transcript analysis (weakest rubric qualities, recurring coaching
     * tips, common objections) plus recent calls to drill into. Defaults to the
     * acting user when no counsellor is given.
     */
    @GetMapping("/analytics/counsellor/coaching")
    public ResponseEntity<CallIntelligenceCoachingDto> counsellorCoaching(
            @RequestParam(value = "counsellorUserId", required = false) String counsellorUserId,
            @RequestParam(value = "from", required = false) Long fromMillis,
            @RequestParam(value = "to", required = false) Long toMillis,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestAttribute("user") CustomUserDetails user) {
        String target = (counsellorUserId != null && !counsellorUserId.isBlank())
                ? counsellorUserId : (user == null ? null : user.getUserId());
        requireMayViewCounsellor(clientId, target, user);
        return ResponseEntity.ok(queryService.coachingInsights(target, fromMillis, toMillis));
    }

    /**
     * Whole-team coaching — the same transcript-derived coaching insights (weakest
     * skills, recurring tips, common objections) aggregated across the acting user's
     * entire reporting line. Powers the team-coaching block on the Call Log page.
     */
    @GetMapping("/analytics/team/coaching")
    public ResponseEntity<CallIntelligenceCoachingDto> teamCoaching(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "from", required = false) Long fromMillis,
            @RequestParam(value = "to", required = false) Long toMillis,
            @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        String callerUserId = user == null ? null : user.getUserId();
        return ResponseEntity.ok(
                queryService.teamCoachingInsights(instituteId, callerUserId, fromMillis, toMillis));
    }

    /** Roll-up for the acting user's whole team (sales-head view). */
    @GetMapping("/analytics/team")
    public ResponseEntity<CallIntelligenceAnalyticsDto> teamAnalytics(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "from", required = false) Long fromMillis,
            @RequestParam(value = "to", required = false) Long toMillis,
            @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        String callerUserId = user == null ? null : user.getUserId();
        return ResponseEntity.ok(queryService.teamAnalytics(instituteId, callerUserId, fromMillis, toMillis));
    }
}
