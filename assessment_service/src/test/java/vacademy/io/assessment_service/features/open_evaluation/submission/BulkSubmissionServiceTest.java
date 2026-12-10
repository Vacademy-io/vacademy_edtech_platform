package vacademy.io.assessment_service.features.open_evaluation.submission;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamInputs;
import vacademy.io.assessment_service.features.open_evaluation.submission.dto.SubmissionInputs;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class BulkSubmissionServiceTest {

    private OpenSubmissionService submissions;
    private BulkSubmissionService service;
    private final ApiKeyPrincipal key = OpenFixtures.key();

    @BeforeEach
    void setUp() {
        submissions = mock(OpenSubmissionService.class);
        service = new BulkSubmissionService(submissions);
    }

    private static SubmissionInputs.BulkItem item(String externalId, String uploadId) {
        SubmissionInputs.BulkItem i = new SubmissionInputs.BulkItem();
        ExamInputs.CandidateInput c = new ExamInputs.CandidateInput();
        c.setExternalId(externalId);
        i.setCandidate(c);
        i.setUploadId(uploadId);
        return i;
    }

    private static SubmissionInputs.BulkSubmissions bulk(SubmissionInputs.BulkItem... items) {
        SubmissionInputs.BulkSubmissions b = new SubmissionInputs.BulkSubmissions();
        b.setItems(List.of(items));
        return b;
    }

    private static OpenSubmissionService.Created created(String id, int pages) {
        Map<String, Object> quote = new LinkedHashMap<>();
        quote.put("unit", "page");
        quote.put("pages", pages);
        quote.put("credits", pages);
        return new OpenSubmissionService.Created(id, quote, List.of());
    }

    private static OpenApiException refusal(HttpStatus status, String code, Map<String, Object> details) {
        return new OpenApiException(status, code, "refused: " + code, details);
    }

    @Test
    void every_item_goes_through_the_single_submit_and_results_come_back_in_order() {
        when(submissions.create(eq(key), eq("exam-1"), any())).thenReturn(created("sub-1", 12), created("sub-2", 8));

        SubmissionInputs.BulkSubmissions body = bulk(item("STU-1", "up-1"), item("STU-2", "up-2"));
        body.setReplace(true);
        Map<String, Object> out = service.submit(key, "exam-1", body);

        ArgumentCaptor<SubmissionInputs.CreateSubmission> sent = ArgumentCaptor.forClass(SubmissionInputs.CreateSubmission.class);
        verify(submissions, times(2)).create(eq(key), eq("exam-1"), sent.capture());
        assertThat(sent.getAllValues()).extracting(SubmissionInputs.CreateSubmission::getUploadId).containsExactly("up-1", "up-2");
        assertThat(sent.getAllValues()).extracting(SubmissionInputs.CreateSubmission::getReplace).containsOnly(true);
        assertThat(sent.getAllValues().get(0).getCandidate().getExternalId()).isEqualTo("STU-1");
        verify(submissions).requireBulkTarget(key, "exam-1");

        assertThat(out).containsEntry("accepted", 2).containsEntry("rejected", 0);
        List<Map<String, Object>> results = results(out);
        assertThat(results.get(0)).containsEntry("index", 0).containsEntry("status", "accepted")
                .containsEntry("submission_id", "sub-1").containsEntry("pages", 12).containsEntry("error", null);
        assertThat(results.get(1)).containsEntry("index", 1).containsEntry("submission_id", "sub-2").containsEntry("pages", 8);
        assertThat((Map<String, Object>) results.get(0).get("quote")).containsEntry("unit", "page");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> results(Map<String, Object> out) {
        return (List<Map<String, Object>>) out.get("results");
    }

    @Test
    void one_bad_item_does_not_fail_the_others() {
        when(submissions.create(eq(key), eq("exam-1"), any())).thenReturn(created("sub-1", 12))
                .thenThrow(refusal(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.UPLOAD_REJECTED, Map.of("upload_id", "up-2", "reason", "not_a_pdf")))
                .thenThrow(refusal(HttpStatus.CONFLICT, ApiErrorCode.SUBMISSION_EXISTS, Map.of("submission_id", "old-1")))
                .thenReturn(created("sub-4", 3));

        Map<String, Object> out = service.submit(key, "exam-1",
                bulk(item("A", "up-1"), item("B", "up-2"), item("C", "up-3"), item("D", "up-4")));

        assertThat(out).containsEntry("accepted", 2).containsEntry("rejected", 2);
        List<Map<String, Object>> r = results(out);
        assertThat(r).extracting(m -> m.get("status")).containsExactly("accepted", "rejected", "rejected", "accepted");
        assertThat((Map<String, Object>) r.get(1).get("error")).containsEntry("code", "upload_rejected")
                .containsEntry("details", Map.of("upload_id", "up-2", "reason", "not_a_pdf"));
        assertThat((Map<String, Object>) r.get(2).get("error")).containsEntry("code", "submission_exists");
        assertThat(r.get(1)).containsEntry("submission_id", null);
    }

    @Test
    void running_out_of_credits_rejects_that_item_but_a_shorter_copy_later_can_still_go() {
        when(submissions.create(eq(key), eq("exam-1"), any()))
                .thenThrow(refusal(HttpStatus.PAYMENT_REQUIRED, ApiErrorCode.INSUFFICIENT_CREDITS, Map.of("required", 40, "available", 10)))
                .thenReturn(created("sub-2", 2));

        Map<String, Object> out = service.submit(key, "exam-1", bulk(item("A", "up-1"), item("B", "up-2")));

        assertThat(out).containsEntry("accepted", 1).containsEntry("rejected", 1);
        assertThat((Map<String, Object>) results(out).get(0).get("error")).containsEntry("code", "insufficient_credits");
        verify(submissions, times(2)).create(eq(key), eq("exam-1"), any());
    }

    @Test
    void once_the_daily_quota_is_used_up_the_rest_are_not_tried() {
        when(submissions.create(eq(key), eq("exam-1"), any())).thenReturn(created("sub-1", 5))
                .thenThrow(refusal(HttpStatus.TOO_MANY_REQUESTS, ApiErrorCode.DAILY_QUOTA_EXCEEDED, Map.of("quota", "copies")));

        Map<String, Object> out = service.submit(key, "exam-1",
                bulk(item("A", "up-1"), item("B", "up-2"), item("C", "up-3"), item("D", "up-4")));

        verify(submissions, times(2)).create(eq(key), eq("exam-1"), any());
        assertThat(out).containsEntry("accepted", 1).containsEntry("rejected", 3);
        List<Map<String, Object>> r = results(out);
        assertThat((Map<String, Object>) r.get(2).get("error")).containsEntry("code", "daily_quota_exceeded");
        assertThat(String.valueOf(((Map<String, Object>) r.get(3).get("error")).get("message"))).startsWith("Not submitted:");
    }

    @Test
    void an_unexpected_error_is_that_items_internal_error_and_the_rest_continue() {
        when(submissions.create(eq(key), eq("exam-1"), any())).thenThrow(new IllegalStateException("db down: secret detail"))
                .thenReturn(created("sub-2", 4));

        Map<String, Object> out = service.submit(key, "exam-1", bulk(item("A", "up-1"), item("B", "up-2")));

        assertThat(out).containsEntry("accepted", 1).containsEntry("rejected", 1);
        Map<?, ?> error = (Map<String, Object>) results(out).get(0).get("error");
        assertThat(error.get("code")).isEqualTo("internal_error");
        assertThat(String.valueOf(error.get("message"))).doesNotContain("secret");
    }

    // ------------------------------------------------------------------ per-item idempotency

    private void usedBy(String submissionId, String examId, String candidateExternalId, String state) {
        SubmissionFixtures.View v = SubmissionFixtures.view();
        v.attemptId = submissionId;
        v.examId = examId;
        v.state = state;
        v.pages = 12;
        when(submissions.create(eq(key), eq("exam-1"), any())).thenThrow(refusal(HttpStatus.CONFLICT,
                ApiErrorCode.UPLOAD_ALREADY_USED, Map.of("upload_id", "up-1", "submission_id", submissionId)));
        when(submissions.requireView(key, submissionId)).thenReturn(v.build());
    }

    @Test
    void resending_an_item_that_was_already_accepted_returns_that_submission_without_a_second_charge() {
        usedBy("sub-1", "exam-1", "STU-1", "LIVE");

        Map<String, Object> out = service.submit(key, "exam-1", bulk(item("STU-1", "up-1")));

        assertThat(out).containsEntry("accepted", 1).containsEntry("rejected", 0);
        assertThat(results(out).get(0)).containsEntry("status", "accepted").containsEntry("submission_id", "sub-1")
                .containsEntry("pages", 12).containsEntry("replayed", true).containsEntry("error", null);
    }

    @Test
    void the_same_upload_for_another_candidate_stays_a_conflict() {
        usedBy("sub-1", "exam-1", "STU-1", "LIVE");

        Map<String, Object> out = service.submit(key, "exam-1", bulk(item("STU-9", "up-1")));

        assertThat(out).containsEntry("accepted", 0).containsEntry("rejected", 1);
        assertThat((Map<String, Object>) results(out).get(0).get("error")).containsEntry("code", "upload_already_used");
    }

    @Test
    void an_upload_used_on_another_exam_or_by_a_replaced_submission_stays_a_conflict() {
        usedBy("sub-1", "exam-other", "STU-1", "LIVE");
        assertThat(service.submit(key, "exam-1", bulk(item("STU-1", "up-1")))).containsEntry("rejected", 1);

        usedBy("sub-2", "exam-1", "STU-1", "REPLACED");
        assertThat(service.submit(key, "exam-1", bulk(item("STU-1", "up-1")))).containsEntry("rejected", 1);
    }

    @Test
    void a_candidate_id_matches_the_replayed_submission_too() {
        usedBy("sub-1", "exam-1", "STU-1", "LIVE");
        SubmissionInputs.BulkItem byId = new SubmissionInputs.BulkItem();
        byId.setCandidateId("cand-1");
        byId.setUploadId("up-1");

        assertThat(service.submit(key, "exam-1", bulk(byId))).containsEntry("accepted", 1);
    }

    // ------------------------------------------------------------------ request level

    @Test
    void one_to_a_hundred_items_are_required() {
        assertThatThrownBy(() -> service.submit(key, "exam-1", new SubmissionInputs.BulkSubmissions()))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.submit(key, "exam-1", null)).isInstanceOf(OpenApiException.class);
        List<SubmissionInputs.BulkItem> tooMany = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tooMany.add(item("S" + i, "up-" + i));
        }
        SubmissionInputs.BulkSubmissions body = new SubmissionInputs.BulkSubmissions();
        body.setItems(tooMany);
        assertThatThrownBy(() -> service.submit(key, "exam-1", body))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED));
        verify(submissions, never()).create(any(), any(), any());
    }

    @Test
    void a_hundred_items_are_allowed() {
        when(submissions.create(eq(key), eq("exam-1"), any())).thenReturn(created("s", 1));
        List<SubmissionInputs.BulkItem> items = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            items.add(item("S" + i, "up-" + i));
        }
        SubmissionInputs.BulkSubmissions body = new SubmissionInputs.BulkSubmissions();
        body.setItems(items);

        assertThat(service.submit(key, "exam-1", body)).containsEntry("accepted", 100);
    }

    @Test
    void an_exam_that_cannot_take_copies_is_one_error_not_one_per_item() {
        doThrow(OpenApiException.conflict(ApiErrorCode.EXAM_NOT_OPEN, "The exam is a draft.", Map.of()))
                .when(submissions).requireBulkTarget(key, "exam-1");

        assertThatThrownBy(() -> service.submit(key, "exam-1", bulk(item("A", "up-1"), item("B", "up-2"))))
                .isInstanceOfSatisfying(OpenApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiErrorCode.EXAM_NOT_OPEN));
        verify(submissions, never()).create(any(), any(), any());
    }

    @Test
    void an_empty_item_is_rejected_on_its_own() {
        when(submissions.create(eq(key), eq("exam-1"), any())).thenReturn(created("sub-2", 4));
        SubmissionInputs.BulkSubmissions body = new SubmissionInputs.BulkSubmissions();
        List<SubmissionInputs.BulkItem> items = new ArrayList<>();
        items.add(null);
        items.add(item("B", "up-2"));
        body.setItems(items);

        Map<String, Object> out = service.submit(key, "exam-1", body);

        assertThat(out).containsEntry("accepted", 1).containsEntry("rejected", 1);
        assertThat((Map<String, Object>) results(out).get(0).get("error")).containsEntry("code", "validation_failed");
    }
}
