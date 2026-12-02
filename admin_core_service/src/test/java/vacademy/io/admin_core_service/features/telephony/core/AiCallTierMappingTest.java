package vacademy.io.admin_core_service.features.telephony.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The AI Calling tierOnDispositions mapping: which tier a call outcome sets on the lead. */
class AiCallTierMappingTest {

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test
    @DisplayName("keys match case- and separator-insensitively, values come back upper-case")
    void matchesNormalised() {
        Map<String, String> m = map("Interested", "hot", "Not_Interested", "COLD");
        assertEquals("HOT", AiCallOutcomeProcessor.tierForDisposition(m, "Interested"));
        assertEquals("HOT", AiCallOutcomeProcessor.tierForDisposition(m, "INTERESTED"));
        assertEquals("COLD", AiCallOutcomeProcessor.tierForDisposition(m, "Not_Interested"));
        assertEquals("COLD", AiCallOutcomeProcessor.tierForDisposition(m, "not interested"));
        assertEquals("COLD", AiCallOutcomeProcessor.tierForDisposition(m, "Not-Interested"));
    }

    @Test
    @DisplayName("no mapping, no change")
    void unmappedOrEmptyIsNull() {
        Map<String, String> m = map("Interested", "HOT");
        assertNull(AiCallOutcomeProcessor.tierForDisposition(m, "Callback"));
        assertNull(AiCallOutcomeProcessor.tierForDisposition(m, null));
        assertNull(AiCallOutcomeProcessor.tierForDisposition(m, "  "));
        assertNull(AiCallOutcomeProcessor.tierForDisposition(null, "Interested"));
        assertNull(AiCallOutcomeProcessor.tierForDisposition(Map.of(), "Interested"));
    }

    @Test
    @DisplayName("a blank or null value means No change, not a cleared tier")
    void blankValueIsIgnored() {
        Map<String, String> m = new HashMap<>();
        m.put("Interested", " ");
        m.put("Callback", null);
        assertNull(AiCallOutcomeProcessor.tierForDisposition(m, "Interested"));
        assertNull(AiCallOutcomeProcessor.tierForDisposition(m, "Callback"));
    }
}
