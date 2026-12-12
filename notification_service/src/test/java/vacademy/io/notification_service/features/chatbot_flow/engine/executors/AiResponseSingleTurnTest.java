package vacademy.io.notification_service.features.chatbot_flow.engine.executors;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An AI step keeps the conversation unless its author asked for one answer per visit. */
class AiResponseSingleTurnTest {

    @Test
    void everyExistingNodeKeepsTheConversation() {
        assertTrue(AiResponseNodeExecutor.staysInConversation(null));
        assertTrue(AiResponseNodeExecutor.staysInConversation(Map.of()));
        assertTrue(AiResponseNodeExecutor.staysInConversation(Map.of("maxTurns", 10, "systemPrompt", "x")));
        assertTrue(AiResponseNodeExecutor.staysInConversation(Map.of("singleTurn", false)));
        // Only a real boolean true switches it: a string from a hand-edited config does not.
        assertTrue(AiResponseNodeExecutor.staysInConversation(Map.of("singleTurn", "true")));
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("singleTurn", null);
        assertTrue(AiResponseNodeExecutor.staysInConversation(withNull));
    }

    @Test
    void singleTurnHandsTheNextMessageToTheFlow() {
        assertFalse(AiResponseNodeExecutor.staysInConversation(Map.of("singleTurn", true)));
    }
}
