package vacademy.io.assessment_service.features.learner_assessment.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.features.assessment.dto.LeaderBoardDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.StudentReportFilter;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.*;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.enums.ReleaseResultStatusEnum;
import vacademy.io.assessment_service.features.assessment.enums.ResultTypeEnum;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentParticipantsManager;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.bulk_entry_services.QuestionAssessmentSectionMappingService;
import vacademy.io.assessment_service.features.learner_assessment.dto.*;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.AssessmentOverviewSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.LeaderBoardSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.MarksRankSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.SectionAggregateSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.SectionSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.learner_assessment.repository.ReleasedClassFiguresRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.*;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class LearnerReportService {

    @Autowired
    private StudentAttemptRepository studentAttemptRepository;

    @Autowired
    private AssessmentUserRegistrationRepository registrationRepository;

    @Autowired
    private AssessmentParticipantsManager assessmentParticipantsManager;

    @Autowired
    private AssessmentRepository assessmentRepository;

    @Autowired
    private SectionRepository sectionRepository;

    @Autowired
    private QuestionWiseMarksRepository questionWiseMarksRepository;

    @Autowired(required = false)
    private vacademy.io.assessment_service.features.assessment.service.evaluation_ai.DashboardChoiceGroups choiceGroups;

    @Autowired
    private vacademy.io.assessment_service.features.assessment.repository.CopyCheckLayoutRepository copyCheckLayoutRepository;

    @Autowired
    private vacademy.io.assessment_service.features.assessment.service.ReportPdfRenderService reportPdfRenderService;

    @Autowired
    private vacademy.io.assessment_service.features.assessment.service.AiReportHtmlBuilder aiReportHtmlBuilder;

    /** The 2026-10 AI report; also answers "is there an AI report?" for the one-report rule. */
    @Autowired
    private vacademy.io.assessment_service.features.assessment.service.aireport.AiReportPdfService aiReportPdfService;

    @Autowired
    private vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService reportProfileService;

    @Autowired
    private vacademy.io.common.media.service.FileService fileService;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private LearnerReportService self;

    @Autowired
    private vacademy.io.assessment_service.features.client.AdminCoreServiceClient adminCoreServiceClient;

    @Autowired
    private QuestionAssessmentSectionMappingService questionAssessmentSectionMappingService;

    /** The rules of the learner result routes; each class names its switch. */
    @Autowired
    private ResultBeforeEnd resultBeforeEnd;

    @Autowired
    private ReportInstitute reportInstitute;

    @Autowired
    private LeaderboardRelease leaderboardRelease;

    @Autowired
    private ReleasedClassFiguresRepository releasedClassFigures;

    private static final int TOP_RANKS_COUNT = 2;
    private static final int SURROUNDING_WINDOW = 3;

    /**
     * Validates that the current user owns the given attempt and report is released.
     */
    /**
     * The AI-annotated copy for the learner: the OCR layout map + every
     * annotation (tick/cross/circle/margin note) across all questions, so the
     * learner app can overlay them on the student's own submitted answer sheet.
     * Ownership-checked; returns empty layout/annotations when the attempt was
     * not AI-evaluated.
     */
    public LearnerAnnotatedCopyDto getAnnotatedCopy(CustomUserDetails user, String assessmentId, String attemptId) {
        ownAttempt("annotated-copy", user, assessmentId, attemptId);

        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        com.fasterxml.jackson.databind.JsonNode layoutMap = copyCheckLayoutRepository.findByAttemptId(attemptId)
                .map(layout -> {
                    try {
                        return layout.getLayoutJson() != null ? mapper.readTree(layout.getLayoutJson()) : null;
                    } catch (Exception e) {
                        log.warn("Bad layout_json for attempt {}: {}", attemptId, e.getMessage());
                        return null;
                    }
                })
                .orElse(null);

        List<com.fasterxml.jackson.databind.JsonNode> annotations = new ArrayList<>();
        for (QuestionWiseMarks marks : questionWiseMarksRepository.findByStudentAttemptId(attemptId)) {
            String aiJson = marks.getAiEvaluationDetailsJson();
            if (aiJson == null || aiJson.isBlank()) {
                continue;
            }
            try {
                com.fasterxml.jackson.databind.JsonNode node = mapper.readTree(aiJson);
                if (node.has("annotations") && node.get("annotations").isArray()) {
                    String questionId = marks.getQuestion() != null ? marks.getQuestion().getId() : null;
                    for (com.fasterxml.jackson.databind.JsonNode ann : node.get("annotations")) {
                        if (ann.isObject() && questionId != null) {
                            ((com.fasterxml.jackson.databind.node.ObjectNode) ann).put("question_id", questionId);
                        }
                        annotations.add(ann);
                    }
                }
            } catch (Exception ignored) {
                // Skip questions whose verdict JSON can't be parsed.
            }
        }

        return LearnerAnnotatedCopyDto.builder()
                .layoutMap(layoutMap)
                .annotations(annotations)
                .build();
    }

    /** What the shared check has loaded: the caller's registration for the test, and their attempt. */
    private record OwnAttempt(AssessmentUserRegistration registration, StudentAttempt attempt) {
        Assessment test() {
            return registration.getAssessment();
        }
    }

    /** The shared check of the result routes, then {@link ResultBeforeEnd} under the route's name. */
    private OwnAttempt ownAttempt(String route, CustomUserDetails user, String assessmentId, String attemptId) {
        OwnAttempt own = validateOwnershipAndAccess(user.getUserId(), assessmentId, attemptId);
        VacademyException refused = resultBeforeEnd.refusal(route, user, assessmentId, own.test(), own.attempt());
        if (refused != null) {
            throw refused;
        }
        return own;
    }

    private OwnAttempt validateOwnershipAndAccess(String userId, String assessmentId, String attemptId) {
        Optional<AssessmentUserRegistration> registration = registrationRepository
                .findTopByUserIdAndAssessmentId(userId, assessmentId);

        if (registration.isEmpty()) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You are not registered for this assessment");
        }

        Optional<StudentAttempt> attempt = studentAttemptRepository.findById(attemptId);
        if (attempt.isEmpty()) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Attempt not found");
        }

        if (!attempt.get().getRegistration().getId().equals(registration.get().getId())) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this attempt");
        }

        // Same rule the learner UI applies (AssessmentCard, assessment-slide-viewer):
        // on a MANUAL result type nothing is visible until the teacher releases.
        // The list endpoint hands the learner their attempt id on the "Pending
        // evaluation" row, so without this the detail, comparison, annotated-copy
        // and PDF endpoints would serve the AI's (or an evaluator's) marks before
        // release to anyone who calls them directly. AUTO result types are
        // deliberately NOT gated here: the card offers "Show report" for them
        // regardless of release status, and refusing would break that button -
        // unless the attempt is explicitly held (PENDING) for a teacher, or the
        // result type is AUTO_AFTER_ASSESSMENT_END and the end date is still ahead.
        if (isHeldManualResult(registration.get().getAssessment(), attempt.get())) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "Result has not been released yet");
        }

        return new OwnAttempt(registration.get(), attempt.get());
    }

    static boolean isHeldManualResult(Assessment assessment, StudentAttempt attempt) {
        if (ReleaseResultStatusEnum.PENDING.name().equals(attempt.getReportReleaseStatus())) {
            // Explicitly held for a teacher on any result type: an uploaded copy, or
            // an online attempt whose written answers the AI is grading.
            return true;
        }
        // NO_AUTO_RELEASE is auto-marked but released by hand, so it is held like MANUAL.
        boolean heldForRelease = assessment != null
                && (ResultTypeEnum.MANUAL.name().equals(assessment.getResultType())
                        || "NO_AUTO_RELEASE".equals(assessment.getResultType()))
                && !ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus());
        return heldForRelease || isHeldUntilAssessmentEnd(assessment, attempt, new Date());
    }

    /**
     * AUTO_AFTER_ASSESSMENT_END: an attempt submitted before the end date keeps a NULL
     * release status until the hourly job marks it RELEASED after the end, so the end
     * date itself is the gate. Without it the report opened the moment the learner
     * submitted. Mock and practice tests are released on submission (they never end),
     * and a missing or 9999 end date holds nothing. Same rule as the learner card
     * (survey-card-state.ts isHeldUntilAssessmentEnd).
     */
    static boolean isHeldUntilAssessmentEnd(Assessment assessment, StudentAttempt attempt, Date now) {
        if (assessment == null || !ResultTypeEnum.AUTO_AFTER_ASSESSMENT_END.name().equals(assessment.getResultType())) {
            return false;
        }
        if (ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus())) return false;
        String playMode = assessment.getPlayMode() == null ? "" : assessment.getPlayMode().toUpperCase();
        if (vacademy.io.assessment_service.features.assessment.service.StudentAttemptService.OPEN_ENDED_PLAY_MODES.contains(playMode)) return false;
        Date end = assessment.getBoundEndTime();
        if (end == null || end.toInstant().atZone(java.time.ZoneOffset.UTC).getYear() >= 9000) return false;
        return !now.after(end);
    }

    /**
     * Get paginated list of own assessment reports.
     */
    public ResponseEntity<Page<StudentReportDto>> getStudentReportList(CustomUserDetails user, String instituteId,
                                                                        StudentReportFilter filter, int pageNo, int pageSize) {
        Pageable pageable = PageRequest.of(pageNo, pageSize);

        List<String> statusList = filter.getStatus() != null ? filter.getStatus() : List.of("ENDED");
        List<String> releaseStatus = filter.getReleaseResultStatus() != null ? filter.getReleaseResultStatus() : List.of("RELEASED");
        List<String> assessmentTypes = filter.getAssessmentType();

        boolean oldestFirst = isOldestFirst(filter);

        Page<StudentReportDto> reports;
        if (StringUtils.hasText(filter.getName())) {
            reports = studentAttemptRepository.findAssessmentForUserWithFilterAndSearch(
                    true, filter.getName(), user.getUserId(), instituteId, statusList, releaseStatus, assessmentTypes,
                    false, List.of(""), oldestFirst, pageable);
        } else {
            reports = studentAttemptRepository.findAssessmentForUserWithFilter(
                    true, user.getUserId(), instituteId, statusList, releaseStatus, assessmentTypes,
                    false, List.of(""), oldestFirst, pageable);
        }

        return ResponseEntity.ok(reports);
    }

    /**
     * The learner list is newest first; {@code sort_columns: {"attempt_date": "ASC"}} asks for
     * oldest first. Any other sort value keeps the default.
     */
    static boolean isOldestFirst(StudentReportFilter filter) {
        Map<String, String> sort = filter == null ? null : filter.getSortColumns();
        if (sort == null) return false;
        String direction = sort.containsKey("attempt_date") ? sort.get("attempt_date") : sort.get("attemptDate");
        return "ASC".equalsIgnoreCase(direction);
    }

    /**
     * Get detailed report for own attempt.
     */
    public ResponseEntity<StudentReportOverallDetailDto> getStudentReportDetail(CustomUserDetails user, String assessmentId,
                                                                                 String attemptId, String instituteId) {
        OwnAttempt own = ownAttempt("detail", user, assessmentId, attemptId);
        ReportInstitute.Report report = reportInstitute.resolve("detail", user, assessmentId, own.registration(), instituteId);

        StudentReportOverallDetailDto reportDetail = assessmentParticipantsManager
                .createStudentReportDetailResponse(assessmentId, attemptId, report.institute());
        // The assessment's report options decide what leaves the server, not just
        // what the app draws: a hidden correct answer must not be in the payload.
        ReportOptions options = report.settings() != null ? report.settings().options()
                : reportProfileService.reportOptions(assessmentId, report.institute());
        options.stripFrom(reportDetail);

        return ResponseEntity.ok(reportDetail);
    }

    /**
     * Get comparison data: student vs batch performance.
     */
    public ResponseEntity<StudentComparisonDto> getComparisonData(CustomUserDetails user, String assessmentId,
                                                                    String attemptId, String instituteId) {
        OwnAttempt own = ownAttempt("comparison", user, assessmentId, attemptId);
        ReportInstitute.Report report = reportInstitute.resolve("comparison", user, assessmentId, own.registration(), instituteId);
        LeaderboardRelease.Rows rows = leaderboardRelease.rows("comparison", user, assessmentId, own.test(), own.attempt());
        StudentComparisonDto comparison = comparisonData(user.getUserId(), assessmentId, attemptId, report.institute(), rows);
        if (comparison != null) {
            comparison.setQuestionWiseHidden(report.settings() != null ? !report.settings().options().showQuestionWise()
                    : reportProfileService.hideQuestionWise(assessmentId, report.institute()));
        }
        return ResponseEntity.ok(comparison);
    }

    /** The cached comparison of the rows asked for. */
    private StudentComparisonDto comparisonData(String userId, String assessmentId, String attemptId,
                                                String instituteId, LeaderboardRelease.Rows rows) {
        return rows.ended()
                ? self.buildEndedComparisonData(userId, assessmentId, attemptId, instituteId, rows.releasedOnly())
                : self.buildComparisonData(userId, assessmentId, attemptId, instituteId);
    }

    /**
     * Core comparison data builder — cached for 15 minutes per attempt: the class
     * figures of every started attempt, as loadClassContext +
     * buildComparisonFromContext. Its callers depend on the signature and on
     * @Cacheable:
     * <ul>
     * <li>in this class, through comparisonData(): the /comparison endpoint, the
     * learner's normal PDF and the older AI-report layout. Once
     * {@link LeaderboardRelease} is enforced they ask buildEndedComparisonData
     * instead, except for platform super admins and when the rule could not be
     * decided;</li>
     * <li>in every mode, the profile previews (ReportProfileController), the staff
     * downloads (AdminExportManager),
     * AssessmentDataEnrichmentService.addComparisonContext and
     * StudentAnalysisInternalService (admin_core v2 student report, via HMAC).</li>
     * </ul>
     * The release flow, the bulk export and the copy-check context take
     * loadClassContext directly and do not come through here.
     *
     * Self-invocation note: loadClassContext/buildComparisonFromContext below
     * are plain `this.` calls, which is correct — neither carries
     * @Cacheable/@Async/@Transactional, so no proxy is required. If either
     * ever gains such an annotation, route the call through the `self` field
     * instead (do not silently rely on `this.`).
     */
    @Cacheable(value = "comparisonData", key = "#assessmentId + ':' + #attemptId")
    public StudentComparisonDto buildComparisonData(String userId, String assessmentId,
                                                     String attemptId, String instituteId) {
        ReportClassContext ctx = loadClassContext(assessmentId, instituteId);
        if (ctx == null || ctx.getOverview() == null) return null; // preserves prior null-on-missing-overview behaviour
        return buildComparisonFromContext(ctx, attemptId, userId);
    }

    /**
     * {@link #buildComparisonData} with the class figures built from ended attempts whose result
     * is open (see {@link LeaderboardRelease}). Kept under keys of its own, which carry the
     * institute and the release flag, so the two kinds never answer for each other; an empty
     * answer is not kept.
     */
    @Cacheable(value = "comparisonData", unless = "#result == null",
            key = "'ended:' + #assessmentId + ':' + #attemptId + ':' + #instituteId + ':' + #releasedOnly")
    public StudentComparisonDto buildEndedComparisonData(String userId, String assessmentId, String attemptId,
                                                         String instituteId, boolean releasedOnly) {
        LeaderboardRelease.Rows rows = new LeaderboardRelease.Rows(true, releasedOnly);
        ReportClassContext ctx = loadClassContext(assessmentId, instituteId, rows);
        if (ctx == null || ctx.getOverview() == null) return null;
        return buildComparisonFromContext(ctx, attemptId, userId, rows);
    }

    /**
     * Builds the assessment-wide (class-level) context once. ~7 queries plus
     * two best-effort external calls (option distribution, branding). Not
     * @Transactional — each call is a discrete, fully-materialised repository
     * read/HTTP call; wrapping them in one transaction would hold a DB
     * connection across the branding HTTP round trip (plan C1).
     *
     * Not cached — the Spring cache is evicted wholesale on every attempt
     * update (plan C11), which makes it unusable as job-scoped state for the
     * bulk export worker. Callers that want caching go through
     * buildComparisonData, which is @Cacheable per-attempt.
     */
    public ReportClassContext loadClassContext(String assessmentId, String instituteId) {
        return loadClassContext(assessmentId, instituteId, LeaderboardRelease.Rows.EVERY_STARTED);
    }

    /** {@code rows} chooses the attempts the class figures are built from; the steps are the same. */
    private ReportClassContext loadClassContext(String assessmentId, String instituteId, LeaderboardRelease.Rows rows) {
        AssessmentOverviewDto overviewProjection = rows.ended()
                ? releasedClassFigures.findAssessmentOverviewDetails(assessmentId, instituteId, rows.releasedOnly())
                : studentAttemptRepository.findAssessmentOverviewDetails(assessmentId, instituteId);
        if (overviewProjection == null) {
            return ReportClassContext.builder()
                    .assessmentId(assessmentId)
                    .instituteId(instituteId)
                    .build();
        }
        AssessmentOverviewSnapshot overview = AssessmentOverviewSnapshot.from(overviewProjection);

        List<MarksRankDto> marksDistributionRaw = rows.ended()
                ? releasedClassFigures.findMarkRankForAssessment(assessmentId, instituteId, rows.releasedOnly())
                : studentAttemptRepository.findMarkRankForAssessment(assessmentId, instituteId);
        List<MarksRankDto> marksDistribution = marksDistributionRaw.stream()
                .map(m -> (MarksRankDto) MarksRankSnapshot.from(m))
                .collect(Collectors.toList());

        List<LeaderBoardDto> fullLeaderboardRaw = leaderboardRows(assessmentId, instituteId, rows);
        List<LeaderBoardDto> fullLeaderboard = fullLeaderboardRaw.stream()
                .map(l -> (LeaderBoardDto) LeaderBoardSnapshot.from(l))
                .collect(Collectors.toList());

        StructuralData structural = loadStructuralData(assessmentId, instituteId, rows);
        List<SectionSnapshot> sections = structural.sections();
        Map<String, SectionAggregateSnapshot> sectionAggregation = structural.sectionAggregation();

        String assessmentName = assessmentRepository.findById(assessmentId).map(Assessment::getName).orElse(null);

        ReportBrandingDto branding = null;
        try {
            branding = adminCoreServiceClient.getReportBranding(instituteId);
        } catch (Exception e) {
            log.warn("[report-context] Failed to fetch report branding for institute {}: {}", instituteId, e.getMessage());
        }

        // Derive total marks from section totals — same fallback as the
        // pre-PR2 per-student derivation (sum > 0 ? sum : 100.0).
        double totalMarksSum = sections.stream()
                .mapToDouble(s -> s.totalMarks() != null ? s.totalMarks() : 0.0)
                .sum();
        Double totalMarks = totalMarksSum > 0 ? totalMarksSum : 100.0;

        double classAccuracy = 0.0;
        if (overview.getTotalParticipants() != null && overview.getTotalParticipants() > 0
                && overview.getAverageMarks() != null && totalMarks > 0) {
            classAccuracy = Math.max(0.0, Math.min(100.0, (overview.getAverageMarks() / totalMarks) * 100.0));
        }

        Double highestMarks = 0.0;
        Double lowestMarks = 0.0;
        if (!marksDistribution.isEmpty()) {
            Double first = marksDistribution.get(0).getMarks();
            Double last = marksDistribution.get(marksDistribution.size() - 1).getMarks();
            highestMarks = first != null ? first : 0.0;
            lowestMarks = last != null ? last : 0.0;
        }

        return ReportClassContext.builder()
                .assessmentId(assessmentId)
                .instituteId(instituteId)
                .assessmentName(assessmentName)
                .overview(overview)
                .marksDistribution(marksDistribution)
                .fullLeaderboard(fullLeaderboard)
                .sectionAggregation(sectionAggregation)
                .totalMarks(totalMarks)
                .classAccuracy(Math.round(classAccuracy * 10.0) / 10.0)
                .highestMarks(highestMarks)
                .lowestMarks(lowestMarks)
                .branding(branding)
                .sections(sections)
                .questionOrderByQuestionAndSection(structural.questionOrderByQuestionAndSection())
                .optionDistribution(structural.optionDistribution())
                .build();
    }

    /**
     * The @JsonIgnore'd, non-snapshotted part of {@link ReportClassContext}:
     * sections, question order, and option distribution. Immutable for a
     * published assessment and cheap to re-query (plan §6.3 / ARCHITECTURE.md
     * §9), so this is deliberately factored out — the bulk-export worker calls
     * it directly on resume ({@code ReportZipExportService.hydrateNonSnapshotted})
     * instead of paying for the full 7-query + 2-HTTP-call
     * {@link #loadClassContext} just to discard the snapshotted half.
     */
    public StructuralData loadStructuralData(String assessmentId, String instituteId) {
        return loadStructuralData(assessmentId, instituteId, LeaderboardRelease.Rows.EVERY_STARTED);
    }

    private StructuralData loadStructuralData(String assessmentId, String instituteId, LeaderboardRelease.Rows rows) {
        List<Section> sectionEntities = sectionRepository.findByAssessmentIdAndStatusNotIn(assessmentId, List.of("DELETED"));
        List<String> sectionIds = sectionEntities.stream().map(Section::getId).collect(Collectors.toList());
        List<SectionSnapshot> sections = sectionEntities.stream()
                .map(s -> new SectionSnapshot(s.getId(), s.getName(), s.getTotalMarks(), s.getCutOffMarks(), s.getSectionOrder()))
                .collect(Collectors.toList());

        Map<String, SectionAggregateSnapshot> sectionAggregation = new HashMap<>();
        if (!sectionIds.isEmpty()) {
            List<Object[]> aggregations = rows.ended()
                    ? releasedClassFigures.findSectionWiseAggregation(assessmentId, instituteId, sectionIds, rows.releasedOnly())
                    : questionWiseMarksRepository.findSectionWiseAggregation(assessmentId, instituteId, sectionIds);
            for (Object[] row : aggregations) {
                SectionAggregateSnapshot snap = SectionAggregateSnapshot.from(row);
                sectionAggregation.put(snap.sectionId(), snap);
            }
            applyChoiceToSectionFigures(assessmentId, instituteId, sectionIds, sectionAggregation, rows);
        }

        Map<String, Integer> questionOrderByQuestionAndSection = new HashMap<>();
        if (!sectionIds.isEmpty()) {
            List<QuestionAssessmentSectionMapping> mappings = questionAssessmentSectionMappingService
                    .getQuestionAssessmentSectionMappingBySectionIds(sectionIds);
            questionOrderByQuestionAndSection.putAll(buildQuestionOrderMap(mappings));
        }

        Map<String, Map<String, Double>> optionDistribution = new HashMap<>();
        try {
            optionDistribution = rows.ended()
                    ? self.computeEndedOptionDistribution(assessmentId, rows.releasedOnly())
                    : self.computeOptionDistribution(assessmentId);
        } catch (Exception e) {
            log.warn("[report-context] Failed to compute option distribution for assessment {}: {}", assessmentId, e.getMessage());
        }

        return new StructuralData(sections, sectionAggregation, questionOrderByQuestionAndSection, optionDistribution);
    }

    /** Under "any N of M" the class's section figures leave each learner's extra answers out. */
    private void applyChoiceToSectionFigures(String assessmentId, String instituteId, List<String> sectionIds,
                                             Map<String, SectionAggregateSnapshot> sectionAggregation,
                                             LeaderboardRelease.Rows rows) {
        if (choiceGroups == null) return;
        var groups = choiceGroups.groups(assessmentId);
        if (groups.isEmpty()) return;
        List<Object[]> answerRows = rows.ended()
                ? releasedClassFigures.findSectionAnswerMarks(assessmentId, instituteId, sectionIds, rows.releasedOnly())
                : questionWiseMarksRepository.findSectionAnswerMarks(assessmentId, instituteId, sectionIds);
        var answers = answerRows.stream()
                .map(r -> new vacademy.io.assessment_service.features.assessment.service.evaluation_ai.DashboardChoiceGroups.Answer((String) r[0], (String) r[1], (String) r[2],
                        r[3] == null ? 0.0 : ((Number) r[3]).doubleValue(),
                        r[4] == null ? null : ((Number) r[4]).doubleValue()))
                .toList();
        choiceGroups.sectionFigures(groups, answers).forEach((section, figure) -> sectionAggregation.computeIfPresent(
                section, (k, s) -> new SectionAggregateSnapshot(s.sectionId(), figure.average(), figure.highest(),
                        s.totalCorrect(), s.totalQuestions())));
    }

    public record StructuralData(List<SectionSnapshot> sections,
                                  Map<String, SectionAggregateSnapshot> sectionAggregation,
                                  Map<String, Integer> questionOrderByQuestionAndSection,
                                  Map<String, Map<String, Double>> optionDistribution) {
    }

    // Same merge rule as AssessmentParticipantsManager.buildQuestionOrderMap (PR1,
    // X8): findByQuestionIdAndSectionId is ORDER BY created_at DESC LIMIT 1, but
    // the bulk loader is unordered/undeduped, so ties are broken on greatest
    // createdAt to reproduce that pick.
    private static Map<String, Integer> buildQuestionOrderMap(List<QuestionAssessmentSectionMapping> mappings) {
        Map<String, QuestionAssessmentSectionMapping> newest = new HashMap<>();
        for (QuestionAssessmentSectionMapping m : mappings) {
            if (m.getQuestion() == null || m.getSection() == null) continue;
            String key = ReportClassContext.mappingKey(m.getQuestion().getId(), m.getSection().getId());
            newest.merge(key, m, (a, b) -> {
                Date da = a.getCreatedAt();
                Date db = b.getCreatedAt();
                if (da == null) return b;
                if (db == null) return a;
                return db.after(da) ? b : a;
            });
        }
        Map<String, Integer> out = new HashMap<>(newest.size() * 2);
        newest.forEach((k, m) -> out.put(k, m.getQuestionOrder()));
        return out;
    }

    /**
     * Per-student comparison, given an already-loaded class context. 2 queries
     * (student overall detail + student's own question-wise marks for section
     * comparison). Not cached — the caller already holds the context.
     */
    public StudentComparisonDto buildComparisonFromContext(ReportClassContext ctx, String attemptId, String userId) {
        return buildComparisonFromContext(ctx, attemptId, userId, LeaderboardRelease.Rows.EVERY_STARTED);
    }

    private StudentComparisonDto buildComparisonFromContext(ReportClassContext ctx, String attemptId, String userId,
                                                            LeaderboardRelease.Rows rows) {
        ParticipantsQuestionOverallDetailDto studentDetail = rows.ended()
                ? releasedClassFigures.findParticipantsQuestionOverallDetails(ctx.getAssessmentId(),
                        ctx.getInstituteId(), attemptId, rows.releasedOnly())
                : studentAttemptRepository.findParticipantsQuestionOverallDetails(ctx.getAssessmentId(),
                        ctx.getInstituteId(), attemptId);
        if (studentDetail == null) return null;

        SmartLeaderboardDto smartLeaderboard = buildSmartLeaderboard(ctx.getFullLeaderboard(), userId);

        List<SectionComparisonDto> sectionComparisons = buildSectionComparisonFromContext(ctx, attemptId,
                studentDetail.getAchievedMarks());

        Double totalMarks = ctx.getTotalMarks();

        double studentMarksAchieved = studentDetail.getAchievedMarks() != null ? studentDetail.getAchievedMarks() : 0.0;
        double studentAccuracy = totalMarks != null && totalMarks > 0
                ? Math.max(0.0, Math.min(100.0, (studentMarksAchieved * 100.0) / totalMarks))
                : 0.0;

        return StudentComparisonDto.builder()
                .startTime(studentDetail.getStartTime())
                .submitTime(studentDetail.getSubmitTime())
                .studentRank(studentDetail.getRank())
                .studentPercentile(studentDetail.getPercentile())
                .studentMarks(studentDetail.getAchievedMarks())
                .totalMarks(totalMarks)
                .totalParticipants(ctx.getOverview() != null ? ctx.getOverview().getTotalParticipants() : null)
                .averageMarks(ctx.getOverview() != null ? ctx.getOverview().getAverageMarks() : null)
                .highestMarks(ctx.getHighestMarks())
                .lowestMarks(ctx.getLowestMarks())
                .averageDuration(ctx.getOverview() != null ? ctx.getOverview().getAverageDuration() : null)
                .studentDuration(studentDetail.getCompletionTimeInSeconds())
                .studentAccuracy(Math.round(studentAccuracy * 10.0) / 10.0)
                .classAccuracy(ctx.getClassAccuracy())
                .marksDistribution(ctx.getMarksDistribution())
                .sectionWiseComparison(sectionComparisons)
                .leaderboard(smartLeaderboard)
                .build();
    }

    /**
     * Get student-facing smart leaderboard. {@code caller} is who asks, as {@link LeaderboardAccess} found them.
     */
    public ResponseEntity<SmartLeaderboardDto> getStudentLeaderboard(CustomUserDetails user, String assessmentId,
                                                                      String instituteId, LeaderboardCaller caller) {
        LeaderboardRelease.Rows rows = leaderboardRelease.leaderboardRows(user, assessmentId, caller,
                () -> assessmentRepository.findById(assessmentId).orElse(null));
        List<LeaderBoardDto> fullLeaderboard = leaderboardRows(assessmentId, instituteId, rows);
        SmartLeaderboardDto smartLeaderboard = buildSmartLeaderboard(fullLeaderboard, user.getUserId());
        return ResponseEntity.ok(smartLeaderboard);
    }

    private List<LeaderBoardDto> leaderboardRows(String assessmentId, String instituteId, LeaderboardRelease.Rows rows) {
        return rows.ended()
                ? releasedClassFigures.findLeaderBoardForAssessmentAndInstituteId(assessmentId, instituteId,
                        List.of("ACTIVE"), rows.releasedOnly())
                : studentAttemptRepository.findLeaderBoardForAssessmentAndInstituteId(assessmentId, instituteId,
                        List.of("ACTIVE"));
    }

    /**
     * Download own PDF report.
     */
    public ResponseEntity<byte[]> getStudentReportPdf(CustomUserDetails user, String assessmentId,
                                                        String attemptId, String instituteId) {
        OwnAttempt own = ownAttempt("pdf", user, assessmentId, attemptId);
        ReportInstitute.Report report = reportInstitute.resolve("pdf", user, assessmentId, own.registration(), instituteId);
        String institute = report.institute();

        // Always render fresh. There IS a pre-generated PDF on the attempt
        // (report_pdf_file_id, produced at result-release time for the email
        // attachment), but it is frozen with whatever report branding existed
        // back then — serving it meant an institute could change its logo/theme
        // and every already-released assessment kept the old (usually default)
        // look forever. The generation below is the same builder, so the only
        // cost of re-rendering is CPU on an explicit user download.
        StudentReportOverallDetailDto reportDetail = assessmentParticipantsManager
                .createStudentReportDetailResponse(assessmentId, attemptId, institute);

        Optional<Assessment> assessmentOptional = assessmentRepository.findById(assessmentId);
        if (assessmentOptional.isEmpty()) throw new VacademyException("Assessment Not Found");

        // One report per student: the AI report once it exists, else the normal report
        // (rendered through the shared release-flow builder), wrapped in the assessment's
        // report-profile pages if it has any.
        byte[] pdfBytes;
        try {
            pdfBytes = aiReportPdfService.renderStudentReport(user.getUserId(), assessmentId, attemptId, institute,
                    reportDetail, null, () -> {
                        LeaderboardRelease.Rows rows = leaderboardRelease.rows("pdf", user, assessmentId, own.test(),
                                own.attempt());
                        StudentComparisonDto comparison = comparisonOrNull(user.getUserId(), assessmentId, attemptId,
                                institute, rows);
                        if (rows.ended()) {
                            rankAsIn(comparison, reportDetail);
                        }
                        ReportClassContext context = loadClassContext(assessmentId, institute, rows);
                        return report.settings() != null
                                ? reportPdfRenderService.renderWithOptions(reportDetail, comparison, context,
                                        report.settings().options())
                                : reportPdfRenderService.render(reportDetail, comparison, context);
                    }, report.settings());
        } catch (Exception e) {
            log.error("Error generating student report PDF for attempt {}", attemptId, e);
            throw new VacademyException("Failed to generate report PDF");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=studentReport.pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdfBytes);
    }

    /**
     * Class comparison for the downloaded PDF, or null when it cannot be built. The admin
     * download (AdminExportManager.getStudentReportPdf) already renders without it in that
     * case; the learner download threw instead, so the student got "Failed to generate
     * report PDF" for the same attempt the admin could download.
     */
    private StudentComparisonDto comparisonOrNull(String userId, String assessmentId, String attemptId, String instituteId,
                                                  LeaderboardRelease.Rows rows) {
        try {
            return comparisonData(userId, assessmentId, attemptId, instituteId, rows);
        } catch (Exception e) {
            log.warn("[report-pdf] class comparison unavailable for attempt {}: {}", attemptId, e.getMessage());
            return null;
        }
    }

    /**
     * The normal report prints the learner's rank and percentile next to the class figures, so
     * they are counted among the same attempts: taken from the comparison, or left out without one.
     */
    private static void rankAsIn(StudentComparisonDto comparison, StudentReportOverallDetailDto reportDetail) {
        ParticipantsQuestionOverallDetailDto own = reportDetail.getQuestionOverallDetailDto();
        if (own == null) return;
        reportDetail.setQuestionOverallDetailDto(CountedQuestionOverallDetail.builder()
                .attemptId(own.getAttemptId())
                .userId(own.getUserId())
                .completionTimeInSeconds(own.getCompletionTimeInSeconds())
                .achievedMarks(own.getAchievedMarks())
                .startTime(own.getStartTime())
                .submitTime(own.getSubmitTime())
                .subjectId(own.getSubjectId())
                .percentile(comparison == null ? null : comparison.getStudentPercentile())
                .correctAttempt(own.getCorrectAttempt())
                .wrongAttempt(own.getWrongAttempt())
                .partialCorrectAttempt(own.getPartialCorrectAttempt())
                .skippedCount(own.getSkippedCount())
                .totalCorrectMarks(own.getTotalCorrectMarks())
                .totalIncorrectMarks(own.getTotalIncorrectMarks())
                .totalPartialMarks(own.getTotalPartialMarks())
                .rank(comparison == null ? null : comparison.getStudentRank())
                .build());
    }

    /** The normal report's per-question review, which the AI report also renders; null on failure. */
    private StudentReportOverallDetailDto reviewDetailOrNull(String assessmentId, String attemptId, String instituteId) {
        try {
            return assessmentParticipantsManager.createStudentReportDetailResponse(assessmentId, attemptId, instituteId);
        } catch (Exception e) {
            log.warn("[ai-report] question review unavailable for attempt {}: {}", attemptId, e.getMessage());
            return null;
        }
    }

    /**
     * API endpoint: returns option distribution with auth check.
     */
    public ResponseEntity<Map<String, Map<String, Double>>> getOptionDistribution(
            CustomUserDetails user, String assessmentId, String attemptId, String instituteId) {
        OwnAttempt own = ownAttempt("option-distribution", user, assessmentId, attemptId);
        LeaderboardRelease.Rows rows = leaderboardRelease.rows("option-distribution", user, assessmentId, own.test(),
                own.attempt());
        if (!rows.ended()) {
            return ResponseEntity.ok(self.computeOptionDistribution(assessmentId));
        }
        // The institute whose options apply is found inside this read, whatever the mode of ReportInstitute.
        if (leaderboardRelease.questionWiseHidden(user, assessmentId, own.registration().getInstituteId(), instituteId,
                own.test(), own.attempt())) {
            return ResponseEntity.ok(Map.of());
        }
        return ResponseEntity.ok(self.computeEndedOptionDistribution(assessmentId, rows.releasedOnly()));
    }

    /**
     * Core option distribution computation. Cached for 15 minutes per assessment.
     * Returns: questionId -> { optionId -> percentage }
     */
    @Cacheable(value = "comparisonData", key = "'optdist:' + #assessmentId")
    public Map<String, Map<String, Double>> computeOptionDistribution(String assessmentId) {
        return optionPercentages(questionWiseMarksRepository.findOptionResponsesByAssessmentId(assessmentId));
    }

    /**
     * {@link #computeOptionDistribution} counted from ended attempts whose result is open (see
     * {@link LeaderboardRelease}), under keys of its own.
     */
    @Cacheable(value = "comparisonData", key = "'optdist-ended:' + #assessmentId + ':' + #releasedOnly")
    public Map<String, Map<String, Double>> computeEndedOptionDistribution(String assessmentId, boolean releasedOnly) {
        return optionPercentages(releasedClassFigures.findOptionResponsesByAssessmentId(assessmentId, releasedOnly));
    }

    /** questionId -> { optionId -> percentage } of the stored responses (question_id, response_json). */
    private static Map<String, Map<String, Double>> optionPercentages(List<Object[]> rows) {
        Map<String, List<String>> responsesByQuestion = new HashMap<>();
        for (Object[] row : rows) {
            String questionId = (String) row[0];
            String responseJson = (String) row[1];
            responsesByQuestion.computeIfAbsent(questionId, k -> new ArrayList<>()).add(responseJson);
        }

        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        Map<String, Map<String, Double>> result = new HashMap<>();

        for (Map.Entry<String, List<String>> entry : responsesByQuestion.entrySet()) {
            String questionId = entry.getKey();
            List<String> responses = entry.getValue();
            int totalResponses = responses.size();

            Map<String, Integer> optionCounts = new HashMap<>();
            for (String json : responses) {
                try {
                    com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(json);
                    com.fasterxml.jackson.databind.JsonNode optionIds = root.path("responseData").path("optionIds");
                    if (optionIds.isArray()) {
                        for (com.fasterxml.jackson.databind.JsonNode idNode : optionIds) {
                            optionCounts.merge(idNode.asText(), 1, Integer::sum);
                        }
                    }
                } catch (Exception ignored) {}
            }

            if (!optionCounts.isEmpty()) {
                Map<String, Double> percentages = new HashMap<>();
                for (Map.Entry<String, Integer> oc : optionCounts.entrySet()) {
                    percentages.put(oc.getKey(), Math.round((oc.getValue() * 1000.0) / totalResponses) / 10.0);
                }
                result.put(questionId, percentages);
            }
        }

        return result;
    }

    /**
     * Builds a smart leaderboard showing top 2 + ±3 around the student.
     */
    private SmartLeaderboardDto buildSmartLeaderboard(List<LeaderBoardDto> fullLeaderboard, String userId) {
        if (fullLeaderboard == null || fullLeaderboard.isEmpty()) {
            return SmartLeaderboardDto.builder()
                    .topRanks(Collections.emptyList())
                    .surroundingRanks(Collections.emptyList())
                    .hasGap(false)
                    .totalParticipants(0L)
                    .build();
        }

        int studentIndex = -1;
        for (int i = 0; i < fullLeaderboard.size(); i++) {
            if (userId.equals(fullLeaderboard.get(i).getUserId())) {
                studentIndex = i;
                break;
            }
        }

        long totalParticipants = fullLeaderboard.size();
        Integer studentRank = studentIndex >= 0 ? fullLeaderboard.get(studentIndex).getRank() : null;

        // Top 2
        List<LeaderBoardDto> topRanks = fullLeaderboard.stream()
                .limit(TOP_RANKS_COUNT)
                .collect(Collectors.toList());

        // ±3 around student
        List<LeaderBoardDto> surroundingRanks;
        boolean hasGap;

        if (studentIndex < 0) {
            // Student not in leaderboard (shouldn't happen normally)
            surroundingRanks = Collections.emptyList();
            hasGap = false;
        } else if (studentIndex < TOP_RANKS_COUNT + SURROUNDING_WINDOW) {
            // Student is close to top, no gap needed — show from top to student+3
            int end = Math.min(studentIndex + SURROUNDING_WINDOW + 1, fullLeaderboard.size());
            // Clamp start so it never exceeds end (handles leaderboards smaller than TOP_RANKS_COUNT,
            // e.g. when only the current student has submitted so far — size=1)
            int start = Math.min(TOP_RANKS_COUNT, end);
            surroundingRanks = fullLeaderboard.subList(start, end)
                    .stream().collect(Collectors.toList());
            hasGap = false;
        } else {
            // Gap between top 2 and student's window
            int start = Math.max(studentIndex - SURROUNDING_WINDOW, TOP_RANKS_COUNT);
            int end = Math.min(studentIndex + SURROUNDING_WINDOW + 1, fullLeaderboard.size());
            surroundingRanks = fullLeaderboard.subList(start, end)
                    .stream().collect(Collectors.toList());
            hasGap = true;
        }

        return SmartLeaderboardDto.builder()
                .topRanks(topRanks)
                .surroundingRanks(surroundingRanks)
                .hasGap(hasGap)
                .studentRank(studentRank)
                .totalParticipants(totalParticipants)
                .build();
    }

    private Set<String> notCountedQuestions(String assessmentId, List<QuestionWiseMarks> rows, Double storedTotal) {
        if (choiceGroups == null) return Set.of();
        var groups = choiceGroups.groups(assessmentId);
        if (groups.isEmpty()) return Set.of();
        Map<String, Double> byQuestion = new HashMap<>();
        for (QuestionWiseMarks m : rows) {
            if (m.getQuestion() != null) byQuestion.put(m.getQuestion().getId(), m.getMarks());
        }
        return choiceGroups.leftOutOfTotal(groups, byQuestion, storedTotal);
    }

    /**
     * Builds section-wise comparison data from an already-loaded class context
     * (sections + per-section class aggregation). Only the per-student query
     * (findByStudentAttemptId) and the per-section arithmetic run here — the
     * class-wide aggregation is hoisted into loadClassContext (plan C4/C5).
     */
    private List<SectionComparisonDto> buildSectionComparisonFromContext(ReportClassContext ctx, String attemptId,
                                                                        Double storedTotal) {
        List<SectionSnapshot> sections = ctx.getSections();
        if (sections == null || sections.isEmpty()) return Collections.emptyList();

        // Fetch all student marks once and group by section (avoids N+1)
        List<QuestionWiseMarks> allStudentMarks = questionWiseMarksRepository.findByStudentAttemptId(attemptId);
        // "Any N of M": the extra answers keep their marks but are in no section's score.
        Set<String> notCounted = notCountedQuestions(ctx.getAssessmentId(), allStudentMarks, storedTotal);
        Map<String, List<QuestionWiseMarks>> marksBySectionId = allStudentMarks.stream()
                .filter(qwm -> qwm.getSection() != null)
                .filter(qwm -> qwm.getQuestion() == null || !notCounted.contains(qwm.getQuestion().getId()))
                .collect(Collectors.groupingBy(qwm -> qwm.getSection().getId()));

        Map<String, SectionAggregateSnapshot> aggMap = ctx.getSectionAggregation() != null
                ? ctx.getSectionAggregation() : Collections.emptyMap();

        List<SectionComparisonDto> comparisons = new ArrayList<>();

        for (SectionSnapshot section : sections) {
            List<QuestionWiseMarks> studentSectionMarks = marksBySectionId.getOrDefault(section.id(), Collections.emptyList());
            double studentSectionTotal = studentSectionMarks.stream()
                    .mapToDouble(QuestionWiseMarks::getMarks)
                    .sum();
            Double sectionMax = section.totalMarks() != null ? section.totalMarks() : 0.0;
            // Marks-based section accuracy so partial credit (e.g. coding on hidden
            // tests) is reflected. Clamped for negative marking.
            double studentAccuracy = sectionMax > 0
                    ? Math.max(0.0, Math.min(100.0, (studentSectionTotal * 100.0) / sectionMax))
                    : 0.0;

            // Class data from the snapshotted aggregation
            double classAvg = 0.0;
            double classHighestMarks = 0.0;
            double classAccuracy = 0.0;
            SectionAggregateSnapshot agg = aggMap.get(section.id());
            if (agg != null) {
                classAvg = agg.avgMarks() != null ? agg.avgMarks() : 0.0;
                classHighestMarks = agg.maxMarks() != null ? agg.maxMarks() : 0.0;
                classAccuracy = sectionMax > 0
                        ? Math.max(0.0, Math.min(100.0, (classAvg * 100.0) / sectionMax))
                        : 0.0;
            }

            Double sectionTotalMarks = section.totalMarks() != null ? section.totalMarks() : 0.0;
            Double cutOff = section.cutOffMarks();
            boolean passed = cutOff != null && studentSectionTotal >= cutOff;

            comparisons.add(SectionComparisonDto.builder()
                    .sectionId(section.id())
                    .sectionName(section.name())
                    .studentMarks(studentSectionTotal)
                    .sectionTotalMarks(sectionTotalMarks)
                    .sectionAverageMarks(Math.round(classAvg * 10.0) / 10.0)
                    .sectionHighestMarks(classHighestMarks)
                    .cutOffMarks(cutOff)
                    .studentAccuracy(Math.round(studentAccuracy * 10.0) / 10.0)
                    .classAccuracy(Math.round(classAccuracy * 10.0) / 10.0)
                    .passed(passed)
                    .build());
        }

        return comparisons;
    }

    /**
     * Generate AI report PDF by fetching processed JSON from admin-core-service
     * and converting to HTML → PDF with branding.
     */
    public ResponseEntity<byte[]> getAiReportPdf(CustomUserDetails user, String assessmentId, String attemptId, String instituteId) {
        try {
            // The attempt first: the AI analysis must be the one written for it, never the
            // learner's other attempt's (a re-attempt's report printed the old score in its summary).
            AiReportAttempt target = resolveAiReportAttempt("ai-pdf", user, assessmentId, attemptId);
            String resolvedAttemptId = target.attemptId();
            OwnAttempt own = target.own();
            ReportInstitute.Report report = reportInstitute.resolve("ai-pdf", user, assessmentId,
                    own != null ? own.registration() : null, instituteId);
            String institute = report.institute();
            String processedJson = adminCoreServiceClient.getProcessedAIReport(user.getUserId(), assessmentId, resolvedAttemptId);
            if (processedJson == null || processedJson.isEmpty()) {
                throw new VacademyException("AI report not yet available for this assessment");
            }

            // Get assessment name
            String assessmentName = assessmentRepository.findById(assessmentId)
                    .map(a -> a.getName()).orElse("Assessment");

            // Get branding
            ReportBrandingDto branding = ReportBrandingDto.builder().build();
            try {
                // null means "couldn't read branding" — keep the defaults rather than NPE downstream.
                ReportBrandingDto fetched = adminCoreServiceClient.getReportBranding(institute);
                if (fetched != null) branding = fetched;
            } catch (Exception e) {
                log.warn("Failed to fetch branding for AI report PDF: {}", e.getMessage());
            }

            // Get comparison data (rank, percentile, class avg, leaderboard)
            // If attemptId not provided, resolve from registration
            StudentComparisonDto comparison = null;

            if (aiReportPdfService.isEnabled() && resolvedAttemptId != null && !resolvedAttemptId.isEmpty()) {
                try {
                    byte[] pdf = aiReportPdfService.renderStudentReport(user.getUserId(), assessmentId, resolvedAttemptId,
                            institute, reviewDetailOrNull(assessmentId, resolvedAttemptId, institute), processedJson, null,
                            report.settings());
                    return ResponseEntity.ok()
                            .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                                    "attachment; filename=ai-report-" + assessmentId + ".pdf")
                            .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                            .body(pdf);
                } catch (VacademyException e) {
                    throw e;
                } catch (Exception e) {
                    // Never leave a learner without a report: fall back to the previous layout.
                    log.error("[ai-report] v2 render failed for attempt {}, serving the previous layout", resolvedAttemptId, e);
                }
            }

            if (resolvedAttemptId != null && !resolvedAttemptId.isEmpty()) {
                try {
                    LeaderboardRelease.Rows rows = leaderboardRelease.rows("ai-pdf", user, assessmentId, own.test(),
                            own.attempt());
                    comparison = comparisonData(user.getUserId(), assessmentId, resolvedAttemptId, institute, rows);
                } catch (Exception e) {
                    log.warn("Failed to fetch comparison for AI report PDF: {}", e.getMessage());
                }
            }

            // Build HTML and convert to PDF
            // The assessment's report options apply to this older layout too; the flashcards wait with
            // the solutions once the institute rule is enforced.
            String html = report.settings() != null
                    ? aiReportHtmlBuilder.generateAiReportHtml(assessmentName, processedJson, branding, comparison,
                            report.settings().options(), report.settings().solutionsHeld())
                    : aiReportHtmlBuilder.generateAiReportHtml(assessmentName, processedJson, branding, comparison,
                            reportProfileService.reportOptions(assessmentId, institute));

            java.io.ByteArrayOutputStream pdfOutputStream = new java.io.ByteArrayOutputStream();
            com.itextpdf.html2pdf.ConverterProperties converterProperties = new com.itextpdf.html2pdf.ConverterProperties();
            com.itextpdf.html2pdf.HtmlConverter.convertToPdf(html, pdfOutputStream, converterProperties);

            return ResponseEntity.ok()
                    .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=ai-report-" + assessmentId + ".pdf")
                    .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                    .body(pdfOutputStream.toByteArray());

        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error generating AI report PDF", e);
            throw new VacademyException("Failed to generate AI report PDF");
        }
    }

    /**
     * The AI report as an HTML page for the learner app's screen. It is the same report as the
     * {@link #getAiReportPdf} download (same data, report options and sections) laid out for a
     * browser, so what a learner sees on screen is what they download.
     */
    public ResponseEntity<Map<String, String>> getAiReportWebHtml(CustomUserDetails user, String assessmentId,
                                                                  String attemptId, String instituteId) {
        String html = onScreenAiReport("ai-html", user, assessmentId, attemptId, instituteId,
                (resolvedAttemptId, processedJson, report) ->
                        aiReportPdfService.renderWebHtml(user.getUserId(), assessmentId, resolvedAttemptId, report.institute(),
                                reviewDetailOrNull(assessmentId, resolvedAttemptId, report.institute()), processedJson,
                                report.settings()));
        return ResponseEntity.ok(Map.of("html", html));
    }

    /**
     * The AI report as data for the learner app's screen, which lays it out as cards and charts.
     * Same data and report options as the {@link #getAiReportPdf} download.
     */
    public ResponseEntity<vacademy.io.assessment_service.features.assessment.service.aireport.AiReportWebData> getAiReportWebData(CustomUserDetails user, String assessmentId,
                                                              String attemptId, String instituteId) {
        return ResponseEntity.ok(onScreenAiReport("ai-data", user, assessmentId, attemptId, instituteId,
                (resolvedAttemptId, processedJson, report) ->
                        aiReportPdfService.renderWebData(user.getUserId(), assessmentId, resolvedAttemptId, report.institute(),
                                reviewDetailOrNull(assessmentId, resolvedAttemptId, report.institute()), processedJson,
                                report.settings())));
    }

    @FunctionalInterface
    private interface OnScreenRender<T> {
        T render(String resolvedAttemptId, String processedJson, ReportInstitute.Report report) throws Exception;
    }

    /** The checks every on-screen AI report goes through: report exists, attempt is the learner's own and released. */
    private <T> T onScreenAiReport(String route, CustomUserDetails user, String assessmentId, String attemptId,
                                   String instituteId, OnScreenRender<T> render) {
        try {
            AiReportAttempt target = resolveAiReportAttempt(route, user, assessmentId, attemptId);
            String resolvedAttemptId = target.attemptId();
            if (resolvedAttemptId == null || resolvedAttemptId.isEmpty()) {
                throw new VacademyException("No attempt found for this assessment");
            }
            // Only the analysis written for this attempt: another attempt's would contradict the score.
            String processedJson = adminCoreServiceClient.getProcessedAIReport(user.getUserId(), assessmentId, resolvedAttemptId);
            if (processedJson == null || processedJson.isEmpty()) {
                throw new VacademyException("AI report not yet available for this assessment");
            }
            if (!aiReportPdfService.isEnabled()) {
                throw new VacademyException("The on-screen AI report is not available");
            }
            return render.render(resolvedAttemptId, processedJson,
                    reportInstitute.resolve(route, user, assessmentId, target.own().registration(), instituteId));
        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error rendering the on-screen AI report", e);
            throw new VacademyException("Failed to load the AI report");
        }
    }

    /**
     * The attempt an AI report is for: the given one, else the learner's latest (null when there
     * is none). The attempt id comes from the client, so it must be this learner's own attempt,
     * and a result still held for release must not be readable through the AI report.
     */
    private AiReportAttempt resolveAiReportAttempt(String route, CustomUserDetails user, String assessmentId,
                                                   String attemptId) {
        String userId = user.getUserId();
        String resolvedAttemptId = attemptId;
        if (resolvedAttemptId == null || resolvedAttemptId.isEmpty()) {
            try {
                // Use a direct query instead of lazy-loaded collection to avoid LazyInitializationException
                var reg = registrationRepository.findTopByUserIdAndAssessmentId(userId, assessmentId);
                if (reg.isPresent()) {
                    var latestAttempt = studentAttemptRepository.findTopByRegistrationOrderByCreatedAtDesc(reg.get());
                    if (latestAttempt.isPresent()) {
                        resolvedAttemptId = latestAttempt.get().getId();
                    }
                }
            } catch (Exception e) {
                log.warn("Failed to resolve attemptId for AI report: {}", e.getMessage());
            }
        }
        OwnAttempt own = null;
        if (resolvedAttemptId != null && !resolvedAttemptId.isEmpty()) {
            own = ownAttempt(route, user, assessmentId, resolvedAttemptId);
        }
        return new AiReportAttempt(resolvedAttemptId, own);
    }

    /** {@code own} is null when no attempt was found; the id is then the one the request gave, if any. */
    private record AiReportAttempt(String attemptId, OwnAttempt own) {
    }
}
