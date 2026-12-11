package vacademy.io.admin_core_service.features.audience.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.audience.dto.reports.CentrePerformanceReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.DispositionReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.FunnelVelocityReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.LossReasonReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.SourcePerformanceReportDTO;
import vacademy.io.admin_core_service.features.audience.service.PipelineReportService;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * lead_status_history-centric report endpoints for the Reports Center (Sources + Funnel tabs).
 * Sibling of {@link LeadReportController} — same base path, same param conventions
 * (fromDate/toDate as yyyy-MM-dd in the INSTITUTE timezone; both optional, defaulting to the
 * last 30 days), same RBAC scoping (via ReportScopeResolver — a counsellor sees only their own
 * numbers, a team head their subtree; an explicit counsellorUserId outside a scoped caller's
 * descendants is rejected with 403 inside the resolver).
 */
@RestController
@RequestMapping("/admin-core-service/v1/reports")
@RequiredArgsConstructor
public class PipelineReportController {

    private final PipelineReportService pipelineReportService;
    /** These reports are for institute staff. */
    private final vacademy.io.admin_core_service.core.security.StaffRouteGuard staffRouteGuard;

    /** Per-source lead quality: volume, connected calls, interest, wins (spend/cpl/roi = Wave 2). */
    @GetMapping("/source-performance")
    public ResponseEntity<SourcePerformanceReportDTO> getSourcePerformance(
            @RequestParam String instituteId,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam(required = false) String teamId,
            @RequestParam(required = false) String counsellorUserId,
            @RequestParam(required = false) String audienceId,
            @RequestParam(name = "sub_org_ids", required = false) java.util.List<String> subOrgIds,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("crmReports.getSourcePerformance", user, instituteId);
        return ResponseEntity.ok(pipelineReportService.getSourcePerformance(
                instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId, subOrgIds,
                user.getUserId()));
    }

    /**
     * Leads, enrolments and conversion rate per centre, each split by source. A lead's centre is
     * its lead list's, else its counsellor's; an enrolment's is the one the student joined.
     */
    @GetMapping("/centre-performance")
    public ResponseEntity<CentrePerformanceReportDTO> getCentrePerformance(
            @RequestParam String instituteId,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam(required = false) String teamId,
            @RequestParam(required = false) String counsellorUserId,
            @RequestParam(required = false) String audienceId,
            @RequestParam(name = "sub_org_ids", required = false) java.util.List<String> subOrgIds,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("crmReports.getCentrePerformance", user, instituteId);
        return ResponseEntity.ok(pipelineReportService.getCentrePerformance(
                instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId, subOrgIds,
                user.getUserId()));
    }

    /**
     * Per-actor status-change matrix + per-counsellor call outcome counts, plus the in-window
     * lead cohort per counsellor bucketed by current status (current_status_rows).
     */
    @GetMapping("/dispositions")
    public ResponseEntity<DispositionReportDTO> getDispositions(
            @RequestParam String instituteId,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam(required = false) String teamId,
            @RequestParam(required = false) String counsellorUserId,
            @RequestParam(required = false) String audienceId,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("crmReports.getDispositions", user, instituteId);
        return ResponseEntity.ok(pipelineReportService.getDispositions(
                instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId, user.getUserId()));
    }

    /**
     * Why leads closed on a stage (default LOST): the in-window leads now on the stage, split by
     * sub-status (the reason), optionally broken down by COUNSELLOR (default), SOURCE, AUDIENCE
     * or NONE. Same params, guard and RBAC scoping as /dispositions.
     */
    @GetMapping("/loss-reasons")
    public ResponseEntity<LossReasonReportDTO> getLossReasons(
            @RequestParam String instituteId,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam(required = false) String teamId,
            @RequestParam(required = false) String counsellorUserId,
            @RequestParam(required = false) String audienceId,
            @RequestParam(required = false, defaultValue = "COUNSELLOR") String groupBy,
            @RequestParam(required = false, defaultValue = "LOST") String stageKey,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("crmReports.getLossReasons", user, instituteId);
        return ResponseEntity.ok(pipelineReportService.getLossReasons(
                instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId, groupBy, stageKey,
                user.getUserId()));
    }

    /** Per-stage throughput + dwell-time medians, plus overall conversion velocity. */
    @GetMapping("/funnel-velocity")
    public ResponseEntity<FunnelVelocityReportDTO> getFunnelVelocity(
            @RequestParam String instituteId,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam(required = false) String teamId,
            @RequestParam(required = false) String counsellorUserId,
            @RequestParam(required = false) String audienceId,
            @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("crmReports.getFunnelVelocity", user, instituteId);
        return ResponseEntity.ok(pipelineReportService.getFunnelVelocity(
                instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId, user.getUserId()));
    }
}
