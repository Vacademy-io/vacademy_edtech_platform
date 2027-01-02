package vacademy.io.assessment_service.features.open_evaluation.report;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.assessment_service.features.assessment.client.AiServiceCreditClient;
import vacademy.io.assessment_service.features.assessment.dto.LeaderBoardDto;
import vacademy.io.assessment_service.features.assessment.dto.export.AiStudentReportStatusDto;
import vacademy.io.assessment_service.features.assessment.enums.AiEvaluationStatusEnum;
import vacademy.io.assessment_service.features.assessment.manager.AdminExportManager;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.CopyCheckReportDataSender;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.service.CopyCheckClassContextService;
import vacademy.io.assessment_service.features.open_evaluation.auth.ApiActorPrincipals;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiErrors;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.exam.ApiExamStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.ExamGuards;
import vacademy.io.assessment_service.features.open_evaluation.submission.ApiSubmissionStore;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AI reports for the partner API: one report per child, a bulk "make the reports of every copy",
 * and one report for the whole class. A thin layer over the same engine the dashboard uses
 * ({@link AdminExportManager}): the API only resolves the ids (an exam is an assessment, a
 * submission an attempt, both scoped to the key's institute), turns the engine's outcomes into
 * the API's status words and error codes, and keeps a request from waiting on a model call.
 *
 * <p><b>Credits.</b> Making a report spends the institute's AI credits, the same as the
 * dashboard. Every call that would spend first asks for the balance and answers
 * {@code 402 insufficient_credits} on a known shortfall, so nothing is queued for an institute at
 * zero. Reads and downloads never spend ({@code generate=false}).
 *
 * <p><b>Waiting.</b> A student's analysis is queued in admin_core and finishes later. The class
 * report is made on a background thread of this pod; the request answers {@code 202} at once.
 * The status calls say where each one is.
 */
@Slf4j
@Service
public class OpenAiReportService implements DisposableBean {

    public static final String READY = "ready";
    public static final String GENERATING = "generating";
    public static final String NOT_GENERATED = "not_generated";
    public static final String FAILED = "failed";

    /** How long a start waits for a copy's analysis row to reach admin_core (it is saved asynchronously). */
    static final int ROW_WAIT_ATTEMPTS = 6;
    static final long ROW_WAIT_MILLIS = 500;

    private final ApiExamStore exams;
    private final ApiSubmissionStore submissions;
    private final AdminExportManager exports;
    private final AdminCoreServiceClient adminCore;
    private final CopyCheckReportDataSender dataSender;
    private final CopyCheckClassContextService classContext;
    private final AiServiceCreditClient credits;
    private final JdbcTemplate jdbc;

    private final ExecutorService worker = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "open-api-class-ai-report");
        t.setDaemon(true);
        return t;
    });
    /** Exams whose class report this pod has started and not finished: the engine's own claim comes a moment later. */
    private final Set<String> classRunning = ConcurrentHashMap.newKeySet();
    /** Why the last class report of an exam failed, until the next start (lost on a restart). */
    private final Map<String, String> classFailure = new ConcurrentHashMap<>();

    @Autowired
    public OpenAiReportService(ApiExamStore exams, ApiSubmissionStore submissions, AdminExportManager exports,
            AdminCoreServiceClient adminCore, CopyCheckReportDataSender dataSender,
            CopyCheckClassContextService classContext, AiServiceCreditClient credits, JdbcTemplate jdbc) {
        this.exams = exams;
        this.submissions = submissions;
        this.exports = exports;
        this.adminCore = adminCore;
        this.dataSender = dataSender;
        this.classContext = classContext;
        this.credits = credits;
        this.jdbc = jdbc;
    }

    // ================================================================== one child

    /** {@code GET /submissions/{id}/ai-report}: where this child's report is. */
    public Map<String, Object> studentStatus(ApiKeyPrincipal key, String submissionId) {
        Target t = requireGradedCopy(key, submissionId);
        return studentBody(t, state(t));
    }

    /**
     * {@code POST /submissions/{id}/ai-report}: starts making this child's report (spends credits)
     * unless it is ready or already being made. Answers the same body as the status call.
     *
     * @return the body, and whether work was started or is running (202) rather than ready (200)
     */
    public Result startStudent(ApiKeyPrincipal key, String submissionId) {
        Target t = requireGradedCopy(key, submissionId);
        StudentState s = state(t);
        if (READY.equals(s.status())) {
            return new Result(studentBody(t, s), false);
        }
        if (GENERATING.equals(s.status())) {
            return new Result(studentBody(t, s), true);
        }
        requireCredits(key.getInstituteId());
        // A copy that has no analysis row yet: its marks were never handed to the analysis. Hand them over.
        String newest = s.newest();
        if ("".equals(newest)) {
            dataSender.sendNow(t.attemptId());
            newest = awaitRow(t);
        }
        if (newest == null || newest.isEmpty()) {
            throw OpenApiErrors.engineUnavailable(30);
        }
        Integer queued = adminCore.processCopyCheckAnalyses(t.assessmentId(), List.of(t.userId()));
        if (queued == null) {
            throw OpenApiErrors.engineUnavailable(30);
        }
        StudentState after = state(t);
        // Nothing was queued and it is not ready: it is being made by another caller, or cannot be made now.
        return new Result(studentBody(t, after), true);
    }

    /** {@code GET /submissions/{id}/ai-report/pdf}: the PDF, only when it is ready; never spends credits. */
    public byte[] studentPdf(ApiKeyPrincipal key, String submissionId) {
        Target t = requireGradedCopy(key, submissionId);
        StudentState s = state(t);
        if (!READY.equals(s.status())) {
            throw notReady(s.status(), "This child's AI report is not ready. Start it with POST …/ai-report "
                    + "and download it when its status is ready.", Map.of("submission_id", submissionId));
        }
        try {
            var response = exports.getAiStudentReportPdf(ApiActorPrincipals.forKey(key), t.assessmentId(),
                    t.attemptId(), key.getInstituteId(), false);
            byte[] body = response == null ? null : response.getBody();
            if (body == null || body.length == 0) {
                throw OpenApiErrors.engineUnavailable(30);
            }
            return body;
        } catch (VacademyException e) {
            throw translate(e, Map.of("submission_id", submissionId));
        }
    }

    // ================================================================== every child of an exam (bulk)

    /**
     * {@code GET /exams/{id}/ai-reports}: how many copies are graded, how many children's reports
     * are made, and the state of the class report.
     */
    public Map<String, Object> examStatus(ApiKeyPrincipal key, String examId) {
        ApiExamStore.ApiExamRow exam = ExamGuards.requireLive(exams, key.getInstituteId(), examId, false);
        Map<String, Object> engine = engineStatus(key, exam);
        return examBody(exam, engine);
    }

    /**
     * {@code POST /exams/{id}/ai-reports}: starts the reports of every graded copy that has none
     * (spends credits, each copy at most once however often it is asked).
     */
    public Map<String, Object> startAllStudents(ApiKeyPrincipal key, String examId) {
        ApiExamStore.ApiExamRow exam = ExamGuards.requireLive(exams, key.getInstituteId(), examId, false);
        requireCredits(key.getInstituteId());
        Map<String, Object> started;
        try {
            started = exports.analyseCheckedCopies(ApiActorPrincipals.forKey(key), exam.assessmentId(),
                    key.getInstituteId());
        } catch (VacademyException e) {
            throw translate(e, Map.of("exam_id", examId));
        }
        Map<String, Object> out = examBody(exam, engineStatus(key, exam));
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("queued", started.getOrDefault("queued", 0));
        run.put("resent", started.getOrDefault("resent", 0));
        run.put("more_to_resend", Boolean.TRUE.equals(started.get("more_to_resend")));
        out.put("started", run);
        return out;
    }

    // ================================================================== the whole class

    /** {@code GET /exams/{id}/class-ai-report}: the class report's state, price and balance. */
    public Map<String, Object> classStatus(ApiKeyPrincipal key, String examId) {
        ApiExamStore.ApiExamRow exam = ExamGuards.requireLive(exams, key.getInstituteId(), examId, false);
        return classBody(exam, engineStatus(key, exam));
    }

    /**
     * {@code POST /exams/{id}/class-ai-report}: starts the class report (spends credits once; later
     * downloads are free) unless it is ready or being made. {@code regenerate} is a deliberate paid refresh.
     */
    public Result startClass(ApiKeyPrincipal key, String examId, boolean regenerate) {
        ApiExamStore.ApiExamRow exam = ExamGuards.requireLive(exams, key.getInstituteId(), examId, false);
        Map<String, Object> engine = engineStatus(key, exam);
        String status = classState(exam.assessmentId(), engine);
        if (GENERATING.equals(status)) {
            return new Result(classBody(exam, engine), true);
        }
        if (READY.equals(status) && !regenerate) {
            return new Result(classBody(exam, engine), false);
        }
        if (Boolean.FALSE.equals(engine.get("sufficient"))) {
            throw insufficientCredits(engine);
        }
        if (!classRunning.add(exam.assessmentId())) {
            return new Result(classBody(exam, engine), true);
        }
        classFailure.remove(exam.assessmentId());
        CustomUserDetails actor = ApiActorPrincipals.forKey(key);
        String assessmentId = exam.assessmentId();
        String instituteId = key.getInstituteId();
        try {
            worker.execute(() -> {
                try {
                    exports.getAiAssessmentReportPdf(actor, assessmentId, instituteId, true, regenerate, null);
                } catch (Exception e) {
                    log.warn("[open-api-ai-report] class report of {} failed: {}", assessmentId, e.getMessage());
                    classFailure.put(assessmentId, failureCode(e));
                } finally {
                    classRunning.remove(assessmentId);
                }
            });
        } catch (RuntimeException rejected) {
            classRunning.remove(assessmentId);
            throw OpenApiErrors.engineUnavailable(30);
        }
        return new Result(classBody(exam, engine), true);
    }

    /** {@code GET /exams/{id}/class-ai-report/pdf}: the PDF, only when it is ready; never spends credits. */
    public byte[] classPdf(ApiKeyPrincipal key, String examId) {
        ApiExamStore.ApiExamRow exam = ExamGuards.requireLive(exams, key.getInstituteId(), examId, false);
        Map<String, Object> engine = engineStatus(key, exam);
        String status = classState(exam.assessmentId(), engine);
        if (!READY.equals(status)) {
            throw notReady(status, "The class AI report is not ready. Start it with POST …/class-ai-report and "
                    + "download it when its status is ready.", Map.of("exam_id", examId));
        }
        try {
            var response = exports.getAiAssessmentReportPdf(ApiActorPrincipals.forKey(key), exam.assessmentId(),
                    key.getInstituteId(), false, false, null);
            byte[] body = response == null ? null : response.getBody();
            if (body == null || body.length == 0) {
                throw OpenApiErrors.engineUnavailable(30);
            }
            return body;
        } catch (VacademyException e) {
            throw translate(e, Map.of("exam_id", examId));
        }
    }

    // ================================================================== bodies and state

    /** Whether a start answered 202 (work running) or 200 (already ready). */
    public record Result(Map<String, Object> body, boolean running) {
    }

    record Target(ApiKeyPrincipal key, String submissionId, String attemptId, String assessmentId, String userId) {
    }

    /** One child's analysis state: the API word and the engine's raw status of the newest row. */
    record StudentState(String status, String newest, String errorCode, String message) {
    }

    private Map<String, Object> studentBody(Target t, StudentState s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("submission_id", t.submissionId());
        out.put("exam_id", t.assessmentId());
        out.put("status", s.status());
        if (READY.equals(s.status())) {
            out.put("download_path", "/v1/submissions/" + t.submissionId() + "/ai-report/pdf");
        }
        out.put("error", FAILED.equals(s.status()) && s.errorCode() != null
                ? Map.of("code", s.errorCode(), "message", s.message() == null ? "" : s.message()) : null);
        out.put("message", s.message());
        return out;
    }

    private Map<String, Object> examBody(ApiExamStore.ApiExamRow exam, Map<String, Object> engine) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exam_id", exam.assessmentId());
        Map<String, Object> students = new LinkedHashMap<>();
        int graded = gradedCopies(exam.assessmentId(), exam.instituteId());
        Number missing = engine.get("checked_copies_without_analysis") instanceof Number n ? n : null;
        students.put("graded_copies", graded);
        students.put("reports_waiting", missing == null ? null : missing.intValue());
        students.put("reports_ready", missing == null ? null : Math.max(0, graded - missing.intValue()));
        out.put("student_reports", students);
        out.put("class_report", classBody(exam, engine));
        return out;
    }

    private Map<String, Object> classBody(ApiExamStore.ApiExamRow exam, Map<String, Object> engine) {
        String status = classState(exam.assessmentId(), engine);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exam_id", exam.assessmentId());
        out.put("status", status);
        out.put("generated_at", READY.equals(status) ? engine.get("generated_at") : null);
        out.put("stale", Boolean.TRUE.equals(engine.get("stale")));
        out.put("credits_required", engine.get("credits_required"));
        out.put("balance", engine.get("current_balance"));
        out.put("sufficient", engine.get("sufficient"));
        Number missing = engine.get("checked_copies_without_analysis") instanceof Number n ? n : null;
        out.put("students_without_report", missing == null ? null : missing.intValue());
        String failure = classFailure.get(exam.assessmentId());
        out.put("error", FAILED.equals(status) && failure != null
                ? Map.of("code", failure, "message", "The class report could not be made. Start it again.") : null);
        if (READY.equals(status)) {
            out.put("download_path", "/v1/exams/" + exam.assessmentId() + "/class-ai-report/pdf");
        }
        return out;
    }

    private String classState(String assessmentId, Map<String, Object> engine) {
        if (classRunning.contains(assessmentId) || Boolean.TRUE.equals(engine.get("generating"))) {
            return GENERATING;
        }
        if (Boolean.TRUE.equals(engine.get("available"))) {
            return READY;
        }
        return classFailure.containsKey(assessmentId) ? FAILED : NOT_GENERATED;
    }

    private StudentState state(Target t) {
        String newest = adminCore.getNewestAnalysisStatus(t.userId(), t.assessmentId());
        if (newest == null) {
            throw OpenApiErrors.engineUnavailable(30);
        }
        if ("processing".equals(newest)) {
            return new StudentState(GENERATING, newest, null, "The report is being made.");
        }
        AiStudentReportStatusDto dto;
        try {
            dto = exports.getAiStudentReportStatus(ApiActorPrincipals.forKey(t.key()), t.assessmentId(), t.attemptId(),
                    t.key().getInstituteId());
        } catch (VacademyException e) {
            throw translate(e, Map.of("submission_id", t.submissionId()));
        }
        if (dto != null && dto.isAvailable()) {
            return new StudentState(READY, newest, null, "The report is ready.");
        }
        return switch (newest) {
            case "skipped_no_credits" -> new StudentState(FAILED, newest, ApiErrorCode.INSUFFICIENT_CREDITS,
                    "The report could not be made because the credits ran out. Add credits and start it again.");
            case "failed", "skipped_usage_limit" -> new StudentState(FAILED, newest, "report_failed",
                    "The report could not be made. Start it again.");
            default -> new StudentState(NOT_GENERATED, newest, null,
                    "The report has not been made yet. Making it uses AI credits.");
        };
    }

    /** Waits briefly for the analysis row that {@code sendNow} just handed over (admin_core saves it asynchronously). */
    private String awaitRow(Target t) {
        String newest = "";
        for (int i = 0; i < ROW_WAIT_ATTEMPTS; i++) {
            newest = adminCore.getNewestAnalysisStatus(t.userId(), t.assessmentId());
            if (newest == null || !newest.isEmpty()) {
                return newest;
            }
            sleep(ROW_WAIT_MILLIS);
        }
        return newest;
    }

    void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ================================================================== lookups and guards

    private Target requireGradedCopy(ApiKeyPrincipal key, String submissionId) {
        ApiSubmissionStore.SubmissionView v = submissions.findView(key.getInstituteId(), submissionId)
                .filter(ApiSubmissionStore.SubmissionView::isLive)
                .orElseThrow(() -> OpenApiException.notFound(ApiErrorCode.SUBMISSION_NOT_FOUND,
                        "No submission with this id."));
        String process = v.processStatus();
        if (process != null && AiEvaluationStatusEnum.ACTIVE.contains(process)) {
            throw OpenApiException.conflict(ApiErrorCode.EVALUATION_IN_PROGRESS,
                    "This copy is still being checked. Ask for its AI report when it is graded.",
                    Map.of("submission_id", submissionId));
        }
        if (!AiEvaluationStatusEnum.COMPLETED.name().equals(process)) {
            throw new OpenApiException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.AI_REPORT_UNAVAILABLE,
                    "This copy has no graded result, so there is nothing to report on. Re-send or re-evaluate it first.",
                    Map.of("submission_id", submissionId));
        }
        String userId = userIdOf(v.attemptId());
        if (userId == null) {
            throw new OpenApiException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.AI_REPORT_UNAVAILABLE,
                    "This copy is not linked to a candidate, so it cannot be analysed.",
                    Map.of("submission_id", submissionId));
        }
        return new Target(key, submissionId, v.attemptId(), v.examId(), userId);
    }

    private String userIdOf(String attemptId) {
        List<String> ids = jdbc.queryForList("""
                SELECT aur.user_id FROM student_attempt sa
                JOIN assessment_user_registration aur ON aur.id = sa.registration_id
                WHERE sa.id = ?
                """, String.class, attemptId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private int gradedCopies(String assessmentId, String instituteId) {
        try {
            List<LeaderBoardDto> board = classContext.forAiReport(assessmentId, instituteId).getFullLeaderboard();
            return board == null ? 0 : board.size();
        } catch (RuntimeException e) {
            log.warn("[open-api-ai-report] could not count graded copies of {}: {}", assessmentId, e.getMessage());
            return 0;
        }
    }

    /** The engine's class-report status map (price, balance, availability, copies without analysis). */
    private Map<String, Object> engineStatus(ApiKeyPrincipal key, ApiExamStore.ApiExamRow exam) {
        try {
            return exports.getAiAssessmentReportStatus(ApiActorPrincipals.forKey(key), exam.assessmentId(),
                    key.getInstituteId());
        } catch (VacademyException e) {
            throw translate(e, Map.of("exam_id", exam.assessmentId()));
        }
    }

    /** Refuses on a definite shortfall only; a credit service that cannot answer must not block (the engine charges). */
    private void requireCredits(String instituteId) {
        AiServiceCreditClient.CreditEstimate estimate = credits.estimate(instituteId);
        if (estimate != null && Boolean.FALSE.equals(estimate.sufficient())) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("required", estimate.credits() == null ? null : OpenApiErrors.plain(estimate.credits()));
            details.put("available", estimate.currentBalance() == null ? null : OpenApiErrors.plain(estimate.currentBalance()));
            throw new OpenApiException(HttpStatus.PAYMENT_REQUIRED, ApiErrorCode.INSUFFICIENT_CREDITS,
                    "Not enough AI credits to make this report. Top up credits and retry.", details);
        }
    }

    private static OpenApiException insufficientCredits(Map<String, Object> engine) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("required", engine.get("credits_required"));
        details.put("available", engine.get("current_balance"));
        return new OpenApiException(HttpStatus.PAYMENT_REQUIRED, ApiErrorCode.INSUFFICIENT_CREDITS,
                "Not enough AI credits to make this report. Top up credits and retry.", details);
    }

    private static OpenApiException notReady(String status, String message, Map<String, Object> details) {
        Map<String, Object> d = new LinkedHashMap<>(details);
        d.put("status", status);
        return OpenApiException.conflict(ApiErrorCode.AI_REPORT_NOT_READY, message, d);
    }

    /** The engine reports its failures as messages; the fixed ones that matter are told apart here. */
    static OpenApiException translate(VacademyException e, Map<String, Object> details) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        if (m.contains("run out of AI credits") || m.contains("does not have enough AI credits")) {
            return new OpenApiException(HttpStatus.PAYMENT_REQUIRED, ApiErrorCode.INSUFFICIENT_CREDITS,
                    "Not enough AI credits to make this report. Top up credits and retry.", details);
        }
        if (m.contains("being generated")) {
            return notReady(GENERATING, "The report is being made. Ask again in a minute; it is not charged twice.",
                    details);
        }
        log.warn("[open-api-ai-report] engine refused: {}", m);
        return OpenApiErrors.engineUnavailable(30);
    }

    static String failureCode(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        return m.contains("AI credits") ? ApiErrorCode.INSUFFICIENT_CREDITS : "report_failed";
    }

    @Override
    public void destroy() {
        worker.shutdownNow();
    }

    /** Test hook: whether this pod is making the class report of the exam right now. */
    boolean isClassRunning(String assessmentId) {
        return classRunning.contains(assessmentId);
    }
}
