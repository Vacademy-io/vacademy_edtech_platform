package vacademy.io.admin_core_service.features.learner_tracking.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.util.List;

/**
 * A learner's answer to one question of an assignment slide, kept with the submission.
 * The learner sends {@code question_id} with either {@code answer_text} (one word, long answer,
 * numeric) or {@code selected_option_ids} (MCQ, true/false). The server fills the question's
 * type and text, and the chosen options' texts, from the assignment as it was at submission, so
 * the answer still reads correctly after the question is edited.
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AssignmentQuestionAnswerDTO {
    private String questionId;
    private Integer questionOrder;
    private String questionType;
    private String questionText;
    private String answerText;
    private List<String> selectedOptionIds;
    private List<String> selectedOptionTexts;
}
