package vacademy.io.admin_core_service.features.onboarding.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.applications.dto.SelectionDTO;
import vacademy.io.admin_core_service.features.applications.step.SelectionStepTypeHandler;
import vacademy.io.admin_core_service.features.applications.dto.EnrolOptionsDTO;
import vacademy.io.admin_core_service.features.applications.service.EnrolService;
import vacademy.io.admin_core_service.features.onboarding.documents.OnboardingDocumentsDTO;
import vacademy.io.admin_core_service.features.onboarding.documents.OnboardingDocumentsService;
import vacademy.io.admin_core_service.features.onboarding.documents.ReviewDocumentRequest;
import vacademy.io.admin_core_service.features.onboarding.dto.AssignStepRequest;
import vacademy.io.admin_core_service.features.onboarding.dto.CompleteStepInstanceRequest;
import vacademy.io.admin_core_service.features.onboarding.dto.StopOnboardingRequest;
import vacademy.io.admin_core_service.features.onboarding.exam.ExamMarksRequest;
import vacademy.io.admin_core_service.features.onboarding.exam.OnboardingExamDTO;
import vacademy.io.admin_core_service.features.onboarding.exam.OnboardingExamService;
import vacademy.io.admin_core_service.features.onboarding.interview.InterviewTimeRequest;
import vacademy.io.admin_core_service.features.onboarding.interview.OnboardingInterviewDTO;
import vacademy.io.admin_core_service.features.onboarding.interview.OnboardingInterviewService;
import vacademy.io.admin_core_service.features.onboarding.task.OnboardingTaskDTO;
import vacademy.io.admin_core_service.features.onboarding.task.TaskStepTypeHandler;
import vacademy.io.admin_core_service.features.onboarding.todo.OnboardingTodoCounts;
import vacademy.io.admin_core_service.features.onboarding.todo.OnboardingTodoDTO;
import vacademy.io.admin_core_service.features.onboarding.todo.OnboardingTodoService;
import vacademy.io.admin_core_service.features.booking.dto.PublicBookingDTOs;
import org.springframework.data.domain.Page;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingResolvedFieldDTO;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingStepInstanceDTO;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingSubmittedFieldDTO;
import vacademy.io.admin_core_service.features.onboarding.dto.SkipStepInstanceRequest;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.payment.ChangeOnboardingPaymentRequest;
import vacademy.io.admin_core_service.features.onboarding.payment.OnboardingPaymentDTO;
import vacademy.io.admin_core_service.features.onboarding.payment.OnboardingPaymentService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingInstanceService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingRoleAccessResolutionService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.List;

/**
 * Staff-facing step-instance actions -- every method here previously ran with ZERO institute or
 * role verification: completeStep/skipStep hardcoded the caller as ADMIN regardless of who was
 * actually calling, and getSubmittedValues had no ownership check at all. Any authenticated
 * platform account (any institute, any role) could complete/skip/read another institute's
 * onboarding steps. Every method now resolves the real institute via the step instance's parent
 * onboarding_instance and requires the caller to actually be staff with a grant on that step.
 *
 * <p>The caller is no longer assumed to be an ADMIN. A step's role_access grid may name any
 * institute role (a COUNSELLOR, a custom role), and
 * {@link OnboardingRoleAccessResolutionService#resolveStaffRoleKeyForStep} resolves this caller
 * to the single role they act as on THIS step -- ADMIN if they hold it (ADMIN outranks), else
 * their most permissive granted role, else nothing at all, which is a 403. That resolved role
 * is then what gets passed down, so the per-step and per-field permission checks that already
 * existed for STUDENT/PARENT apply verbatim to staff roles too, rather than being bypassed by a
 * hardcoded ADMIN.
 */
@RestController
@RequestMapping("/admin-core-service/onboarding/step-instances")
@RequiredArgsConstructor
public class OnboardingStepInstanceController {

    private final OnboardingStepInstanceService onboardingStepInstanceService;
    private final OnboardingInstanceService onboardingInstanceService;
    private final OnboardingRoleAccessResolutionService roleAccessResolutionService;
    private final InstituteAccessValidator instituteAccessValidator;
    private final OnboardingPaymentService onboardingPaymentService;
    private final OnboardingDocumentsService onboardingDocumentsService;
    private final TaskStepTypeHandler taskStepTypeHandler;
    private final OnboardingExamService onboardingExamService;
    private final OnboardingInterviewService onboardingInterviewService;
    private final OnboardingTodoService onboardingTodoService;
    private final SelectionStepTypeHandler selectionStepTypeHandler;
    private final EnrolService enrolService;

    @PostMapping("/{stepInstanceId}/complete")
    public ResponseEntity<OnboardingStepInstanceDTO> completeStep(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody CompleteStepInstanceRequest request) {
        String roleKey = requireStepAccess(userDetails, stepInstanceId, true);
        return ResponseEntity.ok(onboardingStepInstanceService.toDto(
                onboardingStepInstanceService.completeStep(stepInstanceId, request.getPayload(),
                        roleKey, userDetails.getUserId())));
    }

    /**
     * Saves whatever fields the caller has filled in WITHOUT requiring every mandatory field on
     * the step and WITHOUT completing/advancing -- e.g. recording a delivery's tracking id and
     * vendor while the step's own "did the student receive it?" field is the student's to fill
     * in later. {@link #completeStep} sees this saved data too, once someone actually completes.
     */
    @PostMapping("/{stepInstanceId}/save")
    public ResponseEntity<OnboardingStepInstanceDTO> saveStep(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody CompleteStepInstanceRequest request) {
        String roleKey = requireStepAccess(userDetails, stepInstanceId, true);
        return ResponseEntity.ok(onboardingStepInstanceService.toDto(
                onboardingStepInstanceService.saveStepProgress(stepInstanceId, request.getPayload(),
                        roleKey, userDetails.getUserId())));
    }

    /**
     * Skipping bypasses a step outright, so it needs EDIT on the step, not merely view -- a role
     * given read-only visibility into a step must not be able to make it go away.
     */
    @PostMapping("/{stepInstanceId}/skip")
    public ResponseEntity<OnboardingStepInstanceDTO> skipStep(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody SkipStepInstanceRequest request) {
        requireStepAccess(userDetails, stepInstanceId, true);
        return ResponseEntity.ok(onboardingStepInstanceService.toDto(
                onboardingStepInstanceService.skipStep(stepInstanceId, request.getReason(), userDetails.getUserId())));
    }

    /**
     * This step's fields as the caller's own form should render them: in the step builder's own
     * {@code field_order}, carrying each field's real {@code field_type}/{@code config} (so a
     * dropdown renders as a dropdown, a date as a date picker...), the step's own
     * {@code is_mandatory}, and any value already saved. Resolved for the caller's role, so a
     * non-admin sees only the fields their role may view, each flagged with whether they may
     * edit it.
     *
     * <p>Replaces this form's use of the generic
     * {@code /common/custom-fields/feature-fields?type=ONBOARDING_STEP} lookup, which returns
     * the institute_custom_fields CATALOG row: ordered by the catalog's order rather than the
     * step's, with the catalog row's {@code is_mandatory} (always null for onboarding -- this
     * domain keeps mandatory in fields_config, so every field looked optional while the server
     * still rejected the submit), no honoring of {@code is_hidden}, no role awareness, and
     * nothing the client could use to render anything but a plain text box.
     */
    @GetMapping("/{stepInstanceId}/fields")
    public ResponseEntity<List<OnboardingResolvedFieldDTO>> getFields(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        String roleKey = requireStepAccess(userDetails, stepInstanceId, false);
        return ResponseEntity.ok(onboardingStepInstanceService.getResolvedFieldsForRole(stepInstanceId, roleKey));
    }

    /**
     * Actual submitted values for a FORM step instance -- previously only field names were
     * viewable. Filtered to the fields the caller's role may view: ADMIN sees everything, a
     * staff role only what its grid entry allows, so "View form" can't become a way around the
     * per-field view permission the form itself honors.
     */
    @GetMapping("/{stepInstanceId}/submitted-values")
    public ResponseEntity<List<OnboardingSubmittedFieldDTO>> getSubmittedValues(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        String roleKey = requireStepAccess(userDetails, stepInstanceId, false);
        return ResponseEntity.ok(
                onboardingStepInstanceService.getSubmittedFieldValuesForRole(stepInstanceId, roleKey));
    }

    @GetMapping("/{stepInstanceId}/payment")
    public ResponseEntity<OnboardingPaymentDTO> getPayment(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        boolean canManage = canEdit(stepInstanceId, requireStepAccess(userDetails, stepInstanceId, false));
        onboardingPaymentService.refresh(stepInstanceId);
        return ResponseEntity.ok(onboardingPaymentService.view(stepInstanceId, canManage));
    }

    /** Another amount or due date for this one person, e.g. a concession. */
    @PostMapping("/{stepInstanceId}/payment/change")
    public ResponseEntity<OnboardingPaymentDTO> changePayment(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody ChangeOnboardingPaymentRequest request) {
        requireStepAccess(userDetails, stepInstanceId, true);
        onboardingPaymentService.change(stepInstanceId, request.getAmount(), request.getDueDate(), userDetails.getUserId());
        return ResponseEntity.ok(onboardingPaymentService.view(stepInstanceId, true));
    }

    @GetMapping("/{stepInstanceId}/documents")
    public ResponseEntity<OnboardingDocumentsDTO> getDocuments(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        boolean canEdit = canEdit(stepInstanceId, requireStepAccess(userDetails, stepInstanceId, false));
        return ResponseEntity.ok(onboardingDocumentsService.view(stepInstanceId, canEdit, true));
    }

    /** Staff handing a paper in for someone who brought it to the office. */
    @PostMapping(value = "/{stepInstanceId}/documents/{documentKey}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<OnboardingDocumentsDTO> handInDocument(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @PathVariable("documentKey") String documentKey,
            @RequestParam("files") List<MultipartFile> files) {
        String roleKey = requireStepAccess(userDetails, stepInstanceId, true);
        onboardingDocumentsService.handIn(stepInstanceId, documentKey, files, true, roleKey, userDetails.getUserId());
        return ResponseEntity.ok(onboardingDocumentsService.view(stepInstanceId, true, true));
    }

    @PostMapping("/{stepInstanceId}/documents/{documentId}/review")
    public ResponseEntity<OnboardingDocumentsDTO> reviewDocument(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @PathVariable("documentId") String documentId,
            @RequestBody ReviewDocumentRequest request) {
        String roleKey = requireStepAccess(userDetails, stepInstanceId, true);
        if (request.getApprove() == null) throw new InvalidRequestException("Approve the document or send it back.");
        onboardingDocumentsService.review(stepInstanceId, documentId, request.getApprove(), request.getNote(),
                roleKey, userDetails.getUserId());
        return ResponseEntity.ok(onboardingDocumentsService.view(stepInstanceId, true, true));
    }

    @PostMapping("/{stepInstanceId}/documents/{documentId}/read-again")
    public ResponseEntity<OnboardingDocumentsDTO> readDocumentAgain(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @PathVariable("documentId") String documentId) {
        requireStepAccess(userDetails, stepInstanceId, true);
        onboardingDocumentsService.readAgain(stepInstanceId, documentId);
        return ResponseEntity.ok(onboardingDocumentsService.view(stepInstanceId, true, true));
    }

    @GetMapping("/{stepInstanceId}/documents/{documentId}/files/{index}")
    public ResponseEntity<byte[]> openDocument(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @PathVariable("documentId") String documentId,
            @PathVariable("index") int index) {
        requireStepAccess(userDetails, stepInstanceId, false);
        return DocumentFileResponse.of(
                onboardingDocumentsService.open(stepInstanceId, documentId, index, userDetails.getUserId()));
    }

    @GetMapping("/{stepInstanceId}/task")
    public ResponseEntity<OnboardingTaskDTO> getTask(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        boolean canEdit = canEdit(stepInstanceId, requireStepAccess(userDetails, stepInstanceId, false));
        OnboardingStepInstance stepInstance = onboardingStepInstanceService.getStepInstance(stepInstanceId);
        return ResponseEntity.ok(taskStepTypeHandler.view(
                stepInstance, onboardingStepInstanceService.getStepDefinition(stepInstance), canEdit));
    }

    @GetMapping("/{stepInstanceId}/exam")
    public ResponseEntity<OnboardingExamDTO> getExam(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        boolean canEdit = canEdit(stepInstanceId, requireStepAccess(userDetails, stepInstanceId, false));
        onboardingExamService.refresh(stepInstanceId);
        return ResponseEntity.ok(onboardingExamService.view(stepInstanceId, true, canEdit));
    }

    /** Marks of an exam taken in person. */
    @PostMapping("/{stepInstanceId}/exam/marks")
    public ResponseEntity<OnboardingExamDTO> recordExamMarks(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody ExamMarksRequest request) {
        requireStepAccess(userDetails, stepInstanceId, true);
        onboardingExamService.recordMarks(stepInstanceId, request, userDetails.getUserId());
        return ResponseEntity.ok(onboardingExamService.view(stepInstanceId, true, true));
    }

    @PostMapping("/{stepInstanceId}/exam/another-attempt")
    public ResponseEntity<OnboardingExamDTO> giveAnotherAttempt(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        requireStepAccess(userDetails, stepInstanceId, true);
        onboardingExamService.giveAnotherAttempt(stepInstanceId);
        return ResponseEntity.ok(onboardingExamService.view(stepInstanceId, true, true));
    }

    @GetMapping("/{stepInstanceId}/interview")
    public ResponseEntity<OnboardingInterviewDTO> getInterview(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        boolean canEdit = canEdit(stepInstanceId, requireStepAccess(userDetails, stepInstanceId, false));
        onboardingInterviewService.refresh(stepInstanceId);
        return ResponseEntity.ok(onboardingInterviewService.view(stepInstanceId, true, canEdit));
    }

    @GetMapping("/{stepInstanceId}/interview/slots")
    public ResponseEntity<PublicBookingDTOs.SlotsResponseDTO> getInterviewSlots(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestParam("from") String from,
            @RequestParam("to") String to,
            @RequestParam(value = "tz", required = false) String timezone) {
        requireStepAccess(userDetails, stepInstanceId, true);
        return ResponseEntity.ok(onboardingInterviewService.slots(stepInstanceId, from, to, timezone));
    }

    @PostMapping("/{stepInstanceId}/interview/book")
    public ResponseEntity<OnboardingInterviewDTO> bookInterview(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody InterviewTimeRequest request) {
        requireStepAccess(userDetails, stepInstanceId, true);
        onboardingInterviewService.book(stepInstanceId, request);
        return ResponseEntity.ok(onboardingInterviewService.view(stepInstanceId, true, true));
    }

    /** A time set by hand, without a booking page. */
    @PostMapping("/{stepInstanceId}/interview/time")
    public ResponseEntity<OnboardingInterviewDTO> setInterviewTime(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody InterviewTimeRequest request) {
        requireStepAccess(userDetails, stepInstanceId, true);
        onboardingInterviewService.setTime(stepInstanceId, request);
        return ResponseEntity.ok(onboardingInterviewService.view(stepInstanceId, true, true));
    }

    @PostMapping("/{stepInstanceId}/interview/cancel")
    public ResponseEntity<OnboardingInterviewDTO> cancelInterviewTime(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        requireStepAccess(userDetails, stepInstanceId, true);
        onboardingInterviewService.cancelTime(stepInstanceId);
        return ResponseEntity.ok(onboardingInterviewService.view(stepInstanceId, true, true));
    }

    @GetMapping("/{stepInstanceId}/selection")
    public ResponseEntity<SelectionDTO> getSelection(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        boolean canEdit = canEdit(stepInstanceId, requireStepAccess(userDetails, stepInstanceId, false));
        OnboardingStepInstance stepInstance = onboardingStepInstanceService.getStepInstance(stepInstanceId);
        return ResponseEntity.ok(selectionStepTypeHandler.view(
                stepInstance, onboardingStepInstanceService.getStepDefinition(stepInstance), canEdit, true));
    }

    /** The batches this person can be enrolled in. */
    @GetMapping("/{stepInstanceId}/enrol")
    public ResponseEntity<EnrolOptionsDTO> getEnrolOptions(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId) {
        requireStepAccess(userDetails, stepInstanceId, false);
        OnboardingStepInstance stepInstance = onboardingStepInstanceService.getStepInstance(stepInstanceId);
        return ResponseEntity.ok(enrolService.options(
                stepInstance, onboardingStepInstanceService.getStepDefinition(stepInstance)));
    }

    /** The fee plans a batch is offered on: one is used by itself, several are for staff to choose from. */
    @GetMapping("/{stepInstanceId}/enrol/fee-plans")
    public ResponseEntity<List<EnrolOptionsDTO.FeePlan>> getEnrolFeePlans(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestParam("batchId") String batchId) {
        requireStepAccess(userDetails, stepInstanceId, false);
        return ResponseEntity.ok(enrolService.feePlansOf(
                onboardingStepInstanceService.getStepInstance(stepInstanceId), batchId));
    }

    /** Who looks after the step and by when. */
    @PostMapping("/{stepInstanceId}/assign")
    public ResponseEntity<OnboardingStepInstanceDTO> assign(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody AssignStepRequest request) {
        requireStepAccess(userDetails, stepInstanceId, true);
        return ResponseEntity.ok(onboardingStepInstanceService.toDto(onboardingStepInstanceService.assign(
                stepInstanceId, request.ownerUserId(), request.dueAt(), userDetails.getUserId())));
    }

    /** Ends the whole onboarding at this step. */
    @PostMapping("/{stepInstanceId}/stop")
    public ResponseEntity<OnboardingStepInstanceDTO> stop(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @PathVariable("stepInstanceId") String stepInstanceId,
            @RequestBody StopOnboardingRequest request) {
        requireStepAccess(userDetails, stepInstanceId, true);
        return ResponseEntity.ok(onboardingStepInstanceService.toDto(
                onboardingStepInstanceService.stop(stepInstanceId, request.reason(), userDetails.getUserId())));
    }

    /**
     * Open steps the caller can work on. Any staff member may ask: the list itself holds only what
     * is theirs, or what their role was given.
     */
    @GetMapping("/todo")
    public ResponseEntity<Page<OnboardingTodoDTO>> todo(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "scope", defaultValue = "ALL") String scope,
            @RequestParam(value = "flowId", required = false) String flowId,
            @RequestParam(value = "pageNo", defaultValue = "0") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(userDetails, instituteId);
        return ResponseEntity.ok(onboardingTodoService.list(userDetails, instituteId, scope, flowId, pageNo, pageSize));
    }

    @GetMapping("/todo/counts")
    public ResponseEntity<OnboardingTodoCounts> todoCounts(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "flowId", required = false) String flowId) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(userDetails, instituteId);
        return ResponseEntity.ok(onboardingTodoService.counts(userDetails, instituteId, flowId));
    }

    private boolean canEdit(String stepInstanceId, String roleKey) {
        return OnboardingRoleKey.ADMIN.name().equals(roleKey) || onboardingStepInstanceService.isActionableForRole(
                onboardingStepInstanceService.getStepDefinition(
                        onboardingStepInstanceService.getStepInstance(stepInstanceId)), roleKey);
    }

    /**
     * Institute membership + staff, then the caller's resolved role on this step. Returns the
     * role key to act as. {@code requireEdit} additionally demands that role hold edit rights
     * somewhere on the step; ADMIN always passes both.
     *
     * <p>Staff (not merely "member of the institute"): {@code requireInstituteStaffOrSuperAdmin} refuses a
     * learner/parent principal, who has their own separately-scoped LearnerOnboardingController
     * and must never reach these endpoints by holding a stray authority.
     */
    private String requireStepAccess(CustomUserDetails userDetails, String stepInstanceId, boolean requireEdit) {
        OnboardingStepInstance stepInstance = onboardingStepInstanceService.getStepInstance(stepInstanceId);
        OnboardingInstance instance = onboardingInstanceService.getInstance(stepInstance.getOnboardingInstanceId());
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(userDetails, instance.getInstituteId());

        // Being handed a step is enough to work on it, whatever the step's role grid says.
        if (userDetails.getUserId().equals(stepInstance.getOwnerUserId())) return OnboardingRoleKey.ADMIN.name();

        String roleKey = roleAccessResolutionService.resolveStaffRoleKeyForStep(
                userDetails, instance.getInstituteId(), stepInstance.getStepId());
        if (roleKey == null) {
            throw new ForbiddenException("Access denied: your role has no access to this onboarding step");
        }
        // Same test submitStep already applies before accepting a write, hoisted here so a skip
        // (which has no such guard of its own) is covered and so a view-only role gets a
        // meaningful 403 instead of a generic one.
        if (requireEdit && !OnboardingRoleKey.ADMIN.name().equals(roleKey)
                && !onboardingStepInstanceService.isActionableForRole(
                        onboardingStepInstanceService.getStepDefinition(stepInstance), roleKey)) {
            throw new ForbiddenException("Access denied: your role can view but not edit this onboarding step");
        }
        return roleKey;
    }
}
