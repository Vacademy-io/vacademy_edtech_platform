package vacademy.io.admin_core_service.features.learner_review.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Questions a learner just answered (or flashcards they rated) on one slide. */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ReviewIngestDTO {
    private String instituteId;
    private String courseId;
    private String packageSessionId;
    private String chapterId;
    private String chapterName;
    private String courseName;
    private String slideId;
    private String slideTitle;
    private List<Item> cards;

    @Data
    @NoArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Item {
        /** Stable id of the question within the slide. */
        private String key;
        /** MCQ | FLASHCARD. */
        private String kind;
        private String front;
        private String back;
        private List<String> options;
        private Integer correctIndex;
        /** True: answered right (or "I know this"); false: wrong (or "still learning"). */
        private Boolean answeredCorrect;
    }
}
