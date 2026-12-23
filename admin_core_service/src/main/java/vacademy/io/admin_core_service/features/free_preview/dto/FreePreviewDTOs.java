package vacademy.io.admin_core_service.features.free_preview.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Request and response bodies of the free preview endpoints (snake_case on the wire). */
public final class FreePreviewDTOs {

    private FreePreviewDTOs() {
    }

    // ── Admin ───────────────────────────────────────────────────────────────

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Mark {
        private String slideId;
        /** Minutes of a video, pages of a PDF. Null: the whole lesson. */
        private Integer limitValue;
    }

    /**
     * A change to a course's free lessons. Only the lessons named here change, so saving from
     * one batch never clears the marks on lessons that only another batch has.
     */
    @Data
    @NoArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SaveRequest {
        private List<Mark> set;
        private List<String> remove;
    }

    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class AdminView {
        /** Every free lesson of the course, in any batch. */
        private List<Mark> lessons;
        /** The asked batch's lessons, in order; {@code kind} is absent when one cannot be a preview. */
        private List<Choice> choices;
        /** Whether the course is live on the public catalogue; visitors see nothing until it is. */
        private boolean coursePublic;
        private Funnel funnel;
    }

    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Choice {
        private String slideId;
        private String title;
        private String kind;
        private String chapterId;
        private String chapterName;
        private String moduleName;
        private String subjectName;
        private Long durationMillis;
        private Integer totalPages;
    }

    /** People, not clicks, except leads (one per form). */
    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Funnel {
        private long pageVisitors;
        private long previewVisitors;
        private long leads;
        private long enrolled;
    }

    // ── Visitor ─────────────────────────────────────────────────────────────

    /** A free lesson in a list: no content, media address or file id. */
    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class LessonCard {
        private String slideId;
        private String title;
        /** VIDEO, PDF, DOC or HTML. */
        private String kind;
        private String chapterName;
        private Long durationMillis;
        private Integer totalPages;
        /** Minutes or pages open to visitors; absent when the whole lesson is. */
        private Integer limitValue;
    }

    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class CourseLessons {
        private String courseId;
        private String courseName;
        private String imageFileId;
        private List<LessonCard> lessons;
    }

    /** One free lesson with what is needed to show it. */
    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class LessonContent {
        private LessonCard lesson;
        /** The video's address: YouTube, Vimeo or a file. */
        private String videoUrl;
        /** The PDF's address. With a limit, a separate file holding only the open pages. */
        private String documentUrl;
        /** The audio file's address. */
        private String audioUrl;
        /** A SCORM lesson's player address (our wrapper; nothing is tracked for a visitor). */
        private String scormUrl;
        /** A document lesson's body. */
        private String html;
        private List<NextLesson> next;
    }

    @Data
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class NextLesson {
        private String title;
        private String kind;
    }

    @Data
    @NoArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class LeadRequest {
        private String instituteId;
        private String courseId;
        private String fullName;
        private String mobileNumber;
    }

    /** The list the lead went to: the visitor's later lessons are matched to the lead through it. */
    @Data
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class LeadResponse {
        private String audienceId;
    }
}
