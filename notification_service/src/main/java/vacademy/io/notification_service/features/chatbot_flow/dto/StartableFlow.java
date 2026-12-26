package vacademy.io.notification_service.features.chatbot_flow.dto;

import java.util.List;

/** A flow an outside system can start, with the questions it asks so their answers can be mapped. */
public record StartableFlow(String id, String name, List<Question> questions) {

    /** @param key what the answer is stored under: a custom field id, or full_name / email */
    public record Question(String key, String label) {
    }
}
