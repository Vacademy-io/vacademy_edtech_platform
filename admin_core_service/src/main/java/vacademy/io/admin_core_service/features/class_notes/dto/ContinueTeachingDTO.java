package vacademy.io.admin_core_service.features.class_notes.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A teacher's "Continue teaching" card: the lectures they taught last, and what comes next. */
@Data
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ContinueTeachingDTO {

    /** Lectures the caller has taught, newest first, at most eight. */
    private List<RecentItem> recent = new ArrayList<>();
    /** At most one per batch: the lecture after the batch's last one, when that one is finished. */
    private List<NextItem> next = new ArrayList<>();

    /** Where a lecture sits in ONE batch: the ids the slides page needs to open it there. */
    @Data
    @NoArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Place {
        private String packageSessionId;
        private String batchName;
        private String courseId;
        private String courseName;
        private String levelId;
        private String levelName;
        private String sessionId;
        private String sessionName;
        private String subjectId;
        private String subjectName;
        private String moduleId;
        private String moduleName;
        private String chapterId;
        private String chapterName;
        private String slideId;
        private String slideTitle;
        /** The slide's source type, e.g. DOCUMENT. */
        private String slideType;
        /** PPT_ANIM, PDF, ... for a document slide; null otherwise. */
        private String documentType;
    }

    @Data
    @NoArgsConstructor
    @lombok.EqualsAndHashCode(callSuper = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class RecentItem extends Place {
        private String recordId;
        private int positionIndex;
        private int positionSlide;
        private Integer totalSlides;
        private int maxSlideReached;
        /** The slide count is known and the class reached the last slide. */
        private boolean finished;
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        private Instant lastTaughtAt;
        private boolean sharedWithLearners;
    }

    @Data
    @NoArgsConstructor
    @lombok.EqualsAndHashCode(callSuper = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class NextItem extends Place {
        /** The chapter of the finished lecture this one follows. */
        private String afterChapterName;
        private String afterSlideId;
        private String afterSlideTitle;
    }
}
