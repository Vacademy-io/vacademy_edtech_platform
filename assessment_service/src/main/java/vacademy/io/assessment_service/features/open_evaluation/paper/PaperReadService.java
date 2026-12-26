package vacademy.io.assessment_service.features.open_evaluation.paper;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.assessment_service.features.assessment.client.EvalApiStorageClient;
import vacademy.io.assessment_service.features.assessment.client.PaperDigitiseClient;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiErrors;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.exam.ApiExamStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.ExamValidator;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenExamService;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenQuestionService;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamInputs;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamViews;
import vacademy.io.assessment_service.features.open_evaluation.rubric.RubricSyncService;
import vacademy.io.assessment_service.features.open_evaluation.upload.EvalApiUploadStore;
import vacademy.io.assessment_service.features.open_evaluation.upload.OpenUploadService;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Exams made from a question-paper PDF ({@code POST /exams/from-paper}).
 *
 * <p><b>Start.</b> Everything that can be refused is checked first (fields, uploads, signed
 * URLs). Then the draft exam is made (no questions), the read is claimed in
 * {@code api_exam_paper_read} (the unique index on the paper upload stops a second read of the
 * same file), and ai_service is asked to start it. A refusal (402, unreadable PDF) or an
 * unreachable ai_service takes the exam and the row out again, so nothing is left behind. If
 * ai_service did not answer, it is asked whether it started the read anyway before anything
 * is removed, so a read that is running is never orphaned.
 *
 * <p><b>Import.</b> A read takes minutes. The first read of the exam after it finishes
 * ({@link #refresh}) polls the job once; when it is COMPLETED the questions are added to the
 * draft exam with {@link OpenQuestionService#addQuestions} (the same path and validation as
 * {@code POST /exams/{id}/questions}) in one transaction that holds the row lock of the read, and
 * the row moves to {@code ready}. A second reader that waited on the lock finds the row no
 * longer {@code reading} and does nothing, so the questions are added exactly once. An
 * ai_service that cannot be reached never fails the read: the answer is {@code reading}.
 */
@Slf4j
@Service
public class PaperReadService {

    public static final String CODE_READ_FAILED = "paper_read_failed";
    public static final String CODE_JOB_NOT_FOUND = "job_not_found";
    public static final String CODE_NO_QUESTIONS = "no_questions";
    public static final String CODE_EXAM_NOT_DRAFT = "exam_not_draft";
    public static final String CODE_EXAM_DELETED = "exam_deleted";
    public static final String CODE_IMPORT_FAILED = "import_failed";

    /** Task id of a read that is claimed but whose start call has not answered yet. */
    static final String PENDING_PREFIX = "pending-";
    static final Duration START_GRACE = Duration.ofMinutes(2);
    static final int SIGNED_URL_SECONDS = 900;

    private final OpenExamService exams;
    private final ApiExamStore examStore;
    private final PaperReadStore store;
    private final PaperDigitiseClient client;
    private final OpenUploadService uploads;
    private final EvalApiStorageClient storage;
    private final OpenQuestionService questions;
    private final RubricSyncService rubricSync;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final ConcurrentHashMap<String, Instant> lastPolled = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();
    private Duration minPollGap = Duration.ofSeconds(2);

    public PaperReadService(OpenExamService exams, ApiExamStore examStore, PaperReadStore store,
            PaperDigitiseClient client, OpenUploadService uploads, EvalApiStorageClient storage,
            OpenQuestionService questions, RubricSyncService rubricSync, ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.exams = exams;
        this.examStore = examStore;
        this.store = store;
        this.client = client;
        this.uploads = uploads;
        this.storage = storage;
        this.questions = questions;
        this.rubricSync = rubricSync;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    void setMinPollGap(Duration gap) {
        this.minPollGap = gap;
    }

    // ================================================================== POST /exams/from-paper

    /** The new exam's id and its paper_read object. */
    public record Started(String examId, Map<String, Object> paperRead) {
    }

    public Started start(ApiKeyPrincipal key, ExamInputs.CreateExamFromPaper body) {
        if (body == null) {
            throw OpenApiException.validation(null, "required", "A JSON body is required.");
        }
        List<OpenApiException.FieldError> errors = new ArrayList<>();
        String paperId = ExamValidator.requiredText(body.getPaperUploadId(), "paper_upload_id", 64, errors);
        String answerKeyId = ExamValidator.optionalText(body.getAnswerKeyUploadId(), "answer_key_upload_id", 64, errors);
        if (body.getTotalMarks() != null && (body.getTotalMarks().signum() <= 0
                || body.getTotalMarks().compareTo(new BigDecimal("100000")) > 0)) {
            errors.add(new OpenApiException.FieldError("total_marks", "out_of_range",
                    "total_marks must be greater than 0 and at most 100000."));
        }
        if (!errors.isEmpty()) {
            throw OpenApiException.validation(errors);
        }
        ExamInputs.CreateExam create = examBody(body);
        // The same field rules as POST /exams (title, level, language, external_ref ...).
        ExamValidator.validateCreate(create, LocalDate.now(clock));

        // Nothing is made and nothing is charged before every upload has been looked at.
        EvalApiUploadStore.UploadRow paper = uploads.requireUsable(key, paperId);
        EvalApiUploadStore.UploadRow answerKey = answerKeyId == null || answerKeyId.equals(paperId) ? null
                : uploads.requireUsable(key, answerKeyId);
        refuseUploadsAlreadyRead(key, paper, answerKey);
        String paperUrl = signedUrl(paper);
        String answerKeyUrl = answerKey == null ? null : signedUrl(answerKey);

        String examId = exams.createExam(key, create).examId();
        String placeholder = PENDING_PREFIX + examId;
        try {
            store.insert(examId, key.getInstituteId(), key.getKeyId(), placeholder, paper.id(),
                    answerKey == null ? null : answerKey.id(), null, null);
        } catch (DuplicateKeyException race) {
            discard(key, examId, false);
            throw alreadyRead(paper.id(), null);
        }

        PaperDigitiseClient.Started started;
        try {
            started = client.start(new PaperDigitiseClient.StartRequest(paperUrl, answerKeyUrl, key.getInstituteId(),
                    body.getTitle() == null ? null : body.getTitle().trim(),
                    body.getTotalMarks() == null ? null : body.getTotalMarks().doubleValue(), examId));
        } catch (PaperDigitiseClient.InsufficientCreditsException e) {
            discard(key, examId, true);
            throw insufficientCredits(e);
        } catch (PaperDigitiseClient.RejectedException e) {
            discard(key, examId, true);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("upload_id", paper.id());
            details.put("reason", "paper_unreadable");
            throw new OpenApiException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.UPLOAD_REJECTED, e.getMessage(), details);
        } catch (PaperDigitiseClient.UnavailableException e) {
            // The outcome is unknown: it may have started. Look before removing anything.
            Optional<PaperDigitiseClient.Job> adopted = findStarted(key, examId);
            if (adopted.isEmpty()) {
                discard(key, examId, true);
                throw OpenApiErrors.engineUnavailable(30);
            }
            started = new PaperDigitiseClient.Started(adopted.get().taskId(), null, null);
        }
        store.setTask(examId, started.taskId(), started.pages(), started.estimatedCredits());
        Map<String, Object> view = store.find(key.getInstituteId(), examId).map(this::view).orElse(null);
        return new Started(examId, view);
    }

    private static ExamInputs.CreateExam examBody(ExamInputs.CreateExamFromPaper body) {
        ExamInputs.CreateExam create = new ExamInputs.CreateExam();
        create.setTitle(body.getTitle());
        create.setMode(ExamValidator.MODE_HANDWRITTEN);
        create.setExternalRef(body.getExternalRef());
        create.setConductedOn(body.getConductedOn());
        create.setSubject(body.getSubject());
        create.setLevel(body.getLevel());
        create.setBoard(body.getBoard());
        create.setClassName(body.getClassName());
        create.setInstructions(body.getInstructions());
        create.setCommentPlacement(body.getCommentPlacement());
        create.setCommentGuidelines(body.getCommentGuidelines());
        create.setAnswerLanguage(body.getAnswerLanguage());
        create.setFeedbackLanguage(body.getFeedbackLanguage());
        return create;
    }

    private void refuseUploadsAlreadyRead(ApiKeyPrincipal key, EvalApiUploadStore.UploadRow paper,
            EvalApiUploadStore.UploadRow answerKey) {
        List<String> ids = new ArrayList<>(List.of(paper.id()));
        if (answerKey != null) {
            ids.add(answerKey.id());
        }
        for (PaperReadStore.PaperReadRow row : store.findActiveByUploads(key.getInstituteId(), ids)) {
            String used = ids.contains(row.paperUploadId()) ? row.paperUploadId() : row.answerKeyUploadId();
            throw alreadyRead(used, row.assessmentId());
        }
    }

    private static OpenApiException alreadyRead(String uploadId, String examId) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("upload_id", uploadId);
        if (examId != null) {
            details.put("exam_id", examId);
        }
        return OpenApiException.conflict(ApiErrorCode.UPLOAD_ALREADY_USED,
                "This upload is already used for an exam made from a paper; upload the file again.", details);
    }

    private String signedUrl(EvalApiUploadStore.UploadRow upload) {
        try {
            return storage.signedUrl(upload.fileId(), SIGNED_URL_SECONDS).url();
        } catch (EvalApiStorageClient.NotFound e) {
            throw new OpenApiException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.UPLOAD_REJECTED,
                    "The file of this upload could not be found; upload it again.",
                    Map.of("upload_id", upload.id(), "reason", "missing_object"));
        } catch (EvalApiStorageClient.Refused | EvalApiStorageClient.Unavailable e) {
            throw OpenApiErrors.engineUnavailable(30);
        }
    }

    private static OpenApiException insufficientCredits(PaperDigitiseClient.InsufficientCreditsException e) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("required", OpenApiErrors.plain(e.getRequired()));
        details.put("available", OpenApiErrors.plain(e.getAvailable()));
        return new OpenApiException(HttpStatus.PAYMENT_REQUIRED, ApiErrorCode.INSUFFICIENT_CREDITS,
                "Not enough AI credits to read this paper. Top up credits and retry.", details);
    }

    /** Takes the exam (and, when asked, its read row) back out after a failed start. */
    private void discard(ApiKeyPrincipal key, String examId, boolean deleteRow) {
        try {
            if (deleteRow) {
                store.delete(examId);
            }
            exams.delete(key, examId);
        } catch (RuntimeException e) {
            log.error("[paper-read] could not clean up exam {} after a failed start: {}", examId, e.getMessage());
        }
    }

    private Optional<PaperDigitiseClient.Job> findStarted(ApiKeyPrincipal key, String examId) {
        try {
            return client.jobForAssessment(examId, key.getInstituteId());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    // ================================================================== reads: refresh + view

    /**
     * The exam's {@code paper_read} object after polling ai_service once when the read is still
     * running; null for an exam that has no paper read (the caller then adds nothing to its
     * response). Never throws because of ai_service.
     */
    public Map<String, Object> refresh(ApiKeyPrincipal key, String examId) {
        Optional<PaperReadStore.PaperReadRow> found;
        try {
            found = store.find(key.getInstituteId(), examId);
        } catch (DataAccessException e) {
            // An exam without a paper read must answer as before, whatever happens to this table.
            log.warn("[paper-read] lookup for exam {} failed: {}", examId, e.getClass().getSimpleName());
            return null;
        }
        if (found.isEmpty()) {
            return null;
        }
        PaperReadStore.PaperReadRow row = found.get();
        if (!row.isReading() || !pollDue(examId)) {
            return view(row);
        }
        try {
            poll(key, row);
        } catch (RuntimeException e) {
            // Never fail a read of the exam because of the read of the paper.
            log.warn("[paper-read] refresh of exam {} failed: {}", examId, e.getClass().getSimpleName());
        }
        return store.find(key.getInstituteId(), examId).map(this::view).orElseGet(() -> view(row));
    }

    /** At most one poll per exam per {@code minPollGap} on this pod. */
    private boolean pollDue(String examId) {
        Instant now = clock.instant();
        Instant[] due = new Instant[1];
        lastPolled.compute(examId, (id, last) -> {
            if (last != null && Duration.between(last, now).compareTo(minPollGap) < 0) {
                due[0] = null;
                return last;
            }
            due[0] = now;
            return now;
        });
        if (lastPolled.size() > 10_000) {
            lastPolled.entrySet().removeIf(e -> Duration.between(e.getValue(), now).compareTo(Duration.ofMinutes(5)) > 0);
        }
        return due[0] != null;
    }

    private void poll(ApiKeyPrincipal key, PaperReadStore.PaperReadRow row) {
        String examId = row.assessmentId();
        PaperDigitiseClient.Job job;
        try {
            if (row.taskId().startsWith(PENDING_PREFIX)) {
                // The start call has not answered. Give it a moment, then ask ai_service.
                if (row.startedAt() != null && Duration.between(row.startedAt(), clock.instant()).compareTo(START_GRACE) < 0) {
                    return;
                }
                Optional<PaperDigitiseClient.Job> adopted = client.jobForAssessment(examId, key.getInstituteId());
                if (adopted.isEmpty()) {
                    store.markFailed(examId, CODE_JOB_NOT_FOUND, "The read of the paper never started. Create the exam again.", null);
                    return;
                }
                store.setTask(examId, adopted.get().taskId(), row.pages(), row.quotedCredits());
                job = adopted.get();
            } else {
                job = client.job(row.taskId(), key.getInstituteId());
            }
        } catch (PaperDigitiseClient.JobNotFoundException e) {
            store.markFailed(examId, CODE_JOB_NOT_FOUND, "The read of the paper was lost. Create the exam again.", null);
            return;
        } catch (PaperDigitiseClient.UnavailableException e) {
            log.info("[paper-read] ai_service not reachable for exam {}; still reading", examId);
            return;
        }
        if (job.completed() && job.result() != null) {
            lastPolled.remove(examId);
            importQuestions(key, examId, job);
        } else if (job.failed() || job.completed()) {
            lastPolled.remove(examId);
            String message = job.statusMessage() == null || job.statusMessage().isBlank()
                    ? "The paper could not be read." : cut(job.statusMessage().trim(), 500);
            store.markFailed(examId, CODE_READ_FAILED, message, null);
            examStore.touch(examId);
        }
        // anything else (PROGRESS, PENDING): still reading
    }

    // ------------------------------------------------------------------ the import

    private void importQuestions(ApiKeyPrincipal key, String examId, PaperDigitiseClient.Job job) {
        boolean[] rubricStaged = {false};
        try {
            tx.executeWithoutResult(status -> {
                PaperReadStore.PaperReadRow locked = store.findForUpdate(key.getInstituteId(), examId).orElse(null);
                if (locked == null || !locked.isReading()) {
                    return; // another request finished it while this one waited for the lock
                }
                ApiExamStore.ApiExamRow exam = examStore.find(key.getInstituteId(), examId).orElse(null);
                if (exam == null || exam.isDeleted()) {
                    store.markFailed(examId, CODE_EXAM_DELETED, "The exam was deleted before the paper was read.", null);
                    return;
                }
                if (!exam.isDraft() || exam.isFinalized()) {
                    store.markFailed(examId, CODE_EXAM_NOT_DRAFT,
                            "The exam was opened before the paper was read, so the questions were not added.", null);
                    return;
                }
                List<String> existing = questions.load(examId).stream().map(OpenQuestionService.ExamQuestion::label).toList();
                PaperConverter.Converted converted = PaperConverter.convert(job.result(), existing);
                if (converted.questions().isEmpty()) {
                    store.markFailed(examId, CODE_NO_QUESTIONS, "No question of the paper could be imported.",
                            warningsJson(converted.warnings()));
                    examStore.touch(examId);
                    return;
                }
                ExamInputs.AddQuestions add = new ExamInputs.AddQuestions();
                add.setQuestions(converted.questions());
                OpenQuestionService.Written written = questions.addQuestions(key, examId, add);
                List<ExamViews.Warning> all = new ArrayList<>(converted.warnings());
                all.addAll(written.warnings());
                int updated = store.markReady(examId, written.questions().size(), warningsJson(all), credits(job.result()));
                if (updated != 1) {
                    throw new IllegalStateException("paper read left reading state during its own import");
                }
                examStore.touch(examId);
                rubricStaged[0] = written.rubricStaged();
            });
        } catch (OpenApiException e) {
            // The import itself was refused (for example the exam changed under it). The
            // transaction is rolled back; say so on the read instead of retrying forever.
            log.warn("[paper-read] import into exam {} refused: {}", examId, e.getCode());
            store.markFailed(examId, CODE_IMPORT_FAILED, cut(e.getMessage(), 500), null);
            return;
        }
        if (rubricStaged[0]) {
            try {
                rubricSync.flush(examId, null);
            } catch (RuntimeException e) {
                log.warn("[paper-read] rubric push for exam {} failed; the retry job will send it", examId);
            }
        }
    }

    private static BigDecimal credits(JsonNode result) {
        JsonNode n = result == null ? null : result.get("credits_charged");
        return n != null && n.isNumber() ? n.decimalValue() : null;
    }

    private String warningsJson(List<ExamViews.Warning> warnings) {
        try {
            return objectMapper.writeValueAsString(warningMaps(warnings));
        } catch (Exception e) {
            return "[]";
        }
    }

    private static List<Map<String, Object>> warningMaps(List<ExamViews.Warning> warnings) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ExamViews.Warning w : warnings) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", w.code());
            m.put("message", w.message());
            if (w.field() != null) {
                m.put("field", w.field());
            }
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ the paper_read object

    /** {@code paper_read}: status, task, quote, what was charged, notes and the error of a failed read. */
    Map<String, Object> view(PaperReadStore.PaperReadRow r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", r.status());
        out.put("task_id", r.taskId() == null || r.taskId().startsWith(PENDING_PREFIX) ? null : r.taskId());
        out.put("pages", r.pages());
        if (r.quotedCredits() != null) {
            Map<String, Object> quote = new LinkedHashMap<>();
            quote.put("unit", "page");
            quote.put("pages", r.pages());
            quote.put("credits", OpenApiErrors.plain(r.quotedCredits()));
            out.put("quote", quote);
        } else {
            out.put("quote", null);
        }
        out.put("credits_charged", r.creditsCharged() == null ? null : OpenApiErrors.plain(r.creditsCharged()));
        out.put("warnings", parseWarnings(r.warningsJson()));
        if (PaperReadStore.FAILED.equals(r.status())) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", r.errorCode());
            error.put("message", r.errorMessage());
            out.put("error", error);
        } else {
            out.put("error", null);
        }
        out.put("questions_imported", r.questionsImported());
        out.put("started_at", r.startedAt() == null ? null : r.startedAt().toString());
        out.put("completed_at", r.completedAt() == null ? null : r.completedAt().toString());
        return out;
    }

    private List<Map<String, Object>> parseWarnings(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
