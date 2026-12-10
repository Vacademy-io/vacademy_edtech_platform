package vacademy.io.admin_core_service.features.live_class_feedback.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Request / response shapes of the tutor's post-class feedback. */
public final class LiveClassFeedbackDTO {

    private LiveClassFeedbackDTO() {
    }

    /** A finished class the caller still owes feedback on. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class PendingClass {
        private String scheduleId;
        private String sessionId;
        private String title;
        private String subject;
        /** yyyy-MM-dd, the class date in the class's own timezone. */
        private String classDate;
        private String startTime;
        private String endedAt;
    }

    /** One learner the tutor can write about. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class ClassStudent {
        private String userId;
        private String name;
        /** PRESENT | BELOW_RULE | NOT_JOINED */
        private String attendance;
    }

    /** What the tutor wrote about one learner. A blank entry is ignored. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Entry {
        private String studentUserId;
        /** The main remark: performance, participation, understanding. */
        private String feedback;
        private String topicsCovered;
        private String improvementAreas;
        private String homework;
        /** Null counts as visible. */
        private Boolean visibleToLearner;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SubmitRequest {
        private String instituteId;
        private String scheduleId;
        private List<Entry> entries;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SkipRequest {
        private String instituteId;
        private String scheduleId;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SubmitResponse {
        private int saved;
    }

    /** The latest remark on one learner for one class, for the attendance sheet. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class ScheduleRemark {
        private String studentUserId;
        private String feedback;
        private String topicsCovered;
        private String improvementAreas;
        private String homework;
        private boolean visibleToLearner;
        private String teacherName;
    }

    /** One piece of feedback as the learner or the parent sees it. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class VisibleFeedback {
        private String id;
        private String classTitle;
        private String classDate;
        private String teacherName;
        private String feedback;
        private String topicsCovered;
        private String improvementAreas;
        private String homework;
        private String createdAt;
    }
}
