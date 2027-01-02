package vacademy.io.admin_core_service.features.audience.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.audience.dto.AdmissionCheckRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.AdmissionCheckResponseDTO;
import vacademy.io.admin_core_service.features.audience.dto.BulkLeadStatusRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.BulkLeadStatusResponseDTO;
import vacademy.io.admin_core_service.features.audience.dto.LeadStatusDTO;
import vacademy.io.admin_core_service.features.audience.service.AdmissionCourseRuleService;
import vacademy.io.admin_core_service.features.audience.service.BulkLeadStatusService;
import vacademy.io.admin_core_service.features.audience.service.LeadRecordGuard;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusStarterService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.stream.Collectors;

/**
 * CRUD for the per-institute lead status catalog, plus setting a lead's current status.
 * Replaces the customStatuses that previously lived in the LEAD_SETTING JSON.
 */
@RestController
@RequestMapping("/admin-core-service/v1/lead-status")
@RequiredArgsConstructor
public class LeadStatusController {

    private final LeadStatusService leadStatusService;
    private final LeadStatusStarterService leadStatusStarterService;
    private final BulkLeadStatusService bulkLeadStatusService;
    private final AdmissionCourseRuleService admissionCourseRuleService;
    private final InstituteAccessValidator instituteAccessValidator;

    /** Off in tests that build this controller by hand. */
    @Autowired(required = false)
    private LeadRecordGuard leadRecordGuard = LeadRecordGuard.off();

    /**
     * List the institute's statuses (seeds the starter set on first access), in tree order:
     * each stage followed by its sub-statuses. {@code includeInactive=true} also returns
     * deleted rows, for report rollups of leads still parked on a retired sub-status.
     */
    @GetMapping
    public ResponseEntity<List<LeadStatusDTO>> list(@RequestParam String instituteId,
                                                    @RequestParam(required = false, defaultValue = "false") boolean includeInactive) {
        List<LeadStatusDTO> dtos = leadStatusService.listForInstitute(instituteId, includeInactive).stream()
                .map(LeadStatusDTO::from)
                .collect(Collectors.toList());
        return ResponseEntity.ok(dtos);
    }

    /** A status with its active lead count, for the settings move / delete confirmations. */
    @GetMapping("/{id}/usage")
    public ResponseEntity<LeadStatusDTO> usage(@PathVariable String id,
                                               @RequestAttribute("user") CustomUserDetails user) {
        LeadStatusDTO dto = leadStatusService.usage(id);
        instituteAccessValidator.requireInstituteStaff(user, dto.getInstituteId());
        return ResponseEntity.ok(dto);
    }

    /** Ready-made status sets (loss reasons, admission pipeline, call back) and how much of each is missing. */
    @GetMapping("/starter-packs")
    public ResponseEntity<List<LeadStatusStarterService.PackInfo>> starterPacks(
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(leadStatusStarterService.listPacks(instituteId));
    }

    /** Add a starter pack. Idempotent: statuses that already exist are skipped. */
    @PostMapping("/starter-packs/{code}")
    @Auditable(
            entityType = "LEAD_STATUS",
            action = "CREATE",
            descriptionExpr = "'added lead status pack ' + #code")
    public ResponseEntity<LeadStatusStarterService.PackResult> applyStarterPack(
            @PathVariable String code,
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(leadStatusStarterService.applyPack(instituteId, code,
                user != null ? user.getUserId() : null));
    }

    /**
     * Read-only: statuses whose labels already encode a stage ("Not Interested - Fees") and the
     * stage each would move under. Applied by the settings page via create / update.
     */
    @GetMapping("/group-suggestions")
    public ResponseEntity<List<LeadStatusStarterService.GroupSuggestion>> groupSuggestions(
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(leadStatusStarterService.suggestGroups(instituteId));
    }

    @PostMapping
    @Auditable(
            entityType = "LEAD_STATUS",
            action = "CREATE",
            entityIdExpr = "#result?.body?.id",
            descriptionExpr = "'created lead status ' + (#dto?.label ?: #dto?.statusKey)")
    public ResponseEntity<LeadStatusDTO> create(@RequestParam String instituteId,
                                                @RequestBody LeadStatusDTO dto,
                                                @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(LeadStatusDTO.from(leadStatusService.create(instituteId, dto, user != null ? user.getUserId() : null)));
    }

    @PutMapping("/{id}")
    @Auditable(
            entityType = "LEAD_STATUS",
            action = "UPDATE",
            entityIdExpr = "#id",
            captureBefore = "@crmAuditNarrator.leadStatusSnapshot(#id)",
            descriptionExpr = "'updated lead status ' + (#dto?.label "
                    + "?: @crmAuditNarrator.nameFromSnapshot(#before, #id))")
    public ResponseEntity<LeadStatusDTO> update(@PathVariable String id,
                                                @RequestBody LeadStatusDTO dto,
                                                @RequestAttribute("user") CustomUserDetails user) {
        leadRecordGuard.requireStatus("status_update", user, id);
        return ResponseEntity.ok(LeadStatusDTO.from(leadStatusService.update(id, dto, user != null ? user.getUserId() : null)));
    }

    @DeleteMapping("/{id}")
    @Auditable(
            entityType = "LEAD_STATUS",
            action = "DELETE",
            entityIdExpr = "#id",
            captureBefore = "@crmAuditNarrator.leadStatusSnapshot(#id)",
            descriptionExpr = "'deleted lead status ' + @crmAuditNarrator.nameFromSnapshot(#before, #id)")
    public ResponseEntity<Void> delete(@PathVariable String id,
                                       @RequestAttribute("user") CustomUserDetails user) {
        leadRecordGuard.requireStatus("status_delete", user, id);
        leadStatusService.deactivate(id, user != null ? user.getUserId() : null);
        return ResponseEntity.ok().build();
    }

    /**
     * Set a lead's current status (manual change from the leads UI and the MCP tools). A move to
     * CONVERTED follows the institute's admission rule (see {@link AdmissionCourseRuleService}).
     */
    @PostMapping("/lead/{audienceResponseId}")
    @Auditable(
            entityType = "LEAD",
            action = "STATUS_CHANGE",
            entityIdExpr = "#audienceResponseId",
            descriptionExpr = "'changed lead status of ' + @crmAuditNarrator.leadFor(#audienceResponseId) "
                    + "+ ' to ' + @crmAuditNarrator.leadStatusFor(#statusId)")
    public ResponseEntity<String> setLeadStatus(@PathVariable String audienceResponseId,
                                                @RequestParam String statusId,
                                                @RequestParam(required = false, defaultValue = "MANUAL") String source,
                                                @RequestAttribute("user") CustomUserDetails user) {
        leadRecordGuard.requireLead("status_of_lead", user, audienceResponseId);
        admissionCourseRuleService.requireAllowedForStaff(audienceResponseId, statusId);
        leadStatusService.changeLeadStatus(audienceResponseId, statusId,
                user != null ? user.getUserId() : null, source);
        return ResponseEntity.ok("Lead status updated");
    }

    /**
     * Set the status of MANY leads at once — the "Change status" entry in the leads list's
     * Bulk actions menu. Body-based because the selection is an id list that bulk-select
     * across pages can grow to thousands.
     *
     * <p>Runs the same per-lead path as {@link #setLeadStatus}, so history, the timeline entry,
     * LEAD_STATUS_CHANGED and the conversion_status mirror all happen per lead. Access matches
     * the single-lead endpoint (any caller who can see the lead can restatus it) — bulk is not
     * admin-gated the way delete and move are, because changing status is a counsellor's normal
     * daily action.</p>
     *
     * <p>Returns per-bucket counts; partial success is expected, not an error.</p>
     */
    @PostMapping("/leads/bulk")
    @Auditable(
            entityType = "LEAD",
            action = "STATUS_CHANGE",
            entityIdExpr = "#request?.responseIds != null and #request.responseIds.size() == 1 "
                    + "? #request.responseIds[0] : null",
            // A bulk change where every lead was already on the target status moved nothing;
            // logging it would claim statuses changed that never did.
            conditionExpr = "#result?.body != null and #result.body.updated > 0",
            descriptionExpr = "'changed lead status of ' + @crmAuditNarrator.leadsFor(#request?.responseIds) "
                    + "+ ' to ' + @crmAuditNarrator.leadStatusFor(#request?.statusId)")
    public ResponseEntity<BulkLeadStatusResponseDTO> setLeadStatusBulk(
            @RequestBody BulkLeadStatusRequestDTO request,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(bulkLeadStatusService.changeStatusBulk(request, user));
    }

    /**
     * Read-only: before moving leads to CONVERTED, which of them belong to people with no course
     * or fee plan at the institute yet, and the institute's rule (OFF, WARN or BLOCK), so the
     * dashboard can ask for a confirmation or explain a refusal before saving. Institute staff only.
     */
    @GetMapping("/admission-check")
    public ResponseEntity<AdmissionCheckResponseDTO> admissionCheck(
            @RequestParam String instituteId,
            @RequestParam(required = false) List<String> responseIds,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(admissionCourseRuleService.check(instituteId, responseIds));
    }

    /** The same check with the lead ids in the body, for a bulk selection. */
    @PostMapping("/admission-check")
    public ResponseEntity<AdmissionCheckResponseDTO> admissionCheckForMany(
            @RequestBody AdmissionCheckRequestDTO request,
            @RequestAttribute("user") CustomUserDetails user) {
        String instituteId = request == null ? null : request.getInstituteId();
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(admissionCourseRuleService.check(instituteId, request.getResponseIds()));
    }
}
