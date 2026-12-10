package vacademy.io.assessment_service.features.open_evaluation.submission;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.billing.AiEvaluationCreditGate;
import vacademy.io.assessment_service.features.assessment.manager.AdminOfflineDataEntryManager;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.open_evaluation.audit.OpenApiAudit;
import vacademy.io.assessment_service.features.open_evaluation.candidate.ApiCandidateService;
import vacademy.io.assessment_service.features.open_evaluation.candidate.ApiCandidateStore;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.exam.ApiExamStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenQuestionService;
import vacademy.io.assessment_service.features.open_evaluation.policy.ResultLockGuard;
import vacademy.io.assessment_service.features.open_evaluation.queue.QueueEtaService;
import vacademy.io.assessment_service.features.open_evaluation.quota.ApiQuotaService;
import vacademy.io.assessment_service.features.open_evaluation.result.ResultStore;
import vacademy.io.assessment_service.features.open_evaluation.support.Paging;
import vacademy.io.assessment_service.features.open_evaluation.upload.EvalApiUploadStore;
import vacademy.io.assessment_service.features.open_evaluation.upload.OpenUploadService;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures.INSTITUTE;

/** {@code GET /exams/{id}/checked-copies}: paging, filters and the bulk target checks of the submission service. */
class CheckedCopiesListingTest {

    private ApiExamStore examStore;
    private ApiSubmissionStore store;
    private OpenSubmissionService service;
    private final ApiKeyPrincipal key = OpenFixtures.key();

    @BeforeEach
    void setUp() {
        examStore = mock(ApiExamStore.class);
        store = mock(ApiSubmissionStore.class);
        PlatformTransactionManager tx = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
        service = new OpenSubmissionService(examStore, mock(OpenQuestionService.class), mock(ApiCandidateStore.class),
                mock(ApiCandidateService.class), store, mock(OpenUploadService.class), mock(EvalApiUploadStore.class),
                mock(AdminOfflineDataEntryManager.class), mock(ApiSubmissionWriter.class), mock(AiEvaluationService.class),
                mock(AiEvaluationCreditGate.class), mock(ApiQuotaService.class), mock(StudentAttemptRepository.class),
                mock(QuestionWiseMarksRepository.class), mock(TypedAnswerEvaluation.class), new ResultLockGuard(),
                mock(RunCanceller.class), mock(ResultStore.class), mock(QueueEtaService.class),
                mock(ApiSubmissionFeed.class), mock(OpenApiAudit.class), new com.fasterxml.jackson.databind.ObjectMapper(), tx);
        when(examStore.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(
                OpenFixtures.exam("exam-1", "PUBLISHED", "handwritten", LocalDate.of(2026, 10, 1), null)));
    }

    private static ApiSubmissionStore.SubmissionView view(String id) {
        SubmissionFixtures.View v = SubmissionFixtures.view();
        v.attemptId = id;
        v.processStatus = "COMPLETED";
        v.evaluatedFileId = "file-" + id;
        return v.build();
    }

    @Test
    void lists_only_graded_and_partially_graded_live_submissions_of_the_exam() {
        when(store.list(eq(INSTITUTE), eq("exam-1"), eq(true), any(), isNull(), eq(3)))
                .thenReturn(List.of(view("s-1"), view("s-2"), view("s-3")));

        Paging.Page<Map<String, Object>> page = service.checkedCopies(key, "exam-1", null, null, null, 2,
                v -> Map.of("submission_id", v.attemptId()));

        assertThat(page.data()).extracting(m -> m.get("submission_id")).containsExactly("s-1", "s-2");
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isNotBlank();
        ArgumentCaptor<ApiSubmissionStore.Filters> filters = ArgumentCaptor.forClass(ApiSubmissionStore.Filters.class);
        verify(store).list(eq(INSTITUTE), eq("exam-1"), eq(true), filters.capture(), isNull(), eq(3));
        assertThat(filters.getValue().statuses()).containsExactly("graded", "partially_graded");
        assertThat(filters.getValue().finalized()).isNull();
        assertThat(filters.getValue().needsReview()).isNull();
    }

    @Test
    void the_finalized_and_needs_review_filters_reach_the_query() {
        when(store.list(any(), any(), eq(true), any(), any(), eq(21))).thenReturn(List.of());

        service.checkedCopies(key, "exam-1", "false", "true", null, null, v -> Map.of());

        ArgumentCaptor<ApiSubmissionStore.Filters> filters = ArgumentCaptor.forClass(ApiSubmissionStore.Filters.class);
        verify(store).list(eq(INSTITUTE), eq("exam-1"), eq(true), filters.capture(), isNull(), eq(21));
        assertThat(filters.getValue().finalized()).isFalse();
        assertThat(filters.getValue().needsReview()).isTrue();
    }

    @Test
    void the_cursor_of_a_page_continues_after_its_last_row() {
        ApiSubmissionStore.SubmissionView a = view("s-1");
        ApiSubmissionStore.SubmissionView b = view("s-2");
        when(store.list(eq(INSTITUTE), eq("exam-1"), eq(true), any(), isNull(), eq(2))).thenReturn(List.of(a, b));
        Paging.Page<Map<String, Object>> first = service.checkedCopies(key, "exam-1", null, null, null, 1, v -> Map.of());

        service.checkedCopies(key, "exam-1", null, null, first.nextCursor(), 1, v -> Map.of());

        ArgumentCaptor<Paging.Cursor> cursor = ArgumentCaptor.forClass(Paging.Cursor.class);
        verify(store, org.mockito.Mockito.times(2)).list(eq(INSTITUTE), eq("exam-1"), eq(true), any(), cursor.capture(), eq(2));
        assertThat(cursor.getAllValues().get(0)).isNull();
        assertThat(cursor.getAllValues().get(1).id()).isEqualTo("s-1");
    }

    @Test
    void bad_filters_limits_cursors_and_foreign_exams_are_refused() {
        assertThatThrownBy(() -> service.checkedCopies(key, "exam-1", "yes", null, null, null, v -> Map.of()))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.checkedCopies(key, "exam-1", null, "maybe", null, null, v -> Map.of()))
                .isInstanceOf(OpenApiException.class);
        for (int bad : new int[] {0, 51}) {
            assertThatThrownBy(() -> service.checkedCopies(key, "exam-1", null, null, null, bad, v -> Map.of()))
                    .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED));
        }
        assertThatThrownBy(() -> service.checkedCopies(key, "exam-1", null, null, "not-a-cursor", null, v -> Map.of()))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.INVALID_CURSOR));
        when(examStore.find(INSTITUTE, "other")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.checkedCopies(key, "other", null, null, null, null, v -> Map.of()))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.EXAM_NOT_FOUND));
        verify(store, never()).list(any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    // ------------------------------------------------------------------ bulk target

    @Test
    void bulk_needs_an_open_handwritten_exam_of_this_institute() {
        service.requireBulkTarget(key, "exam-1");

        when(examStore.find(INSTITUTE, "draft")).thenReturn(Optional.of(OpenFixtures.draft("draft")));
        assertThatThrownBy(() -> service.requireBulkTarget(key, "draft"))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.EXAM_NOT_OPEN));
        when(examStore.find(INSTITUTE, "typed")).thenReturn(Optional.of(
                OpenFixtures.exam("typed", "PUBLISHED", "typed", LocalDate.of(2026, 10, 1), null)));
        assertThatThrownBy(() -> service.requireBulkTarget(key, "typed"))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.MODE_MISMATCH));
        when(examStore.find(INSTITUTE, "other")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.requireBulkTarget(key, "other"))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.EXAM_NOT_FOUND));
    }
}
