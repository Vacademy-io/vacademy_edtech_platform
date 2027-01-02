package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The papers a documents step asks for, as the institute described them. Nothing here names a
 * kind of paper: an Aadhaar card, a passport and a transfer certificate are all just a name, an
 * optional hint and the details to read from it.
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonIgnoreProperties(ignoreUnknown = true)
public class DocumentsStepConfig {

    static final int MAX_DOCUMENTS = 30;
    static final int MAX_DETAILS = 15;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private String instructions;
    /** True (the default): staff check each paper. False: handing them in is enough. */
    private Boolean reviewRequired;
    private List<Paper> documents;

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Paper {
        private String key;
        private String name;
        private String description;
        private Boolean required;
        /** Details to read automatically; empty = do not read this paper. */
        private List<Detail> details;

        public boolean isNeeded() {
            return !Boolean.FALSE.equals(required);
        }

        public boolean isRead() {
            return details != null && !details.isEmpty();
        }
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Detail {
        private String key;
        private String label;
        /** Flag it when it differs from what is on the person's profile; null = only read it. */
        private CompareWith compareWith;
        /** Keep only the last four characters, for numbers the institute should not store. */
        private Boolean lastFourOnly;
    }

    public enum CompareWith { NAME, DATE_OF_BIRTH, PHONE, EMAIL }

    public boolean needsReview() {
        return !Boolean.FALSE.equals(reviewRequired);
    }

    public List<Paper> papers() {
        return documents == null ? List.of() : documents;
    }

    public Optional<Paper> paper(String key) {
        return papers().stream().filter(p -> p.getKey().equals(key)).findFirst();
    }

    public static DocumentsStepConfig of(OnboardingStep step) {
        try {
            if (StringUtils.hasText(step.getStepTypeConfig())) {
                return MAPPER.readValue(step.getStepTypeConfig(), DocumentsStepConfig.class);
            }
        } catch (Exception e) {
            // checked on save; an unreadable one behaves as "nothing asked for"
        }
        return new DocumentsStepConfig();
    }

    public static void requireValid(Map<String, Object> raw) {
        DocumentsStepConfig config;
        try {
            config = MAPPER.convertValue(raw == null ? Map.of() : raw, DocumentsStepConfig.class);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("The documents on this step could not be understood.");
        }
        if (config.papers().isEmpty()) throw new InvalidRequestException("Add at least one document to this step.");
        if (config.papers().size() > MAX_DOCUMENTS) {
            throw new InvalidRequestException("A step can ask for at most " + MAX_DOCUMENTS + " documents.");
        }
        Set<String> keys = new HashSet<>();
        for (Paper paper : config.papers()) {
            requireName(paper.getName(), "document");
            requireKey(paper.getKey(), keys);
            List<Detail> details = paper.getDetails() == null ? List.of() : paper.getDetails();
            if (details.size() > MAX_DETAILS) {
                throw new InvalidRequestException("\"" + paper.getName() + "\" can have at most " + MAX_DETAILS
                        + " details to read.");
            }
            Set<String> detailKeys = new HashSet<>();
            for (Detail detail : details) {
                requireName(detail.getLabel(), "detail");
                requireKey(detail.getKey(), detailKeys);
            }
        }
    }

    private static void requireName(String name, String what) {
        if (!StringUtils.hasText(name)) throw new InvalidRequestException("Every " + what + " needs a name.");
        if (name.length() > 200) throw new InvalidRequestException("A " + what + " name can be at most 200 characters.");
    }

    private static void requireKey(String key, Set<String> seen) {
        if (key == null || !KEY.matcher(key).matches() || !seen.add(key)) {
            throw new InvalidRequestException("Each document and detail needs its own key.");
        }
    }
}
