package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.features.assessment.dto.LeaderBoardDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.AssessmentOverviewDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.CountedQuestionOverallDetail;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.MarksRankDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.ParticipantsQuestionOverallDetailDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportOverallDetailDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentInstituteMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentParticipantsManager;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentInstituteMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.assessment.repository.CopyCheckLayoutRepository;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AiReportHtmlBuilder;
import vacademy.io.assessment_service.features.assessment.service.ReportPdfRenderService;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportPdfService;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.assessment_service.features.assessment.service.bulk_entry_services.QuestionAssessmentSectionMappingService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.DashboardChoiceGroups;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;
import vacademy.io.assessment_service.features.learner_assessment.dto.ReportClassContext;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentComparisonDto;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.AssessmentOverviewSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.LeaderBoardSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.dto.context.MarksRankSnapshot;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.learner_assessment.repository.ReleasedClassFiguresRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.media.service.FileService;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The routes of {@link LearnerReportController} over the real {@link LearnerReportService} and
 * {@link LeaderboardAccess}, with every other collaborator replaced: the routes by name, the
 * caller's registration and attempt, the two reads of the rules, class figures that tell today's
 * queries from the released ones, and a way to list what a route asked of its collaborators.
 */
abstract class LearnerReportRoutesSupport {

    protected static final String TEST = "as-1";
    protected static final String ATTEMPT = "att-1";
    protected static final String USER = "u-1";
    protected static final String A = "inst-a";
    protected static final String B = "inst-b";
    protected static final String C = "inst-c";

    /** Learners in the class figures: of every started attempt, of ended attempts with an open result, and of those marked released. */
    protected static final long EVERY_STARTED = 5;
    protected static final long ENDED_OPEN = 3;
    protected static final long ENDED_RELEASED = 2;

    protected static final String NOT_RELEASED = "403 Result has not been released yet";
    protected static final String NOT_OWN = "403 You do not have access to this attempt";
    protected static final String NOT_REGISTERED = "403 You are not registered for this assessment";

    protected static final String[] MODES = {"off", "log", "enforce"};
    private static final ObjectMapper JSON = new ObjectMapper();

    protected final StudentAttemptRepository attempts = mock(StudentAttemptRepository.class);
    protected final AssessmentUserRegistrationRepository registrations = mock(AssessmentUserRegistrationRepository.class);
    protected final AssessmentInstituteMappingRepository mappings = mock(AssessmentInstituteMappingRepository.class);
    protected final InstituteRoleLookup roles = mock(InstituteRoleLookup.class);
    protected final AssessmentParticipantsManager participants = mock(AssessmentParticipantsManager.class);
    protected final AssessmentRepository assessments = mock(AssessmentRepository.class);
    protected final SectionRepository sections = mock(SectionRepository.class);
    protected final QuestionWiseMarksRepository marks = mock(QuestionWiseMarksRepository.class);
    protected final CopyCheckLayoutRepository layouts = mock(CopyCheckLayoutRepository.class);
    protected final ReportPdfRenderService pdfRender = mock(ReportPdfRenderService.class);
    protected final AiReportHtmlBuilder aiHtml = mock(AiReportHtmlBuilder.class);
    protected final AiReportPdfService aiPdf = mock(AiReportPdfService.class);
    protected final ReportProfileService profiles = mock(ReportProfileService.class);
    protected final FileService files = mock(FileService.class);
    protected final AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
    protected final QuestionAssessmentSectionMappingService questionMappings = mock(QuestionAssessmentSectionMappingService.class);
    protected final ReleasedClassFiguresRepository released = mock(ReleasedClassFiguresRepository.class);
    protected final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);

    /** The collaborators a route reaches today, by a short name; the rules' own (jdbc, released) are apart. */
    private final Map<String, Object> todays = new LinkedHashMap<>();

    /** The choices of questions of a paper ("any N of M"); null for a service that has none. */
    protected DashboardChoiceGroups choiceGroups;

    protected final CustomUserDetails learner = ReportRuleFixtures.user(USER, "STUDENT");
    protected ReportRuleFixtures.Lines lines;

    /** The institutes of the test as the database returns them, for the reads of the rules. */
    protected List<String> testOf = List.of(A);
    /** Whether the test's solutions are held, and its own report options, for the read of the class-figures rule. */
    protected boolean solutionsHeld;
    protected String ownReportOptions;
    /** Set to make the reads of the rules fail. */
    protected RuntimeException readFails;

    @FunctionalInterface
    protected interface Call {
        ResponseEntity<?> on(LearnerReportController routes, CustomUserDetails user, String attemptId, String institute);
    }

    protected record Route(String name, Call call) {
        @Override
        public String toString() {
            return name;
        }
    }

    protected static final Route DETAIL = new Route("detail", (r, u, a, i) -> r.getStudentReportDetail(u, TEST, a, i));
    protected static final Route COMPARISON = new Route("comparison", (r, u, a, i) -> r.getComparisonData(u, TEST, a, i));
    protected static final Route OPTIONS = new Route("option-distribution", (r, u, a, i) -> r.getOptionDistribution(u, TEST, a, i));
    protected static final Route PDF = new Route("pdf", (r, u, a, i) -> r.getStudentReportPdf(u, TEST, a, i));
    protected static final Route AI_PDF = new Route("ai-pdf", (r, u, a, i) -> r.getAiReportPdf(u, TEST, a, i));
    protected static final Route AI_HTML = new Route("ai-html", (r, u, a, i) -> r.getAiReportWebHtml(u, TEST, a, i));
    protected static final Route AI_DATA = new Route("ai-data", (r, u, a, i) -> r.getAiReportWebData(u, TEST, a, i));
    protected static final Route ANNOTATED_COPY = new Route("annotated-copy", (r, u, a, i) -> r.getAnnotatedCopy(u, TEST, a));
    /** The caller works in or belongs to {@link #A}, by the institute header. */
    protected static final Route LEADERBOARD = new Route("leaderboard", (r, u, a, i) -> r.getStudentLeaderboard(u, A, TEST, i));

    /** The routes that hang on the shared check. */
    protected static final List<Route> RESULT_ROUTES =
            List.of(DETAIL, COMPARISON, OPTIONS, ANNOTATED_COPY, PDF, AI_PDF, AI_HTML, AI_DATA);

    @BeforeEach
    void collaborators() throws Exception {
        lines = new ReportRuleFixtures.Lines(ResultBeforeEnd.class, ReportInstitute.class, LeaderboardRelease.class);
        todays.put("attempts", attempts);
        todays.put("registrations", registrations);
        todays.put("mappings", mappings);
        todays.put("roles", roles);
        todays.put("participants", participants);
        todays.put("assessments", assessments);
        todays.put("sections", sections);
        todays.put("marks", marks);
        todays.put("layouts", layouts);
        todays.put("pdfRender", pdfRender);
        todays.put("aiHtml", aiHtml);
        todays.put("aiPdf", aiPdf);
        todays.put("profiles", profiles);
        todays.put("files", files);
        todays.put("adminCore", adminCore);
        todays.put("questionMappings", questionMappings);

        // Enough for every route to answer.
        when(participants.createStudentReportDetailResponse(anyString(), anyString(), nullable(String.class)))
                .thenAnswer(call -> {
                    StudentReportOverallDetailDto detail = new StudentReportOverallDetailDto();
                    detail.setQuestionOverallDetailDto(ownRow(EVERY_STARTED));
                    return detail;
                });
        when(profiles.reportOptions(anyString(), nullable(String.class))).thenReturn(ReportOptions.ALL);
        when(aiPdf.isEnabled()).thenReturn(true);
        when(aiPdf.renderStudentReport(anyString(), anyString(), anyString(), nullable(String.class), any(), any(), any(), any()))
                .thenAnswer(call -> {
                    AiReportPdfService.NormalReport normal = call.getArgument(6);
                    return normal == null ? "ai report".getBytes() : normal.render();
                });
        when(aiPdf.renderWebHtml(anyString(), anyString(), anyString(), nullable(String.class), any(), anyString(), any()))
                .thenReturn("<p>report</p>");
        // The normal report prints what it is given.
        when(pdfRender.render(any(), any(), any())).thenAnswer(call -> printed(call.getArgument(0), call.getArgument(1),
                call.getArgument(2)).getBytes());
        when(pdfRender.renderWithOptions(any(), any(), any(), any())).thenAnswer(call -> printed(call.getArgument(0),
                call.getArgument(1), call.getArgument(2)).getBytes());
        when(aiHtml.generateAiReportHtml(nullable(String.class), any(), any(), any(), any()))
                .thenReturn("<html><body><p>report</p></body></html>");
        when(aiHtml.generateAiReportHtml(nullable(String.class), any(), any(), any(), any(), anyBoolean()))
                .thenReturn("<html><body><p>report</p></body></html>");
        when(adminCore.getProcessedAIReport(anyString(), anyString(), nullable(String.class))).thenReturn("{}");
        rulesRead();
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    private static String printed(StudentReportOverallDetailDto detail, StudentComparisonDto comparison,
                                  ReportClassContext ctx) {
        ParticipantsQuestionOverallDetailDto own = detail.getQuestionOverallDetailDto();
        return "rank " + own.getRank() + " percentile " + own.getPercentile() + " marks " + own.getAchievedMarks()
                + " of " + (comparison == null ? "-" : comparison.getTotalParticipants())
                + "; class " + (ctx.getFullLeaderboard() == null ? "-" : ctx.getFullLeaderboard().size())
                + "; options " + ctx.getOptionDistribution() + "; institute " + ctx.getInstituteId();
    }

    /** What the normal report prints when its figures count this many learners. */
    protected static String printed(long learners, String institute) {
        return "rank " + rankAmong(learners) + " percentile " + percentileAmong(learners) + " marks 60.0 of " + learners
                + "; class " + learners + "; options {q-1={o-1=" + firstOptionShare(learners) + ", o-2="
                + Math.round(1000.0 * (learners - 1) / learners) / 10.0 + "}}; institute " + institute;
    }

    /** Both rules read through the same template; the statement says which read it is. */
    @SuppressWarnings("unchecked")
    private void rulesRead() {
        doAnswer(call -> {
            if (readFails != null) {
                throw readFails;
            }
            if (!ReportInstitute.SQL.equals(call.getArgument(0))) {
                throw new IllegalStateException("a statement no rule sends");
            }
            accepted(call.getArgument(1));
            return ((RowMapper<Object>) call.getArgument(2)).mapRow(ReportInstituteTest.row(testOf, call.getArgument(1)), 0);
        }).when(jdbc).queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        doAnswer(call -> {
            if (readFails != null) {
                throw readFails;
            }
            if (!LeaderboardRelease.QUESTION_WISE_SQL.equals(call.getArgument(0))) {
                throw new IllegalStateException("a statement no rule sends");
            }
            accepted(call.getArgument(1));
            ResultSet row = mock(ResultSet.class);
            questionWise(row, call.getArgument(1));
            List<Object> out = new ArrayList<>();
            out.add(((RowMapper<Object>) call.getArgument(2)).mapRow(row, 0));
            return out;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
    }

    /** The columns of the class-figures read; this test has no report profile. */
    protected void questionWise(ResultSet row, SqlParameterSource given) throws SQLException {
        when(row.getBoolean("held")).thenReturn(solutionsHeld);
        when(row.getString("own_options")).thenReturn(ownReportOptions);
    }

    /** Like the database: a text with a zero byte is refused. */
    private static void accepted(SqlParameterSource given) {
        for (String name : given.getParameterNames()) {
            if (given.getValue(name) instanceof String text && text.indexOf('\0') >= 0) {
                throw new DataIntegrityViolationException("invalid byte sequence for encoding \"UTF8\": 0x00");
            }
        }
    }

    /** The service with each rule in the given mode. A service without the rules is built as it is. */
    protected LearnerReportService service(String resultBeforeEnd, String reportInstitute, String leaderboardRelease) {
        LearnerReportService service = new LearnerReportService();
        ReflectionTestUtils.setField(service, "studentAttemptRepository", attempts);
        ReflectionTestUtils.setField(service, "registrationRepository", registrations);
        ReflectionTestUtils.setField(service, "assessmentParticipantsManager", participants);
        ReflectionTestUtils.setField(service, "assessmentRepository", assessments);
        ReflectionTestUtils.setField(service, "sectionRepository", sections);
        ReflectionTestUtils.setField(service, "questionWiseMarksRepository", marks);
        ReflectionTestUtils.setField(service, "choiceGroups", choiceGroups);
        ReflectionTestUtils.setField(service, "copyCheckLayoutRepository", layouts);
        ReflectionTestUtils.setField(service, "reportPdfRenderService", pdfRender);
        ReflectionTestUtils.setField(service, "aiReportHtmlBuilder", aiHtml);
        ReflectionTestUtils.setField(service, "aiReportPdfService", aiPdf);
        ReflectionTestUtils.setField(service, "reportProfileService", profiles);
        ReflectionTestUtils.setField(service, "fileService", files);
        ReflectionTestUtils.setField(service, "adminCoreServiceClient", adminCore);
        ReflectionTestUtils.setField(service, "questionAssessmentSectionMappingService", questionMappings);
        // No cache in between: the cached methods run every time.
        ReflectionTestUtils.setField(service, "self", service);
        rule(service, "resultBeforeEnd", new ResultBeforeEnd(resultBeforeEnd));
        rule(service, "reportInstitute", new ReportInstitute(reportInstitute, jdbc, profiles));
        rule(service, "leaderboardRelease", new LeaderboardRelease(leaderboardRelease, 30, jdbc, profiles));
        rule(service, "releasedClassFigures", released);
        return service;
    }

    private static void rule(LearnerReportService service, String field, Object value) {
        if (ReflectionUtils.findField(LearnerReportService.class, field) != null) {
            ReflectionTestUtils.setField(service, field, value);
        }
    }

    /** The routes over this service; the access check of the leaderboard is in log mode, its default. */
    protected LearnerReportController routes(LearnerReportService service) {
        LearnerReportController routes = new LearnerReportController();
        ReflectionTestUtils.setField(routes, "learnerReportService", service);
        ReflectionTestUtils.setField(routes, "leaderboardAccess", new LeaderboardAccess("log", registrations, mappings,
                new AssessmentInstituteGuard("enforce", roles, mock(RecordInstituteChecks.class))));
        return routes;
    }

    /** The routes with each rule in the given mode: results before the end, report institute, class figures. */
    protected LearnerReportController routes(String resultBeforeEnd, String reportInstitute, String leaderboardRelease) {
        return routes(service(resultBeforeEnd, reportInstitute, leaderboardRelease));
    }

    /** Every rule in the same mode. */
    protected LearnerReportController routes(String mode) {
        return routes(mode, mode, mode);
    }

    /** The caller is registered for the test through this institute and the attempt is theirs. */
    protected StudentAttempt ownAttempt(Assessment test, String institute, String status, String release) {
        AssessmentUserRegistration registration = ReportRuleFixtures.registration("reg-1", USER, institute, test);
        StudentAttempt attempt = ReportRuleFixtures.attempt(ATTEMPT, registration, status, release);
        when(registrations.findTopByUserIdAndAssessmentId(USER, TEST)).thenReturn(Optional.of(registration));
        when(attempts.findById(ATTEMPT)).thenReturn(Optional.of(attempt));
        when(attempts.findTopByRegistrationOrderByCreatedAtDesc(registration)).thenReturn(Optional.of(attempt));
        when(assessments.findById(TEST)).thenReturn(Optional.of(test));
        return attempt;
    }

    /** The test belongs to these institutes, for the rules' reads and for the leaderboard's access check. */
    protected void testBelongsTo(String... institutes) {
        testOf = List.of(institutes);
        for (String institute : List.of(A, B, C)) {
            when(mappings.findByAssessmentIdAndInstituteId(TEST, institute)).thenReturn(testOf.contains(institute)
                    ? Optional.of(new AssessmentInstituteMapping()) : Optional.empty());
        }
    }

    /**
     * Class figures that tell the two kinds of queries apart: today's count {@link #EVERY_STARTED}
     * learners, the released ones {@link #ENDED_OPEN}, or {@link #ENDED_RELEASED} when asked for
     * released results only.
     */
    protected void classFigures() {
        testBelongsTo(testOf.toArray(String[]::new));
        Section section = new Section();
        section.setId("sec-1");
        section.setName("Section 1");
        section.setTotalMarks(100.0);
        when(sections.findByAssessmentIdAndStatusNotIn(eq(TEST), any())).thenReturn(List.of(section));

        when(attempts.findAssessmentOverviewDetails(eq(TEST), nullable(String.class))).thenReturn(overview(EVERY_STARTED));
        when(attempts.findMarkRankForAssessment(eq(TEST), nullable(String.class))).thenReturn(marksOf(EVERY_STARTED));
        when(attempts.findLeaderBoardForAssessmentAndInstituteId(eq(TEST), nullable(String.class), eq(List.of("ACTIVE"))))
                .thenReturn(board(EVERY_STARTED));
        when(attempts.findParticipantsQuestionOverallDetails(eq(TEST), nullable(String.class), anyString()))
                .thenReturn(ownRow(EVERY_STARTED));
        when(marks.findSectionWiseAggregation(eq(TEST), nullable(String.class), eq(List.of("sec-1"))))
                .thenReturn(sectionRows(EVERY_STARTED));
        when(marks.findOptionResponsesByAssessmentId(TEST)).thenReturn(responses(EVERY_STARTED));

        for (boolean releasedOnly : new boolean[]{false, true}) {
            long learners = releasedOnly ? ENDED_RELEASED : ENDED_OPEN;
            when(released.findAssessmentOverviewDetails(eq(TEST), nullable(String.class), eq(releasedOnly)))
                    .thenReturn(overview(learners));
            when(released.findMarkRankForAssessment(eq(TEST), nullable(String.class), eq(releasedOnly)))
                    .thenReturn(marksOf(learners));
            when(released.findLeaderBoardForAssessmentAndInstituteId(eq(TEST), nullable(String.class),
                    eq(List.of("ACTIVE")), eq(releasedOnly))).thenReturn(board(learners));
            when(released.findParticipantsQuestionOverallDetails(eq(TEST), nullable(String.class), anyString(),
                    eq(releasedOnly))).thenReturn(ownRow(learners));
            when(released.findSectionWiseAggregation(eq(TEST), nullable(String.class), eq(List.of("sec-1")),
                    eq(releasedOnly))).thenReturn(sectionRows(learners));
            when(released.findOptionResponsesByAssessmentId(TEST, releasedOnly)).thenReturn(responses(learners));
        }
    }

    /** The caller's place: 4 of 5, 2 of 3, 1 of 2. */
    protected static int rankAmong(long learners) {
        return (int) (learners == EVERY_STARTED ? 4 : learners - 1);
    }

    protected static double percentileAmong(long learners) {
        return 100.0 - 10 * learners;
    }

    protected static AssessmentOverviewDto overview(long learners) {
        return AssessmentOverviewSnapshot.builder().totalParticipants(learners).averageMarks(10.0 * learners)
                .totalAttempted(learners).build();
    }

    private static List<MarksRankDto> marksOf(long learners) {
        List<MarksRankDto> out = new ArrayList<>();
        for (int i = 1; i <= learners; i++) {
            out.add(MarksRankSnapshot.builder().marks(100.0 - 10 * i).rank(i).noOfParticipants(1).build());
        }
        return out;
    }

    protected static List<LeaderBoardDto> board(long learners) {
        List<LeaderBoardDto> out = new ArrayList<>();
        for (int i = 1; i <= learners; i++) {
            String who = i == rankAmong(learners) ? USER : "other-" + i;
            out.add(LeaderBoardSnapshot.builder().attemptId("att-" + who).userId(who).rank(i)
                    .achievedMarks(100.0 - 10 * i).build());
        }
        return out;
    }

    private static ParticipantsQuestionOverallDetailDto ownRow(long learners) {
        return CountedQuestionOverallDetail.builder().attemptId(ATTEMPT).userId(USER).achievedMarks(60.0)
                .rank(rankAmong(learners)).percentile(percentileAmong(learners)).build();
    }

    private static List<Object[]> sectionRows(long learners) {
        List<Object[]> out = new ArrayList<>();
        out.add(new Object[]{"sec-1", 10.0 * learners, 90.0, learners, 2 * learners});
        return out;
    }

    /** One learner chose the first option, the others the second. */
    private static List<Object[]> responses(long learners) {
        List<Object[]> out = new ArrayList<>();
        for (int i = 1; i <= learners; i++) {
            out.add(new Object[]{"q-1", "{\"responseData\":{\"optionIds\":[\"" + (i == 1 ? "o-1" : "o-2") + "\"]}}"});
        }
        return out;
    }

    /** The share of the first option, which is 100 / learners. */
    protected static double firstOptionShare(long learners) {
        return Math.round(1000.0 / learners) / 10.0;
    }

    protected static Assessment exam() {
        return ReportRuleFixtures.assessment(TEST, "EXAM", "AUTO_AFTER_SUBMISSION", ReportRuleFixtures.LAST_WEEK);
    }

    /** The status and the body of the answer, or the status and message of the refusal. */
    protected static String answer(Route route, LearnerReportController routes, CustomUserDetails user, String attemptId,
                                   String institute) {
        try {
            ResponseEntity<?> response = route.call().on(routes, user, attemptId, institute);
            Object body = response.getBody();
            String text = body instanceof byte[] bytes
                    ? (new String(bytes, 0, Math.min(4, bytes.length)).equals("%PDF") ? "a pdf" : new String(bytes))
                    : JSON.writeValueAsString(body);
            return response.getStatusCode().value() + " " + text;
        } catch (VacademyException e) {
            return e.getStatus().value() + " " + e.getMessage();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The answer to the learner about their own attempt, naming {@link #A}. */
    protected String answer(Route route, LearnerReportController routes) {
        return answer(route, routes, learner, ATTEMPT, A);
    }

    /** "200", or the status and message of the refusal. */
    protected static String outcome(String answer) {
        return answer.startsWith("200 ") ? "200" : answer;
    }

    protected void forget() {
        todays.values().forEach(Mockito::clearInvocations);
        Mockito.clearInvocations(jdbc, released);
        lines.clear();
    }

    /** What the route asked of the collaborators it reaches today: name, method and the plain arguments, sorted. */
    protected List<String> asked() {
        List<String> out = new ArrayList<>();
        todays.forEach((name, collaborator) -> {
            for (Invocation invocation : Mockito.mockingDetails(collaborator).getInvocations()) {
                out.add(name + "." + invocation.getMethod().getName() + plain(invocation.getArguments()));
            }
        });
        Collections.sort(out);
        return out;
    }

    /** The institutes handed to the collaborators a route reaches today, and to the released queries. */
    protected TreeSet<String> institutesUsed() {
        TreeSet<String> used = new TreeSet<>();
        List<Object> all = new ArrayList<>(todays.values());
        all.add(released);
        for (Object collaborator : all) {
            for (Invocation invocation : Mockito.mockingDetails(collaborator).getInvocations()) {
                for (Object argument : invocation.getArguments()) {
                    if (argument instanceof String text && (text.startsWith("inst-") || text.isEmpty())) {
                        used.add(text);
                    }
                }
            }
        }
        return used;
    }

    /** How many statements the rules sent. */
    protected int reads() {
        return Mockito.mockingDetails(jdbc).getInvocations().size();
    }

    protected List<String> releasedQueries() {
        List<String> out = new ArrayList<>();
        for (Invocation invocation : Mockito.mockingDetails(released).getInvocations()) {
            out.add(invocation.getMethod().getName() + plain(invocation.getArguments()));
        }
        Collections.sort(out);
        return out;
    }

    private static String plain(Object[] arguments) {
        List<String> out = new ArrayList<>();
        for (Object argument : arguments) {
            if (argument == null) {
                out.add("null");
            } else if (argument instanceof String || argument instanceof Boolean || argument instanceof Number
                    || argument instanceof List<?>) {
                out.add(String.valueOf(argument));
            } else {
                out.add("<" + argument.getClass().getSimpleName().replaceAll("\\$.*", "") + ">");
            }
        }
        return out.toString().replace('[', '(').replace(']', ')');
    }
}
