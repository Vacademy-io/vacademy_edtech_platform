package vacademy.io.assessment_service.features.open_evaluation.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import vacademy.io.assessment_service.features.assessment.client.AiServiceCreditClient;
import vacademy.io.assessment_service.features.assessment.dto.LeaderBoardDto;
import vacademy.io.assessment_service.features.assessment.dto.export.AiStudentReportStatusDto;
import vacademy.io.assessment_service.features.assessment.manager.AdminExportManager;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.CopyCheckReportDataSender;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.dto.ReportClassContext;
import vacademy.io.assessment_service.features.learner_assessment.service.CopyCheckClassContextService;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.exam.ApiExamStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures;
import vacademy.io.assessment_service.features.open_evaluation.submission.ApiSubmissionStore;
import vacademy.io.assessment_service.features.open_evaluation.submission.SubmissionFixtures;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures.INSTITUTE;

class OpenAiReportServiceTest {

    private static final String EXAM = "exam-1";
    private static final String SUB = "sub-1";
    private static final String USER = "apic_user-1";

    private ApiExamStore exams;
    private ApiSubmissionStore submissions;
    private AdminExportManager exports;
    private AdminCoreServiceClient adminCore;
    private CopyCheckReportDataSender sender;
    private CopyCheckClassContextService classContext;
    private AiServiceCreditClient credits;
    private JdbcTemplate jdbc;
    private OpenAiReportService service;
    private ApiKeyPrincipal key;

    @BeforeEach
    void setUp() {
        exams = mock(ApiExamStore.class);
        submissions = mock(ApiSubmissionStore.class);
        exports = mock(AdminExportManager.class);
        adminCore = mock(AdminCoreServiceClient.class);
        sender = mock(CopyCheckReportDataSender.class);
        classContext = mock(CopyCheckClassContextService.class);
        credits = mock(AiServiceCreditClient.class);
        jdbc = mock(JdbcTemplate.class);
        service = new OpenAiReportService(exams, submissions, exports, adminCore, sender, classContext, credits, jdbc) {
            @Override
            void sleep(long millis) {
                // no waiting in tests
            }
        };
        key = OpenFixtures.key();
        when(exams.find(INSTITUTE, EXAM)).thenReturn(Optional.of(OpenFixtures.draft(EXAM)));
        when(jdbc.queryForList(anyString(), eq(String.class), anyString())).thenReturn(List.of(USER));
        when(credits.estimate(INSTITUTE)).thenReturn(estimate(true));
    }

    private static AiServiceCreditClient.CreditEstimate estimate(Boolean sufficient) {
        return new AiServiceCreditClient.CreditEstimate(new BigDecimal("10"), new BigDecimal("4"), sufficient);
    }

    private void submission(String processStatus) {
        SubmissionFixtures.View v = SubmissionFixtures.view();
        v.attemptId = SUB;
        v.examId = EXAM;
        v.processStatus = processStatus;
        when(submissions.findView(INSTITUTE, SUB)).thenReturn(Optional.of(v.build()));
    }

    private void studentEngine(String newest, boolean available) {
        when(adminCore.getNewestAnalysisStatus(USER, EXAM)).thenReturn(newest);
        when(exports.getAiStudentReportStatus(any(), eq(EXAM), eq(SUB), eq(INSTITUTE)))
                .thenReturn(AiStudentReportStatusDto.builder()
                        .status(available ? AiStudentReportStatusDto.STATUS_AVAILABLE
                                : AiStudentReportStatusDto.STATUS_NOT_GENERATED)
                        .available(available).requiresGeneration(!available).build());
    }

    private static Map<String, Object> engine(boolean available, boolean generating, Object sufficient) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("available", available);
        m.put("generating", generating);
        m.put("generated_at", available ? "2026-12-10T10:00:00Z" : null);
        m.put("stale", false);
        m.put("credits_required", 10);
        m.put("current_balance", 4);
        m.put("sufficient", sufficient);
        m.put("checked_copies_without_analysis", 2L);
        return m;
    }

    private void classEngine(Map<String, Object> m) {
        when(exports.getAiAssessmentReportStatus(any(), eq(EXAM), eq(INSTITUTE))).thenReturn(m);
        ReportClassContext ctx = mock(ReportClassContext.class);
        when(ctx.getFullLeaderboard()).thenReturn(List.of(mock(LeaderBoardDto.class), mock(LeaderBoardDto.class),
                mock(LeaderBoardDto.class)));
        when(classContext.forAiReport(EXAM, INSTITUTE)).thenReturn(ctx);
    }

    // ------------------------------------------------------------------ one child

    @Test
    void a_copy_that_is_still_being_checked_is_refused_with_evaluation_in_progress() {
        submission("EVALUATING");
        assertThatThrownBy(() -> service.studentStatus(key, SUB))
                .isInstanceOfSatisfying(OpenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCode()).isEqualTo(ApiErrorCode.EVALUATION_IN_PROGRESS);
                });
    }

    @Test
    void a_failed_copy_has_nothing_to_report_on() {
        submission("FAILED");
        assertThatThrownBy(() -> service.startStudent(key, SUB))
                .isInstanceOfSatisfying(OpenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(e.getCode()).isEqualTo(ApiErrorCode.AI_REPORT_UNAVAILABLE);
                });
        verify(adminCore, never()).processCopyCheckAnalyses(anyString(), any());
    }

    @Test
    void an_unknown_or_replaced_submission_is_a_404() {
        when(submissions.findView(INSTITUTE, SUB)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.studentStatus(key, SUB))
                .isInstanceOfSatisfying(OpenApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.SUBMISSION_NOT_FOUND));
    }

    @Test
    void a_ready_report_answers_ready_with_a_download_path_and_starting_it_spends_nothing() {
        submission("COMPLETED");
        studentEngine("processed", true);

        Map<String, Object> status = service.studentStatus(key, SUB);
        assertThat(status).containsEntry("status", "ready")
                .containsEntry("download_path", "/v1/submissions/sub-1/ai-report/pdf");

        OpenAiReportService.Result start = service.startStudent(key, SUB);
        assertThat(start.running()).isFalse();
        verify(adminCore, never()).processCopyCheckAnalyses(anyString(), any());
        verify(credits, never()).estimate(anyString());
    }

    @Test
    void starting_a_report_queues_that_one_child_and_answers_running() {
        submission("COMPLETED");
        studentEngine("on_demand", false);
        when(adminCore.processCopyCheckAnalyses(EXAM, List.of(USER))).thenReturn(1);

        OpenAiReportService.Result r = service.startStudent(key, SUB);

        assertThat(r.running()).isTrue();
        verify(adminCore).processCopyCheckAnalyses(EXAM, List.of(USER));
    }

    @Test
    void a_copy_with_no_analysis_row_hands_its_marks_over_first() {
        submission("COMPLETED");
        studentEngine("", false);
        // the row appears after the hand-over
        when(adminCore.getNewestAnalysisStatus(USER, EXAM)).thenReturn("", "", "on_demand");
        when(adminCore.processCopyCheckAnalyses(EXAM, List.of(USER))).thenReturn(1);

        service.startStudent(key, SUB);

        verify(sender).sendNow(SUB);
        verify(adminCore).processCopyCheckAnalyses(EXAM, List.of(USER));
    }

    @Test
    void a_row_that_never_arrives_is_a_503_not_a_silent_success() {
        submission("COMPLETED");
        studentEngine("", false);

        assertThatThrownBy(() -> service.startStudent(key, SUB))
                .isInstanceOfSatisfying(OpenApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.ENGINE_UNAVAILABLE));
        verify(adminCore, never()).processCopyCheckAnalyses(anyString(), any());
    }

    @Test
    void at_zero_credits_nothing_is_queued_and_the_answer_is_402() {
        submission("COMPLETED");
        studentEngine("on_demand", false);
        when(credits.estimate(INSTITUTE)).thenReturn(estimate(false));

        assertThatThrownBy(() -> service.startStudent(key, SUB))
                .isInstanceOfSatisfying(OpenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                    assertThat(e.getCode()).isEqualTo(ApiErrorCode.INSUFFICIENT_CREDITS);
                    assertThat(e.getDetails()).containsKeys("required", "available");
                });
        verify(adminCore, never()).processCopyCheckAnalyses(anyString(), any());
        verify(sender, never()).sendNow(anyString());
    }

    @Test
    void an_analysis_in_flight_reads_generating_and_is_not_started_again() {
        submission("COMPLETED");
        when(adminCore.getNewestAnalysisStatus(USER, EXAM)).thenReturn("processing");

        OpenAiReportService.Result r = service.startStudent(key, SUB);

        assertThat(r.body()).containsEntry("status", "generating");
        assertThat(r.running()).isTrue();
        verify(adminCore, never()).processCopyCheckAnalyses(anyString(), any());
    }

    @Test
    void a_row_skipped_for_credits_reads_failed_with_insufficient_credits() {
        submission("COMPLETED");
        studentEngine("skipped_no_credits", false);

        Map<String, Object> body = service.studentStatus(key, SUB);

        assertThat(body).containsEntry("status", "failed");
        assertThat(m(body.get("error"))).containsEntry("code", "insufficient_credits");
    }

    @Test
    void an_admin_core_that_cannot_answer_is_a_503() {
        submission("COMPLETED");
        when(adminCore.getNewestAnalysisStatus(USER, EXAM)).thenReturn(null);

        assertThatThrownBy(() -> service.studentStatus(key, SUB))
                .isInstanceOfSatisfying(OpenApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.ENGINE_UNAVAILABLE));
    }

    @Test
    void the_pdf_is_refused_until_ready_and_never_asks_the_engine_to_generate() {
        submission("COMPLETED");
        studentEngine("on_demand", false);

        assertThatThrownBy(() -> service.studentPdf(key, SUB))
                .isInstanceOfSatisfying(OpenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCode()).isEqualTo(ApiErrorCode.AI_REPORT_NOT_READY);
                    assertThat(e.getDetails()).containsEntry("status", "not_generated");
                });
        verify(exports, never()).getAiStudentReportPdf(any(), anyString(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void the_pdf_download_uses_generate_false_so_it_is_always_free() {
        submission("COMPLETED");
        studentEngine("processed", true);
        when(exports.getAiStudentReportPdf(any(), eq(EXAM), eq(SUB), eq(INSTITUTE), eq(false)))
                .thenReturn(ResponseEntity.ok(new byte[] {37, 80, 68, 70}));

        assertThat(service.studentPdf(key, SUB)).containsExactly(37, 80, 68, 70);
    }

    // ------------------------------------------------------------------ every child (bulk)

    @Test
    void starting_every_childs_report_calls_the_dashboards_analyse_copies_and_reports_the_counts() {
        classEngine(engine(false, false, true));
        when(exports.analyseCheckedCopies(any(), eq(EXAM), eq(INSTITUTE)))
                .thenReturn(Map.of("queued", 3, "resent", 1, "more_to_resend", false));

        Map<String, Object> out = service.startAllStudents(key, EXAM);

        assertThat(m(out.get("started"))).containsEntry("queued", 3).containsEntry("resent", 1)
                .containsEntry("more_to_resend", false);
        assertThat(m(out.get("student_reports"))).containsEntry("graded_copies", 3)
                .containsEntry("reports_waiting", 2).containsEntry("reports_ready", 1);
    }

    @Test
    void the_bulk_start_is_refused_at_zero_credits_and_starts_nothing() {
        classEngine(engine(false, false, true));
        when(credits.estimate(INSTITUTE)).thenReturn(estimate(false));

        assertThatThrownBy(() -> service.startAllStudents(key, EXAM))
                .isInstanceOfSatisfying(OpenApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.INSUFFICIENT_CREDITS));
        verify(exports, never()).analyseCheckedCopies(any(), anyString(), anyString());
    }

    @Test
    void another_institutes_exam_is_a_404_for_every_exam_level_call() {
        when(exams.find(INSTITUTE, "other")).thenReturn(Optional.empty());

        for (Runnable call : List.<Runnable>of(() -> service.examStatus(key, "other"),
                () -> service.startAllStudents(key, "other"), () -> service.classStatus(key, "other"),
                () -> service.startClass(key, "other", false), () -> service.classPdf(key, "other"))) {
            assertThatThrownBy(call::run).isInstanceOfSatisfying(OpenApiException.class,
                    e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.EXAM_NOT_FOUND));
        }
    }

    // ------------------------------------------------------------------ the whole class

    @Test
    void the_class_status_reports_price_balance_and_the_state() {
        classEngine(engine(true, false, true));

        Map<String, Object> body = service.classStatus(key, EXAM);

        assertThat(body).containsEntry("status", "ready").containsEntry("credits_required", 10)
                .containsEntry("balance", 4).containsEntry("students_without_report", 2)
                .containsEntry("download_path", "/v1/exams/exam-1/class-ai-report/pdf");
    }

    @Test
    void a_ready_class_report_is_not_started_again_unless_regenerate_is_asked() {
        classEngine(engine(true, false, true));

        OpenAiReportService.Result r = service.startClass(key, EXAM, false);

        assertThat(r.running()).isFalse();
        verify(exports, never()).getAiAssessmentReportPdf(any(), anyString(), anyString(), anyBoolean(), anyBoolean(),
                any());
    }

    @Test
    void a_class_report_at_a_known_shortfall_is_a_402_and_nothing_runs() {
        classEngine(engine(false, false, false));

        assertThatThrownBy(() -> service.startClass(key, EXAM, false))
                .isInstanceOfSatisfying(OpenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                    assertThat(e.getDetails()).containsEntry("required", 10).containsEntry("available", 4);
                });
        verify(exports, never()).getAiAssessmentReportPdf(any(), anyString(), anyString(), anyBoolean(), anyBoolean(),
                any());
    }

    @Test
    void a_class_report_start_answers_at_once_and_makes_the_report_on_a_background_thread() throws Exception {
        classEngine(engine(false, false, true));
        CountDownLatch release = new CountDownLatch(1);
        when(exports.getAiAssessmentReportPdf(any(), eq(EXAM), eq(INSTITUTE), eq(true), eq(false), isNull()))
                .thenAnswer(inv -> {
                    release.await(5, TimeUnit.SECONDS);
                    return ResponseEntity.ok(new byte[] {1});
                });

        OpenAiReportService.Result first = service.startClass(key, EXAM, false);

        assertThat(first.running()).isTrue();
        assertThat(first.body()).containsEntry("status", "generating");
        assertThat(service.isClassRunning(EXAM)).isTrue();
        // a second click while it runs does not start a second paid run
        OpenAiReportService.Result second = service.startClass(key, EXAM, false);
        assertThat(second.running()).isTrue();

        release.countDown();
        verify(exports, timeout(3000).times(1)).getAiAssessmentReportPdf(any(), eq(EXAM), eq(INSTITUTE), eq(true),
                eq(false), isNull());
    }

    @Test
    void a_class_report_that_fails_reads_failed_with_a_code_until_it_is_started_again() throws Exception {
        classEngine(engine(false, false, true));
        when(exports.getAiAssessmentReportPdf(any(), eq(EXAM), eq(INSTITUTE), eq(true), eq(false), isNull()))
                .thenThrow(new VacademyException("Your institute has run out of AI credits, so this report could not be generated."));

        service.startClass(key, EXAM, false);
        verify(exports, timeout(3000)).getAiAssessmentReportPdf(any(), eq(EXAM), eq(INSTITUTE), eq(true), eq(false),
                isNull());
        waitUntilNotRunning();

        Map<String, Object> body = service.classStatus(key, EXAM);
        assertThat(body).containsEntry("status", "failed");
        assertThat(m(body.get("error"))).containsEntry("code", "insufficient_credits");
    }

    @Test
    void the_class_pdf_is_refused_until_ready() {
        classEngine(engine(false, false, true));

        assertThatThrownBy(() -> service.classPdf(key, EXAM))
                .isInstanceOfSatisfying(OpenApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ApiErrorCode.AI_REPORT_NOT_READY);
                    assertThat(e.getDetails()).containsEntry("status", "not_generated");
                });
    }

    @Test
    void the_class_pdf_download_never_generates() {
        classEngine(engine(true, false, true));
        when(exports.getAiAssessmentReportPdf(any(), eq(EXAM), eq(INSTITUTE), eq(false), eq(false), isNull()))
                .thenReturn(ResponseEntity.ok(new byte[] {1, 2}));

        assertThat(service.classPdf(key, EXAM)).containsExactly(1, 2);
    }

    // ------------------------------------------------------------------ engine messages

    @Test
    void engine_messages_are_translated_to_stable_codes() {
        assertThat(OpenAiReportService.translate(new VacademyException("Your institute has run out of AI credits"),
                Map.of()).getCode()).isEqualTo(ApiErrorCode.INSUFFICIENT_CREDITS);
        assertThat(OpenAiReportService.translate(new VacademyException("This report is already being generated."),
                Map.of()).getCode()).isEqualTo(ApiErrorCode.AI_REPORT_NOT_READY);
        assertThat(OpenAiReportService.translate(new VacademyException("something else"), Map.of()).getCode())
                .isEqualTo(ApiErrorCode.ENGINE_UNAVAILABLE);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> m(Object o) {
        return (Map<String, Object>) o;
    }

    private void waitUntilNotRunning() throws InterruptedException {
        for (int i = 0; i < 60 && service.isClassRunning(EXAM); i++) {
            Thread.sleep(50);
        }
    }
}
