package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ZohoCrmMappingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void phoneNumbersAsPeopleTypeThem() {
        for (String ok : new String[]{"9876543210", "09876543210", "919876543210", "+91 98765-43210", "0091 9876543210", "(98765) 43210"}) {
            assertEquals("+919876543210", ZohoCrmMapping.toE164(ok, "91"), ok);
        }
        for (String bad : new String[]{null, "", "98765", "98765432101", "+91 98765", "not a phone", "0000000000"}) {
            assertNull(ZohoCrmMapping.toE164(bad, "91"), String.valueOf(bad));
        }
        assertEquals("+14155550123", ZohoCrmMapping.toE164("+1 415 555 0123", "91"));
        assertEquals("+971501234567", ZohoCrmMapping.toE164("0501234567", "971"));
    }

    @Test
    void mobileIsPreferredAndAnUnusableOneFallsBackToPhone() throws Exception {
        assertEquals("+919876543210", ZohoCrmMapping.phoneOf(
                JSON.readTree("{\"Mobile\":\"123\",\"Phone\":\"9876543210\"}"), "91"));
    }

    @Test
    void secretsGoOnlyToZohoHosts() {
        assertEquals("https://accounts.zoho.in", ZohoCrmMapping.trustedOrigin("https://accounts.zoho.in", ZohoCrmMapping.ACCOUNTS_HOSTS));
        for (String bad : new String[]{"https://evil.com", "http://accounts.zoho.com", "https://accounts.zoho.com.evil.com",
                "https://accounts.zoho.com@evil.com", "https://accounts.zoho.com:8443", "https://evil.com/accounts.zoho.com", null, "::"}) {
            assertNull(ZohoCrmMapping.trustedOrigin(bad, ZohoCrmMapping.ACCOUNTS_HOSTS), String.valueOf(bad));
        }
    }

    static Map<String, Object> call(Map<String, Object> outcome) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", "call_1");
        c.put("status", "completed");
        c.put("duration_seconds", 142);
        c.put("dialed_at", "2026-12-11T05:00:00Z");
        c.put("outcome", outcome);
        return c;
    }

    @Test
    void leadsLinkThroughWhatIdAndContactsThroughWhoId() {
        Map<String, Object> lead = ZohoCrmMapping.callActivity("Leads", "9", "Asha", call(Map.of("summary", "Keen")));
        assertEquals(Map.of("id", "9"), lead.get("What_Id"));
        assertEquals("Leads", lead.get("$se_module"));
        assertEquals("02:22", lead.get("Call_Duration"));
        assertEquals("2026-12-11T10:30:00+05:30", lead.get("Call_Start_Time"));
        Map<String, Object> contact = ZohoCrmMapping.callActivity("Contacts", "9", null, call(Map.of()));
        assertEquals(Map.of("id", "9"), contact.get("Who_Id"));
        assertFalse(contact.containsKey("What_Id"));
    }

    @Test
    void taskOnlyWhenAFollowUpIsWanted() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        assertNull(ZohoCrmMapping.task("Leads", "9", "A", call(Map.of("follow_up", "SKIP")), ist));
        Map<String, Object> t = ZohoCrmMapping.task("Leads", "9", "A", call(Map.of("callback_requested", true,
                "meeting", Map.of("at", "2026-12-14T20:00:00Z"))), ist);
        assertEquals("2026-12-15", t.get("Due_Date"), "the date is the Indian one");
    }

    @Test
    void statusChangesOnlyWhenMappedAndTrustworthy() {
        Map<String, String> map = Map.of("Interested", "Contacted");
        assertEquals("Contacted", ZohoCrmMapping.mappedStatus(call(Map.of("disposition", "interested")), map));
        assertNull(ZohoCrmMapping.mappedStatus(call(Map.of("disposition", "Busy")), map));
        assertNull(ZohoCrmMapping.mappedStatus(call(Map.of("disposition", "Interested", "call_quality", "failed")), map));
        assertNull(ZohoCrmMapping.mappedStatus(call(null), map));
    }

    @Test
    void noteForACallNobodyAnswered() {
        Map<String, Object> c = call(null);
        c.put("status", "no_answer");
        assertTrue(String.valueOf(ZohoCrmMapping.note("Leads", "9", c).get("Note_Content")).contains("Not connected: no answer"));
    }

    @Test
    void aTestCallThatEndedAtOnceIsNotLoggedAsEndingInTheFuture() {
        Map<String, Object> call = new java.util.HashMap<>(call(Map.of("summary", "Keen", "answers", Map.of("mock", true, "City", "Pune"))));
        call.put("dialed_at", java.time.Instant.now().toString());
        Map<String, Object> m = ZohoCrmMapping.callActivity("Leads", "9", "Asha", call);
        java.time.Instant start = java.time.OffsetDateTime.parse(String.valueOf(m.get("Call_Start_Time"))).toInstant();
        assertTrue(start.plusSeconds(ZohoCrmMapping.seconds(call)).isBefore(java.time.Instant.now()));
        String note = String.valueOf(ZohoCrmMapping.note("Leads", "9", call).get("Note_Content"));
        assertTrue(note.contains("City: Pune") && !note.contains("mock"));
    }

    @Test
    void theNoteReadsAsPlainWords() {
        assertEquals("What does their business do",
                ZohoCrmMapping.questionLabel("What does their business do (type of business, what they sell or offer)?"));
        assertEquals("City", ZohoCrmMapping.questionLabel("City"));
        assertEquals("Fee (yearly) agreed", ZohoCrmMapping.questionLabel("Fee (yearly) agreed?"));
        assertEquals("(?)", ZohoCrmMapping.questionLabel("(?)"));
        String note = String.valueOf(ZohoCrmMapping.note("Leads", "9", call(Map.of("disposition", "Likely_Interested",
                "answers", Map.of("Budget (in rupees)?", "5000")))).get("Note_Content"));
        assertTrue(note.contains("Result: Likely Interested") && note.contains("Budget: 5000"), note);
    }
}
