package vacademy.io.assessment_service.features.open_evaluation.controller;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.features.open_evaluation.OpenApiPaths;
import vacademy.io.assessment_service.features.open_evaluation.candidate.ApiCandidateService;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupService;
import vacademy.io.assessment_service.features.open_evaluation.credits.OpenCreditsService;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenEvaluationExceptionHandler;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenExamService;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenQuestionService;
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
import vacademy.io.assessment_service.features.open_evaluation.upload.OpenUploadService;
import vacademy.io.common.auth.apikey.ApiKeyAuthentication;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Every POST that takes an {@code Idempotency-Key} hands the idempotency service the path in its
 * decoded form, so a retry is the same request however its path is written.
 */
class OpenIdempotencyPathTest {

    private static final String BASE = OpenApiPaths.BASE;
    /** {@link #BASE} with one character of the service prefix written as a percent-escape. */
    private static final String BASE_LOWER_HEX = "/assess%6dent-service/open/evaluation/v1";
    private static final String BASE_UPPER_HEX = "/assess%6Dent-service/open/evaluation/v1";

    private final ApiKeyPrincipal key = OpenFixtures.key();
    private final List<String> paths = new ArrayList<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // Records the path it is given and answers without running the action.
        IdempotencyService idempotency = mock(IdempotencyService.class);
        when(idempotency.execute(any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any()))
                .thenAnswer(i -> {
                    paths.add(i.getArgument(3));
                    return ResponseEntity.ok().build();
                });
        when(idempotency.executeRedacted(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(i -> {
                    paths.add(i.getArgument(3));
                    return ResponseEntity.ok().build();
                });
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthentication(key));

        mvc = MockMvcBuilders.standaloneSetup(
                        new OpenExamController(mock(OpenExamService.class), mock(OpenQuestionService.class),
                                mock(OpenRubricService.class), mock(ChoiceGroupService.class), mock(RubricSyncService.class),
                                idempotency, mock(OpenCreditsService.class), mock(PaperReadService.class)),
                        new OpenSubmissionController(mock(OpenSubmissionService.class), mock(SubmissionResultService.class),
                                mock(CheckedCopyService.class), mock(OpenReviewService.class), mock(ApiFinalizeService.class),
                                idempotency, mock(BulkSubmissionService.class)),
                        new OpenCandidateController(mock(ApiCandidateService.class), idempotency),
                        new OpenUploadController(mock(OpenUploadService.class), mock(OpenCreditsService.class), idempotency))
                .setControllerAdvice(new OpenEvaluationExceptionHandler()).build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private String pathGiven(String sent) throws Exception {
        paths.clear();
        mvc.perform(post(URI.create(sent)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        assertThat(paths).as(sent).hasSize(1);
        return paths.get(0);
    }

    @Test
    void every_form_of_a_path_is_handed_over_as_the_same_path() throws Exception {
        // Each route, and the same route with one character of its id (or of its last part) escaped.
        String[][] routes = {
                {"/exams", "/exa%6ds"},
                {"/exams/from-paper", "/exams/fro%6d-paper"},
                {"/exams/exam-1/open", "/exams/exam-%31/open"},
                {"/exams/exam-1/questions", "/exams/exam-%31/questions"},
                {"/candidates", "/ca%6edidates"},
                {"/exams/exam-1/candidates", "/exams/exam-%31/candidates"},
                {"/exams/exam-1/submissions", "/exams/exam-%31/submissions"},
                {"/exams/exam-1/submissions/bulk", "/exams/exam-%31/submissions/bulk"},
                {"/submissions/sub-1/re-evaluate", "/submissions/sub-%31/re-evaluate"},
                {"/submissions/sub-1/cancel", "/submissions/sub-%31/cancel"},
                {"/submissions/sub-1/approve", "/submissions/sub-%31/approve"},
                {"/exams/exam-1/finalize", "/exams/exam-%31/finalize"},
                {"/submissions/sub-1/unfinalize", "/submissions/sub-%31/unfinalize"},
                {"/uploads", "/uploa%64s"},
        };
        SoftAssertions each = new SoftAssertions();
        for (String[] route : routes) {
            String plain = BASE + route[0];
            each.assertThat(pathGiven(plain)).isEqualTo(plain);
            each.assertThat(pathGiven(BASE + route[1])).isEqualTo(plain);
            each.assertThat(pathGiven(BASE_LOWER_HEX + route[0])).isEqualTo(plain);
            each.assertThat(pathGiven(BASE_UPPER_HEX + route[0])).isEqualTo(plain);
        }
        // Another id is still another path.
        each.assertThat(pathGiven(BASE + "/exams/exam-2/open")).isEqualTo(BASE + "/exams/exam-2/open");
        each.assertAll();
    }
}
