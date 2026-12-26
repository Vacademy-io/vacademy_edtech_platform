package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.telephony.publicapi.*;
import vacademy.io.admin_core_service.features.telephony.publicapi.entity.AiCallApiCall;
import vacademy.io.admin_core_service.features.telephony.publicapi.repository.AiCallApiCallRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ZohoCrmSyncServiceTest {

    private final ZohoCrmStore store = mock(ZohoCrmStore.class);
    private final ZohoCrmClient zoho = mock(ZohoCrmClient.class);
    private final AiCallingApiService calls = mock(AiCallingApiService.class);
    private final AiCallingApiViews views = mock(AiCallingApiViews.class);
    private final AiCallApiCallRepository repo = mock(AiCallApiCallRepository.class);
    private final ZohoCrmChatService chats = mock(ZohoCrmChatService.class);
    private final ZohoCrmSyncService service = new ZohoCrmSyncService(store, zoho, new ZohoCrmAccess("*"), calls, views, repo, chats);
    private final Instant now = Instant.now();

    private ZohoCrmConnection conn(int limit, Instant since, Instant cursor) {
        return new ZohoCrmConnection("inst", "CONNECTED", "org", "Org", "https://accounts.zoho.com",
                "https://www.zohoapis.com", "r", "a", now, "Leads", "agent", "91", true, since, true, limit, true,
                Map.of("city", "City"), Map.of("Interested", "Contacted"), cursor, null, null, "u", null, null,
                Map.of("Interested", "flow"), Map.of());
    }

    private JsonNode page(String... idAgeMinutesPhone) {
        StringBuilder b = new StringBuilder("{\"data\":[");
        for (int i = 0; i < idAgeMinutesPhone.length; i += 3) {
            b.append(i == 0 ? "" : ",").append("{\"id\":\"").append(idAgeMinutesPhone[i]).append("\",\"Last_Name\":\"L\",\"City\":\"Pune\",\"Created_Time\":\"")
                    .append(ZohoCrmMapping.zohoTime(now.minus(Duration.ofMinutes(Long.parseLong(idAgeMinutesPhone[i + 1])))))
                    .append("\",\"Phone\":\"").append(idAgeMinutesPhone[i + 2]).append("\"}");
        }
        try {
            return new ObjectMapper().readTree(b + "],\"info\":{\"more_records\":false}}");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void claims() {
        when(store.claim(any(), anyString(), any())).thenAnswer(i -> Optional.of("row-" + i.getArgument(1)));
        when(calls.createCall(any(), any(), anyBoolean(), anyString())).thenReturn(Map.of("id", "call_1"));
    }

    @Test
    void callsNewLeadsOldestFirstAndNeverOnesMadeBeforeItWasSwitchedOn() {
        when(zoho.newest(any(), anyList(), eq(1))).thenReturn(page("c", "1", "9876543210", "b", "5", "9876543211", "old", "90", "9876543212"));
        service.pollOne(conn(50, now.minus(Duration.ofMinutes(30)), null));
        ArgumentCaptor<AiCallingApiService.CallInput> in = ArgumentCaptor.forClass(AiCallingApiService.CallInput.class);
        verify(calls, times(2)).createCall(any(), in.capture(), eq(true), anyString());
        assertEquals(List.of("b", "c"), in.getAllValues().stream().map(AiCallingApiService.CallInput::externalId).toList());
        assertEquals("+919876543211", in.getAllValues().get(0).phoneNumber());
        assertEquals(Map.of("city", "Pune"), in.getAllValues().get(0).variables());
    }

    @Test
    void aLeadAlreadyClaimedIsNotCalledAgain() {
        when(zoho.newest(any(), anyList(), eq(1))).thenReturn(page("a", "1", "9876543210"));
        when(store.claim(any(), eq("a"), any())).thenReturn(Optional.empty());
        service.pollOne(conn(50, now.minus(Duration.ofHours(1)), null));
        verify(calls, never()).createCall(any(), any(), anyBoolean(), any());
    }

    @Test
    void dailyLimitStopsThePassAndKeepsTheRestForLater() {
        when(zoho.newest(any(), anyList(), eq(1))).thenReturn(page("c", "1", "9876543210", "b", "2", "9876543211", "a", "3", "9876543212"));
        when(store.placedSince(anyString(), any())).thenReturn(9);
        service.pollOne(conn(10, now.minus(Duration.ofHours(1)), null));
        verify(calls, times(1)).createCall(any(), any(), anyBoolean(), any());
        verify(store).release("row-b");
        verify(store, never()).claim(any(), eq("c"), any());
        ArgumentCaptor<Instant> cursor = ArgumentCaptor.forClass(Instant.class);
        verify(store).recordPoll(eq("inst"), cursor.capture(), contains("Daily limit"));
        assertTrue(cursor.getValue().isBefore(now.minus(Duration.ofSeconds(150))), "the cursor stays at the last lead handled");
    }

    @Test
    void badNumberIsSkippedButOutOfCreditsStops() {
        when(zoho.newest(any(), anyList(), eq(1))).thenReturn(page("b", "1", "9876543210", "a", "2", "123"));
        when(calls.createCall(any(), any(), anyBoolean(), anyString()))
                .thenThrow(new AiCallingApiException(HttpStatus.PAYMENT_REQUIRED, "insufficient_credits", "No credits"));
        service.pollOne(conn(50, now.minus(Duration.ofHours(1)), null));
        verify(store).finish("row-a", "SKIPPED", "No usable phone number.");
        verify(store).release("row-b");
        verify(store).recordPoll(eq("inst"), any(), eq("No credits"));
    }

    @Test
    void leadsOlderThanTwoDaysAreNeverRung() {
        Instant floor = ZohoCrmSyncService.floor(conn(50, now.minus(Duration.ofDays(9)), now.minus(Duration.ofDays(5))), now);
        assertEquals(now.minus(Duration.ofHours(48)), floor);
    }

    private ZohoCrmStore.CallRow row(String steps) {
        return new ZohoCrmStore.CallRow("row", "inst", "org", "Leads", "9", "Asha", "call_1", "CALLING", null, steps, 0, now);
    }

    private void finishedCall() {
        when(store.connection("inst")).thenReturn(Optional.of(conn(50, now, null)));
        when(repo.findByIdAndInstituteId("call_1", "inst")).thenReturn(Optional.of(new AiCallApiCall()));
        when(views.call(any(AiCallApiCall.class), eq(false))).thenReturn(ZohoCrmMappingTest.call(
                Map.of("disposition", "Interested", "summary", "Keen", "follow_up", "CALL")));
    }

    @Test
    void writesNoteCallStatusAndTask() {
        finishedCall();
        service.writeBack(row(""));
        verify(zoho).create(any(), eq("Notes"), any());
        verify(zoho).create(any(), eq("Calls"), any());
        verify(zoho).update(any(), eq("Leads"), eq("9"), eq(Map.of("Lead_Status", "Contacted")));
        verify(zoho).create(any(), eq("Tasks"), any());
        verify(store).finish("row", "WRITTEN", null);
        verify(chats, times(1)).afterCall(any(), any(), any());
    }

    @Test
    void aRetryDoesNotRepeatWhatZohoAlreadyHas() {
        finishedCall();
        doThrow(new ZohoCrmException("busy", false, true)).when(zoho).create(any(), eq("Calls"), any());
        service.writeBack(row(""));
        verify(store).stepDone("row", "whatsapp,note");
        verify(store).retryAt(eq("row"), eq(1), any(), eq("busy"));
        clearInvocations(zoho);
        doNothing().when(zoho).create(any(), eq("Calls"), any());
        service.writeBack(row("whatsapp,note"));
        verify(zoho, never()).create(any(), eq("Notes"), any());
        verify(store).finish("row", "WRITTEN", null);
        verify(chats, times(1)).afterCall(any(), any(), any());
    }

    @Test
    void oneRefusedPartDoesNotLoseTheRest() {
        finishedCall();
        doThrow(new ZohoCrmException("Zoho refused: bad status", false, false)).when(zoho).update(any(), any(), any(), any());
        service.writeBack(row(""));
        verify(zoho).create(any(), eq("Tasks"), any());
        verify(store).finish(eq("row"), eq("WRITTEN"), contains("bad status"));
    }

    private ZohoCrmConnection messaging(boolean alsoCalls, Instant callsSince, Instant messagesSince) {
        return new ZohoCrmConnection("inst", "CONNECTED", "org", "Org", "https://accounts.zoho.com",
                "https://www.zohoapis.com", "r", "a", now, "Leads", alsoCalls ? "agent" : null, "91", alsoCalls, callsSince,
                false, 50, true, Map.of(), Map.of(), null, null, null, "u", "flow", messagesSince, Map.of(), Map.of());
    }

    @Test
    void whatsappAloneMessagesNewLeadsWithoutCallingThem() {
        when(zoho.newest(any(), anyList(), eq(1))).thenReturn(page("a", "1", "9876543210", "old", "90", "9876543211"));
        service.pollOne(messaging(false, null, now.minus(Duration.ofMinutes(30))));
        verify(chats, times(1)).newRecord(any(), argThat(r -> "a".equals(r.path("id").asText())));
        verifyNoInteractions(calls);
        verify(store).recordPoll(eq("inst"), notNull(), isNull());
    }

    @Test
    void eachOfTheTwoStartsFromWhenItWasSwitchedOn() {
        when(zoho.newest(any(), anyList(), eq(1))).thenReturn(page("new", "1", "9876543210", "before", "20", "9876543211"));
        service.pollOne(messaging(true, now.minus(Duration.ofHours(1)), now.minus(Duration.ofMinutes(10))));
        verify(chats, times(1)).newRecord(any(), any());
        verify(calls, times(2)).createCall(any(), any(), anyBoolean(), any());

        clearInvocations(chats, calls);
        service.pollOne(messaging(true, now.minus(Duration.ofMinutes(10)), now.minus(Duration.ofHours(1))));
        verify(chats, times(2)).newRecord(any(), any());
        verify(calls, times(1)).createCall(any(), any(), anyBoolean(), any());
    }
}
