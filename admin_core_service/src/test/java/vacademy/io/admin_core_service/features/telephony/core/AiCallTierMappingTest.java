package vacademy.io.admin_core_service.features.telephony.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import vacademy.io.admin_core_service.features.audience.entity.LeadTier;

import java.util.HashMap;
import java.util.List;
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

    private static LeadTier tier(String key, int order) {
        LeadTier t = new LeadTier();
        t.setTierKey(key);
        t.setDisplayOrder(order);
        return t;
    }

    @Test
    @DisplayName("an interested follow-up call cannot lower HOT to WARM (Kashi, 2026-12-13)")
    void ranksByDisplayOrder() {
        List<LeadTier> tiers = List.of(tier("HOT", 1), tier("WARM", 2), tier("COLD", 3));
        assertTrue(AiCallOutcomeProcessor.ranksAbove("HOT", "WARM", tiers));
        assertFalse(AiCallOutcomeProcessor.ranksAbove("WARM", "HOT", tiers));
        assertFalse(AiCallOutcomeProcessor.ranksAbove("COLD", "WARM", tiers), "a cold lead can warm up");
        assertTrue(AiCallOutcomeProcessor.ranksAbove("hot", "WARM", List.of()), "defaults when not seeded");
        assertFalse(AiCallOutcomeProcessor.ranksAbove(null, "WARM", tiers), "no tier yet never blocks");
        assertFalse(AiCallOutcomeProcessor.ranksAbove("VIP", "WARM", tiers), "an unranked tier never blocks");
        List<LeadTier> custom = List.of(tier("VIP", 1), tier("HOT", 2));
        assertTrue(AiCallOutcomeProcessor.ranksAbove("VIP", "HOT", custom));
    }

    @Test
    @DisplayName("interested means listed in assignOnDispositions, compared normalised")
    void interestedIsTheAssignList() {
        List<String> assign = List.of("Interested_Course_Named", "Interested_No_Course");
        assertTrue(AiCallOutcomeProcessor.inList(assign, "interested no course"));
        assertFalse(AiCallOutcomeProcessor.inList(assign, "Not_Interested"));
        assertFalse(AiCallOutcomeProcessor.inList(assign, "Interested_Other_Course"));
        assertFalse(AiCallOutcomeProcessor.inList(null, "Interested_No_Course"));
        assertFalse(AiCallOutcomeProcessor.inList(assign, null));
    }
}
