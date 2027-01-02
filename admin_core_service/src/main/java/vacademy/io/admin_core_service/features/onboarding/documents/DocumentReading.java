package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** What the automatic reading found. Help for the person checking, never a decision. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class DocumentReading {

    /** Whether it looks like the paper that was asked for; null = could not tell. */
    private Boolean looksRight;
    /** What it looks like instead, in a few words. */
    private String seenAs;
    private Boolean clear;
    private List<Value> values;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Value {
        private String key;
        private String label;
        private String value;
        /** SAME | DIFFERENT against the profile; null = nothing to compare. */
        private String match;
        /** What the profile says, only when it differs. */
        private String onProfile;
    }
}
