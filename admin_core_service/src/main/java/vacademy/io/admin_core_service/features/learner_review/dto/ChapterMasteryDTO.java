package vacademy.io.admin_core_service.features.learner_review.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * How well a learner knows one chapter, from the questions they have answered there.
 * mastery: 0-100 from how far each card has climbed the review schedule; accuracy:
 * share of all answers that were right; level: STRONG | GROWING | REVISE.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ChapterMasteryDTO {
    private String chapterId;
    private String chapterName;
    private int cards;
    private int due;
    private int mastery;
    private int accuracy;
    private String level;
}
