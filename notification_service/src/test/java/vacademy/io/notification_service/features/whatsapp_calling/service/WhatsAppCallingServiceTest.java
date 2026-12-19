package vacademy.io.notification_service.features.whatsapp_calling.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.CombotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.ProviderCallingCredentials;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.whatsapp_calling.dto.CallingEligibility;
import vacademy.io.notification_service.features.whatsapp_calling.entity.WhatsAppCall;
import vacademy.io.notification_service.features.whatsapp_calling.repository.WhatsAppCallRepository;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class WhatsAppCallingServiceTest {

    private static final String INST = "inst-1";
    private static final String CHANNEL = "1234567890";
    private static final String SDP = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\ns=-\r\n";

    private final ObjectMapper om = new ObjectMapper();
    private final Map<String, WhatsAppCall> store = new ConcurrentHashMap<>();

    private CombotMessageProvider provider;
    private RestTemplate rest;
    private WhatsAppCallingService service;
    private WhatsAppCallRepository repo;
    private final WhatsAppCallAiHandoff aiHandoff = mock(WhatsAppCallAiHandoff.class);
    private NotificationLogRepository logs;

    @BeforeEach
    void setUp() {
        provider = mock(CombotMessageProvider.class);
        rest = mock(RestTemplate.class);
        repo = mock(WhatsAppCallRepository.class);
        ChannelToInstituteMappingRepository mappings = mock(ChannelToInstituteMappingRepository.class);

        when(repo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(store.get(i.<String>getArgument(0))));
        when(repo.save(any(WhatsAppCall.class))).thenAnswer(i -> {
            WhatsAppCall c = i.getArgument(0);
            store.put(c.getId(), c);
            return c;
        });
        ChannelToInstituteMapping m = new ChannelToInstituteMapping();
        m.setChannelId(CHANNEL);
        m.setInstituteId(INST);
        when(mappings.findById(CHANNEL)).thenReturn(Optional.of(m));
        when(provider.callingCredentials(INST))
                .thenReturn(new ProviderCallingCredentials("https://graph.facebook.com/v22.0", "tok", "pn1"));

        logs = mock(NotificationLogRepository.class);
        service = new WhatsAppCallingService(provider, repo, mappings, rest, om, aiHandoff, logs);
    }

    private JsonNode hook(String valueJson) throws Exception {
        return om.readTree("{\"object\":\"whatsapp_business_account\",\"entry\":[{\"changes\":[{\"field\":\"calls\","
                + "\"value\":{\"metadata\":{\"phone_number_id\":\"" + CHANNEL + "\"}," + valueJson + "}}]}]}");
    }

    @Test
    void learnerCallRingsWithTheirOffer() throws Exception {
        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.1\",\"from\":\"919876543210\",\"event\":\"connect\","
                + "\"direction\":\"USER_INITIATED\",\"session\":{\"sdp_type\":\"offer\",\"sdp\":\"" + "v=0" + "\"}}]"));

        WhatsAppCall c = store.get("wacid.1");
        assertEquals(WhatsAppCall.USER_INITIATED, c.getDirection());
        assertEquals(WhatsAppCall.RINGING, c.getStatus());
        assertEquals("919876543210", c.getPhone());
        assertEquals("v=0", c.getSdpOffer());
    }

    @Test
    void directionIsInferredFromSdpTypeWhenMetaOmitsIt() throws Exception {
        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.2\",\"from\":\"911\",\"event\":\"connect\","
                + "\"session\":{\"sdp_type\":\"offer\",\"sdp\":\"v=0\"}}]"));
        assertEquals(WhatsAppCall.USER_INITIATED, store.get("wacid.2").getDirection());
    }

    @Test
    void unansweredLearnerCallBecomesMissedAndDropsSdp() throws Exception {
        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.3\",\"from\":\"911\",\"event\":\"connect\","
                + "\"direction\":\"USER_INITIATED\",\"session\":{\"sdp_type\":\"offer\",\"sdp\":\"v=0\"}}]"));
        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.3\",\"event\":\"terminate\","
                + "\"direction\":\"USER_INITIATED\",\"status\":\"COMPLETED\"}]"));

        WhatsAppCall c = store.get("wacid.3");
        assertEquals(WhatsAppCall.MISSED, c.getStatus());
        assertNull(c.getSdpOffer());
        assertNotNull(c.getEndedAt());
    }

    @Test
    void answeredCallRecordsDuration() throws Exception {
        store.put("wacid.4", WhatsAppCall.builder().id("wacid.4").instituteId(INST).phone("911")
                .direction(WhatsAppCall.BUSINESS_INITIATED).status(WhatsAppCall.INITIATED).build());

        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.4\",\"to\":\"911\",\"event\":\"connect\","
                + "\"direction\":\"BUSINESS_INITIATED\",\"session\":{\"sdp_type\":\"answer\",\"sdp\":\"v=0 answer\"}}]"));
        assertEquals("v=0 answer", store.get("wacid.4").getSdpAnswer());

        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.4\",\"event\":\"terminate\","
                + "\"direction\":\"BUSINESS_INITIATED\",\"status\":\"COMPLETED\",\"start_time\":1700000000,"
                + "\"end_time\":1700000062,\"duration\":62}]"));

        WhatsAppCall c = store.get("wacid.4");
        assertEquals(WhatsAppCall.COMPLETED, c.getStatus());
        assertEquals(62, c.getDurationSeconds());
        assertNull(c.getSdpAnswer());
    }

    @Test
    void failedCallKeepsMetasReason() throws Exception {
        store.put("wacid.5", WhatsAppCall.builder().id("wacid.5").instituteId(INST).phone("911")
                .direction(WhatsAppCall.BUSINESS_INITIATED).status(WhatsAppCall.INITIATED).build());
        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.5\",\"event\":\"terminate\","
                + "\"direction\":\"BUSINESS_INITIATED\",\"status\":\"FAILED\",\"errors\":[{\"code\":138001,"
                + "\"message\":\"Receiver uncallable\",\"error_data\":{\"details\":\"Receiver is not callable\"}}]}]"));

        WhatsAppCall c = store.get("wacid.5");
        assertEquals(WhatsAppCall.FAILED, c.getStatus());
        assertEquals("138001", c.getErrorCode());
        assertEquals("Receiver is not callable", c.getErrorMessage());
    }

    @Test
    void lateRingingStatusDoesNotReopenAFinishedCall() throws Exception {
        store.put("wacid.6", WhatsAppCall.builder().id("wacid.6").instituteId(INST).phone("911")
                .direction(WhatsAppCall.BUSINESS_INITIATED).status(WhatsAppCall.COMPLETED).build());
        service.handleWebhook(hook("\"statuses\":[{\"id\":\"wacid.6\",\"type\":\"call\",\"status\":\"RINGING\","
                + "\"timestamp\":\"1700000000\",\"recipient_id\":\"911\"}]"));
        assertEquals(WhatsAppCall.COMPLETED, store.get("wacid.6").getStatus());
    }

    @Test
    void callStatusesMoveALiveCallThrough() throws Exception {
        store.put("wacid.7", WhatsAppCall.builder().id("wacid.7").instituteId(INST).phone("911")
                .direction(WhatsAppCall.BUSINESS_INITIATED).status(WhatsAppCall.INITIATED).build());
        service.handleWebhook(hook("\"statuses\":[{\"id\":\"wacid.7\",\"type\":\"call\",\"status\":\"RINGING\","
                + "\"timestamp\":\"1700000000\"}]"));
        assertEquals(WhatsAppCall.RINGING, store.get("wacid.7").getStatus());
        service.handleWebhook(hook("\"statuses\":[{\"id\":\"wacid.7\",\"type\":\"call\",\"status\":\"REJECTED\","
                + "\"timestamp\":\"1700000005\"}]"));
        assertEquals(WhatsAppCall.REJECTED, store.get("wacid.7").getStatus());
    }

    @Test
    void anotherInstitutesCallIsNeverTouched() throws Exception {
        store.put("wacid.8", WhatsAppCall.builder().id("wacid.8").instituteId("other").phone("911")
                .direction(WhatsAppCall.BUSINESS_INITIATED).status(WhatsAppCall.RINGING).build());
        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.8\",\"event\":\"terminate\","
                + "\"direction\":\"BUSINESS_INITIATED\",\"status\":\"COMPLETED\"}]"));
        assertEquals(WhatsAppCall.RINGING, store.get("wacid.8").getStatus());
    }

    @Test
    void messageStatusIsNotMistakenForACall() throws Exception {
        JsonNode root = om.readTree("{\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":{\"statuses\":"
                + "[{\"id\":\"wamid.1\",\"status\":\"delivered\"}]}}]}]}");
        assertFalse(WhatsAppCallingService.isCallingPayload(root));
        assertTrue(WhatsAppCallingService.isCallingPayload(hook("\"calls\":[]")));
    }

    @Test
    void aBodyMixingCallsAndMessagesIsNotCallingOnly() throws Exception {
        JsonNode mixed = om.readTree("{\"entry\":[{\"changes\":["
                + "{\"field\":\"calls\",\"value\":{\"calls\":[]}},"
                + "{\"field\":\"messages\",\"value\":{\"messages\":[{\"id\":\"wamid.1\"}]}}]}]}");
        assertTrue(WhatsAppCallingService.isCallingPayload(mixed));
        assertFalse(WhatsAppCallingService.isCallingOnly(mixed));
        assertTrue(WhatsAppCallingService.isCallingOnly(hook("\"calls\":[]")));
        assertFalse(WhatsAppCallingService.isCallingOnly(om.readTree("{\"entry\":[]}")));
    }

    @Test
    void missedAsksForLearnerCallsNobodyAnsweredAndCapsTheLookbackAtAWeek() {
        WhatsAppCall one = WhatsAppCall.builder().id("m1").instituteId(INST).phone("911")
                .direction(WhatsAppCall.USER_INITIATED).status(WhatsAppCall.MISSED).build();
        when(repo.findByInstituteIdAndDirectionAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(INST), eq(WhatsAppCall.USER_INITIATED), eq(WhatsAppCall.MISSED), any()))
                .thenReturn(java.util.List.of(one));

        // since = 0 (a browser that never looked) must not become "everything ever"
        var res = service.missed(INST, 0L);

        assertEquals(1, res.size());
        assertEquals("m1", res.get(0).getId());
        var since = org.mockito.ArgumentCaptor.forClass(java.sql.Timestamp.class);
        verify(repo).findByInstituteIdAndDirectionAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(INST), eq(WhatsAppCall.USER_INITIATED), eq(WhatsAppCall.MISSED), since.capture());
        long weekAgo = System.currentTimeMillis() - WhatsAppCallingService.MISSED_LOOKBACK_MS;
        assertTrue(Math.abs(since.getValue().getTime() - weekAgo) < 5_000);
    }

    @Test
    void missedKeepsALaterSinceAndNeverReturnsSdp() {
        long recent = System.currentTimeMillis() - 60_000;
        WhatsAppCall c = WhatsAppCall.builder().id("m2").instituteId(INST).phone("911")
                .direction(WhatsAppCall.USER_INITIATED).status(WhatsAppCall.MISSED).sdpOffer("v=0 secret").build();
        when(repo.findByInstituteIdAndDirectionAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(any(), any(), any(), any()))
                .thenReturn(java.util.List.of(c));

        var res = service.missed(INST, recent);

        assertNull(res.get(0).getSdpOffer());
        var since = org.mockito.ArgumentCaptor.forClass(java.sql.Timestamp.class);
        verify(repo).findByInstituteIdAndDirectionAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
                any(), any(), any(), since.capture());
        assertEquals(recent, since.getValue().getTime());
    }

    @Test
    void startCallPlacesTheCallAndRemembersWhoDidIt() {
        when(rest.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"messaging_product\":\"whatsapp\",\"calls\":[{\"id\":\"wacid.9\"}]}"));

        var dto = service.startCall(INST, "+91 98765-43210", SDP, "user-1");

        assertEquals("wacid.9", dto.getId());
        assertEquals("919876543210", store.get("wacid.9").getPhone());
        assertEquals("user-1", store.get("wacid.9").getStartedBy());
        verify(rest).exchange(eq("https://graph.facebook.com/v22.0/pn1/calls"), eq(HttpMethod.POST),
                argThat((HttpEntity<?> e) -> e.getBody().toString().contains("to=919876543210")
                        && e.getBody().toString().contains("action=connect")), eq(String.class));
    }

    @Test
    void startCallRejectsAnythingThatIsNotAnSdp() {
        var e = assertThrows(WhatsAppCallingException.class,
                () -> service.startCall(INST, "911", "<script>", "u"));
        assertEquals("BAD_SDP", e.getCode());
        verifyNoInteractions(rest);
    }

    @Test
    void metaRefusalSurfacesItsCode() {
        String body = "{\"error\":{\"message\":\"x\",\"code\":138006,\"error_data\":{\"details\":\"No approved call permission\"}}}";
        when(rest.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "401", new HttpHeaders(),
                        body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));

        var e = assertThrows(WhatsAppCallingException.class, () -> service.startCall(INST, "911", SDP, "u"));
        assertEquals("138006", e.getCode());
        assertEquals("No approved call permission", e.getMessage());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatus());
        assertTrue(store.isEmpty());
    }

    @Test
    void acceptSendsPreAcceptThenAcceptWithTheSameAnswer() {
        store.put("wacid.10", WhatsAppCall.builder().id("wacid.10").instituteId(INST).phone("911")
                .direction(WhatsAppCall.USER_INITIATED).status(WhatsAppCall.RINGING).sdpOffer("v=0").build());
        when(rest.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"success\":true}"));

        var dto = service.acceptCall(INST, "wacid.10", SDP, "user-2");

        assertEquals(WhatsAppCall.ACCEPTED, dto.getStatus());
        assertNull(store.get("wacid.10").getSdpOffer());
        var order = inOrder(rest);
        order.verify(rest).exchange(anyString(), eq(HttpMethod.POST),
                argThat((HttpEntity<?> e) -> e.getBody().toString().contains("action=pre_accept")), eq(String.class));
        order.verify(rest).exchange(anyString(), eq(HttpMethod.POST),
                argThat((HttpEntity<?> e) -> e.getBody().toString().contains("action=accept")), eq(String.class));
    }

    @Test
    void callingIsUnavailableWithoutADirectMetaConnection() {
        when(provider.callingCredentials("inst-2")).thenReturn(null);
        CallingEligibility el = service.eligibility("inst-2", "911");
        assertFalse(el.isAvailable());
        assertNotNull(el.getUnavailableReason());
    }

    @Test
    void eligibilityReadsPermissionAndCallingState() {
        when(rest.exchange(contains("/settings"), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"calling\":{\"status\":\"ENABLED\"}}"));
        when(rest.exchange(contains("/call_permissions"), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"permission\":{\"status\":\"temporary\",\"expiration_time\":1900000000},"
                        + "\"actions\":[{\"action_name\":\"start_call\",\"can_perform_action\":true},"
                        + "{\"action_name\":\"send_call_permission_request\",\"can_perform_action\":false}]}"));

        CallingEligibility el = service.eligibility(INST, "919876543210");

        assertTrue(el.isAvailable());
        assertEquals(Boolean.TRUE, el.getCallingEnabled());
        assertEquals("temporary", el.getPermission());
        assertEquals(1900000000L, el.getPermissionExpiresAt());
        assertTrue(el.isCanStartCall());
        assertFalse(el.isCanRequestPermission());
    }
    @Test
    void eligibilityReportsAPermissionRequestWhatsAppRefusedAfterAccepting() {
        when(rest.exchange(contains("/settings"), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"calling\":{\"status\":\"ENABLED\"}}"));
        when(rest.exchange(contains("/call_permissions"), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"permission\":{\"status\":\"no_permission\"},\"actions\":[]}"));
        NotificationLog refused = new NotificationLog();
        refused.setDeliveryErrorCode("131047");
        refused.setDeliveryErrorMessage("Re-engagement message");
        when(logs.findFirstByInstituteIdAndChannelIdAndNotificationTypeAndDeliveryStatusAndDeliveryUpdatedAtAfterOrderByDeliveryUpdatedAtDesc(
                eq(INST), eq("919876543210"), eq("WHATSAPP_STATUS_EVENT"), eq("FAILED"), any()))
                .thenReturn(Optional.of(refused));

        CallingEligibility asked = service.eligibility(INST, "919876543210", System.currentTimeMillis());
        assertEquals("131047", asked.getPermissionRequestErrorCode());

        // Without an "asked at" moment nothing is looked up, so an old failure is never reported.
        CallingEligibility plain = service.eligibility(INST, "919876543210");
        assertNull(plain.getPermissionRequestErrorCode());
    }

    // ── AI agent answering (WhatsAppCallAiHandoff) ──

    private static final String LEARNER_CALL = "\"calls\":[{\"id\":\"wacid.ai\",\"from\":\"919876543210\","
            + "\"event\":\"connect\",\"direction\":\"USER_INITIATED\",\"session\":{\"sdp_type\":\"offer\",\"sdp\":\"v=0\"}}]";
    private final WhatsAppCallAiHandoff.Signed signed = new WhatsAppCallAiHandoff.Signed("{}", "sha256=x");

    @Test
    void aCallTheAiAnswersNeverRingsInTheInboxAndCannotBePickedUp() throws Exception {
        when(aiHandoff.offer(eq(INST), eq(signed), any(), any())).thenReturn(true);
        service.handleWebhook(hook(LEARNER_CALL), signed);

        WhatsAppCall c = store.get("wacid.ai");
        assertEquals(WhatsAppCallAiHandoff.AI_AGENT, c.getStartedBy());
        assertFalse(service.ringing(INST).stream().anyMatch(d -> "wacid.ai".equals(d.getId())));
        WhatsAppCallingException e = assertThrows(WhatsAppCallingException.class,
                () -> service.acceptCall(INST, "wacid.ai", SDP, "counsellor"));
        assertEquals("CALL_NOT_RINGING", e.getCode());
        assertThrows(WhatsAppCallingException.class, () -> service.rejectCall(INST, "wacid.ai"));
        verifyNoInteractions(rest);

        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.ai\",\"event\":\"terminate\","
                + "\"direction\":\"USER_INITIATED\",\"status\":\"COMPLETED\",\"duration\":30}]"));
        verify(aiHandoff).ended(eq(INST), any(), any());
    }

    @Test
    void whenTheAiDoesNotAnswerTheCallRingsAsBefore() throws Exception {
        when(aiHandoff.offer(any(), any(), any(), any())).thenReturn(false);
        service.handleWebhook(hook(LEARNER_CALL), signed);
        assertNull(store.get("wacid.ai").getStartedBy());

        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.ai\",\"event\":\"terminate\","
                + "\"direction\":\"USER_INITIATED\",\"status\":\"COMPLETED\"}]"));
        verify(aiHandoff, never()).ended(any(), any(), any());
    }

    @Test
    void theAiIsOfferedEachCallOnceAndNeverCallsWePlace() throws Exception {
        service.handleWebhook(hook(LEARNER_CALL), signed);
        service.handleWebhook(hook(LEARNER_CALL), signed);
        verify(aiHandoff, times(1)).offer(any(), any(), any(), any());

        store.put("wacid.out", WhatsAppCall.builder().id("wacid.out").instituteId(INST).phone("911")
                .direction(WhatsAppCall.BUSINESS_INITIATED).status(WhatsAppCall.INITIATED).build());
        service.handleWebhook(hook("\"calls\":[{\"id\":\"wacid.out\",\"to\":\"911\",\"event\":\"connect\","
                + "\"direction\":\"BUSINESS_INITIATED\",\"session\":{\"sdp_type\":\"answer\",\"sdp\":\"v=0\"}}]"), signed);
        verify(aiHandoff, times(1)).offer(any(), any(), any(), any());
    }
}
