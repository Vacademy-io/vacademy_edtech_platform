package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentQuestionPreviewDto;
import vacademy.io.assessment_service.features.question_core.enums.QuestionTypes;
import vacademy.io.assessment_service.features.question_core.util.CbeConfigRedactor;

/**
 * What a question carries when a learner starts or resumes a test.
 *
 * <p>The test screen reads the stored evaluation data of two question types: the test cases of a
 * coding question and the parts of a CBE question. With {@code assessment.start-answer=minimal}
 * only those two carry it, and no question carries its marking criteria, which the screen does not
 * read. {@code full} (default, and for any other value) changes nothing.
 */
@Slf4j
@Component
public class StartAnswerContent {

    private final boolean minimal;

    public StartAnswerContent(@Value("${assessment.start-answer:full}") String setting) {
        this.minimal = setting != null && "minimal".equalsIgnoreCase(setting.trim());
        log.info("Start answer: assessment.start-answer={}.", minimal ? "minimal" : "full");
    }

    public void apply(AssessmentQuestionPreviewDto question) {
        if (!minimal || question == null) return;
        if (!screenReadsEvaluationData(question.getQuestionType())) question.setEvaluationJson(null);
        question.setEvaluationCriteriaJson(null);
        question.setCriteriaTemplateId(null);
    }

    private static boolean screenReadsEvaluationData(String questionType) {
        return QuestionTypes.CODING.name().equals(questionType) || CbeConfigRedactor.isCbe(questionType);
    }
}
