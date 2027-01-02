package vacademy.io.admin_core_service.features.intake.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.audience.dto.LeadVisibility;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.service.LeadVisibilityResolver;
import vacademy.io.admin_core_service.features.intake.dto.IntakeDTO;
import vacademy.io.admin_core_service.features.intake.dto.LeadInterestDTO;
import vacademy.io.admin_core_service.features.intake.dto.LeadListIntakeDTO;
import vacademy.io.admin_core_service.features.intake.dto.LeadListOverviewDTO;
import vacademy.io.admin_core_service.features.intake.dto.SaveIntakeRequest;
import vacademy.io.admin_core_service.features.intake.dto.SetLeadInterestRequest;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.service.IntakeService;
import vacademy.io.admin_core_service.features.intake.service.LeadInterestReader;
import vacademy.io.admin_core_service.features.intake.service.LeadInterestWriter;
import vacademy.io.admin_core_service.features.learner.service.LearnerProfileEditGuard;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgLeadScopeService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.List;
import java.util.Map;

/** Admins set intakes up; any staff member can read them and say what a lead is interested in. */
@RestController
@RequestMapping("/admin-core-service/v1/intakes")
@RequiredArgsConstructor
public class IntakeController {

    private static final int MAX_LEADS = 500;

    private final IntakeService intakeService;
    private final LeadInterestReader interestReader;
    private final LeadInterestWriter interestWriter;
    private final AudienceRepository audienceRepository;
    private final LeadVisibilityResolver leadVisibility;
    private final SubOrgLeadScopeService subOrgScope;
    private final LearnerProfileEditGuard leadEditGuard;
    private final InstituteAccessValidator access;
    private final vacademy.io.admin_core_service.features.intake.service.AdmissionSetup admissionSetup;

    /** Leads of the last 90 days with no session or course yet: the ones a counsellor still has to ask. */
    @GetMapping("/leads-to-ask/count")
    public ResponseEntity<Map<String, Long>> leadsToAsk(@RequestAttribute("user") CustomUserDetails user,
                                                        @RequestParam("instituteId") String instituteId) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(Map.of("count", admissionSetup.leadsWithoutInterest(instituteId)));
    }

    /**
     * Of the leads about to be moved to another stage, how many have no session or course yet. Read only
     * where the institute asks every lead, so the mover can be told without being stopped.
     */
    @PostMapping("/leads-to-ask/check")
    public ResponseEntity<Map<String, Long>> leadsToAskAmong(@RequestAttribute("user") CustomUserDetails user,
                                                             @RequestParam("instituteId") String instituteId,
                                                             @RequestBody List<String> responseIds) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        List<String> ids = responseIds == null ? List.of() : responseIds.stream().limit(10000).toList();
        return ResponseEntity.ok(Map.of("count", admissionSetup.withoutInterest(instituteId, ids)));
    }

    @GetMapping
    public ResponseEntity<List<IntakeDTO>> list(@RequestAttribute("user") CustomUserDetails user,
                                                @RequestParam("instituteId") String instituteId) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        LeadVisibility sees = leadVisibility.resolve(user, instituteId);
        boolean seesEveryLead = sees.ownerIds() == null && sees.allowedAudienceIds() == null;
        return ResponseEntity.ok(intakeService.list(instituteId, subOrgScope.callerSubOrgIds(user.getUserId()), seesEveryLead));
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> create(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @RequestBody SaveIntakeRequest request) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        requireCentre(user, request.subOrgId());
        return ResponseEntity.ok(Map.of("id", intakeService.create(instituteId, request, user.getUserId())));
    }

    @PutMapping("/{intakeId}")
    public ResponseEntity<Void> update(@RequestAttribute("user") CustomUserDetails user,
                                       @PathVariable("intakeId") String intakeId,
                                       @RequestBody SaveIntakeRequest request) {
        Intake intake = intakeService.get(intakeId);
        access.requireInstituteAdminOrSuperAdmin(user, intake.getInstituteId());
        requireCentre(user, intake.getSubOrgId());
        requireCentre(user, request.subOrgId());
        intakeService.update(intake, request);
        return ResponseEntity.noContent().build();
    }

    /** For the lead lists page: each list's intake and what its leads asked about, in one read. */
    @GetMapping("/lead-lists")
    public ResponseEntity<List<LeadListOverviewDTO>> leadLists(@RequestAttribute("user") CustomUserDetails user,
                                                               @RequestParam("instituteId") String instituteId) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        LeadVisibility sees = leadVisibility.resolve(user, instituteId);
        boolean seesEveryLead = sees.ownerIds() == null && sees.allowedAudienceIds() == null;
        return ResponseEntity.ok(intakeService.listOverview(instituteId, seesEveryLead));
    }

    @GetMapping("/lead-lists/{audienceId}")
    public ResponseEntity<LeadListIntakeDTO> leadList(@RequestAttribute("user") CustomUserDetails user,
                                                      @PathVariable("audienceId") String audienceId) {
        access.requireInstituteStaffOrSuperAdmin(user, leadListOf(audienceId).getInstituteId());
        return ResponseEntity.ok(intakeService.ofList(audienceId));
    }

    @PutMapping("/lead-lists/{audienceId}")
    public ResponseEntity<Void> saveLeadList(@RequestAttribute("user") CustomUserDetails user,
                                             @PathVariable("audienceId") String audienceId,
                                             @RequestBody LeadListIntakeDTO request) {
        Audience list = leadListOf(audienceId);
        access.requireInstituteAdminOrSuperAdmin(user, list.getInstituteId());
        intakeService.saveList(audienceId, list.getInstituteId(), request, user.getUserId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/people/{userId}")
    public ResponseEntity<List<LeadInterestDTO>> ofPerson(@RequestAttribute("user") CustomUserDetails user,
                                                          @PathVariable("userId") String userId,
                                                          @RequestParam("instituteId") String instituteId) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(interestReader.ofPerson(instituteId, userId));
    }

    @PutMapping("/leads")
    @Auditable(
            entityType = "LEAD",
            action = "UPDATE",
            entityIdExpr = "#request?.responseIds != null and #request.responseIds.size() == 1 ? #request.responseIds[0] : null",
            descriptionExpr = "'changed the intake or programme of lead ' + @crmAuditNarrator.leadsFor(#request?.responseIds)")
    public ResponseEntity<Void> setInterest(@RequestAttribute("user") CustomUserDetails user,
                                            @RequestParam("instituteId") String instituteId,
                                            @RequestBody SetLeadInterestRequest request) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        leadEditGuard.requireCanEditLead(user, instituteId);
        if (request.responseIds() == null || request.responseIds().isEmpty() || request.responseIds().size() > MAX_LEADS) {
            throw new InvalidRequestException("Choose between 1 and " + MAX_LEADS + " leads");
        }
        Intake intake = null;
        if (request.intakeId() != null && !request.intakeId().isBlank()) {
            intake = intakeService.get(request.intakeId());
            if (!intake.getInstituteId().equals(instituteId)) throw new ResourceNotFoundException("Intake not found");
        }
        interestWriter.set(instituteId, request.responseIds(), intake, request.programmeIds(), user.getUserId());
        return ResponseEntity.noContent().build();
    }

    private Audience leadListOf(String audienceId) {
        return audienceRepository.findById(audienceId).orElseThrow(() -> new ResourceNotFoundException("Lead list not found"));
    }

    /** A centre's admin looks after that centre's intakes only. */
    private void requireCentre(CustomUserDetails user, String subOrgId) {
        List<String> own = subOrgScope.callerSubOrgIds(user.getUserId());
        if (!own.isEmpty() && !own.contains(subOrgId)) {
            throw new ForbiddenException("You can only set up intakes for your own centre");
        }
    }
}
