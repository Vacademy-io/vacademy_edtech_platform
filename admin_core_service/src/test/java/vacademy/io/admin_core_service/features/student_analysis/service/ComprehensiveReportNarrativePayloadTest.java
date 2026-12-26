package vacademy.io.admin_core_service.features.student_analysis.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ComprehensiveReportNarrativePayloadTest {

    @Test
    void anEnglishNarrativeRequestIsUnchanged() {
        Map<String, Object> payload = ComprehensiveReportLLMService.narrativePayload("facts", "z-ai/glm", null);
        assertEquals("z-ai/glm", payload.get("model"));
        assertFalse(payload.containsKey("max_tokens"), "no cap, as before: the router's default applies");
        assertEquals(Map.of("type", "json_object"), payload.get("response_format"));
    }

    @Test
    void anotherLanguageGetsRoomForItsLongerText() {
        Map<String, Object> payload = ComprehensiveReportLLMService.narrativePayload("facts", "z-ai/glm",
                ComprehensiveReportLLMService.NON_ENGLISH_MAX_TOKENS);
        assertEquals(12000, payload.get("max_tokens"));
        assertEquals("z-ai/glm", payload.get("model"));
        assertNotNull(payload.get("messages"));
    }
}
