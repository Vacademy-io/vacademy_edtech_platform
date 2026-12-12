package vacademy.io.assessment_service.features.open_evaluation.paper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.open_evaluation.exam.ExamValidator;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamInputs;
import vacademy.io.assessment_service.features.open_evaluation.exam.dto.ExamViews;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class PaperConverterTest {

    private static JsonNode result;
    private static PaperConverter.Converted converted;
    private static Map<String, ExamInputs.QuestionInput> byLabel;

    @BeforeAll
    static void load() throws Exception {
        try (InputStream in = PaperConverterTest.class.getResourceAsStream("/open_evaluation/paper_job_result.json")) {
            result = new ObjectMapper().readTree(in);
        }
        converted = PaperConverter.convert(result, List.of());
        byLabel = converted.questions().stream().collect(Collectors.toMap(ExamInputs.QuestionInput::getLabel, q -> q));
    }

    private static boolean has(String code, String label) {
        return has(converted, code, label);
    }

    private static boolean has(PaperConverter.Converted from, String code, String label) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("Question " + java.util.regex.Pattern.quote(label) + "(?![\\w-])");
        return from.warnings().stream().anyMatch(w -> w.code().equals(code) && p.matcher(w.message()).find());
    }

    @Test
    void every_question_is_kept_with_unique_labels_in_paper_order() {
        assertThat(converted.questions()).extracting(ExamInputs.QuestionInput::getLabel)
                .containsExactly("1", "17", "21", "22", "30", "31", "32", "22-2", "23", "24", "21-2");
    }

    @Test
    void sections_are_letters_in_order_of_first_appearance_and_keep_their_title_as_a_tag() {
        assertThat(byLabel.get("1").getSection()).isEqualTo("A");
        assertThat(byLabel.get("30").getSection()).isEqualTo("A");
        assertThat(byLabel.get("21").getSection()).isEqualTo("B");
        assertThat(byLabel.get("24").getSection()).isEqualTo("B");
        assertThat(byLabel.get("21-2").getSection()).isEqualTo("C");
        assertThat(byLabel.get("1").getTags()).containsEntry("section_title", "Part I: Multiple Choice Questions");
    }

    @Test
    void mcq_gets_letters_a_to_d_and_its_correct_option_is_matched_by_preview_id() {
        ExamInputs.QuestionInput q = byLabel.get("1");
        assertThat(q.getType()).isEqualTo("mcq_single");
        assertThat(q.getText()).isEqualTo("Which of the following is an assumption of Linear Regression?");
        assertThat(q.getOptions()).extracting(ExamInputs.OptionInput::getLabel).containsExactly("A", "B", "C", "D");
        assertThat(q.getOptions().get(1).getText()).isEqualTo("Little or no autocorrelation");
        assertThat(q.getCorrectOptions()).containsExactly("B");
        assertThat(q.getMaxMarks()).isEqualByComparingTo("1");
    }

    @Test
    void true_false_keeps_its_two_options_and_the_correct_one() {
        ExamInputs.QuestionInput q = byLabel.get("17");
        assertThat(q.getType()).isEqualTo("true_false");
        assertThat(q.getOptions()).extracting(ExamInputs.OptionInput::getText).containsExactly("True", "False");
        assertThat(q.getCorrectOptions()).containsExactly("B");
    }

    @Test
    void one_word_and_numeric_carry_their_answer_and_html_is_stripped() {
        ExamInputs.QuestionInput word = byLabel.get("30");
        assertThat(word.getType()).isEqualTo("one_word");
        assertThat(word.getAnswer().asText()).isEqualTo("Decision tree");
        assertThat(word.getText()).isEqualTo("Name the algorithm that splits data using a tree.");

        ExamInputs.QuestionInput number = byLabel.get("31");
        assertThat(number.getType()).isEqualTo("numeric");
        assertThat(number.getAnswer().decimalValue()).isEqualByComparingTo("5");
    }

    @Test
    void an_mcq_with_no_answer_in_the_key_becomes_a_long_answer_with_its_options_in_the_text() {
        ExamInputs.QuestionInput q = byLabel.get("32");
        assertThat(q.getType()).isEqualTo("long_answer");
        assertThat(q.getOptions()).isNull();
        assertThat(q.getText()).contains("Which is a clustering method?").contains("A. k-means").contains("C. Naive Bayes");
        assertThat(has("imported_as_long_answer", "32")).isTrue();
    }

    @Test
    void a_rubric_is_kept_when_its_marks_already_add_up() {
        ExamInputs.QuestionInput q = byLabel.get("21");
        assertThat(q.getType()).isEqualTo("long_answer");
        assertThat(q.getRubric().getPartialMarking()).isTrue();
        assertThat(q.getRubric().getCriteria()).extracting(ExamInputs.CriterionInput::getName)
                .containsExactly("Point 1", "Point 2");
        assertThat(q.getRubric().getCriteria()).extracting(c -> c.getMarks().doubleValue()).containsExactly(1.0, 1.0);
        assertThat(q.getModelAnswer()).isEqualTo("Learning from labelled data. Model maps inputs to known outputs/targets.");
    }

    @Test
    void criterion_marks_are_rounded_to_half_steps_and_names_are_made_unique() {
        ExamInputs.QuestionInput q = byLabel.get("22-2");
        // 1.2 + 0.8 -> 1.0 + 1.0 = max 2
        assertThat(q.getRubric().getCriteria()).extracting(c -> c.getMarks().doubleValue()).containsExactly(1.0, 1.0);
        // two criteria were both called "Idea"
        assertThat(q.getRubric().getCriteria()).extracting(ExamInputs.CriterionInput::getName)
                .containsExactly("Idea", "Idea (2)");
        assertThat(q.getModelAnswer()).isEqualTo("Model fits noise in the training data. Poor accuracy on unseen data.");
    }

    @Test
    void marks_that_cannot_add_up_collapse_to_one_criterion_worth_the_whole_question() {
        // 0.3 + 0.3 + 0.4 round to 0.5 + 0.5 + 0.5 = 1.5, and the last one cannot go below 0.5
        ExamInputs.QuestionInput q = byLabel.get("23");
        assertThat(q.getRubric().getCriteria()).hasSize(1);
        assertThat(q.getRubric().getCriteria().get(0).getName()).isEqualTo("Answer");
        assertThat(q.getRubric().getCriteria().get(0).getMarks()).isEqualByComparingTo("1");
        assertThat(q.getModelAnswer()).isEqualTo("Customer segmentation. Anomaly detection. Image compression.");
    }

    @Test
    void the_last_criterion_takes_the_difference_when_the_points_fall_short() {
        ExamInputs.QuestionInput q = byLabel.get("24");
        assertThat(q.getMaxMarks()).isEqualByComparingTo("3");
        assertThat(q.getRubric().getCriteria()).extracting(c -> c.getMarks().doubleValue()).containsExactly(1.0, 2.0);
    }

    @Test
    void guidance_that_names_marks_drops_the_rubric_but_keeps_the_question_and_says_so() {
        ExamInputs.QuestionInput q = byLabel.get("21-2");
        assertThat(q.getRubric()).isNull();
        assertThat(q.getText()).isEqualTo("Describe gradient descent.");
        assertThat(has("rubric_not_imported", "21-2")).isTrue();
        assertThat(has("figure_not_imported", "21-2")).isTrue();
    }

    @Test
    void the_paper_notes_come_through_and_every_question_passes_the_apis_own_validator() {
        assertThat(converted.warnings()).anyMatch(w -> w.code().equals("paper_note") && w.message().contains("answer key"));
        List<String> labels = new ArrayList<>();
        for (ExamInputs.QuestionInput q : converted.questions()) {
            var errors = new ArrayList<vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException.FieldError>();
            var validated = ExamValidator.validateQuestions(List.of(q), "handwritten", labels, java.util.Set.of(), "q",
                    errors, new ArrayList<ExamViews.Warning>());
            assertThat(errors).as("question " + q.getLabel()).isEmpty();
            ExamValidator.checkQuestionRules(validated, "q", new ArrayList<>());
            labels.add(q.getLabel());
        }
    }

    @Test
    void labels_already_in_the_exam_are_never_repeated() {
        PaperConverter.Converted again = PaperConverter.convert(result, List.of("1", "17"));
        assertThat(again.questions()).extracting(ExamInputs.QuestionInput::getLabel).contains("1-2", "17-2");
        assertThat(again.questions()).extracting(ExamInputs.QuestionInput::getLabel).doesNotContain("1", "17");
    }

    @Test
    void marks_are_taken_from_the_paper_and_kept_in_half_steps() throws Exception {
        JsonNode odd = new ObjectMapper().readTree("""
                {"questions":[{"question_type":"LONG_ANSWER","text":{"content":"Explain tides."},"section_name":"S"}],
                 "raw_questions":[{"question_number":"1","marks":2.3}]}""");
        PaperConverter.Converted c = PaperConverter.convert(odd, List.of());
        assertThat(c.questions()).hasSize(1);
        assertThat(c.questions().get(0).getMaxMarks()).isEqualByComparingTo(new BigDecimal("2.5"));
        assertThat(c.warnings()).anyMatch(w -> w.code().equals("marks_rounded"));
    }

    @Test
    void a_question_with_no_text_is_left_out_with_a_warning_instead_of_failing_the_import() throws Exception {
        JsonNode bad = new ObjectMapper().readTree("""
                {"questions":[{"question_type":"LONG_ANSWER","text":{"content":"<p> </p>"}},
                              {"question_type":"LONG_ANSWER","text":{"content":"Explain tides."}}],
                 "raw_questions":[{"question_number":"1","marks":2},{"question_number":"2","marks":2}]}""");
        PaperConverter.Converted c = PaperConverter.convert(bad, List.of());
        assertThat(c.questions()).extracting(ExamInputs.QuestionInput::getLabel).containsExactly("2");
        assertThat(has(c, "question_not_imported", "1")).isTrue();
    }

    @Test
    void plain_text_keeps_line_breaks_and_less_than_signs() {
        assertThat(PaperConverter.plain("<p>If x &lt; 5 and y < 3,</p><p>find&nbsp;x.<br/>Show steps</p>"))
                .isEqualTo("If x < 5 and y < 3,\nfind x.\nShow steps");
    }

    @Test
    void a_result_without_questions_converts_to_nothing() {
        assertThat(PaperConverter.convert(null, List.of()).questions()).isEmpty();
        assertThat(PaperConverter.convert(new ObjectMapper().createObjectNode(), List.of()).questions()).isEmpty();
    }
}
