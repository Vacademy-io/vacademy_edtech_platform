package vacademy.io.assessment_service.features.open_evaluation.paper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vacademy.io.assessment_service.features.assessment.client.AiServiceCopyCheckClient;
import vacademy.io.assessment_service.features.assessment.client.EvalApiStorageClient;
import vacademy.io.assessment_service.features.assessment.client.PaperDigitiseClient;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.exam.ApiExamStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenQuestionService;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenExamService;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamInputs;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamViews;
import vacademy.io.assessment_service.features.open_evaluation.rubric.RubricSyncService;
import vacademy.io.assessment_service.features.open_evaluation.upload.EvalApiUploadStore;
import vacademy.io.assessment_service.features.open_evaluation.upload.OpenUploadService;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures.INSTITUTE;
import static vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures.KEY_ID;

class PaperReadServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-01T10:00:00Z");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SIGNED_PAPER = "https://media.example/eval-api/paper?sig=SECRET-1";
    private static final String SIGNED_KEY = "https://media.example/eval-api/key?sig=SECRET-2";

    /** A transaction manager whose commit and rollback release the "row lock" the tests take. */
    static class LockingTx implements PlatformTransactionManager {
        final ReentrantLock rowLock = new ReentrantLock();
        final AtomicInteger rollbacks = new AtomicInteger();

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            release();
        }

        @Override
        public void rollback(TransactionStatus status) {
            rollbacks.incrementAndGet();
            release();
        }

        private void release() {
            while (rowLock.isHeldByCurrentThread()) {
                rowLock.unlock();
            }
        }
    }

    private OpenExamService exams;
    private ApiExamStore examStore;
    private PaperReadStore store;
    private PaperDigitiseClient client;
    private EvalApiUploadStore uploadStore;
    private EvalApiStorageClient storage;
    private AiServiceCopyCheckClient copyCheck;
    private OpenQuestionService questions;
    private RubricSyncService rubricSync;
    private LockingTx tx;
    private PaperReadService service;
    private final ApiKeyPrincipal key = OpenFixtures.key();
    private JsonNode digitised;

    @BeforeEach
    void setUp() throws Exception {
        exams = mock(OpenExamService.class);
        examStore = mock(ApiExamStore.class);
        store = mock(PaperReadStore.class);
        client = mock(PaperDigitiseClient.class);
        uploadStore = mock(EvalApiUploadStore.class);
        storage = mock(EvalApiStorageClient.class);
        copyCheck = mock(AiServiceCopyCheckClient.class);
        questions = mock(OpenQuestionService.class);
        rubricSync = mock(RubricSyncService.class);
        tx = new LockingTx();
        OpenUploadService uploads = new OpenUploadService(uploadStore, storage, copyCheck, null);
        service = new PaperReadService(exams, examStore, store, client, uploads, storage, questions, rubricSync, MAPPER, tx);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        service.setMinPollGap(Duration.ZERO);
        try (InputStream in = getClass().getResourceAsStream("/open_evaluation/paper_job_result.json")) {
            digitised = MAPPER.readTree(in);
        }

        when(examStore.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(OpenFixtures.draft("exam-1")));
        when(questions.load("exam-1")).thenReturn(List.of());
        when(exams.createExam(any(), any())).thenReturn(new OpenExamService.CreateResult("exam-1", List.of(), List.of(), false, 0));
        when(storage.signedUrl("file-paper", PaperReadService.SIGNED_URL_SECONDS))
                .thenReturn(new EvalApiStorageClient.SignedUrl(SIGNED_PAPER, null));
        when(storage.signedUrl("file-key", PaperReadService.SIGNED_URL_SECONDS))
                .thenReturn(new EvalApiStorageClient.SignedUrl(SIGNED_KEY, null));
        when(store.findActiveByUploads(eq(INSTITUTE), any())).thenReturn(List.of());
    }

    // ------------------------------------------------------------------ helpers

    private static EvalApiUploadStore.UploadRow upload(String id, String fileId, String status, String consumedBy) {
        Instant expires = NOW.minusSeconds(4000);
        return new EvalApiUploadStore.UploadRow(id, INSTITUTE, KEY_ID, fileId, "paper.pdf", "application/pdf", 1000, null,
                "ready".equals(status) ? 3 : null, status, "rejected".equals(status) ? "not_a_pdf" : null, consumedBy,
                expires, "pending".equals(status) ? null : NOW.minusSeconds(10), NOW.minusSeconds(5000), NOW);
    }

    private void readyUploads() {
        when(uploadStore.find(INSTITUTE, "up-paper")).thenReturn(Optional.of(upload("up-paper", "file-paper", "ready", null)));
        when(uploadStore.find(INSTITUTE, "up-key")).thenReturn(Optional.of(upload("up-key", "file-key", "ready", null)));
    }

    private static ExamInputs.CreateExamFromPaper body() {
        ExamInputs.CreateExamFromPaper b = new ExamInputs.CreateExamFromPaper();
        b.setTitle("Class X Science");
        b.setPaperUploadId("up-paper");
        return b;
    }

    private static PaperReadStore.PaperReadRow row(String status) {
        return new PaperReadStore.PaperReadRow("exam-1", INSTITUTE, KEY_ID, "task-1", "up-paper", null, status, 3,
                new BigDecimal("4.00"), null, 0, null, null, null, NOW.minusSeconds(60), null);
    }

    private static PaperDigitiseClient.Job job(String status, String message, JsonNode result) {
        return new PaperDigitiseClient.Job("task-1", status, message, result);
    }

    private void assertNothingStarted() {
        verify(exams, never()).createExam(any(), any());
        verifyNoInteractions(client);
    }

    private OpenApiException failure(Runnable call) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(OpenApiException.class);
        return (OpenApiException) thrown;
    }

    // ------------------------------------------------------------------ start: checked before any credit

    @Test
    void a_paper_upload_id_is_required() {
        ExamInputs.CreateExamFromPaper b = body();
        b.setPaperUploadId(null);
        OpenApiException e = failure(() -> service.start(key, b));
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED);
        assertNothingStarted();
    }

    @Test
    void the_exam_fields_follow_the_rules_of_post_exams() {
        ExamInputs.CreateExamFromPaper b = body();
        b.setLevel("college");
        OpenApiException e = failure(() -> service.start(key, b));
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED);
        b.setLevel("school");
        b.setTitle(" ");
        assertThat(failure(() -> service.start(key, b)).getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED);
        b.setTitle("Ok");
        b.setTotalMarks(BigDecimal.ZERO);
        assertThat(failure(() -> service.start(key, b)).getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED);
        assertNothingStarted();
    }

    @Test
    void an_upload_of_another_institute_is_not_found() {
        when(uploadStore.find(INSTITUTE, "up-paper")).thenReturn(Optional.empty());
        OpenApiException e = failure(() -> service.start(key, body()));
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_NOT_FOUND);
        assertNothingStarted();
    }

    @Test
    void an_upload_that_is_not_a_pdf_is_rejected() {
        EvalApiUploadStore.UploadRow pending = upload("up-paper", "file-paper", "pending", null);
        EvalApiUploadStore.UploadRow rejected = upload("up-paper", "file-paper", "rejected", null);
        when(uploadStore.find(INSTITUTE, "up-paper")).thenReturn(Optional.of(pending), Optional.of(rejected));
        when(storage.head("file-paper")).thenReturn(new EvalApiStorageClient.FileHead("file-paper", true, 100L,
                "image/png", "AI_EVAL_API", INSTITUTE));

        OpenApiException e = failure(() -> service.start(key, body()));

        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_REJECTED);
        assertThat(e.getDetails()).containsEntry("reason", "not_a_pdf");
        assertNothingStarted();
    }

    @Test
    void an_upload_that_was_never_put_is_not_ready() {
        EvalApiUploadStore.UploadRow pending = new EvalApiUploadStore.UploadRow("up-paper", INSTITUTE, KEY_ID, "file-paper",
                "paper.pdf", "application/pdf", 1000, null, null, "pending", null, null, NOW.plusSeconds(1800), null,
                NOW.minusSeconds(60), NOW);
        when(uploadStore.find(INSTITUTE, "up-paper")).thenReturn(Optional.of(pending));
        when(storage.head("file-paper")).thenReturn(new EvalApiStorageClient.FileHead("file-paper", false, null, null,
                "AI_EVAL_API", INSTITUTE));

        OpenApiException e = failure(() -> service.start(key, body()));

        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_REJECTED);
        assertThat(e.getDetails()).containsEntry("reason", "not_uploaded");
        assertNothingStarted();
    }

    @Test
    void an_upload_already_used_by_a_submission_is_refused() {
        when(uploadStore.find(INSTITUTE, "up-paper")).thenReturn(Optional.of(upload("up-paper", "file-paper", "ready", "att-9")));
        OpenApiException e = failure(() -> service.start(key, body()));
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_ALREADY_USED);
        assertNothingStarted();
    }

    @Test
    void an_upload_already_read_for_another_exam_is_refused() {
        readyUploads();
        when(store.findActiveByUploads(eq(INSTITUTE), any())).thenReturn(List.of(row("ready")));
        OpenApiException e = failure(() -> service.start(key, body()));
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_ALREADY_USED);
        assertThat(e.getDetails()).containsEntry("exam_id", "exam-1");
        assertNothingStarted();
    }

    @Test
    void a_missing_media_file_is_reported_before_anything_is_made() {
        readyUploads();
        when(storage.signedUrl("file-paper", PaperReadService.SIGNED_URL_SECONDS))
                .thenThrow(new EvalApiStorageClient.NotFound("gone"));
        OpenApiException e = failure(() -> service.start(key, body()));
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_REJECTED);
        assertNothingStarted();
    }

    @Test
    void an_existing_external_ref_is_a_409_before_ai_service_is_called() {
        readyUploads();
        when(exams.createExam(any(), any())).thenThrow(OpenApiException.conflict(ApiErrorCode.EXAM_EXISTS, "exists", Map.of()));
        ExamInputs.CreateExamFromPaper b = body();
        b.setExternalRef("sci-x");

        OpenApiException e = failure(() -> service.start(key, b));

        assertThat(e.getCode()).isEqualTo(ApiErrorCode.EXAM_EXISTS);
        verifyNoInteractions(client);
        verify(store, never()).insert(any(), any(), any(), any(), any(), any(), any(), any());
    }

    // ------------------------------------------------------------------ start: the read

    @Test
    void start_makes_a_draft_handwritten_exam_claims_the_read_and_starts_ai_service() {
        readyUploads();
        when(client.start(any())).thenReturn(new PaperDigitiseClient.Started("task-1", 3, new BigDecimal("4")));
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        ExamInputs.CreateExamFromPaper b = body();
        b.setAnswerKeyUploadId("up-key");
        b.setTotalMarks(new BigDecimal("80"));
        b.setSubject("Science");
        b.setExternalRef("sci-x");

        PaperReadService.Started started = service.start(key, b);

        ArgumentCaptor<ExamInputs.CreateExam> create = ArgumentCaptor.forClass(ExamInputs.CreateExam.class);
        verify(exams).createExam(eq(key), create.capture());
        assertThat(create.getValue().getMode()).isEqualTo("handwritten");
        assertThat(create.getValue().getOpen()).isNull();
        assertThat(create.getValue().getQuestions()).isNull();
        assertThat(create.getValue().getSubject()).isEqualTo("Science");
        assertThat(create.getValue().getExternalRef()).isEqualTo("sci-x");

        ArgumentCaptor<PaperDigitiseClient.StartRequest> sent = ArgumentCaptor.forClass(PaperDigitiseClient.StartRequest.class);
        verify(client).start(sent.capture());
        assertThat(sent.getValue().pdfUrl()).isEqualTo(SIGNED_PAPER);
        assertThat(sent.getValue().answerKeyUrl()).isEqualTo(SIGNED_KEY);
        assertThat(sent.getValue().instituteId()).isEqualTo(INSTITUTE);
        assertThat(sent.getValue().assessmentId()).isEqualTo("exam-1");
        assertThat(sent.getValue().expectedTotalMarks()).isEqualTo(80.0);
        assertThat(sent.getValue().title()).isEqualTo("Class X Science");

        // claimed before the call (so a second read of the same file is refused), then given its task id
        verify(store).insert("exam-1", INSTITUTE, KEY_ID, "pending-exam-1", "up-paper", "up-key", null, null);
        verify(store).setTask("exam-1", "task-1", 3, new BigDecimal("4"));
        assertThat(started.examId()).isEqualTo("exam-1");
        assertThat(started.paperRead()).containsEntry("status", "reading").containsEntry("task_id", "task-1")
                .containsEntry("questions_imported", 0).containsEntry("error", null);
        assertThat(started.paperRead().get("quote")).isEqualTo(Map.of("unit", "page", "pages", 3, "credits", 4L));
        assertThat(started.paperRead().toString()).doesNotContain("SECRET").doesNotContain("https://");
    }

    @Test
    void an_answer_key_that_is_the_paper_itself_is_not_sent_twice() {
        readyUploads();
        when(client.start(any())).thenReturn(new PaperDigitiseClient.Started("task-1", 3, null));
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        ExamInputs.CreateExamFromPaper b = body();
        b.setAnswerKeyUploadId("up-paper");

        service.start(key, b);

        ArgumentCaptor<PaperDigitiseClient.StartRequest> sent = ArgumentCaptor.forClass(PaperDigitiseClient.StartRequest.class);
        verify(client).start(sent.capture());
        assertThat(sent.getValue().answerKeyUrl()).isNull();
    }

    @Test
    void not_enough_credits_is_402_and_leaves_no_exam_or_read_behind() {
        readyUploads();
        when(client.start(any())).thenThrow(new PaperDigitiseClient.InsufficientCreditsException(
                new BigDecimal("12"), new BigDecimal("3")));

        OpenApiException e = failure(() -> service.start(key, body()));

        assertThat(e.getStatus().value()).isEqualTo(402);
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.INSUFFICIENT_CREDITS);
        assertThat(e.getDetails()).containsEntry("required", 12L).containsEntry("available", 3L);
        verify(store).delete("exam-1");
        verify(exams).delete(key, "exam-1");
        verify(store, never()).setTask(any(), any(), any(), any());
    }

    @Test
    void an_unreadable_pdf_is_422_with_ai_services_wording_and_cleans_up() {
        readyUploads();
        when(client.start(any())).thenThrow(new PaperDigitiseClient.RejectedException("This PDF has 90 pages."));

        OpenApiException e = failure(() -> service.start(key, body()));

        assertThat(e.getStatus().value()).isEqualTo(422);
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_REJECTED);
        assertThat(e.getMessage()).isEqualTo("This PDF has 90 pages.");
        verify(store).delete("exam-1");
        verify(exams).delete(key, "exam-1");
    }

    @Test
    void ai_service_down_is_503_and_cleans_up_when_it_never_started_the_read() {
        readyUploads();
        when(client.start(any())).thenThrow(new PaperDigitiseClient.UnavailableException("down", null));
        when(client.jobForAssessment("exam-1", INSTITUTE)).thenReturn(Optional.empty());

        OpenApiException e = failure(() -> service.start(key, body()));

        assertThat(e.getStatus().value()).isEqualTo(503);
        assertThat(e.getCode()).isEqualTo(ApiErrorCode.ENGINE_UNAVAILABLE);
        verify(store).delete("exam-1");
        verify(exams).delete(key, "exam-1");
    }

    @Test
    void a_start_that_timed_out_but_did_run_is_adopted_not_orphaned() {
        readyUploads();
        when(client.start(any())).thenThrow(new PaperDigitiseClient.UnavailableException("timeout", null));
        when(client.jobForAssessment("exam-1", INSTITUTE))
                .thenReturn(Optional.of(job("PROGRESS", null, null)));
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));

        PaperReadService.Started started = service.start(key, body());

        assertThat(started.paperRead()).containsEntry("status", "reading");
        verify(store).setTask(eq("exam-1"), eq("task-1"), isNull(), isNull());
        verify(exams, never()).delete(any(), any());
        verify(store, never()).delete(any());
    }

    @Test
    void losing_the_race_for_an_upload_cleans_up_before_credits_are_spent() {
        readyUploads();
        org.mockito.Mockito.doThrow(new DuplicateKeyException("ux_api_exam_paper_read_upload"))
                .when(store).insert(any(), any(), any(), any(), any(), any(), any(), any());

        OpenApiException e = failure(() -> service.start(key, body()));

        assertThat(e.getCode()).isEqualTo(ApiErrorCode.UPLOAD_ALREADY_USED);
        verifyNoInteractions(client);
        verify(exams).delete(key, "exam-1");
    }

    // ------------------------------------------------------------------ refresh: nothing to do

    @Test
    void an_exam_with_no_paper_read_is_left_alone_and_ai_service_is_not_asked() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.empty());
        assertThat(service.refresh(key, "exam-1")).isNull();
        verifyNoInteractions(client);
    }

    @Test
    void a_failing_lookup_never_breaks_the_read_of_an_exam() {
        when(store.find(INSTITUTE, "exam-1")).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("no table"));
        assertThat(service.refresh(key, "exam-1")).isNull();
        verifyNoInteractions(client);
    }

    @Test
    void a_finished_read_is_shown_as_stored_without_polling() {
        PaperReadStore.PaperReadRow ready = new PaperReadStore.PaperReadRow("exam-1", INSTITUTE, KEY_ID, "task-1", "up-paper",
                null, "ready", 3, new BigDecimal("4"), new BigDecimal("4.00"), 11,
                "[{\"code\":\"paper_note\",\"message\":\"Verify the answers.\"}]", null, null, NOW.minusSeconds(600), NOW.minusSeconds(60));
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(ready));

        Map<String, Object> view = service.refresh(key, "exam-1");

        assertThat(view).containsEntry("status", "ready").containsEntry("questions_imported", 11)
                .containsEntry("credits_charged", 4L).containsEntry("error", null);
        assertThat((List<?>) view.get("warnings")).hasSize(1);
        verifyNoInteractions(client);
    }

    @Test
    void a_running_job_stays_reading() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("PROGRESS", null, null));

        assertThat(service.refresh(key, "exam-1")).containsEntry("status", "reading");

        verify(client).job("task-1", INSTITUTE);
        verify(store, never()).markReady(any(), anyInt(), any(), any());
        verify(store, never()).markFailed(any(), any(), any(), any());
        verifyNoInteractions(questions);
    }

    @Test
    void polls_are_spaced_per_exam() {
        service.setMinPollGap(Duration.ofSeconds(5));
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("PROGRESS", null, null));

        service.refresh(key, "exam-1");
        service.refresh(key, "exam-1");
        service.refresh(key, "exam-1");

        verify(client, times(1)).job("task-1", INSTITUTE);
    }

    // ------------------------------------------------------------------ refresh: failures

    @Test
    void ai_service_unreachable_on_a_read_is_still_reading_and_changes_nothing() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenThrow(new PaperDigitiseClient.UnavailableException("down", null));

        Map<String, Object> view = service.refresh(key, "exam-1");

        assertThat(view).containsEntry("status", "reading");
        verify(store, never()).markFailed(any(), any(), any(), any());
        verify(store, never()).markReady(any(), anyInt(), any(), any());
    }

    @Test
    void an_unexpected_error_while_polling_never_fails_the_read_of_the_exam() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenThrow(new IllegalStateException("boom"));

        assertThat(service.refresh(key, "exam-1")).containsEntry("status", "reading");
    }

    @Test
    void a_failed_job_marks_the_read_failed_with_the_message_ai_service_gave() {
        AtomicReference<PaperReadStore.PaperReadRow> current = new AtomicReference<>(row("reading"));
        when(store.find(INSTITUTE, "exam-1")).thenAnswer(i -> Optional.of(current.get()));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("FAILED",
                "No questions could be read from this PDF. Nothing was charged.", null));
        when(store.markFailed(eq("exam-1"), eq(PaperReadService.CODE_READ_FAILED), anyString(), any())).thenAnswer(i -> {
            current.set(new PaperReadStore.PaperReadRow("exam-1", INSTITUTE, KEY_ID, "task-1", "up-paper", null, "failed", 3,
                    null, null, 0, null, i.getArgument(1), i.getArgument(2), NOW, NOW));
            return 1;
        });

        Map<String, Object> view = service.refresh(key, "exam-1");

        assertThat(view).containsEntry("status", "failed");
        assertThat(view.get("error")).isEqualTo(Map.of("code", "paper_read_failed",
                "message", "No questions could be read from this PDF. Nothing was charged."));
        verifyNoInteractions(questions);
    }

    @Test
    void a_job_ai_service_no_longer_knows_marks_the_read_failed() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenThrow(new PaperDigitiseClient.JobNotFoundException());

        service.refresh(key, "exam-1");

        verify(store).markFailed(eq("exam-1"), eq(PaperReadService.CODE_JOB_NOT_FOUND), anyString(), isNull());
    }

    @Test
    void a_read_whose_start_never_answered_is_checked_against_ai_service_after_a_grace_period() {
        PaperReadStore.PaperReadRow claimed = new PaperReadStore.PaperReadRow("exam-1", INSTITUTE, KEY_ID, "pending-exam-1",
                "up-paper", null, "reading", null, null, null, 0, null, null, null, NOW.minusSeconds(600), null);
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(claimed));
        when(client.jobForAssessment("exam-1", INSTITUTE)).thenReturn(Optional.empty());

        service.refresh(key, "exam-1");

        verify(store).markFailed(eq("exam-1"), eq(PaperReadService.CODE_JOB_NOT_FOUND), anyString(), isNull());
        verify(client, never()).job(any(), any());
    }

    @Test
    void a_read_still_being_started_is_left_alone_inside_the_grace_period() {
        PaperReadStore.PaperReadRow claimed = new PaperReadStore.PaperReadRow("exam-1", INSTITUTE, KEY_ID, "pending-exam-1",
                "up-paper", null, "reading", null, null, null, 0, null, null, null, NOW.minusSeconds(10), null);
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(claimed));

        Map<String, Object> view = service.refresh(key, "exam-1");

        assertThat(view).containsEntry("status", "reading").containsEntry("task_id", null);
        verifyNoInteractions(client);
    }

    // ------------------------------------------------------------------ refresh: the import

    private OpenQuestionService.Written written(int n, boolean rubricStaged) {
        List<ExamViews.Question> views = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            views.add(ExamViews.Question.builder().id("q" + i).build());
        }
        return new OpenQuestionService.Written(views, rubricStaged,
                List.of(new ExamViews.Warning("auto_rubric", "1 long-answer question has no rubric.", "questions")));
    }

    @Test
    void a_completed_job_adds_the_questions_through_the_normal_question_path_and_marks_ready() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(store.findForUpdate(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("COMPLETED", null, digitised));
        when(questions.addQuestions(any(), eq("exam-1"), any())).thenReturn(written(11, true));
        when(store.markReady(eq("exam-1"), eq(11), anyString(), any())).thenReturn(1);

        service.refresh(key, "exam-1");

        ArgumentCaptor<ExamInputs.AddQuestions> added = ArgumentCaptor.forClass(ExamInputs.AddQuestions.class);
        verify(questions, times(1)).addQuestions(eq(key), eq("exam-1"), added.capture());
        assertThat(added.getValue().getQuestions()).hasSize(11);
        ArgumentCaptor<String> warnings = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<BigDecimal> charged = ArgumentCaptor.forClass(BigDecimal.class);
        verify(store).markReady(eq("exam-1"), eq(11), warnings.capture(), charged.capture());
        assertThat(warnings.getValue()).contains("paper_note").contains("auto_rubric").contains("figure_not_imported");
        assertThat(charged.getValue()).isEqualByComparingTo("4");
        verify(rubricSync).flush("exam-1", null);
        assertThat(tx.rollbacks.get()).isZero();
    }

    @Test
    void two_requests_that_both_see_the_finished_job_import_the_questions_once() throws Exception {
        AtomicReference<String> status = new AtomicReference<>("reading");
        when(store.find(INSTITUTE, "exam-1")).thenAnswer(i -> Optional.of(row(status.get())));
        when(store.findForUpdate(INSTITUTE, "exam-1")).thenAnswer(i -> {
            tx.rowLock.lock();
            return Optional.of(row(status.get()));
        });
        CountDownLatch bothPolled = new CountDownLatch(2);
        when(client.job("task-1", INSTITUTE)).thenAnswer(i -> {
            bothPolled.countDown();
            bothPolled.await(5, TimeUnit.SECONDS);
            return job("COMPLETED", null, digitised);
        });
        when(questions.addQuestions(any(), eq("exam-1"), any())).thenAnswer(i -> {
            Thread.sleep(100); // long enough for the other request to be waiting on the row lock
            return written(11, false);
        });
        when(store.markReady(eq("exam-1"), eq(11), anyString(), any())).thenAnswer(i -> {
            status.set("ready");
            return 1;
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Map<String, Object>>> both = new ArrayList<>();
            for (int n = 0; n < 2; n++) {
                both.add(pool.submit(() -> service.refresh(key, "exam-1")));
            }
            for (Future<Map<String, Object>> f : both) {
                assertThat(f.get(10, TimeUnit.SECONDS)).containsEntry("status", "ready");
            }
        } finally {
            pool.shutdownNow();
        }

        verify(questions, times(1)).addQuestions(any(), eq("exam-1"), any());
        verify(store, times(1)).markReady(eq("exam-1"), eq(11), anyString(), any());
    }

    @Test
    void an_exam_opened_while_the_paper_was_being_read_is_not_touched() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(store.findForUpdate(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("COMPLETED", null, digitised));
        when(examStore.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(
                OpenFixtures.exam("exam-1", "PUBLISHED", "handwritten", java.time.LocalDate.of(2026, 10, 1), null)));

        service.refresh(key, "exam-1");

        verify(questions, never()).addQuestions(any(), any(), any());
        verify(store).markFailed(eq("exam-1"), eq(PaperReadService.CODE_EXAM_NOT_DRAFT), anyString(), isNull());
    }

    @Test
    void a_refused_import_rolls_back_and_marks_the_read_failed_instead_of_retrying_forever() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(store.findForUpdate(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("COMPLETED", null, digitised));
        when(questions.addQuestions(any(), any(), any())).thenThrow(
                OpenApiException.conflict(ApiErrorCode.EXAM_OPEN, "The exam is open.", Map.of()));

        service.refresh(key, "exam-1");

        assertThat(tx.rollbacks.get()).isEqualTo(1);
        verify(store, never()).markReady(any(), anyInt(), any(), any());
        verify(store).markFailed(eq("exam-1"), eq(PaperReadService.CODE_IMPORT_FAILED), eq("The exam is open."), isNull());
    }

    @Test
    void a_database_error_during_the_import_leaves_the_read_to_be_retried() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(store.findForUpdate(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("COMPLETED", null, digitised));
        when(questions.addQuestions(any(), any(), any())).thenThrow(new IllegalStateException("connection reset"));

        Map<String, Object> view = service.refresh(key, "exam-1");

        assertThat(view).containsEntry("status", "reading");
        verify(store, never()).markFailed(any(), any(), any(), any());
    }

    @Test
    void a_paper_with_nothing_importable_fails_the_read_with_its_notes() throws Exception {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(store.findForUpdate(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        JsonNode empty = MAPPER.readTree("{\"questions\":[{\"question_type\":\"LONG_ANSWER\",\"text\":{\"content\":\"\"}}],"
                + "\"raw_questions\":[{\"question_number\":\"1\",\"marks\":1}]}");
        when(client.job("task-1", INSTITUTE)).thenReturn(job("COMPLETED", null, empty));

        service.refresh(key, "exam-1");

        verify(questions, never()).addQuestions(any(), any(), any());
        verify(store).markFailed(eq("exam-1"), eq(PaperReadService.CODE_NO_QUESTIONS), anyString(), anyString());
    }

    @Test
    void the_import_is_refused_for_a_deleted_exam() {
        when(store.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(store.findForUpdate(INSTITUTE, "exam-1")).thenReturn(Optional.of(row("reading")));
        when(client.job("task-1", INSTITUTE)).thenReturn(job("COMPLETED", null, digitised));
        when(examStore.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(
                OpenFixtures.exam("exam-1", "DELETED", "handwritten", java.time.LocalDate.of(2026, 10, 1), null)));

        service.refresh(key, "exam-1");

        verify(questions, never()).addQuestions(any(), any(), any());
        verify(store).markFailed(eq("exam-1"), eq(PaperReadService.CODE_EXAM_DELETED), anyString(), isNull());
    }

    @Test
    void the_view_of_a_failed_read_carries_its_error_and_never_a_url() {
        PaperReadStore.PaperReadRow failed = new PaperReadStore.PaperReadRow("exam-1", INSTITUTE, KEY_ID, "task-1", "up-paper",
                null, "failed", 3, new BigDecimal("4"), null, 0, null, "paper_read_failed", "The paper could not be read.",
                NOW.minusSeconds(60), NOW);
        Map<String, Object> view = service.view(failed);
        assertThat(view).containsEntry("status", "failed");
        assertThat(view.get("error")).isEqualTo(Map.of("code", "paper_read_failed", "message", "The paper could not be read."));
        assertThat(view.toString()).doesNotContain("https://");
    }
}
