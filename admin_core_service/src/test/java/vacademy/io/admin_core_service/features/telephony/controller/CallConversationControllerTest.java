package vacademy.io.admin_core_service.features.telephony.controller;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CallConversationControllerTest {

    private final CallConversationController c = new CallConversationController();

    @Test
    void timedTurnsComeFromTheBotReport() {
        String raw = "{\"transcript\":\"assistant: Hi\",\"transcriptTurns\":["
                + "{\"role\":\"assistant\",\"text\":\"Hello.\",\"t\":1.5,\"te\":3.0},"
                + "{\"role\":\"user\",\"text\":\" \"},"
                + "{\"role\":\"user\",\"text\":\"Fine.\",\"t\":4.2,\"te\":4.2}]}";
        List<Map<String, Object>> turns = c.timedTurns(raw);
        assertEquals(2, turns.size());
        assertEquals(Map.of("role", "agent", "text", "Hello.", "t", 1.5, "te", 3.0), turns.get(0));
        assertEquals("caller", turns.get(1).get("role"));
    }

    @Test
    void reportsWithoutTurnsOrBrokenJsonGiveNull() {
        assertNull(c.timedTurns(null));
        assertNull(c.timedTurns("{\"transcript\":\"x\"}"));
        assertNull(c.timedTurns("{\"transcriptTurns\":[]}"));
        assertNull(c.timedTurns("not json transcriptTurns"));
    }

    @Test
    void olderCallsAreSplitIntoSpeakerTurnsWithoutTimes() {
        List<Map<String, Object>> turns = CallConversationController.parseTranscript(
                "user: 12:00\nassistant: नमस्ते! मैं आरुषि।\ncontinued line\n\nuser: जी हाँ।");
        assertEquals(3, turns.size());
        assertEquals(Map.of("role", "caller", "text", "12:00"), turns.get(0));
        assertEquals(Map.of("role", "agent", "text", "नमस्ते! मैं आरुषि। continued line"), turns.get(1));
        assertFalse(turns.get(2).containsKey("t"));
        assertTrue(CallConversationController.parseTranscript(null).isEmpty());
    }
}
