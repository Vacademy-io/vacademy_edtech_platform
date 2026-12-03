package vacademy.io.admin_core_service.features.slide;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AnswerKeyAccess;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideQuestionDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideQuestionOptionDTO;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlide;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlideQuestion;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlideQuestionOption;
import vacademy.io.admin_core_service.features.slide.service.QuizSlideService;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class QuizSlideOptionOrderTest {

    @Test
    @DisplayName("a new question numbers its options in the order the author listed them")
    void newQuestionKeepsListOrder() {
        QuizSlideQuestion question = new QuizSlideQuestion(question("c", "a", "b"), new QuizSlide());

        assertThat(question.getQuizSlideQuestionOptions())
                .extracting(QuizSlideQuestionOption::getId, QuizSlideQuestionOption::getOptionOrder)
                .containsExactly(tuple("c", 0), tuple("a", 1), tuple("b", 2));
    }

    @Test
    @DisplayName("a save renumbers kept and added options to the order sent")
    void saveFollowsTheOrderSent() {
        QuizSlideQuestion question = new QuizSlideQuestion(question("a", "b", "c"), new QuizSlide());
        QuizSlideService service = new QuizSlideService();
        ReflectionTestUtils.setField(service, "answerKeyAccess", new AnswerKeyAccess(false, false, false, false));

        ReflectionTestUtils.invokeMethod(service, "updateExistingQuestion", question, question("c", "new", "a"));

        assertThat(question.getQuizSlideQuestionOptions())
                .extracting(QuizSlideQuestionOption::getId, QuizSlideQuestionOption::getOptionOrder)
                .containsExactly(tuple("c", 0), tuple("new", 1), tuple("a", 2));
    }

    private static QuizSlideQuestionDTO question(String... optionIds) {
        QuizSlideQuestionDTO dto = new QuizSlideQuestionDTO();
        dto.setId("q");
        List<QuizSlideQuestionOptionDTO> options = Arrays.stream(optionIds).map(id -> {
            QuizSlideQuestionOptionDTO option = new QuizSlideQuestionOptionDTO();
            option.setId(id);
            return option;
        }).toList();
        dto.setOptions(options);
        return dto;
    }
}
