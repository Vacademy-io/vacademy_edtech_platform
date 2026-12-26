package vacademy.io.admin_core_service.features.audience.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.audience.dto.AudienceDTO;
import vacademy.io.admin_core_service.features.audience.dto.CatalogueLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.BulkSubmitLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.BulkSubmitLeadResponseDTO;
import vacademy.io.admin_core_service.features.audience.dto.BulkSubmitLeadWithEnquiryRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.BulkSubmitLeadWithEnquiryResponseDTO;
import vacademy.io.admin_core_service.features.audience.dto.SubmitLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.SubmitLeadWithEnquiryRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.SubmitLeadWithEnquiryResponseDTO;
import vacademy.io.admin_core_service.features.audience.dto.UpdateLeadWithEnquiryRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.UpdateLeadWithEnquiryResponseDTO;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.audience.service.FormUploadAccessGranter;
import vacademy.io.admin_core_service.features.audience.service.PublicLeadRateLimiter;
import vacademy.io.admin_core_service.features.audience.util.CampaignCounsellorIds;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.admin_core_service.core.security.OpenLeadUpdateGuard;
import vacademy.io.admin_core_service.core.security.OpenStaffAddresses;
import vacademy.io.admin_core_service.core.security.OpenUploadFormCheck;

/**
 * Public REST Controller for Audience Management
 * Open endpoints (no authentication) for form submissions from websites
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/audience")
public class PublicAudienceController {

    @Autowired
    private AudienceService audienceService;

    @Autowired
    private InstituteCustomFiledService instituteCustomFiledService;

    @Autowired
    private PublicLeadRateLimiter rateLimiter;

    @Autowired(required = false)
    private OpenUploadFormCheck openUploadFormCheck;

    @Autowired
    private OpenStaffAddresses staffAddresses;

    @Autowired
    private OpenLeadUpdateGuard leadUpdateGuard;

    @Autowired(required = false)
    private FormUploadAccessGranter formUploadAccessGranter;

    /** Files in the answers must have been uploaded for this audience's form. */
    private void checkUploads(String route, String audienceId, java.util.Map<String, String> answers) {
        if (openUploadFormCheck != null && answers != null) {
            openUploadFormCheck.check(route, audienceId, answers.values());
        }
    }

    /** After a submission is saved: the form's institute staff may open the files it carries. */
    private void grantUploads(String audienceId, java.util.Map<String, String> answers) {
        if (formUploadAccessGranter == null || answers == null) {
            return;
        }
        java.util.List<String> uploads = OpenUploadFormCheck.uploadsIssuedFor(audienceId, answers.values());
        if (!uploads.isEmpty()) {
            formUploadAccessGranter.grantLeadFormUploads(audienceId, uploads);
        }
    }

    /**
     * Real client IP behind the ingress/CDN. X-Forwarded-For is a chain; the
     * left-most entry is the original caller.
     */
    private String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String real = request.getHeader("X-Real-IP");
        return (real != null && !real.isBlank()) ? real.trim() : request.getRemoteAddr();
    }

    /**
     * Submit a lead from website form (public endpoint)
     * POST /open/v1/audience/lead/submit
     */
    @PostMapping("/lead/submit")
    public ResponseEntity<String> submitLead(@RequestBody SubmitLeadRequestDTO requestDTO,
            HttpServletRequest request) {
        if (!rateLimiter.tryAcquire(clientIp(request), null)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body("Too many submissions — please try again in a few minutes.");
        }
        if (requestDTO != null) {
            checkUploads("/open/v1/audience/lead/submit", requestDTO.getAudienceId(), requestDTO.getCustomFieldValues());
        }
        String responseId = audienceService.submitLead(requestDTO);
        if (requestDTO != null) {
            grantUploads(requestDTO.getAudienceId(), requestDTO.getCustomFieldValues());
        }
        return ResponseEntity.ok(responseId);
    }

    /**
     * Submit a lead from website form with workflow integration (v2)
     * POST /open/v1/audience/lead/submit/v2
     * Email sending is handled by workflow engine
     */
    @PostMapping("/lead/submit/v2")
    public ResponseEntity<String> submitLeadV2(@RequestBody SubmitLeadRequestDTO requestDTO,
            HttpServletRequest request) {
        if (!rateLimiter.tryAcquire(clientIp(request), null)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body("Too many submissions — please try again in a few minutes.");
        }
        if (requestDTO != null) {
            checkUploads("/open/v1/audience/lead/submit/v2", requestDTO.getAudienceId(),
                    requestDTO.getCustomFieldValues());
        }
        String responseId = audienceService.submitLeadV2(requestDTO);
        if (requestDTO != null) {
            grantUploads(requestDTO.getAudienceId(), requestDTO.getCustomFieldValues());
        }
        return ResponseEntity.ok(responseId);
    }

    /**
     * Submit a lead from the public course catalogue / course-details "Get Started"
     * form (public endpoint). The caller only supplies instituteId + lead fields;
     * the service resolves/creates a per-institute "Course Catalogue Leads" audience
     * and routes through the v2 pipeline so the lead appears in Audience Manager →
     * Recent Leads and triggers any configured lead workflows.
     * POST /open/v1/audience/lead/submit-catalogue
     */
    @PostMapping("/lead/submit-catalogue")
    public ResponseEntity<String> submitCatalogueLead(@RequestBody CatalogueLeadRequestDTO requestDTO,
            HttpServletRequest request) {
        // Anonymous endpoint: cap abuse before any user/lead row is created.
        if (!rateLimiter.tryAcquire(clientIp(request),
                requestDTO != null ? requestDTO.getInstituteId() : null)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body("Too many submissions — please try again in a few minutes.");
        }
        String responseId = audienceService.submitCatalogueLead(requestDTO);
        return ResponseEntity.ok(responseId);
    }

    @PostMapping("/lead/submit-with-enquiry")
    public ResponseEntity<SubmitLeadWithEnquiryResponseDTO> submitLeadWithEnquiry(
            @Valid @RequestBody SubmitLeadWithEnquiryRequestDTO requestDTO) {
        checkUploads("/open/v1/audience/lead/submit-with-enquiry", requestDTO.getAudienceId(),
                requestDTO.getCustomFieldValues());
        SubmitLeadWithEnquiryResponseDTO response = audienceService.submitLeadWithEnquiry(requestDTO);
        grantUploads(requestDTO.getAudienceId(), requestDTO.getCustomFieldValues());
        return ResponseEntity.ok(response);
    }

    /**
     * Bulk submit leads with enquiry.
     * POST /open/v1/audience/lead/bulk-submit-with-enquiry
     */
    @PostMapping("/lead/bulk-submit-with-enquiry")
    public ResponseEntity<BulkSubmitLeadWithEnquiryResponseDTO> bulkSubmitLeadWithEnquiry(
            @RequestBody BulkSubmitLeadWithEnquiryRequestDTO request) {
        BulkSubmitLeadWithEnquiryResponseDTO response =
                audienceService.bulkSubmitLeadWithEnquiry(request);
        return ResponseEntity.ok(response);
    }

    /**
     * Bulk submit simple leads (CSV import-friendly).
     * POST /open/v1/audience/lead/bulk-submit
     */
    @PostMapping("/lead/bulk-submit")
    public ResponseEntity<BulkSubmitLeadResponseDTO> bulkSubmitLead(
            @RequestBody BulkSubmitLeadRequestDTO request) {
        BulkSubmitLeadResponseDTO response = audienceService.bulkSubmitLead(request);
        return ResponseEntity.ok(response);
    }

    /**
     * Update an existing lead with enquiry information
     * PUT /open/v1/audience/lead/update-with-enquiry/{audienceResponseId}
     * Supports partial updates - only provided fields will be updated.
     * For staff of the lead's institute ({@link OpenLeadUpdateGuard}).
     */
    @PutMapping("/lead/update-with-enquiry/{audienceResponseId}")
    public ResponseEntity<UpdateLeadWithEnquiryResponseDTO> updateLeadWithEnquiry(
            @PathVariable String audienceResponseId,
            @RequestBody UpdateLeadWithEnquiryRequestDTO requestDTO,
            HttpServletRequest request) {
        leadUpdateGuard.requireStaffOfLead(audienceResponseId, request);
        UpdateLeadWithEnquiryResponseDTO response = audienceService.updateLeadWithEnquiry(
                audienceResponseId, requestDTO);
        return ResponseEntity.ok(response);
    }

    /**
     * A lead form with its fields, for the page that shows the form. {@link OpenStaffAddresses}
     * says which callers also receive the addresses told about new leads ({@code to_notify}),
     * the id of the account that created the form and the counsellor ids of the form's own
     * allocation block; for every other caller those are unfilled.
     */
    @GetMapping("/campaign/{instituteId}/{audienceId}")
    public ResponseEntity<AudienceDTO> getCampaign(
            @PathVariable String instituteId,
            @PathVariable String audienceId,
            HttpServletRequest request) {

        AudienceDTO campaign = audienceService.getCampaignById(audienceId, instituteId);
        if (campaign != null && staffAddresses.reducedFor(OpenStaffAddresses.CAMPAIGN, instituteId, request)) {
            campaign.setToNotify(null);
            campaign.setCreatedByUserId(null);
            campaign.setSettingJson(CampaignCounsellorIds.without(campaign.getSettingJson()));
        }
        return ResponseEntity.ok(campaign);
    }
}
