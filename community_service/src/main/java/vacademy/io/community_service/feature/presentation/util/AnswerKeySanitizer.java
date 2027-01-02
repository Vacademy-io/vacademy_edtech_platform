package vacademy.io.community_service.feature.presentation.util;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * Learner-facing copies of a deck: the same JSON the editor gets, minus everything that tells
 * which answer is right. Works on a Jackson tree, so the in-memory DTOs the presenter, grading
 * and leaderboard read are never touched.
 */
public final class AnswerKeySanitizer {

    /** Same date and unknown-field handling as the web layer's mapper, so the shape is unchanged. */
    public static final ObjectMapper MAPPER = new ObjectMapper()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private static final List<String> QUESTION_ANSWER_FIELDS = List.of(
            "auto_evaluation_json", "parsed_evaluation_object", "explanation_text");
    private static final String OPTION_EXPLANATION = "explanation_text";
    private static final String QUESTION_SOURCE = "question";
    private static final String SLIDE_CONTENT = "content";

    private AnswerKeySanitizer() {
    }

    /** Serialises a presentation (AddPresentationDto or similar) and strips its answer keys. */
    public static ObjectNode sanitizedPresentation(Object presentation) {
        if (presentation == null) {
            return null;
        }
        JsonNode tree = MAPPER.valueToTree(presentation);
        if (!(tree instanceof ObjectNode node)) {
            return null;
        }
        stripPresentation(node);
        return node;
    }

    /**
     * Strips answer keys, and the {@code content} of question slides, in place from a serialised
     * presentation ({@code added_slides[]}).
     */
    public static void stripPresentation(JsonNode presentation) {
        if (presentation == null) {
            return;
        }
        JsonNode slides = presentation.get("added_slides");
        if (slides instanceof ArrayNode list) {
            for (JsonNode slide : list) {
                stripQuestion(slide.get("added_question"));
                stripQuestion(slide.get("updated_question"));
                stripQuestionSlideContent(slide);
            }
        }
    }

    /**
     * The {@code content} of a question slide names the file of the editor's own copy of the slide;
     * the editor reads it from the full deck. Slides of any other source keep theirs.
     */
    static void stripQuestionSlideContent(JsonNode slide) {
        if (!(slide instanceof ObjectNode node)) {
            return;
        }
        JsonNode source = node.get("source");
        if (source != null && source.isTextual() && QUESTION_SOURCE.equalsIgnoreCase(source.textValue())) {
            node.remove(SLIDE_CONTENT);
        }
    }

    static void stripQuestion(JsonNode question) {
        if (!(question instanceof ObjectNode node)) {
            return;
        }
        node.remove(QUESTION_ANSWER_FIELDS);
        JsonNode options = node.get("options");
        if (options instanceof ArrayNode list) {
            for (JsonNode option : list) {
                if (option instanceof ObjectNode o) {
                    o.remove(OPTION_EXPLANATION);
                }
            }
        }
    }
}
