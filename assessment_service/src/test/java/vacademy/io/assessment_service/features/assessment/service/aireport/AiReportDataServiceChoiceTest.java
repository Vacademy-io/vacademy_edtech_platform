package vacademy.io.assessment_service.features.assessment.service.aireport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportModel.Outcome;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportModel.QuestionRow;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportModel.SectionRow;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.DashboardChoiceGroups;
import vacademy.io.assessment_service.features.open_evaluation.choice.ChoiceGroupStore;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The section rows of the AI report under "any N of M". */
class AiReportDataServiceChoiceTest {

    private final ChoiceGroupStore store = mock(ChoiceGroupStore.class);
    private final AiReportDataService service = new AiReportDataService(null, new ObjectMapper(), null, null,
            new DashboardChoiceGroups(store, mock(QuestionAssessmentSectionMappingRepository.class), new ObjectMapper()),
            null, null);

    private static QuestionRow question(String id, double marks) {
        return new QuestionRow(id, "s", 0, "Law", 1, 20, marks, Outcome.PARTIAL, null, null, null, null);
    }

    private final List<QuestionRow> questions = List.of(question("q1", 11), question("q2", 17), question("q3", 14),
            question("q4", 9));
    private final List<SectionRow> sections = List.of(new SectionRow("s", "Law", 0, 80, 51, null, 0, null, null));

    @Test
    void a_section_is_out_of_the_questions_to_attempt_and_leaves_the_extra_answer_out() {
        when(store.list("a")).thenReturn(List.of(
                new ChoiceGroupStore.ChoiceGroupRow("g", "Any 2", List.of("q2", "q3", "q4"), 2, "best", 0)));

        SectionRow row = service.applyChoice("a", sections, questions, 42.0).get(0);

        assertThat(row.max()).isEqualTo(60.0);
        assertThat(row.score()).isEqualTo(42.0);
    }

    @Test
    void a_paper_without_a_choice_is_untouched() {
        when(store.list("a")).thenReturn(List.of());
        assertThat(service.applyChoice("a", sections, questions, 51.0)).isSameAs(sections);
    }

    @Test
    void a_result_released_before_the_choice_keeps_adding_up_to_its_stored_total() {
        when(store.list("a")).thenReturn(List.of(
                new ChoiceGroupStore.ChoiceGroupRow("g", "Any 2", List.of("q2", "q3", "q4"), 2, "best", 0)));

        SectionRow row = service.applyChoice("a", sections, questions, 51.0).get(0);

        assertThat(row.max()).isEqualTo(60.0);
        assertThat(row.score()).isEqualTo(51.0);
    }
}
