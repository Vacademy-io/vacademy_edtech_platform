package vacademy.io.admin_core_service.features.survey.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Request / response shapes of the survey module. All JSON is snake_case. */
public final class SurveyDTO {

    private SurveyDTO() {
    }

    // ------------------------------------------------------------------ definition

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Option {
        private String id;
        private String label;
        /** What a RATING option counts as in averages; null is left out (for example "Not applicable"). */
        private Integer score;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Question {
        private String id;
        /** SINGLE_CHOICE | MULTI_CHOICE | DROPDOWN | RATING | SCALE | SHORT_TEXT | LONG_TEXT | DATE */
        private String type;
        private String title;
        private String helpText;
        private Boolean required;
        private List<Option> options;
        private Integer minSelect;
        private Integer maxSelect;
        private Integer scaleMin;
        private Integer scaleMax;
        private String scaleMinLabel;
        private String scaleMaxLabel;
        private Boolean reverseScored;
        private Boolean breakdown;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Section {
        private String id;
        private String title;
        private String description;
        /** "DETAILS" for the registration-form block; null for an ordinary section. */
        private String kind;
        private List<Question> questions;
    }

    /** What the admin sends to create or save a survey, and what the admin gets back. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Survey {
        private String id;
        private String instituteId;
        private String title;
        private String description;
        private String thankYouMessage;
        /** DRAFT | PUBLISHED | CLOSED */
        private String status;
        private Boolean anonymous;
        private Integer minGroupSize;
        private Boolean allowLearners;
        private Boolean allowStaff;
        private Boolean allowPublic;
        private String publicSlug;
        private Boolean allowMultiple;
        /** ISO-8601 UTC, null = no bound. */
        private String startsAt;
        private String endsAt;
        /** Courses (package ids) the survey is assigned to. */
        private List<String> targetPackageIds;
        /** Batches (package session ids) the survey is assigned to. */
        private List<String> targetPackageSessionIds;
        /** Students assigned one by one (user ids). */
        private List<String> targetUserIds;
        private List<Section> sections;
        private Integer responseCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SurveyRow {
        private String id;
        private String title;
        private String status;
        private Boolean anonymous;
        private Boolean allowPublic;
        private String publicSlug;
        private String startsAt;
        private String endsAt;
        private Integer responseCount;
        private Integer questionCount;
        private String createdAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class StatusRequest {
        /** PUBLISHED | CLOSED | DRAFT */
        private String status;
    }

    // ------------------------------------------------------------------ respondent side

    /** One survey a signed-in learner or staff member can fill. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class AvailableSurvey {
        private String id;
        private String title;
        private String description;
        private Boolean anonymous;
        private Boolean submitted;
        private Boolean allowMultiple;
        private String endsAt;
        private Integer questionCount;
    }

    /** A survey as the respondent sees it: no admin-only fields. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class RespondentSurvey {
        private String id;
        private String title;
        private String description;
        private String thankYouMessage;
        private Boolean anonymous;
        private Boolean submitted;
        private Boolean allowMultiple;
        private List<Section> sections;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class AnswerIn {
        private String questionId;
        /** Option ids for the choice types. */
        private List<String> optionIds;
        /** Text types and DATE (yyyy-MM-dd). */
        private String text;
        /** SCALE. */
        private Double number;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SubmitRequest {
        private List<AnswerIn> answers;
        /** A hidden field a person never fills; a bot does. The public link refuses a filled one. */
        private String website;
    }

    // ------------------------------------------------------------------ results

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class OptionCount {
        private String optionId;
        private String label;
        private Integer count;
        private Double percent;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class QuestionResult {
        private String questionId;
        private String type;
        private String title;
        private Integer answered;
        /** RATING (after reverse scoring) and SCALE; null when nothing scored. */
        private Double mean;
        /** Percent of scored RATING answers in the top two scores; null for other types. */
        private Double favourablePercent;
        private List<OptionCount> options;
        /** Text answers, newest first, without any name. Empty when the group is too small. */
        private List<String> texts;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SectionResult {
        private String sectionId;
        private String title;
        /** Mean of the section's RATING question means. */
        private Double mean;
        private Double favourablePercent;
        private List<QuestionResult> questions;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class GroupResult {
        private String optionId;
        private String label;
        private Integer responses;
        /** False for an anonymous survey when the group is smaller than the minimum; its numbers are then absent. */
        private Boolean shown;
        private List<SectionScore> sections;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SectionScore {
        private String sectionId;
        private String title;
        private Double mean;
        private Double favourablePercent;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Results {
        private String surveyId;
        private String title;
        private Boolean anonymous;
        private Integer minGroupSize;
        private Integer responses;
        /** False when an anonymous survey has fewer responses than the minimum: only the count is given. */
        private Boolean shown;
        private List<SectionResult> sections;
        /** Per question flagged for breakdown: its groups. */
        private List<BreakdownResult> breakdowns;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class BreakdownResult {
        private String questionId;
        private String title;
        private List<GroupResult> groups;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SubmitResponse {
        private Boolean ok;
        private String thankYouMessage;
    }
}
