package vacademy.io.assessment_service.features.open_evaluation.result;

import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupService;
import vacademy.io.assessment_service.features.open_evaluation.exam.ApiExamStore;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures;
import vacademy.io.assessment_service.features.open_evaluation.exam.OpenQuestionService;
import vacademy.io.assessment_service.features.open_evaluation.submission.OpenSubmissionService;
import vacademy.io.assessment_service.features.open_evaluation.submission.SubmissionFixtures;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.open_evaluation.exam.OpenFixtures.INSTITUTE;

/** One row of {@code GET /exams/{id}/checked-copies}. */
class CheckedCopyRowTest {

    private final ApiKeyPrincipal key = OpenFixtures.key();

    private SubmissionResultService service(boolean blind) {
        OpenQuestionService questions = mock(OpenQuestionService.class);
        ResultStore resultStore = mock(ResultStore.class);
        ApiExamStore examStore = mock(ApiExamStore.class);
        ChoiceGroupService groups = mock(ChoiceGroupService.class);
        when(questions.load("exam-1")).thenReturn(List.of(
                OpenFixtures.question("q1", "1", "LONG_ANSWER", "4", "A", 1),
                OpenFixtures.question("q2", "2", "LONG_ANSWER", "6", "A", 2)));
        when(groups.list("exam-1")).thenReturn(List.of());
        when(resultStore.aiRows("p-1")).thenReturn(Map.of(
                "q1", new ResultStore.AiRow("q1", "COMPLETED", new BigDecimal("3"), new BigDecimal("4"), "ok", "text",
                        "{\"confidence\":0.9}", false, null, null, null, 4),
                "q2", new ResultStore.AiRow("q2", "COMPLETED", new BigDecimal("4.5"), new BigDecimal("6"), "ok", "text",
                        "{\"confidence\":0.9}", false, null, null, null, 4)));
        when(resultStore.marks("sub-1")).thenReturn(Map.of());
        ApiExamStore.ApiExamRow exam = OpenFixtures.exam("exam-1", "PUBLISHED", "handwritten", LocalDate.of(2026, 10, 1), null);
        when(examStore.find(INSTITUTE, "exam-1")).thenReturn(Optional.of(
                blind ? new ApiExamStore.ApiExamRow(exam.assessmentId(), exam.instituteId(), exam.keyId(), null,
                        exam.mode(), exam.level(), null, null, null, "en", "en", "", exam.conductedOn(), true, null, null,
                        exam.createdAt(), exam.updatedAt(), exam.title(), exam.assessmentStatus(), false) : exam));
        return new SubmissionResultService(mock(OpenSubmissionService.class), questions, groups, examStore, resultStore);
    }

    @Test
    void the_row_carries_marks_status_review_flag_and_the_download_path() {
        SubmissionFixtures.View v = SubmissionFixtures.view();
        v.processStatus = "COMPLETED";
        v.evaluatedFileId = "checked-1";

        Map<String, Object> row = service(false).checkedCopyRow(key, v.build());

        assertThat(row).containsOnlyKeys("submission_id", "candidate", "status", "awarded", "max", "finalized",
                "needs_review", "checked_copy");
        assertThat(row.get("submission_id")).isEqualTo("sub-1");
        assertThat(row.get("candidate")).isEqualTo(Map.of("id", "cand-1", "external_id", "STU-1", "name", "Aarav Mehta",
                "roll_number", "10A07"));
        assertThat(row.get("status")).isEqualTo("graded");
        assertThat(row.get("awarded")).isEqualTo(7.5);
        assertThat(row.get("max")).isEqualTo(10L);
        assertThat(row.get("finalized")).isEqualTo(false);
        assertThat(row.get("needs_review")).isEqualTo(false);
        assertThat(row.get("checked_copy")).isEqualTo(Map.of("available", true, "download_path", "/submissions/sub-1/checked-copy"));
    }

    @Test
    void a_copy_whose_file_was_not_rendered_says_so_and_a_finalized_one_says_finalized() {
        SubmissionFixtures.View v = SubmissionFixtures.view();
        v.processStatus = "COMPLETED";
        v.evaluatedFileId = null;
        v.release = "RELEASED";

        Map<String, Object> row = service(false).checkedCopyRow(key, v.build());

        assertThat(((Map<?, ?>) row.get("checked_copy")).get("available")).isEqualTo(false);
        assertThat(((Map<?, ?>) row.get("checked_copy")).get("download_path")).isNull();
        assertThat(row.get("finalized")).isEqualTo(true);
    }

    @Test
    void a_blind_exam_hides_the_name() {
        SubmissionFixtures.View v = SubmissionFixtures.view();
        v.processStatus = "COMPLETED";

        Map<String, Object> row = service(true).checkedCopyRow(key, v.build());

        assertThat(((Map<?, ?>) row.get("candidate")).get("name")).isNull();
        assertThat(((Map<?, ?>) row.get("candidate")).get("external_id")).isEqualTo("STU-1");
    }
}
