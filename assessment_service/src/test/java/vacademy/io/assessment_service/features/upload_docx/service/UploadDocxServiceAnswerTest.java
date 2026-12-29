package vacademy.io.assessment_service.features.upload_docx.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.evaluation.service.QuestionEvaluationService;
import vacademy.io.assessment_service.features.question_core.dto.QuestionDTO;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The "Ans:" line of a Word / HTML paper: option letters separated by commas make a
 * multiple-correct question (MCQM); every other answer line is read as before (MCQS, first letter).
 */
class UploadDocxServiceAnswerTest {

    private static final String FOUR_OPTIONS = "<p>(a.) 2</p><p>(b.) 4</p><p>(c.) 5</p><p>(d.) 9</p>";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private UploadDocxService service;

    @BeforeEach
    void setUp() {
        service = new UploadDocxService();
        QuestionEvaluationService evaluation = new QuestionEvaluationService();
        ReflectionTestUtils.setField(evaluation, "objectMapper", objectMapper);
        ReflectionTestUtils.setField(service, "questionEvaluationService", evaluation);
    }

    private QuestionDTO parseWithAnswer(String answerLine) {
        List<QuestionDTO> questions = service.extractQuestions(
                "<p>(1.) Which of these are prime numbers?</p>" + FOUR_OPTIONS + "<p>" + answerLine + "</p>",
                "", "", "", "");
        assertThat(questions).hasSize(1);
        return questions.get(0);
    }

    private List<String> correctOptionIds(QuestionDTO question) throws Exception {
        if (question.getAutoEvaluationJson() == null) {
            return List.of();
        }
        return objectMapper.convertValue(
                objectMapper.readTree(question.getAutoEvaluationJson()).path("data").path("correctOptionIds"),
                objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
    }

    private String evaluationType(QuestionDTO question) throws Exception {
        return objectMapper.readTree(question.getAutoEvaluationJson()).path("type").asText();
    }

    @Test
    void commaSeparatedLettersBecomeMultipleCorrect() throws Exception {
        for (String line : List.of("Ans: A, C", "Ans: a,c", "Ans: (A), (C)", "Ans: (a.), (c.)", "Ans: a., c.",
                "Ans: (A, C)", "Ans: C, A", "Ans: A,\u00A0C")) {
            QuestionDTO q = parseWithAnswer(line);
            assertThat(q.getQuestionType()).as(line).isEqualTo("MCQM");
            assertThat(evaluationType(q)).as(line).isEqualTo("MCQM");
            assertThat(correctOptionIds(q)).as(line).containsExactlyInAnyOrder("0", "2");
        }

        QuestionDTO all = parseWithAnswer("Ans: A, B, C, D");
        assertThat(all.getQuestionType()).isEqualTo("MCQM");
        assertThat(correctOptionIds(all)).containsExactlyInAnyOrder("0", "1", "2", "3");
    }

    @Test
    void sameLetterTwiceIsStillOneCorrectOption() throws Exception {
        QuestionDTO q = parseWithAnswer("Ans: B, B");
        assertThat(q.getQuestionType()).isEqualTo("MCQS");
        assertThat(correctOptionIds(q)).containsExactly("1");
    }

    @Test
    void singleLetterIsReadAsBefore() throws Exception {
        for (String line : List.of("Ans: b", "Ans: B", "Ans: (B)", "Ans: (b.)", "Ans:B")) {
            QuestionDTO q = parseWithAnswer(line);
            assertThat(q.getQuestionType()).as(line).isEqualTo("MCQS");
            assertThat(evaluationType(q)).as(line).isEqualTo("MCQS");
            assertThat(correctOptionIds(q)).as(line).containsExactly("1");
        }
    }

    @Test
    void answerLinesThatAreNotALetterListAreReadAsBefore() throws Exception {
        // Not a comma-separated list of letters, so the first letter of the line is the one answer, as before.
        for (String line : List.of("Ans: B, as given", "Ans: B and D", "Ans: (B)(D)", "Ans: B & D")) {
            QuestionDTO q = parseWithAnswer(line);
            assertThat(q.getQuestionType()).as(line).isEqualTo("MCQS");
            assertThat(correctOptionIds(q)).as(line).containsExactly("1");
        }

        QuestionDTO empty = parseWithAnswer("Ans:");
        assertThat(empty.getQuestionType()).isEqualTo("MCQS");
        assertThat(empty.getAutoEvaluationJson()).isNull();
    }

    @Test
    void multipleCorrectQuestionKeepsExplanationAndNextQuestion() throws Exception {
        List<QuestionDTO> questions = service.extractQuestions(
                "<p>(1.) Which of these are prime numbers?</p>" + FOUR_OPTIONS
                        + "<p>Ans: A, C</p><p>Exp: 2 and 5 have no other factors.</p>"
                        + "<p>(2.) What is 2+2?</p><p>(a.) 3</p><p>(b.) 4</p><p>Ans: B</p>",
                "", "", "", "");

        assertThat(questions).hasSize(2);
        assertThat(questions.get(0).getQuestionType()).isEqualTo("MCQM");
        assertThat(correctOptionIds(questions.get(0))).containsExactlyInAnyOrder("0", "2");
        assertThat(questions.get(0).getExplanationText().getContent()).contains("2 and 5 have no other factors.");
        assertThat(questions.get(1).getQuestionType()).isEqualTo("MCQS");
        assertThat(correctOptionIds(questions.get(1))).containsExactly("1");
    }
}
