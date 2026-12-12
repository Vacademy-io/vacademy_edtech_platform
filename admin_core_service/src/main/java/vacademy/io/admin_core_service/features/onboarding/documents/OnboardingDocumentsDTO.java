package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Builder;
import lombok.Data;

import java.util.Date;
import java.util.List;

/** Every paper a documents step asks for, with what has been handed in so far. */
@Data
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class OnboardingDocumentsDTO {
    private String stepInstanceId;
    private String instructions;
    private Boolean reviewRequired;
    /** The caller may hand papers in now. */
    private Boolean canUpload;
    private Boolean canReview;
    /** Nothing is missing any more, so the step can be finished by hand. */
    private Boolean ready;
    private List<Item> documents;

    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Item {
        private String key;
        private String name;
        private String description;
        private Boolean required;
        private Boolean isRead;
        /** Null until something is handed in. */
        private HandIn handIn;
    }

    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class HandIn {
        private String id;
        /** IN_REVIEW | APPROVED | SENT_BACK */
        private String status;
        private Date uploadedAt;
        private String reviewNote;
        private List<StoredFile> files;
        /** OFF | READING | READ | FAILED; staff only, like the two below. */
        private String readStatus;
        private String readError;
        private DocumentReading reading;
    }

    @Data
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class StoredFile {
        private String name;
        private String type;
        private Long size;
    }
}
