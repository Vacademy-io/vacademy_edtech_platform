package vacademy.io.notification_service.features.chatbot_flow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.notification_service.features.chatbot_flow.dto.FlowStartRequest;
import vacademy.io.notification_service.features.chatbot_flow.dto.FlowStartResult.Status;
import vacademy.io.notification_service.features.chatbot_flow.engine.ChatbotFlowEngine;
import vacademy.io.notification_service.features.chatbot_flow.engine.ChatbotNodeExecutor;
import vacademy.io.notification_service.features.chatbot_flow.engine.FlowExecutionContext;
import vacademy.io.notification_service.features.chatbot_flow.engine.NodeExecutionResult;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotDelayTask;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlow;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowEdge;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowNode;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowSession;
import vacademy.io.notification_service.features.chatbot_flow.repository.*;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotFlowStartService;
import vacademy.io.notification_service.features.chatbot_flow.service.UserLookupService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppOptOutStore;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppSendFailureService;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Starting a flow from our side, with the real engine: only the database and WhatsApp are faked. */
class ChatbotFlowStartServiceTest {

    private final ChatbotFlowRepository flows = mock(ChatbotFlowRepository.class);
    private final ChatbotFlowNodeRepository nodes = mock(ChatbotFlowNodeRepository.class);
    private final ChatbotFlowEdgeRepository edges = mock(ChatbotFlowEdgeRepository.class);
    private final ChatbotFlowSessionRepository sessions = mock(ChatbotFlowSessionRepository.class);
    private final ChatbotDelayTaskRepository delays = mock(ChatbotDelayTaskRepository.class);
    private final ChannelToInstituteMappingRepository channels = mock(ChannelToInstituteMappingRepository.class);
    private final ChatbotEscalationRepository escalations = mock(ChatbotEscalationRepository.class);
    private final NotificationLogRepository logs = mock(NotificationLogRepository.class);
    private final WhatsAppOptOutStore optOuts = mock(WhatsAppOptOutStore.class);
    private final List<ChatbotFlowSession> saved = new ArrayList<>();
    /** "nodeType:text the step was given", in order. */
    private final List<String> ran = new ArrayList<>();
    private boolean refuse;
    private ChatbotFlowEngine engine;
    private ChatbotFlowStartService service;
    private final ChatbotFlow flow = ChatbotFlow.builder().id("f").instituteId("i").name("Welcome").status("ACTIVE")
            .channelType("WHATSAPP_META").build();

    @BeforeEach
    void setUp() {
        when(flows.findById("f")).thenReturn(Optional.of(flow));
        when(sessions.save(any())).thenAnswer(x -> keep(x.getArgument(0)));
        when(sessions.saveAndFlush(any())).thenAnswer(x -> keep(x.getArgument(0)));
        when(sessions.findByInstituteIdAndExternalRef(any(), any())).thenAnswer(x -> saved.stream()
                .filter(s -> x.getArgument(1).equals(s.getExternalRef())).findFirst());
        when(sessions.findFirstByInstituteIdAndUserPhoneAndStatusOrderByLastActivityAtDesc(any(), any(), any()))
                .thenAnswer(x -> saved.stream().filter(s -> s.getUserPhone().equals(x.getArgument(1))
                        && s.getStatus().equals(x.getArgument(2))).findFirst());
        when(sessions.findById(any())).thenAnswer(x -> saved.stream().filter(s -> x.getArgument(0).equals(s.getId())).findFirst());
        ChannelToInstituteMapping ch = new ChannelToInstituteMapping();
        ch.setChannelId("biz");
        ch.setChannelType("WHATSAPP_META");
        when(channels.findAllByInstituteId("i")).thenReturn(List.of(ch));

        ChatbotNodeExecutor any = new ChatbotNodeExecutor() {
            @Override
            public boolean canHandle(String type) {
                return true;
            }

            @Override
            public NodeExecutionResult execute(ChatbotFlowNode n, ChatbotFlowSession s, String text, FlowExecutionContext c) {
                ran.add(n.getNodeType() + ":" + text);
                return switch (n.getNodeType()) {
                    case "SEND_TEMPLATE" -> NodeExecutionResult.builder().success(!refuse).errorMessage(refuse ? "Refused" : null).build();
                    case "AI_RESPONSE" -> NodeExecutionResult.builder().success(true).waitForInput(true).build();
                    case "DELAY" -> NodeExecutionResult.builder().success(true).scheduleDelay(true)
                            .delayUntil(Timestamp.from(Instant.now().plusSeconds(60))).build();
                    default -> NodeExecutionResult.builder().success(true).build();
                };
            }
        };
        engine = new ChatbotFlowEngine(flows, nodes, edges, sessions, delays, mock(NotificationLogRepository.class),
                List.of(any), new ObjectMapper(), mock(UserLookupService.class), mock(WhatsAppSendFailureService.class), optOuts);
        service = new ChatbotFlowStartService(flows, nodes, edges, sessions, delays, channels, escalations, logs,
                optOuts, engine, new ObjectMapper());
    }

    private ChatbotFlowSession keep(ChatbotFlowSession s) {
        if (s.getId() == null) s.setId("s" + saved.size());
        if (!saved.contains(s)) saved.add(s);
        return s;
    }

    /** trigger → each type in turn */
    private void flowOf(String... types) {
        ChatbotFlowNode prev = node("n0", "TRIGGER");
        when(nodes.findByFlowIdAndNodeType("f", "TRIGGER")).thenReturn(List.of(prev));
        for (int i = 0; i < types.length; i++) {
            ChatbotFlowNode n = node("n" + (i + 1), types[i]);
            when(edges.findBySourceNodeIdOrderBySortOrder(prev.getId())).thenReturn(List.of(
                    ChatbotFlowEdge.builder().id("e" + i).flowId("f").sourceNodeId(prev.getId()).targetNodeId(n.getId()).build()));
            prev = n;
        }
    }

    private ChatbotFlowNode node(String id, String type) {
        ChatbotFlowNode n = ChatbotFlowNode.builder().id(id).flowId("f").nodeType(type).name(type).config("{}").build();
        when(nodes.findById(id)).thenReturn(Optional.of(n));
        return n;
    }

    private static FlowStartRequest request(String ref) {
        return new FlowStartRequest("i", "f", "+91 98765 43210", "Asha", Map.of("city", "Pune", "__x", "no"), "ZOHO_CRM", ref);
    }

    private void reply(String text) {
        assertTrue(engine.handleIncomingMessage("i", "WHATSAPP_META", "919876543210", text, "biz", "text", null, null, null));
    }

    @Test
    void theAiWaitsForAReplyAndThenAnswersIt() {
        flowOf("SEND_TEMPLATE", "AI_RESPONSE");
        assertEquals(Status.STARTED, service.start(request("r1")).status());
        assertEquals(List.of("SEND_TEMPLATE:null"), ran);
        assertTrue(saved.get(0).getContext().contains("Pune") && !saved.get(0).getContext().contains("__x"));

        reply("What are the fees?");
        reply("And timings?");
        assertEquals(List.of("SEND_TEMPLATE:null", "AI_RESPONSE:What are the fees?", "AI_RESPONSE:And timings?"), ran);
    }

    @Test
    void aFollowUpTemplateAfterADelayNeedsNoReplyAndAReplyMeanwhileDoesNotDoubleIt() {
        flowOf("SEND_TEMPLATE", "DELAY", "SEND_TEMPLATE", "AI_RESPONSE");
        service.start(request("r1"));
        reply("ok");
        verify(delays, times(1)).save(any());
        engine.resumeAfterDelay(ChatbotDelayTask.builder().id("d").sessionId("s0").nextNodeId("n2").build());
        assertEquals(List.of("SEND_TEMPLATE:null", "DELAY:null", "SEND_TEMPLATE:null"), ran);
        reply("yes");
        assertEquals("AI_RESPONSE:yes", ran.get(ran.size() - 1));
    }

    @Test
    void afterStopAWaitingFollowUpIsNotSent() {
        flowOf("SEND_TEMPLATE", "DELAY", "SEND_TEMPLATE");
        service.start(request("r1"));
        when(optOuts.isOptedOut("i", "919876543210")).thenReturn(true);
        engine.resumeAfterDelay(ChatbotDelayTask.builder().id("d").sessionId("s0").nextNodeId("n2").build());
        assertEquals(List.of("SEND_TEMPLATE:null", "DELAY:null"), ran);
        assertEquals("COMPLETED", saved.get(0).getStatus());
        assertEquals(Status.OPTED_OUT, service.start(request("r2")).status());
    }

    @Test
    void theSameReferenceNeverMessagesTwice() {
        flowOf("SEND_TEMPLATE", "AI_RESPONSE");
        service.start(request("r1"));
        assertEquals(Status.ALREADY_STARTED, service.start(request("r1")).status());
        reply("hi");
        assertEquals(Status.BUSY, service.start(request("r2")).status());
        assertEquals(List.of("SEND_TEMPLATE:null", "AI_RESPONSE:hi"), ran);
    }

    @Test
    void aNewerMessageReplacesOneNobodyAnswered() {
        flowOf("SEND_TEMPLATE", "AI_RESPONSE");
        service.start(request("r1"));
        assertEquals(Status.STARTED, service.start(request("r2")).status());
        assertEquals("TIMED_OUT", saved.get(0).getStatus());
        reply("hi");
        assertEquals("AI_RESPONSE:hi", ran.get(ran.size() - 1));
    }

    @Test
    void theOutcomeCarriesTheChatTheAnswersAndTheHandOver() {
        flowOf("SEND_TEMPLATE", "ASK_FIELD");
        nodes.findById("n2").orElseThrow().setConfig("{\"customFieldId\":\"cf1\",\"fieldName\":\"Budget\"}");
        ChatbotFlowNode ask = nodes.findById("n2").orElseThrow();
        when(nodes.findByFlowIdAndNodeType("f", "ASK_FIELD")).thenReturn(List.of(ask));
        when(flows.findByInstituteIdOrderByUpdatedAtDesc("i")).thenReturn(List.of(flow));
        assertEquals("Budget", service.startable("i").get(0).questions().get(0).label());

        service.start(request("r1"));
        saved.get(0).setContext("{\"__lead_fields\":{\"cf1\":\"5 lakh\"},\"__lead_field_labels\":{\"cf1\":\"Budget\"}}");
        saved.get(0).setStartedAt(Timestamp.from(Instant.now().minusSeconds(60)));
        when(logs.findByChannelIdAndNotificationTypeInOrderByNotificationDateAsc(eq("919876543210"), any())).thenReturn(List.of(
                log("i", "WHATSAPP_MESSAGE_INCOMING", "earlier chat", 300), log("i", "WHATSAPP_MESSAGE_OUTGOING", "Hello", 50),
                log("other", "WHATSAPP_MESSAGE_INCOMING", "another company", 40), log("i", "WHATSAPP_MESSAGE_INCOMING", "Hi", 30)));
        when(escalations.findFirstBySessionIdOrderByCreatedAtDesc("s0")).thenReturn(Optional.of(
                vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotEscalation.builder().reason("NO_CONTEXT").userMessage("Hi").build()));
        var o = service.outcome("i", "s0");
        assertEquals(List.of("BOT:Hello", "CONTACT:Hi"), o.messages().stream().map(m -> m.from() + ":" + m.text()).toList());
        assertTrue(o.replied() && o.open());
        assertEquals("5 lakh", o.answers().get(0).value());
        assertEquals("NO_CONTEXT", o.handover().reason());
        assertThrows(ResponseStatusException.class, () -> service.outcome("other", "s0"));
    }

    private static vacademy.io.notification_service.features.notification_log.entity.NotificationLog log(
            String institute, String type, String body, int secondsAgo) {
        var l = new vacademy.io.notification_service.features.notification_log.entity.NotificationLog();
        l.setInstituteId(institute);
        l.setNotificationType(type);
        l.setBody(body);
        l.setNotificationDate(Instant.now().minusSeconds(secondsAgo));
        return l;
    }

    @Test
    void anAbandonedChatDoesNotBlockANewOneUnlessAMessageIsStillWaiting() {
        flowOf("SEND_TEMPLATE", "AI_RESPONSE");
        service.start(request("r1"));
        saved.get(0).setLastActivityAt(Timestamp.from(Instant.now().minus(Duration.ofHours(25))));
        saved.get(0).setContext("{\"__contact_replied\":true}");
        when(delays.existsBySessionIdAndStatus("s0", "PENDING")).thenReturn(true, false);
        assertEquals(Status.BUSY, service.start(request("r2")).status());
        assertEquals(Status.STARTED, service.start(request("r2")).status());
        assertEquals("TIMED_OUT", saved.get(0).getStatus());
    }

    @Test
    void aRefusedTemplateIsReportedAndLeavesNoOpenChat() {
        flowOf("SEND_TEMPLATE", "AI_RESPONSE");
        refuse = true;
        var result = service.start(request("r1"));
        assertEquals(Status.SEND_FAILED, result.status());
        assertEquals("Refused", result.reason());
        assertEquals("ERROR", saved.get(0).getStatus());
        assertEquals(Status.SEND_FAILED, service.start(request("r1")).status());
        assertEquals(1, ran.size());
    }

    @Test
    void theAiIsToldWhatTheCrmKnowsButOnlyInChatsWeStarted() throws Exception {
        var m = vacademy.io.notification_service.features.chatbot_flow.engine.executors.AiResponseNodeExecutor.class
                .getDeclaredMethod("knownDetails", ChatbotFlowSession.class, Map.class);
        m.setAccessible(true);
        Map<String, Object> vars = Map.of("name", "Asha", "ai_last_response", "Hi", "__userDetails", Map.of());
        String told = (String) m.invoke(null, ChatbotFlowSession.builder().source("ZOHO_CRM").build(), vars);
        assertTrue(told.contains("- name: Asha") && !told.contains("Hi\n"));
        assertEquals("", m.invoke(null, new ChatbotFlowSession(), vars));
    }

    @Test
    void whatCannotBeStarted() {
        flowOf("AI_RESPONSE");
        assertThrows(ResponseStatusException.class, () -> service.start(request("r1")));
        flowOf("SEND_TEMPLATE");
        assertThrows(ResponseStatusException.class, () -> service.start(
                new FlowStartRequest("other", "f", "919876543210", null, null, "ZOHO_CRM", "r1")));
        assertThrows(ResponseStatusException.class, () -> service.start(
                new FlowStartRequest("i", "f", "09876543210", null, null, "ZOHO_CRM", "r1")));
        flow.setStatus("DRAFT");
        assertThrows(ResponseStatusException.class, () -> service.start(request("r1")));
        assertTrue(ran.isEmpty());
    }
}
