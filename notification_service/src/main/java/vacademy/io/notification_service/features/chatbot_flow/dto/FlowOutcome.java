package vacademy.io.notification_service.features.chatbot_flow.dto;

import java.time.Instant;
import java.util.List;

/**
 * How a started flow is going, for the system that started it.
 *
 * @param open     the flow is still running
 * @param replied  the person has written at least once since it started
 * @param handover set when the bot asked for a person to take over
 */
public record FlowOutcome(String sessionId, boolean open, boolean replied, Instant startedAt, Instant lastMessageAt,
                          List<Message> messages, List<Answer> answers, Handover handover) {

    /** @param from CONTACT, BOT or TEAM */
    public record Message(String from, String text, Instant at) {
    }

    public record Answer(String key, String label, String value) {
    }

    public record Handover(String reason, String message) {
    }
}
