package vacademy.io.admin_core_service.features.learner_tracking.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.util.StringUtils;

/**
 * Whether a stored assessment analysis may be shown for one attempt.
 *
 * <p>An analysis is written from one submission: its raw_json carries that attempt's id
 * ({@code attemptId}). A learner who takes a test again gets a new analysis, queued at submit
 * and written later, so until then the newest FINISHED analysis is the old attempt's. Shown on
 * the new attempt's report it contradicts the score beside it (12-14: header 27/30, summary
 * "13 out of 29"). So an analysis made for a different attempt is never a match.
 *
 * <p>An analysis whose input names no attempt (or cannot be read) still matches, as before.
 */
public final class AttemptAnalysisMatch {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AttemptAnalysisMatch() {
    }

    /** True unless {@code rawJson} names an attempt other than {@code attemptId}. A blank attemptId matches all. */
    public static boolean matches(String rawJson, String attemptId) {
        if (!StringUtils.hasText(attemptId)) return true;
        String madeFor = attemptIdOf(rawJson);
        return madeFor == null || madeFor.equals(attemptId);
    }

    /** The attempt an analysis was written for: raw_json attemptId, else attempt.id; null when neither is there. */
    static String attemptIdOf(String rawJson) {
        if (!StringUtils.hasText(rawJson)) return null;
        try {
            JsonNode root = MAPPER.readTree(rawJson);
            String id = root.path("attemptId").asText("");
            if (id.isBlank()) id = root.path("attempt").path("id").asText("");
            return id.isBlank() ? null : id;
        } catch (Exception e) {
            return null;
        }
    }
}
