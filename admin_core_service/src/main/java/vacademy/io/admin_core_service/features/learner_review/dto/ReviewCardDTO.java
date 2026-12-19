package vacademy.io.admin_core_service.features.learner_review.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ReviewCardDTO {
    private String id;
    private String courseId;
    private String packageSessionId;
    private String chapterId;
    private String chapterName;
    private String courseName;
    private String slideId;
    private String slideTitle;
    private String kind;
    private String front;
    private String back;
    private List<String> options;
    private Integer correctIndex;
    private int reviewStage;
    private Instant nextReviewAt;
    private Instant lastReviewedAt;
    private int timesCorrect;
    private int timesWrong;
}
