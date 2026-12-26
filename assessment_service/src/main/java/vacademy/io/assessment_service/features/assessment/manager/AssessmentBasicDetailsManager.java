package vacademy.io.assessment_service.features.assessment.manager;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.ObjectUtils;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentSaveResponseDto;
import vacademy.io.assessment_service.features.assessment.dto.create_assessment.AddAccessAssessmentDetailsDTO;
import vacademy.io.assessment_service.features.assessment.dto.create_assessment.AddQuestionsAssessmentDetailsDTO;
import vacademy.io.assessment_service.features.assessment.dto.create_assessment.AssessmentRegistrationsDto;
import vacademy.io.assessment_service.features.assessment.dto.create_assessment.BasicAssessmentDetailsDTO;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentInstituteMapping;
import vacademy.io.assessment_service.features.assessment.enums.AssessmentStatus;
import vacademy.io.assessment_service.features.assessment.enums.AssessmentVisibility;
import vacademy.io.assessment_service.features.assessment.omr.service.OmrPaperLoader;
import vacademy.io.assessment_service.features.assessment.omr.service.OmrSetService;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentInstituteMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.open_evaluation.policy.ApiCandidatePolicy;
import vacademy.io.assessment_service.features.question_core.enums.EvaluationTypes;
import vacademy.io.assessment_service.features.rich_text.entity.AssessmentRichTextData;
import vacademy.io.assessment_service.features.rich_text.enums.TextType;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.utils.RandomGenerator;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static vacademy.io.common.core.utils.DateUtil.convertStringToUTCDate;


@Component
public class AssessmentBasicDetailsManager {

    @Autowired
    AssessmentRepository assessmentRepository;

    @Autowired
    AssessmentInstituteMappingRepository assessmentInstituteMappingRepository;

    @Autowired
    vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher assessmentWorkflowEventPublisher;

    @Autowired
    vacademy.io.assessment_service.features.notification.service.LearnerAssessmentNoticeService learnerAssessmentNoticeService;

    @Autowired
    vacademy.io.assessment_service.features.proctoring.service.ProctoringConfigService proctoringConfigService;

    @Autowired
    OmrPaperLoader omrPaperLoader;

    @Autowired
    vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService examInterfaceService;

    @Autowired(required = false)
    vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService reportProfileService;

    public ResponseEntity<AssessmentSaveResponseDto> saveBasicAssessmentDetails(CustomUserDetails user, BasicAssessmentDetailsDTO basicAssessmentDetailsDTO, String assessmentId, String instituteId, String type) {

        if (!StringUtils.hasText(assessmentId))
            return handleNewAssessment(user, basicAssessmentDetailsDTO, assessmentId, instituteId, type);
        Optional<Assessment> assessmentOptional = assessmentRepository.findByAssessmentIdAndInstituteId(assessmentId, instituteId);
        if (assessmentOptional.isEmpty())
            return handleNewAssessment(user, basicAssessmentDetailsDTO, assessmentId, instituteId, type);

        return handleExistingAssessment(user, basicAssessmentDetailsDTO, assessmentOptional.get(), instituteId, type);
    }

    private ResponseEntity<AssessmentSaveResponseDto> handleExistingAssessment(CustomUserDetails user, BasicAssessmentDetailsDTO basicAssessmentDetailsDTO, Assessment assessment, String instituteId, String type) {
        if (!assessment.getPlayMode().equals(type)) throw new VacademyException("Assessment type cannot be changed");
        // First, so an invalid value is refused before any other field is touched.
        applyExamInterface(assessment, basicAssessmentDetailsDTO);
        applyReportOptions(assessment, basicAssessmentDetailsDTO);
        validateReportPages(basicAssessmentDetailsDTO);

        Optional.ofNullable(basicAssessmentDetailsDTO.getAssessmentPreviewTime()).ifPresent(assessment::setPreviewTime);
        Optional.ofNullable(basicAssessmentDetailsDTO.getSwitchSections()).ifPresent(assessment::setCanSwitchSection);
        Optional.ofNullable(basicAssessmentDetailsDTO.getHasOmrMode()).ifPresent(assessment::setOmrMode);
        Optional.ofNullable(basicAssessmentDetailsDTO.getDefaultReattemptCount()).ifPresent(assessment::setReattemptCount);
        Optional.ofNullable(basicAssessmentDetailsDTO.getAssessmentType()).ifPresent(assessment::setAssessmentType);
        if (!ObjectUtils.isEmpty(basicAssessmentDetailsDTO.getSubmissionType())) {
            assessment.setSubmissionType(basicAssessmentDetailsDTO.getSubmissionType());
        } else {
            assessment.setSubmissionType(EvaluationTypes.AUTO.name());
        }

        boolean apiExam = ApiCandidatePolicy.isApiExam(assessment);
        if (apiExam) {
            // Exams created through the partner API (spec 3.2, 12): evaluation type and
            // result type are owned by the API. AI marks must stay a draft until finalize
            // or Release Result, so result_type stays MANUAL (AUTO_AFTER_ASSESSMENT_END
            // would let the auto-release cron publish AI drafts), and a save that omits
            // evaluation_type must not reset it to AUTO.
            requireApiManagedFieldsUnchanged(assessment, basicAssessmentDetailsDTO);
        } else if (!ObjectUtils.isEmpty(basicAssessmentDetailsDTO.getEvaluationType())) {
            assessment.setEvaluationType(basicAssessmentDetailsDTO.getEvaluationType());
        } else {
            assessment.setEvaluationType(EvaluationTypes.AUTO.name());
        }
        Optional.ofNullable(basicAssessmentDetailsDTO.getRaiseReattemptRequest()).ifPresent(assessment::setCanRequestReattempt);
        Optional.ofNullable(basicAssessmentDetailsDTO.getRaiseTimeIncreaseRequest()).ifPresent(assessment::setCanRequestTimeIncrease);
        if (apiExam) {
            assessment.setResultType(API_RESULT_TYPE);
        } else {
            Optional.ofNullable(basicAssessmentDetailsDTO.getResultType()).ifPresent(assessment::setResultType);
        }
        // ifPresent, not a plain set: AI evaluation spends institute credits, so a
        // partial basic-details save must never flip it on or off by omission.
        Optional.ofNullable(basicAssessmentDetailsDTO.getAiEvaluationEnabled())
                .ifPresent(assessment::setAiEvaluationEnabled);
        Optional.ofNullable(basicAssessmentDetailsDTO.getAiEvaluationModel())
                .ifPresent(assessment::setAiEvaluationModel);
        // Same rule: absent leaves it alone; NONE clears it (stored as NULL).
        if (basicAssessmentDetailsDTO.getProctoringConfig() != null) {
            assessment.setProctoringConfig(proctoringConfigService.serialize(basicAssessmentDetailsDTO.getProctoringConfig()));
        }

        // The subject lives on the institute mapping, not the assessment. Load it
        // so subject changes are persisted on edit; without this the mapping is
        // never saved and the subject silently stays as it was ("N/A").
        AssessmentInstituteMapping assessmentInstituteMapping = assessmentInstituteMappingRepository
                .findByAssessmentIdAndInstituteId(assessment.getId(), instituteId)
                .orElse(null);
        addOrUpdateTestCreationData(assessment, assessmentInstituteMapping, basicAssessmentDetailsDTO.getTestCreation());
        addOrUpdateBoundationData(assessment, assessmentInstituteMapping, basicAssessmentDetailsDTO.getTestBoundation());

        assessment = assessmentRepository.save(assessment);
        if (assessmentInstituteMapping != null) {
            assessmentInstituteMappingRepository.save(assessmentInstituteMapping);
        }
        saveReportPages(assessment, instituteId, basicAssessmentDetailsDTO);
        return ResponseEntity.ok(new AssessmentSaveResponseDto(assessment.getId(), AssessmentStatus.DRAFT.name()));
    }

    private ResponseEntity<AssessmentSaveResponseDto> handleNewAssessment(CustomUserDetails user, BasicAssessmentDetailsDTO basicAssessmentDetailsDTO, String assessmentId, String instituteId, String type) {
        return handleNewAssessment(user, basicAssessmentDetailsDTO, assessmentId, instituteId, type, null, null);
    }

    /**
     * Creates the assessment row of an exam made through the partner API (spec 5, 7.1):
     * {@code source = 'API'} and {@code source_id = {key_id}} are set <b>before</b> the first
     * save, so the ASSESSMENT_CREATE workflow event already sees an API exam (and is
     * suppressed unless the institute opted in); result type is forced to MANUAL.
     * Everything else is the ordinary new-assessment path.
     */
    public ResponseEntity<AssessmentSaveResponseDto> createApiAssessment(CustomUserDetails user,
            BasicAssessmentDetailsDTO basicAssessmentDetailsDTO, String instituteId, String type, String apiKeyId) {
        if (!StringUtils.hasText(apiKeyId)) {
            throw new VacademyException("API key id is required for an API exam");
        }
        basicAssessmentDetailsDTO.setResultType(API_RESULT_TYPE);
        return handleNewAssessment(user, basicAssessmentDetailsDTO, null, instituteId, type,
                ApiCandidatePolicy.SOURCE_API, apiKeyId);
    }

    private ResponseEntity<AssessmentSaveResponseDto> handleNewAssessment(CustomUserDetails user, BasicAssessmentDetailsDTO basicAssessmentDetailsDTO, String assessmentId, String instituteId, String type, String source, String sourceId) {

        Assessment assessment = new Assessment();
        // First, so an invalid value is refused before anything is created.
        applyExamInterface(assessment, basicAssessmentDetailsDTO);
        applyReportOptions(assessment, basicAssessmentDetailsDTO);
        validateReportPages(basicAssessmentDetailsDTO);
        if (source != null) {
            assessment.setSource(source);
            assessment.setSourceId(sourceId);
        }
        AssessmentInstituteMapping assessmentInstituteMapping = new AssessmentInstituteMapping();
        assessmentInstituteMapping.setInstituteId(instituteId);
        assessmentInstituteMapping.setAssessmentUrl(RandomGenerator.generateNumber(6));
        assessment.setStatus(AssessmentStatus.DRAFT.name());
        assessment.setAssessmentType(basicAssessmentDetailsDTO.getAssessmentType());
        Optional.ofNullable(basicAssessmentDetailsDTO.getDefaultReattemptCount()).ifPresent(assessment::setReattemptCount);
        Optional.ofNullable(basicAssessmentDetailsDTO.getHasOmrMode()).ifPresent(assessment::setOmrMode);
        assessment.setPlayMode(type);
        assessment.setAssessmentVisibility(AssessmentVisibility.PRIVATE.name());
        Optional.ofNullable(basicAssessmentDetailsDTO.getAssessmentPreviewTime()).ifPresent(assessment::setPreviewTime);
        Optional.ofNullable(basicAssessmentDetailsDTO.getSwitchSections()).ifPresent(assessment::setCanSwitchSection);
        if (!ObjectUtils.isEmpty(basicAssessmentDetailsDTO.getSubmissionType())) {
            assessment.setSubmissionType(basicAssessmentDetailsDTO.getSubmissionType());
        } else {
            assessment.setSubmissionType(EvaluationTypes.AUTO.name());
        }

        if (!ObjectUtils.isEmpty(basicAssessmentDetailsDTO.getEvaluationType())) {
            assessment.setEvaluationType(basicAssessmentDetailsDTO.getEvaluationType());
        } else {
            assessment.setEvaluationType(EvaluationTypes.AUTO.name());
        }
        Optional.ofNullable(basicAssessmentDetailsDTO.getRaiseReattemptRequest()).ifPresent(assessment::setCanRequestReattempt);
        Optional.ofNullable(basicAssessmentDetailsDTO.getRaiseTimeIncreaseRequest()).ifPresent(assessment::setCanRequestTimeIncrease);
        Optional.ofNullable(basicAssessmentDetailsDTO.getResultType()).ifPresent(assessment::setResultType);
        // ifPresent, not a plain set: AI evaluation spends institute credits, so a
        // partial basic-details save must never flip it on or off by omission.
        Optional.ofNullable(basicAssessmentDetailsDTO.getAiEvaluationEnabled())
                .ifPresent(assessment::setAiEvaluationEnabled);
        Optional.ofNullable(basicAssessmentDetailsDTO.getAiEvaluationModel())
                .ifPresent(assessment::setAiEvaluationModel);
        // Same rule: absent leaves it alone; NONE clears it (stored as NULL).
        if (basicAssessmentDetailsDTO.getProctoringConfig() != null) {
            assessment.setProctoringConfig(proctoringConfigService.serialize(basicAssessmentDetailsDTO.getProctoringConfig()));
        }
        addOrUpdateTestCreationData(assessment, assessmentInstituteMapping, basicAssessmentDetailsDTO.getTestCreation());
        addOrUpdateBoundationData(assessment, assessmentInstituteMapping, basicAssessmentDetailsDTO.getTestBoundation());

        assessment = assessmentRepository.save(assessment);
        assessmentInstituteMapping.setAssessment(assessment);
        assessmentInstituteMappingRepository.save(assessmentInstituteMapping);

        // Trigger ASSESSMENT_CREATE workflow
        assessmentWorkflowEventPublisher.publishAssessmentCreated(assessment, instituteId,
                user != null ? user.getUserId() : null);

        // Last, after the create event: a failure here must not leave a test without it.
        saveReportPages(assessment, instituteId, basicAssessmentDetailsDTO);

        return ResponseEntity.ok(new AssessmentSaveResponseDto(assessment.getId(), AssessmentStatus.DRAFT.name()));
    }


    /**
     * Exam interface (V68). Absent (Java null) leaves the stored value alone, like
     * proctoring_config; an explicit JSON null (NullNode) or preset "default" clears it.
     * Invalid input is a 400, raised before anything is saved.
     */
    private void applyExamInterface(Assessment assessment, BasicAssessmentDetailsDTO dto) {
        if (dto.getExamInterface() == null) return;
        assessment.setExamInterface(examInterfaceService.toStoredJson(dto.getExamInterface()));
    }

    /**
     * Report options (V69). Absent (Java null) leaves the stored value alone; an
     * explicit JSON null clears it back to the institute default. Anything but an
     * object of booleans (plus the optional student_fields list) is a 400, raised
     * before anything is saved. Stored on this assessment's row only.
     */
    static void applyReportOptions(Assessment assessment, BasicAssessmentDetailsDTO dto) {
        com.fasterxml.jackson.databind.JsonNode options = dto.getReportOptions();
        if (options == null) return;
        if (options.isNull()) {
            assessment.setReportOptions(null);
            return;
        }
        try {
            vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions.validate(options);
        } catch (IllegalArgumentException e) {
            throw new VacademyException(org.springframework.http.HttpStatus.BAD_REQUEST, e.getMessage());
        }
        // Stored normalised (all four keys, or none when only student_fields is set and the
        // switches follow the institute default) so a reader never has to guess a default.
        com.fasterxml.jackson.databind.node.ObjectNode normalised =
                vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions.normalise(options);
        assessment.setReportOptions(normalised == null ? null : normalised.toString());
    }

    /** Report pages (Step 1, optional): a malformed value is a 400 raised before anything is saved. */
    static void validateReportPages(BasicAssessmentDetailsDTO dto) {
        com.fasterxml.jackson.databind.JsonNode pages = dto.getReportPages();
        if (pages == null || pages.isNull()) return;
        try {
            vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService.validatePagesRequest(pages);
        } catch (IllegalArgumentException e) {
            throw new VacademyException(org.springframework.http.HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * Saves the Step 1 report pages as this assessment's own report profile (shared pages are
     * copied, never edited in place; see ReportProfileService.savePagesForAssessment). Then
     * swaps the request's page data for a summary, because the controller writes the request
     * to the audit log and uploaded pages can be megabytes.
     */
    private void saveReportPages(Assessment assessment, String instituteId, BasicAssessmentDetailsDTO dto) {
        com.fasterxml.jackson.databind.JsonNode pages = dto.getReportPages();
        if (pages == null || pages.isNull() || reportProfileService == null) return;
        if (instituteId == null || instituteId.isBlank()) {
            throw new VacademyException(org.springframework.http.HttpStatus.BAD_REQUEST, "instituteId is required to save report pages");
        }
        String profileId;
        try {
            profileId = reportProfileService.savePagesForAssessment(instituteId, assessment.getId(), assessment.getName(), pages);
        } catch (IllegalArgumentException e) {
            throw new VacademyException(org.springframework.http.HttpStatus.BAD_REQUEST, e.getMessage());
        }
        dto.setReportPages(reportPagesAuditSummary(pages, profileId));
    }

    static com.fasterxml.jackson.databind.node.ObjectNode reportPagesAuditSummary(com.fasterxml.jackson.databind.JsonNode pages,
                                                                                  String profileId) {
        com.fasterxml.jackson.databind.node.ObjectNode summary =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        summary.put("mode", pages.path("mode").asText());
        if (profileId != null) summary.put("profile_id", profileId);
        summary.put("pages_before", pages.path("config").path("before").size());
        summary.put("pages_after", pages.path("config").path("after").size());
        return summary;
    }

    /** Result type every API exam keeps (spec 3.2): AI marks are a draft until released. */
    static final String API_RESULT_TYPE = "MANUAL";

    private static void requireApiManagedFieldsUnchanged(Assessment assessment, BasicAssessmentDetailsDTO dto) {
        String requestedResultType = dto.getResultType();
        if (StringUtils.hasText(requestedResultType) && !API_RESULT_TYPE.equalsIgnoreCase(requestedResultType)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "Result type of an exam created through the API is managed by the API and stays Manual.");
        }
        String requestedEvaluationType = dto.getEvaluationType();
        if (StringUtils.hasText(requestedEvaluationType)
                && !requestedEvaluationType.equalsIgnoreCase(assessment.getEvaluationType())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "Evaluation type of an exam created through the API cannot be changed.");
        }
    }

    private void addOrUpdateTestCreationData(Assessment assessment, AssessmentInstituteMapping assessmentInstituteMapping, BasicAssessmentDetailsDTO.TestCreation testCreation) {
        if (!ObjectUtils.isEmpty(testCreation)) {
            Optional.ofNullable(testCreation.getAssessmentName()).ifPresent(assessment::setName);
            if (assessmentInstituteMapping != null)
                Optional.ofNullable(testCreation.getSubjectId()).ifPresent(assessmentInstituteMapping::setSubjectId);
            Optional.ofNullable(testCreation.getAssessmentInstructionsHtml()).ifPresent((value) -> assessment.setInstructions(new AssessmentRichTextData(null, TextType.HTML.name(), value)));
        }
    }


    private void addOrUpdateBoundationData(Assessment assessment, AssessmentInstituteMapping assessmentInstituteMapping, BasicAssessmentDetailsDTO.LiveDateRange boundationData) {
        if (!ObjectUtils.isEmpty(boundationData)) {
            // The admin sends "" for a blank optional date, not null, and
            // DateUtil.convertStringToUTCDate("") returns `new Date()` — so an
            // unset window used to be stored as start = end = now, i.e. a survey
            // that was already over the moment it was created. Treat blank as
            // "leave the bound unset"; a NULL bound means no limit on that side.
            if (StringUtils.hasText(boundationData.getStartDate())) {
                assessment.setBoundStartTime(convertStringToUTCDate(boundationData.getStartDate()));
            }
            if (StringUtils.hasText(boundationData.getEndDate())) {
                assessment.setBoundEndTime(convertStringToUTCDate(boundationData.getEndDate()));
            }
        }
    }

    public ResponseEntity<AssessmentSaveResponseDto> saveQuestionsToAssessment(CustomUserDetails user, AddQuestionsAssessmentDetailsDTO basicAssessmentDetailsDTO, String assessmentId, String instituteId, String type) {
        return ResponseEntity.ok(null);
    }

    public ResponseEntity<AssessmentSaveResponseDto> saveParticipantsToAssessment(CustomUserDetails user, AssessmentRegistrationsDto basicAssessmentDetailsDTO, String assessmentId, String instituteId, String type) {
        return ResponseEntity.ok(null);

    }

    public ResponseEntity<AssessmentSaveResponseDto> publishAssessment(CustomUserDetails user, Map<String, String> data, String assessmentId, String instituteId, String type) {
        if (!StringUtils.hasText(assessmentId))
            throw new VacademyException("Assessment Id cannot be empty");
        Optional<Assessment> assessmentOptional = assessmentRepository.findByAssessmentIdAndInstituteId(assessmentId, instituteId);
        if (assessmentOptional.isEmpty())
            throw new VacademyException("Assessment not found");

        // Todo: Verify Assessment Details based on type
        Assessment assessment = assessmentOptional.get();
        // An OMR paper must fit on a bubble sheet: single-correct MCQs with 2-5 options,
        // at most 200 of them. Refused here rather than when the sheets are printed.
        if (Boolean.TRUE.equals(assessment.getOmrMode())) {
            List<String> omrIssues = OmrSetService.paperIssues(omrPaperLoader.load(assessmentId));
            if (!omrIssues.isEmpty()) {
                throw new VacademyException("This OMR assessment cannot be published yet: " + String.join(". ", omrIssues));
            }
        }
        // Publish is idempotent — the endpoint can be hit again on an already-published
        // assessment. Only an actual DRAFT -> PUBLISHED transition should notify anyone,
        // otherwise a re-publish re-blasts every registered learner.
        // A test hidden from learners stays hidden: Publish at the end of an edit saves the
        // edit, it does not show the test again (the Show to learners switch does that).
        boolean hiddenFromLearners = AssessmentStatus.HIDDEN.name().equals(assessment.getStatus());
        boolean wasUnpublished = !hiddenFromLearners
                && !AssessmentStatus.PUBLISHED.name().equals(assessment.getStatus());
        if (!hiddenFromLearners) {
            assessment.setStatus(AssessmentStatus.PUBLISHED.name());
        }
        assessment = assessmentRepository.save(assessment);

        // Trigger ASSESSMENT_PUBLISHED workflow
        if (wasUnpublished) {
            assessmentWorkflowEventPublisher.publishAssessmentPublished(assessment, instituteId,
                    user != null ? user.getUserId() : null);
            // "When Assessment is created" email to learners the admin registered one by one.
            learnerAssessmentNoticeService.sendAssignedOnPublish(assessment.getId());
        }

        return ResponseEntity.ok(new AssessmentSaveResponseDto(assessment.getId(), assessment.getStatus()));
    }

    /**
     * Hide a published test from learners, or show it again. Only PUBLISHED and HIDDEN move;
     * drafts, deleted tests and exams created through the partner API are refused. Showing it
     * again does not go through publish, so no workflow, email or reminder is sent twice.
     */
    public ResponseEntity<AssessmentSaveResponseDto> setHiddenFromLearners(String assessmentId, String instituteId, boolean hidden) {
        if (!StringUtils.hasText(assessmentId))
            throw new VacademyException("Assessment Id cannot be empty");
        Assessment assessment = assessmentRepository.findByAssessmentIdAndInstituteId(assessmentId, instituteId)
                .orElseThrow(() -> new VacademyException("Assessment not found"));
        if (ApiCandidatePolicy.isApiExam(assessment))
            throw new VacademyException("An exam created through the API cannot be hidden from learners");

        String from = hidden ? AssessmentStatus.PUBLISHED.name() : AssessmentStatus.HIDDEN.name();
        String to = hidden ? AssessmentStatus.HIDDEN.name() : AssessmentStatus.PUBLISHED.name();
        if (to.equals(assessment.getStatus()))
            return ResponseEntity.ok(new AssessmentSaveResponseDto(assessmentId, to));
        if (!from.equals(assessment.getStatus()))
            throw new VacademyException("Only a published assessment can be hidden from learners");
        if (assessmentRepository.updateStatusIfCurrent(assessmentId, from, to) == 0)
            throw new VacademyException("The assessment changed meanwhile. Reload and try again");
        return ResponseEntity.ok(new AssessmentSaveResponseDto(assessmentId, to));
    }

    public ResponseEntity<AssessmentSaveResponseDto> saveAccessToAssessment(CustomUserDetails user, AddAccessAssessmentDetailsDTO addAccessAssessmentDetailsDTO, String assessmentId, String instituteId, String type) {
        return ResponseEntity.ok(null);
    }
}
