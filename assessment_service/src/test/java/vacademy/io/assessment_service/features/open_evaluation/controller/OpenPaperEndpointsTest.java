package vacademy.io.assessment_service.features.open_evaluation.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.features.open_evaluation.OpenApiPaths;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupService;
import vacademy.io.assessment_service.features.open_evaluation.credits.OpenCreditsService;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenEvaluationExceptionHandler;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenExamService;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenQuestionService;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamInputs;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamViews;
import vacademy.io.assessment_service.features.open_evaluation.finalize.ApiFinalizeService;
import vacademy.io.assessment_service.features.open_evaluation.idempotency.IdempotencyService;
import vacademy.io.assessment_service.features.open_evaluation.paper.PaperReadService;
import vacademy.io.assessment_service.features.open_evaluation.result.CheckedCopyService;
import vacademy.io.assessment_service.features.open_evaluation.result.SubmissionResultService;
import vacademy.io.assessment_service.features.open_evaluation.review.OpenReviewService;
import vacademy.io.assessment_service.features.open_evaluation.rubric.OpenRubricService;
import vacademy.io.assessment_service.features.open_evaluation.rubric.RubricSyncService;
import vacademy.io.assessment_service.features.open_evaluation.submission.BulkSubmissionService;
import vacademy.io.assessment_service.features.open_evaluation.submission.OpenSubmissionService;
import vacademy.io.assessment_service.features.open_evaluation.support.Paging;
import vacademy.io.common.auth.apikey.ApiKeyAuthentication;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The new endpoints at the HTTP edge, and the regression that matters most: an exam that was not
 * made from a paper answers byte for byte as before.
 */
class OpenPaperEndpointsTest {

    private static final String BASE = OpenApiPaths.BASE;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private OpenExamService exams;
    private OpenQuestionService questions;
    private OpenRubricService rubrics;
    private PaperReadService paperReads;
    private IdempotencyService idempotency;
    private OpenSubmissionService submissions;
    private SubmissionResultService results;
    private BulkSubmissionService bulk;
    private MockMvc mvc;
    private final ApiKeyPrincipal key = OpenFixtures.key();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        exams = mock(OpenExamService.class);
        questions = mock(OpenQuestionService.class);
        rubrics = mock(OpenRubricService.class);
        paperReads = mock(PaperReadService.class);
        idempotency = mock(IdempotencyService.class);
        submissions = mock(OpenSubmissionService.class);
        results = mock(SubmissionResultService.class);
        bulk = mock(BulkSubmissionService.class);
        when(idempotency.execute(any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any()))
                .thenAnswer(i -> ((Supplier<Object>) i.getArgument(8)).get());
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthentication(key));

        OpenExamController examController = new OpenExamController(exams, questions, rubrics, mock(ChoiceGroupService.class),
                mock(RubricSyncService.class), idempotency, mock(OpenCreditsService.class), paperReads);
        OpenSubmissionController submissionController = new OpenSubmissionController(submissions, results,
                mock(CheckedCopyService.class), mock(OpenReviewService.class), mock(ApiFinalizeService.class), idempotency, bulk);
        mvc = MockMvcBuilders.standaloneSetup(examController, submissionController)
                .setControllerAdvice(new OpenEvaluationExceptionHandler()).build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static ExamViews.Exam.ExamBuilder exam() {
        return ExamViews.Exam.builder().id("exam-1").status("draft").mode("handwritten").title("Class X Science")
                .level("school").answerLanguage("en").feedbackLanguage("en").blind(false).totalMarks(0.0).paperMax(0.0)
                .questionCount(0).createdAt("2026-10-01T09:00:00Z").updatedAt("2026-10-01T09:00:00Z");
    }

    // ------------------------------------------------------------------ regression: normal exams

    @Test
    void get_exam_of_a_normal_exam_is_exactly_the_exam_view_with_no_paper_read() throws Exception {
        ExamViews.Exam view = exam().build();
        when(exams.get(eq(key), eq("exam-1"), any())).thenReturn(view);
        when(paperReads.refresh(key, "exam-1")).thenReturn(null);

        String body = mvc.perform(get(BASE + "/exams/exam-1")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo(MAPPER.writeValueAsString(exam().build()));
        assertThat(body).doesNotContain("paper_read");
    }

    @Test
    void list_questions_and_rubrics_of_a_normal_exam_keep_their_shape() throws Exception {
        when(paperReads.refresh(key, "exam-1")).thenReturn(null);
        when(questions.listQuestions(key, "exam-1", false)).thenReturn(List.of(ExamViews.Question.builder().id("q1").label("1")
                .type("mcq_single").text("Q?").maxMarks(1.0).build()));
        when(rubrics.list(key, "exam-1")).thenReturn(Map.of("version", 3, "questions", List.of()));

        JsonNode q = MAPPER.readTree(mvc.perform(get(BASE + "/exams/exam-1/questions")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(q.fieldNames()).toIterable().containsExactly("questions");
        assertThat(q.get("questions")).hasSize(1);

        JsonNode r = MAPPER.readTree(mvc.perform(get(BASE + "/exams/exam-1/rubrics")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(r.fieldNames()).toIterable().containsExactlyInAnyOrder("version", "questions");
    }

    // ------------------------------------------------------------------ paper_read on reads

    private static Map<String, Object> reading() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "reading");
        m.put("task_id", "task-1");
        m.put("warnings", List.of());
        m.put("error", null);
        m.put("questions_imported", 0);
        return m;
    }

    @Test
    void get_exam_questions_and_rubrics_carry_paper_read_when_the_exam_has_one() throws Exception {
        when(paperReads.refresh(key, "exam-1")).thenReturn(reading());
        when(exams.get(eq(key), eq("exam-1"), any())).thenReturn(exam().build());
        when(questions.listQuestions(key, "exam-1", false)).thenReturn(List.of());
        when(rubrics.list(key, "exam-1")).thenReturn(Map.of("version", 3, "questions", List.of()));

        mvc.perform(get(BASE + "/exams/exam-1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("exam-1"))
                .andExpect(jsonPath("$.paper_read.status").value("reading"))
                .andExpect(jsonPath("$.paper_read.task_id").value("task-1"))
                .andExpect(jsonPath("$.paper_read.questions_imported").value(0));
        mvc.perform(get(BASE + "/exams/exam-1/questions")).andExpect(status().isOk())
                .andExpect(jsonPath("$.questions").isArray()).andExpect(jsonPath("$.paper_read.status").value("reading"));
        mvc.perform(get(BASE + "/exams/exam-1/rubrics")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3)).andExpect(jsonPath("$.paper_read.status").value("reading"));
    }

    @Test
    void the_read_is_refreshed_before_the_questions_are_listed() throws Exception {
        when(paperReads.refresh(key, "exam-1")).thenReturn(reading());
        when(questions.listQuestions(key, "exam-1", false)).thenReturn(List.of());

        mvc.perform(get(BASE + "/exams/exam-1/questions")).andExpect(status().isOk());

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(paperReads, questions);
        order.verify(paperReads).refresh(key, "exam-1");
        order.verify(questions).listQuestions(key, "exam-1", false);
    }

    @Test
    void an_unknown_exam_is_404_even_when_there_is_no_paper_read() throws Exception {
        when(paperReads.refresh(key, "nope")).thenReturn(null);
        when(exams.get(eq(key), eq("nope"), any())).thenThrow(OpenApiException.notFound(ApiErrorCode.EXAM_NOT_FOUND, "No exam with this id."));

        mvc.perform(get(BASE + "/exams/nope")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("exam_not_found"));
    }

    // ------------------------------------------------------------------ POST /exams/from-paper

    @Test
    void from_paper_answers_202_with_the_exam_and_its_paper_read_under_the_idempotency_key() throws Exception {
        when(paperReads.start(eq(key), any())).thenReturn(new PaperReadService.Started("exam-1", reading()));
        when(exams.render(eq(key), eq("exam-1"), any())).thenReturn(exam().build());

        mvc.perform(post(BASE + "/exams/from-paper").contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "from-paper-1")
                        .content("{\"title\":\"Class X Science\",\"paper_upload_id\":\"up-1\",\"answer_key_upload_id\":\"up-2\","
                                + "\"total_marks\":80,\"class\":\"X\",\"subject\":\"Science\"}"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.id").value("exam-1"))
                .andExpect(jsonPath("$.status").value("draft"))
                .andExpect(jsonPath("$.mode").value("handwritten"))
                .andExpect(jsonPath("$.paper_read.status").value("reading"));

        org.mockito.ArgumentCaptor<ExamInputs.CreateExamFromPaper> body = org.mockito.ArgumentCaptor.forClass(ExamInputs.CreateExamFromPaper.class);
        verify(paperReads).start(eq(key), body.capture());
        assertThat(body.getValue().getPaperUploadId()).isEqualTo("up-1");
        assertThat(body.getValue().getAnswerKeyUploadId()).isEqualTo("up-2");
        assertThat(body.getValue().getTotalMarks()).isEqualByComparingTo("80");
        assertThat(body.getValue().getClassName()).isEqualTo("X");
        verify(idempotency).execute(eq(key), eq("from-paper-1"), eq("POST"), eq(BASE + "/exams/from-paper"), any(), eq(false),
                any(), isNull(), any());
    }

    @Test
    void from_paper_errors_use_the_api_envelope() throws Exception {
        when(paperReads.start(eq(key), any())).thenThrow(new OpenApiException(HttpStatus.PAYMENT_REQUIRED,
                ApiErrorCode.INSUFFICIENT_CREDITS, "Not enough AI credits to read this paper.", Map.of("required", 12)));

        mvc.perform(post(BASE + "/exams/from-paper").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"T\",\"paper_upload_id\":\"up-1\"}"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.error.code").value("insufficient_credits"))
                .andExpect(jsonPath("$.error.details.required").value(12));
        verify(exams, never()).render(any(), any(), any());
    }

    // ------------------------------------------------------------------ POST .../submissions/bulk

    @Test
    void bulk_answers_200_with_per_item_results_and_honours_the_idempotency_key() throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("results", List.of(Map.of("index", 0, "status", "accepted", "submission_id", "sub-1"),
                Map.of("index", 1, "status", "rejected")));
        out.put("accepted", 1);
        out.put("rejected", 1);
        when(bulk.submit(eq(key), eq("exam-1"), any())).thenReturn(out);

        mvc.perform(post(BASE + "/exams/exam-1/submissions/bulk").contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "bulk-7")
                        .content("{\"replace\":true,\"items\":[{\"candidate\":{\"external_id\":\"S1\"},\"upload_id\":\"up-1\"},"
                                + "{\"candidate_id\":\"c-2\",\"upload_id\":\"up-2\",\"metadata\":{\"k\":1}}]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.accepted").value(1))
                .andExpect(jsonPath("$.rejected").value(1))
                .andExpect(jsonPath("$.results[0].submission_id").value("sub-1"));

        org.mockito.ArgumentCaptor<vacademy.io.assessment_service.features.open_evaluation.submission.dto.SubmissionInputs.BulkSubmissions> body =
                org.mockito.ArgumentCaptor.forClass(vacademy.io.assessment_service.features.open_evaluation.submission.dto.SubmissionInputs.BulkSubmissions.class);
        verify(bulk).submit(eq(key), eq("exam-1"), body.capture());
        assertThat(body.getValue().getReplace()).isTrue();
        assertThat(body.getValue().getItems()).hasSize(2);
        assertThat(body.getValue().getItems().get(0).getCandidate().getExternalId()).isEqualTo("S1");
        assertThat(body.getValue().getItems().get(1).getCandidateId()).isEqualTo("c-2");
        assertThat(body.getValue().getItems().get(1).getMetadata().path("k").asInt()).isEqualTo(1);
        verify(idempotency).execute(eq(key), eq("bulk-7"), eq("POST"), eq(BASE + "/exams/exam-1/submissions/bulk"), any(),
                eq(false), any(), isNull(), any());
    }

    @Test
    void bulk_on_a_draft_exam_is_one_409() throws Exception {
        when(bulk.submit(eq(key), eq("exam-1"), any())).thenThrow(OpenApiException.conflict(ApiErrorCode.EXAM_NOT_OPEN,
                "The exam is a draft.", Map.of("exam_id", "exam-1")));

        mvc.perform(post(BASE + "/exams/exam-1/submissions/bulk").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"candidate_id\":\"c\",\"upload_id\":\"u\"}]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("exam_not_open"));
    }

    // ------------------------------------------------------------------ GET .../checked-copies

    @Test
    @SuppressWarnings("unchecked")
    void checked_copies_pages_with_the_filters_and_the_standard_envelope() throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("submission_id", "sub-1");
        row.put("awarded", 7.5);
        when(submissions.checkedCopies(eq(key), eq("exam-1"), eq("false"), eq("true"), eq("cur"), eq(10), any()))
                .thenReturn(new Paging.Page<>(List.of(row), "next-1", true));

        mvc.perform(get(BASE + "/exams/exam-1/checked-copies").param("finalized", "false").param("needs_review", "true")
                        .param("cursor", "cur").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data[0].submission_id").value("sub-1"))
                .andExpect(jsonPath("$.next_cursor").value("next-1"))
                .andExpect(jsonPath("$.has_more").value(true));
    }

    // ------------------------------------------------------------------ scopes

    private static String scopeOf(Class<?> controller, String method) {
        for (Method m : controller.getDeclaredMethods()) {
            if (m.getName().equals(method)) {
                return m.getAnnotation(PreAuthorize.class).value();
            }
        }
        throw new AssertionError("no method " + method);
    }

    @Test
    void the_new_operations_need_the_right_scope() {
        assertThat(scopeOf(OpenExamController.class, "createExamFromPaper")).isEqualTo("@apiScopes.has('evaluation:write')");
        assertThat(scopeOf(OpenSubmissionController.class, "createBulk")).isEqualTo("@apiScopes.has('evaluation:write')");
        assertThat(scopeOf(OpenSubmissionController.class, "examCheckedCopies")).isEqualTo("@apiScopes.has('evaluation:read')");
    }
}
