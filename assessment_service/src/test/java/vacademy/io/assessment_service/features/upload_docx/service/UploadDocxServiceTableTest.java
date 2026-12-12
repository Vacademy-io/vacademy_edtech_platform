package vacademy.io.assessment_service.features.upload_docx.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.evaluation.service.QuestionEvaluationService;
import vacademy.io.assessment_service.features.question_core.dto.MCQEvaluationDTO;
import vacademy.io.assessment_service.features.question_core.dto.QuestionDTO;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UploadDocxServiceTableTest {

    private UploadDocxService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new UploadDocxService();
        QuestionEvaluationService evaluation = mock(QuestionEvaluationService.class);
        when(evaluation.setEvaluationJson(any(MCQEvaluationDTO.class))).thenReturn("{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"0\"]}}");
        ReflectionTestUtils.setField(service, "questionEvaluationService", evaluation);
    }

    private List<QuestionDTO> parse(String html) {
        return service.extractQuestions(html, "", "", "", "");
    }

    @Test
    void matchTableWithBracketLabelsStaysInStemAndIsNotParsedAsOptions() {
        String html = "<p>(1.) Match the interaction with the correct spheres involved :</p>"
                + "<table><tr><td><p>Column-A</p></td><td><p>Column-B</p></td></tr>"
                + "<tr><td><p>(A)</p></td><td><p>Rain weathering rocks</p></td><td><p>(1)</p></td><td><p>Biosphere + Atmosphere</p></td></tr>"
                + "<tr><td><p>(B)</p></td><td><p>Plants absorbing CO2</p></td><td><p>(2)</p></td><td><p>Hydrosphere + Geosphere</p></td></tr></table>"
                + "<p>(a.) A-2, B-1</p><p>(b.) A-3, B-2</p><p>(c.) A-2, B-3</p><p>(d.) A-4, B-1</p>"
                + "<p>Ans: A</p>"
                + "<p>(2.) Second question</p><p>(a.) x</p><p>(b.) y</p><p>Ans: B</p>";

        List<QuestionDTO> questions = parse(html);

        assertThat(questions).hasSize(2);
        QuestionDTO q1 = questions.get(0);
        assertThat(q1.getOptions()).hasSize(4);
        assertThat(q1.getText().getContent())
                .contains("<table")
                .contains("Rain weathering rocks")
                .contains("(A)")
                .contains("Column-B");
        // the table is emitted once, not once per cell paragraph
        assertThat(q1.getText().getContent().split("<table", -1)).hasSize(2);
        assertThat(questions.get(1).getOptions()).hasSize(2);
    }

    @Test
    void multiParagraphStemAndExplanationKeepLineBreaks() {
        String html = "<p>(3.) A coin is tossed 1000 times with the following frequencies: Head: 640, Tail: 360</p>"
                + "<p>Then the probability for each event is</p>"
                + "<p>(a.) 0.36 , 0.64</p><p>(b.) 0.63, 0.46</p>"
                + "<p>Ans: A</p>"
                + "<p>Exp: Total no. of trials = 1000 A= getting head = 640 B = getting tail =360</p>"
                + "<p>P(a) = probability of getting head/total no. of trials = 640/1000 = 0.64</p>"
                + "<p>P(b) = probability of getting tail/total no. of trials= 360/1000 = 0.36</p>"
                + "<p>Tags:</p>";

        List<QuestionDTO> questions = parse(html);

        assertThat(questions).hasSize(1);
        QuestionDTO q = questions.get(0);
        assertThat(q.getText().getContent())
                .contains("Tail: 360<br>Then the probability for each event is");
        assertThat(q.getExplanationText().getContent())
                .contains("tail =360<br>P(a) = probability")
                .contains("= 0.64<br>P(b) = probability");
        assertThat(q.getOptions()).hasSize(2);
    }

    @Test
    void questionWithoutTableIsUnchanged() {
        List<QuestionDTO> questions = parse("<p>(1.) What is 2+2?</p><p>(a.) 3</p><p>(b.) 4</p><p>Ans: B</p>");

        assertThat(questions).hasSize(1);
        assertThat(questions.get(0).getOptions()).hasSize(2);
        assertThat(questions.get(0).getText().getContent()).doesNotContain("<table");
    }
}
