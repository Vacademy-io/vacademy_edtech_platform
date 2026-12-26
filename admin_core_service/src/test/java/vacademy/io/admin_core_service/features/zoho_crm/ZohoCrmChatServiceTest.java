package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ZohoCrmChatServiceTest {

    private final ObjectMapper json = new ObjectMapper();
    private final ZohoCrmChatStore chats = mock(ZohoCrmChatStore.class);
    private final ZohoCrmStore store = mock(ZohoCrmStore.class);
    private final ZohoCrmClient zoho = mock(ZohoCrmClient.class);
    private final ZohoWhatsAppClient whatsapp = mock(ZohoWhatsAppClient.class);
    private final ZohoCrmChatService service = new ZohoCrmChatService(chats, store, zoho, new ZohoCrmAccess("*"), whatsapp);
    private final Instant now = Instant.now();

    @BeforeEach
    void setUp() {
        connect(false);
    }

    private ZohoCrmConnection connect(boolean testMode) {
        ZohoCrmConnection c = new ZohoCrmConnection("inst", "CONNECTED", "org", "Org", "https://accounts.zoho.com",
                "https://www.zohoapis.com", "r", "a", now, "Leads", "agent", "91", true, now, testMode, 5, true,
                Map.of("city", "City"), Map.of("whatsapp_replied", "Contacted"), null, null, null, "u", "flow", now,
                Map.of("Likely_Interested", "brochure", "not_connected", "missed"), Map.of("cf1", "Budget"));
        when(store.connection("inst")).thenReturn(Optional.of(c));
        return c;
    }

    private ZohoCrmChatStore.ChatRow row(int hoursOld, String steps, int noted) {
        Instant at = now.minus(Duration.ofHours(hoursOld));
        return new ZohoCrmChatStore.ChatRow("row", "inst", "org", "Leads", "9", "Asha", "NEW_LEAD", "flow", "+919876543210",
                Map.of("city", "Pune"), "sess", "CHATTING", null, steps, noted, at, at);
    }

    private JsonNode chat(boolean open, int quietMinutes, boolean handover, String... lines) throws Exception {
        StringBuilder m = new StringBuilder();
        boolean replied = false;
        for (String l : lines) {
            String[] p = l.split(":");
            replied |= p[0].equals("CONTACT");
            m.append(m.length() == 0 ? "" : ",").append("{\"from\":\"").append(p[0]).append("\",\"text\":\"").append(p[1]).append("\"}");
        }
        return json.readTree("{\"open\":" + open + ",\"replied\":" + replied + ",\"lastMessageAt\":\""
                + now.minus(Duration.ofMinutes(quietMinutes)) + "\",\"messages\":[" + m + "],\"answers\":[{\"key\":\"cf1\","
                + "\"label\":\"Budget\",\"value\":\"5 lakh\"}],\"handover\":"
                + (handover ? "{\"reason\":\"NO_CONTEXT\",\"message\":\"Any discount?\"}" : "null") + "}");
    }

    private static Map<String, Object> call(String status, String disposition) {
        Map<String, Object> c = new HashMap<>(Map.of("status", status, "phone_number", "+919876543210",
                "variables", Map.of("city", "Pune"), "contact", Map.of("email", "a@b.in")));
        if (disposition != null) c.put("outcome", Map.of("disposition", disposition, "summary", "Wants fees"));
        return c;
    }

    @Test
    void theResultOfTheCallPicksTheFlow() {
        Map<String, String> flows = Map.of("Likely_Interested", "brochure", "not_connected", "missed");
        assertEquals("brochure", ZohoCrmChatService.flowFor(call("completed", "Likely_Interested"), flows));
        assertNull(ZohoCrmChatService.flowFor(call("completed", "Not_Interested"), flows));
        assertEquals("missed", ZohoCrmChatService.flowFor(call("no_answer", null), flows));
        assertNull(ZohoCrmChatService.flowFor(call("canceled", null), flows));

        service.afterCall(connect(false), new ZohoCrmStore.CallRow("c", "inst", "org", "Leads", "9", "Asha", "call", "CALLING",
                null, "", 0, now), call("completed", "Likely_Interested"));
        verify(chats).queue(any(), eq("Leads"), eq("9"), eq("Asha"), eq("AFTER_CALL"), eq("brochure"), eq("+919876543210"),
                eq(Map.of("city", "Pune", "email", "a@b.in", "call_result", "Likely Interested", "call_summary", "Wants fees")));
    }

    @Test
    void startingFollowsWhatWhatsAppSaid() throws Exception {
        when(whatsapp.start(any(), any(), any(), any(), any(), any())).thenReturn(json.readTree("{\"status\":\"STARTED\",\"sessionId\":\"s\"}"),
                json.readTree("{\"status\":\"BUSY\",\"reason\":\"busy\"}"), json.readTree("{\"status\":\"OPTED_OUT\",\"reason\":\"stop\"}"),
                json.readTree("{\"status\":\"SEND_FAILED\",\"reason\":\"refused\"}")).thenThrow(new ZohoWhatsAppClient.Refused("off"));
        for (int i = 0; i < 5; i++) service.start(row(0, "", 0));
        verify(whatsapp, times(5)).start("inst", "flow", "+919876543210", "Asha", Map.of("city", "Pune"), "zoho:org:Leads:9:NEW_LEAD");
        verify(chats).started(eq("row"), eq("s"), any());
        verify(chats).later(eq("row"), any(), eq("busy"));
        verify(chats).finish("row", "SKIPPED", "stop");
        verify(chats).finish("row", "FAILED", "refused");
        verify(chats).finish("row", "FAILED", "off");
    }

    @Test
    void nobodyIsMessagedInTestModeOverTheLimitOrTooLate() {
        when(chats.startedSince(any(), any())).thenReturn(5);
        service.start(row(0, "", 0));
        service.start(row(49, "", 0));
        connect(true);
        service.start(row(0, "", 0));
        verifyNoInteractions(whatsapp);
        verify(chats).later(eq("row"), any(), contains("limit"));
        verify(chats, times(2)).finish(eq("row"), eq("SKIPPED"), any());
    }

    @Test
    void aReplyMovesTheStatusAndAHandOverMakesATaskAtOnceButOnlyOnce() throws Exception {
        when(whatsapp.outcome("inst", "sess")).thenReturn(chat(true, 1, true, "BOT:Hello", "CONTACT:Any discount?"));
        service.follow(row(1, "", 0), now);
        verify(zoho).update(any(), eq("Leads"), eq("9"), eq(Map.of("Lead_Status", "Contacted")));
        verify(zoho).create(any(), eq("Tasks"), argThat(t -> String.valueOf(t.get("Description")).contains("Any discount?")));
        verify(zoho, never()).create(any(), eq("Notes"), any());

        service.follow(row(1, "status,task", 0), now);
        verify(zoho, times(1)).update(any(), any(), any(), any());
        verify(zoho, times(1)).create(any(), any(), any());
    }

    @Test
    void aQuietChatIsSavedWithItsAnswersAndLaterTalkAddsOnlyWhatIsNew() throws Exception {
        when(whatsapp.outcome("inst", "sess")).thenReturn(chat(false, 31, false, "BOT:Hello", "CONTACT:Hi", "TEAM:Welcome"));
        service.follow(row(2, "status", 0), now);
        verify(zoho).update(any(), eq("Leads"), eq("9"), eq(Map.of("Budget", "5 lakh")));
        ArgumentCaptor<Map<String, Object>> note = ArgumentCaptor.captor();
        verify(zoho).create(any(), eq("Notes"), note.capture());
        assertEquals("Budget: 5 lakh\n\nAssistant: Hello\nCustomer: Hi\nTeam: Welcome", note.getValue().get("Note_Content"));
        verify(chats).noted("row", 3);
        verify(chats).finish("row", "WRITTEN", null);

        service.follow(row(2, "status", 2), now);
        verify(zoho, times(2)).create(any(), eq("Notes"), note.capture());
        assertEquals("Team: Welcome", note.getValue().get("Note_Content"));
    }

    @Test
    void noReplyIsNotedAfterADayAndTheChatIsStillWatched() throws Exception {
        when(whatsapp.outcome("inst", "sess")).thenReturn(chat(true, 60, false, "BOT:Hello"), chat(true, 25 * 60, false, "BOT:Hello"));
        service.follow(row(1, "", 0), now);
        verifyNoInteractions(zoho);
        service.follow(row(25, "", 0), now);
        verify(zoho).create(any(), eq("Notes"), argThat(n -> String.valueOf(n.get("Note_Content")).contains("No reply yet.")));
        verify(chats, never()).finish(any(), any(), any());
        service.follow(row(24 * 8, "", 1), now);
        verify(chats).finish("row", "WRITTEN", null);
    }

    @Test
    void aFieldZohoRefusesDoesNotLoseTheNote() throws Exception {
        when(whatsapp.outcome("inst", "sess")).thenReturn(chat(false, 31, false, "BOT:Hello", "CONTACT:Hi"));
        ZohoCrmException no = mock(ZohoCrmException.class);
        when(no.getMessage()).thenReturn("Zoho refused: Budget");
        doThrow(no).when(zoho).update(any(), any(), any(), any());
        service.follow(row(2, "status", 0), now);
        verify(zoho).create(any(), eq("Notes"), any());
        verify(chats).finish("row", "WRITTEN", "Zoho refused: Budget");
    }

    @Test
    void aLongChatKeepsItsNewestLines() throws Exception {
        String[] lines = new String[200];
        for (int i = 0; i < 200; i++) lines[i] = "CONTACT:line" + i + " " + "x".repeat(900);
        String note = String.valueOf(ZohoCrmMapping.chatNote("Leads", "9", chat(true, 1, false, lines), 0).get("Note_Content"));
        assertTrue(note.contains("line199") && !note.contains("line0 ") && note.contains("left out"));
        assertTrue(note.length() <= ZohoCrmMapping.MAX_NOTE, "" + note.length());
        assertFalse(List.of(note.split("\n")).get(note.split("\n").length - 1).isEmpty());
    }
}
