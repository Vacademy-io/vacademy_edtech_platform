package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.telephony.core.AiCallerIdRotation;
import vacademy.io.admin_core_service.features.telephony.core.AiVoiceCarrierService;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiCallResult;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stage 5 of the engagement plan: honest AI calls, real demos, a caller-ID pool. */
class EngagementStage5Test {

    private static AiCallResult call(String label, String payload) {
        AiCallResult r = new AiCallResult();
        r.setId("r1");
        r.setDisposition(label);
        r.setRawPayload(payload);
        return r;
    }

    private static final String AGREED = "{\"meetingRequested\":true,\"meetingDatetimeIso\":\"2026-12-31T15:00:00+05:30\"}";

    @Test
    @DisplayName("G7: only a booked or confirmed label is a booking; demo interest and call-backs are not")
    void labels() {
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Demo_Interested"));
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Demo"));
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Meeting_Requested"));
        assertEquals(EngagementCallOutcomeService.Verdict.BOOKED, EngagementCallOutcomeService.verdict("Demo_Booked"));
        assertEquals(EngagementCallOutcomeService.Verdict.BOOKED, EngagementCallOutcomeService.verdict("Demo_Confirmed"));
        assertEquals(EngagementCallOutcomeService.Verdict.NONE, EngagementCallOutcomeService.verdict("Callback_Scheduled"));
        assertEquals(EngagementCallOutcomeService.Verdict.NONE, EngagementCallOutcomeService.verdict("Follow_Up_Scheduled"));
        assertEquals(EngagementCallOutcomeService.Verdict.NONE, EngagementCallOutcomeService.verdict("Demo_Cancelled"));
        assertEquals(EngagementCallOutcomeService.Verdict.TURNED_DOWN, EngagementCallOutcomeService.verdict("Not_Interested"));
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Interested_Callback"),
                "a hot lead who also wants a call-back is still interest");
        assertEquals(EngagementCallOutcomeService.Verdict.NONE, EngagementCallOutcomeService.verdict("Details_Confirmed"));
        assertEquals(EngagementCallOutcomeService.Verdict.BOOKED, EngagementCallOutcomeService.verdict("Meeting_Confirmed"));
    }

    @Test
    @DisplayName("G7: a booked label without the agreed time in the report is interest, not a booking")
    void bookedNeedsTheAgreedTime() {
        assertEquals(EngagementCallOutcomeService.Verdict.BOOKED,
                EngagementCallOutcomeService.verdictOf(call("Demo_Booked", AGREED)));
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED,
                EngagementCallOutcomeService.verdictOf(call("Demo_Booked", "{\"meetingRequested\":false}")));
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED,
                EngagementCallOutcomeService.verdictOf(call("Demo_Booked", null)));
    }

    @Test
    @DisplayName("G6: the counsellor gets the time the caller asked to be called")
    void callbackTimeForTheCounsellor() {
        AiCallResult r = call("Interested", null);
        r.setAiSummary("Runs a NEET batch of 80.");
        r.setCallbackTimeText("kal shaam 6 baje");
        assertEquals("Runs a NEET batch of 80. They asked to be called: \"kal shaam 6 baje\".",
                EngagementCallOutcomeService.withCallbackTime(r));
        r.setCallbackTimeText(null);
        assertEquals("Runs a NEET batch of 80.", EngagementCallOutcomeService.withCallbackTime(r));
    }

    // ── S9: caller-ID pool ────────────────────────────────────────────────

    private static List<String> usable(List<String> pool, Map<String, AiCallerIdRotation.NumberStats> stats) throws Exception {
        Method m = AiCallerIdRotation.class.getDeclaredMethod("usable", List.class, Map.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> out = (List<String>) m.invoke(null, pool, stats);
        return out;
    }

    private static String choose(List<String> pool, String phone) throws Exception {
        Method m = AiCallerIdRotation.class.getDeclaredMethod("choose", List.class, String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, pool, phone);
    }

    @Test
    @DisplayName("S9: a lead always gets the same number, and leads spread over the pool")
    void stablePerLead() throws Exception {
        List<String> pool = List.of("+911111111111", "+912222222222", "+913333333333");
        assertEquals(choose(pool, "+91 98765 43210"), choose(pool, "9876543210"), "same lead, same number");
        Set<String> used = new HashSet<>();
        for (int i = 0; i < 60; i++) used.add(choose(pool, "98765" + String.format("%05d", i * 7919)));
        assertEquals(3, used.size(), "every number gets leads");
    }

    @Test
    @DisplayName("S9: a number answered far less than the others is rested; never all of them")
    void restedNumber() throws Exception {
        List<String> pool = List.of("A", "B", "C");
        var stats = Map.of(
                "A", new AiCallerIdRotation.NumberStats("A", 100, 40),
                "B", new AiCallerIdRotation.NumberStats("B", 100, 10),
                "C", new AiCallerIdRotation.NumberStats("C", 10, 0));
        assertEquals(List.of("A", "C"), usable(pool, stats), "B at 10% vs 40% is rested; C has too few calls to judge");
        var allBad = Map.of("A", new AiCallerIdRotation.NumberStats("A", 100, 0),
                "B", new AiCallerIdRotation.NumberStats("B", 100, 0));
        assertEquals(List.of("A", "B"), usable(List.of("A", "B"), allBad));
    }

    @Test
    @DisplayName("S9: the extra numbers are stored as one value and read back as a list")
    void extraNumbers() {
        assertEquals(List.of("+911111111111", "+912222222222"),
                AiVoiceCarrierService.splitCallerIds("+911111111111, +912222222222"));
        assertTrue(AiVoiceCarrierService.splitCallerIds(null).isEmpty());
        assertFalse(AiVoiceCarrierService.splitCallerIds("").iterator().hasNext());
    }
}
