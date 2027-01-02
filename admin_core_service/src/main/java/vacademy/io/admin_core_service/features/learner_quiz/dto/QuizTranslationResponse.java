package vacademy.io.admin_core_service.features.learner_quiz.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.Map;

/**
 * The side-by-side translation of one quiz for the learner.
 *
 * @param locale       the course's quiz translation language, or null when the quiz shows none
 * @param label        its native name ("Français", "हिन्दी"), or null
 * @param translations rich text id of a question, passage, option or the description, to its
 *                     translated HTML; empty when the quiz shows no translation
 * @param originals    the same ids to their original HTML. The slide list swaps in a published
 *                     translation when it is in the learner's app language, so the side-by-side
 *                     view takes the original from here, never the translation twice.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record QuizTranslationResponse(String locale, String label, Map<String, String> translations,
        Map<String, String> originals) {

    public static QuizTranslationResponse none() {
        return new QuizTranslationResponse(null, null, Map.of(), Map.of());
    }
}
