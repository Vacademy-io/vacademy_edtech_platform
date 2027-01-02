package vacademy.io.assessment_service.features.assessment.service;

import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportAnswerReviewDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportOverallDetailDto;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.question_core.entity.Option;
import vacademy.io.assessment_service.features.question_core.repository.OptionRepository;
import vacademy.io.assessment_service.features.rich_text.entity.AssessmentRichTextData;
import vacademy.io.common.media.service.FileService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A made-up attempt for the older report layout ({@link HtmlBuilderService}): a missed
 * multiple-choice question with an explanation, a coding answer, a question with marks entered
 * directly and one that was not answered, with the shares of the options of the first.
 */
public final class OlderReportSample {

    public static final String QUESTION = "Which organelle makes protein";
    public static final String YOURS = "Mitochondrion";
    public static final String RIGHT = "Ribosome";
    public static final String EXPLAINED = "Translation happens there";
    public static final String SHARES = "How others answered";
    /** The option only other learners chose. */
    public static final String OTHERS_CHOSE = "Nucleus";
    public static final String SOURCE = "def solve(n)";

    private OlderReportSample() {
    }

    /** The real builder; options and sections come from the sample. */
    public static HtmlBuilderService builder() {
        OptionRepository options = mock(OptionRepository.class);
        when(options.findById(anyString())).thenReturn(Optional.empty());
        Map.of("opt-picked", YOURS, "opt-right", RIGHT, "opt-other", OTHERS_CHOSE)
                .forEach((id, text) -> when(options.findById(id)).thenReturn(Optional.of(option(text))));
        SectionRepository sections = mock(SectionRepository.class);
        when(sections.findById(anyString())).thenReturn(Optional.empty());
        HtmlBuilderService builder = new HtmlBuilderService();
        ReflectionTestUtils.setField(builder, "optionRepository", options);
        ReflectionTestUtils.setField(builder, "sectionRepository", sections);
        ReflectionTestUtils.setField(builder, "fileService", mock(FileService.class));
        return builder;
    }

    public static StudentReportOverallDetailDto detail() {
        StudentReportAnswerReviewDto missed = StudentReportAnswerReviewDto.builder()
                .questionId("q-1").questionOrder(1).questionType("MCQS").questionName(QUESTION)
                .answerStatus("INCORRECT").mark(-1.0).timeTakenInSeconds(72L)
                .studentResponseOptions("{\"responseData\":{\"type\":\"MCQS\",\"optionIds\":[\"opt-picked\"]}}")
                .correctOptions("{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"opt-right\"]}}")
                .explanation(EXPLAINED).build();
        StudentReportAnswerReviewDto coding = StudentReportAnswerReviewDto.builder()
                .questionId("q-2").questionOrder(2).questionType("CODING").questionName("Return the nth number")
                .answerStatus("CORRECT").mark(4.0)
                .studentResponseOptions("{\"responseData\":{\"type\":\"CODING\",\"language\":\"python\","
                        + "\"sourceCode\":\"def solve(n):\\n    return n\"}}")
                .build();
        StudentReportAnswerReviewDto entered = StudentReportAnswerReviewDto.builder()
                .questionId("q-3").questionOrder(3).questionType("LONG_ANSWER").questionName("Describe a cell")
                .answerStatus("PARTIAL_CORRECT").mark(2.5).build();
        StudentReportAnswerReviewDto skipped = StudentReportAnswerReviewDto.builder()
                .questionId("q-4").questionOrder(4).questionType("ONE_WORD").questionName("Name the green pigment")
                .answerStatus("PENDING").mark(0.0).build();
        StudentReportOverallDetailDto detail = new StudentReportOverallDetailDto();
        Map<String, List<StudentReportAnswerReviewDto>> sections = new LinkedHashMap<>();
        sections.put("sec-1", List.of(missed, coding, entered, skipped));
        detail.setAllSections(sections);
        return detail;
    }

    /** How the class answered the first question. */
    public static Map<String, Map<String, Double>> optionDistribution() {
        Map<String, Double> shares = new LinkedHashMap<>();
        shares.put("opt-right", 61.5);
        shares.put("opt-other", 38.5);
        return Map.of("q-1", shares);
    }

    private static Option option(String text) {
        AssessmentRichTextData richText = new AssessmentRichTextData();
        richText.setContent(text);
        Option option = new Option();
        option.setText(richText);
        return option;
    }
}
