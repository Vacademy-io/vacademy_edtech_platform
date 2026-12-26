package vacademy.io.notification_service.util;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.chatbot_flow.engine.ChatbotFlowEngine;
import vacademy.io.notification_service.features.chatbot_flow.engine.FlowExecutionContext;
import vacademy.io.notification_service.features.chatbot_flow.engine.NodeExecutionResult;
import vacademy.io.notification_service.features.chatbot_flow.engine.VariableResolver;
import vacademy.io.notification_service.features.chatbot_flow.engine.executors.AiResponseNodeExecutor;
import vacademy.io.notification_service.features.chatbot_flow.engine.executors.CrmLeadNodeSupport;
import vacademy.io.notification_service.features.chatbot_flow.engine.executors.HttpWebhookNodeExecutor;
import vacademy.io.notification_service.features.chatbot_flow.engine.executors.SendMessageNodeExecutor;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.ChatbotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.CombotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.WatiMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowNode;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotDelayTaskRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowEdgeRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowNodeRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowSessionRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotEscalationService;
import vacademy.io.notification_service.features.chatbot_flow.service.UserLookupService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppOptOutStore;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppSendFailureService;
import vacademy.io.notification_service.features.combot.action.dto.FlowContext;
import vacademy.io.notification_service.features.combot.action.service.FlowActionRouter;
import vacademy.io.notification_service.features.combot.controller.CombotWebhookController;
import vacademy.io.notification_service.features.combot.dto.TrackingRequest;
import vacademy.io.notification_service.features.combot.dto.WhatsAppTemplateRequest;
import vacademy.io.notification_service.features.combot.entity.ChannelFlowConfig;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.entity.EngagementTriggerConfig;
import vacademy.io.notification_service.features.combot.repository.ChannelFlowConfigRepository;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.repository.EngagementTriggerConfigRepository;
import vacademy.io.notification_service.features.combot.service.CombotMessagingService;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.combot.service.EngagementTriggerService;
import vacademy.io.notification_service.features.external_communication_log.service.ExternalCommunicationLogService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.webhook.controller.MetaWebhookController;
import vacademy.io.notification_service.features.webhook.controller.WatiWebhookController;
import vacademy.io.notification_service.features.webhook.dto.UnifiedWebhookEvent;
import vacademy.io.notification_service.features.webhook.handler.MetaWebhookHandler;
import vacademy.io.notification_service.features.webhook.handler.WatiWebhookHandler;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.features.webhook.service.WebhookEventProcessor;
import vacademy.io.notification_service.features.whatsapp_calling.service.WhatsAppCallingService;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;
import vacademy.io.notification_service.service.WatiService;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A log line about a WhatsApp message has its ids, its template, what its values are called and how
 * long its text is. The text and the values themselves are in the message only. Every test shows the
 * line, and that the message went out, or came in, with its text.
 */
class MessageLogLinesTest {

    private static final String INST = "inst-1";
    private static final String PHONE = "919876543210";
    private static final String PASSWORD = "kestrel-42";
    private static final String TEXT = "Hi Asha, your username is asha: " + PASSWORD + " ok";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final List<Logger> loggers = new ArrayList<>();
    private final RestTemplate rest = mock(RestTemplate.class);
    private final InstituteInternalService institutes = mock(InstituteInternalService.class);
    private final NotificationLogRepository logs = mock(NotificationLogRepository.class);
    private final ChannelToInstituteMappingRepository channels = mock(ChannelToInstituteMappingRepository.class);

    private void sendsWith(String provider) {
        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setSetting("{\"setting\":{\"WHATSAPP_SETTING\":{\"data\":{\"UTILITY_WHATSAPP\":{\"provider\":\"" + provider
                + "\",\"wati\":{\"apiKey\":\"k\",\"apiUrl\":\"https://wati.example.com\"},"
                + "\"meta\":{\"access_token\":\"k\",\"appId\":\"1001\"},\"combot\":{\"apiKey\":\"k\","
                + "\"apiUrl\":\"https://combot.example.com\",\"phone_number_id\":\"1001\"}}}}}}");
        when(institutes.getInstituteByInstituteId(INST)).thenReturn(institute);
    }

    @BeforeEach
    void setUp() {
        when(logs.save(any(NotificationLog.class))).thenAnswer(inv -> inv.getArgument(0));
        ChannelToInstituteMapping channel = new ChannelToInstituteMapping();
        channel.setChannelId("1001");
        channel.setInstituteId(INST);
        channel.setChannelType("COMBOT");
        when(channels.findById("1001")).thenReturn(Optional.of(channel));
    }

    /** From now on every line of these classes is collected, also those of the lowest level. */
    private void capture(Class<?>... types) {
        appender.start();
        for (Class<?> type : types) {
            Logger logger = (Logger) LoggerFactory.getLogger(type);
            logger.setLevel(Level.TRACE);
            logger.addAppender(appender);
            loggers.add(logger);
        }
    }

    @AfterEach
    void release() {
        for (Logger logger : loggers) {
            logger.detachAppender(appender);
            logger.setLevel(null);
        }
    }

    /** Every line as it is printed: the message, and what an exception behind it says. */
    private List<String> lines() {
        return appender.list.stream().map(event -> {
            StringBuilder line = new StringBuilder(event.getFormattedMessage());
            for (IThrowableProxy e = event.getThrowableProxy(); e != null; e = e.getCause()) {
                line.append("\n").append(e.getMessage());
            }
            return line.toString();
        }).toList();
    }

    /** These lines were written, and none at all has the password. */
    private void assertLogged(String... expected) {
        List<String> lines = lines();
        for (String line : expected) {
            assertTrue(lines.contains(line), () -> "no line \"" + line + "\" in\n" + String.join("\n", lines));
        }
        for (String line : lines) {
            assertFalse(line.contains(PASSWORD), () -> "the password is in: " + line);
        }
    }

    private static ResponseEntity<String> answer(String body) {
        return ResponseEntity.ok(body);
    }

    /** What the last request to the provider had in its body. */
    @SuppressWarnings("unchecked")
    private String posted() throws Exception {
        ArgumentCaptor<HttpEntity<Object>> request = ArgumentCaptor.forClass(HttpEntity.class);
        verify(rest).postForEntity(anyString(), request.capture(), any());
        return JSON.writeValueAsString(request.getValue().getBody());
    }

    // ------------------------------------------------------------------ WATI, one message

    private WatiMessageProvider wati() {
        capture(WatiMessageProvider.class);
        sendsWith("WATI");
        return new WatiMessageProvider(rest, JSON, institutes);
    }

    private static Map<String, Object> watiTemplate() {
        return Map.of("templateName", "student_login", "bodyParams", List.of("asha", PASSWORD),
                "buttonConfig", List.of(Map.of("type", "url", "urlSuffix", "login?pw=" + PASSWORD)));
    }

    @Test
    void aWatiTemplate() throws Exception {
        String answer = "{\"result\":true,\"parameters\":[{\"name\":\"2\",\"value\":\"" + PASSWORD + "\"}]}";
        when(rest.postForEntity(anyString(), any(), eq(String.class))).thenReturn(answer(answer));

        wati().sendTemplate(PHONE, watiTemplate(), INST, null);

        assertTrue(posted().contains(PASSWORD), "the message goes out with its values");
        assertLogged("Sending WATI template student_login to ••••3210: values=[1, 2, button_url_suffix]",
                "WATI API response: url=https://wati.example.com/api/v1/sendTemplateMessage, status=200 OK, body="
                        + answer.length() + " characters");
    }

    @Test
    void aWatiTemplateThatFails() {
        when(rest.postForEntity(anyString(), any(), eq(String.class)))
                .thenThrow(new ResourceAccessException("timed out"));

        assertThrows(RuntimeException.class, () -> wati().sendTemplate(PHONE, watiTemplate(), INST, null));

        assertLogged("Failed to send message via WATI: "
                + "url=https://wati.example.com/api/v1/sendTemplateMessage, error=timed out");
    }

    @Test
    void aWatiText() {
        String answer = "{\"result\":true,\"message\":{\"text\":\"" + TEXT + "\"}}";
        ArgumentCaptor<URI> address = ArgumentCaptor.forClass(URI.class);
        when(rest.postForEntity(address.capture(), any(), eq(String.class))).thenReturn(answer(answer));

        wati().sendText(PHONE, TEXT, INST, null);

        assertTrue(address.getValue().toString().contains(PASSWORD), "the message goes out with its text");
        assertLogged("WATI API response: status=200 OK, body=" + answer.length() + " characters");
    }

    @Test
    void aWatiTextThatFails() {
        when(rest.postForEntity(any(URI.class), any(), eq(String.class)))
                .thenThrow(new ResourceAccessException("timed out"));

        assertThrows(RuntimeException.class, () -> wati().sendText(PHONE, TEXT, INST, null));

        assertLogged("Failed to send message via WATI: "
                + "url=https://wati.example.com/api/v1/sendSessionMessage/919876543210, error=timed out");
    }

    @Test
    void aWatiFileWithACaption() {
        when(rest.getForObject(anyString(), eq(byte[].class))).thenReturn(new byte[]{1});
        ArgumentCaptor<String> address = ArgumentCaptor.forClass(String.class);
        String answer = "{\"result\":true,\"caption\":\"" + PASSWORD + "\"}";
        when(rest.postForEntity(address.capture(), any(), eq(String.class))).thenReturn(answer(answer))
                .thenThrow(new ResourceAccessException("timed out"));
        WatiMessageProvider wati = wati();

        wati.sendMedia(PHONE, "document", "https://files.example.com/card.pdf", TEXT, "card.pdf", INST, null);
        assertTrue(address.getValue().contains(PASSWORD), "the file goes out with its caption");
        assertThrows(RuntimeException.class, () -> wati.sendMedia(PHONE, "document",
                "https://files.example.com/card.pdf", TEXT, "card.pdf", INST, null));

        assertLogged("WATI sendSessionFile response: status=200 OK, body=" + answer.length() + " characters",
                "Failed to send document via WATI sendSessionFile: "
                        + "url=https://wati.example.com/api/v1/sendSessionFile/919876543210, error=timed out");
    }

    @Test
    void aWatiFileThatCannotBeFetched() {
        when(rest.getForObject(anyString(), eq(byte[].class))).thenThrow(new ResourceAccessException("timed out"));

        assertThrows(RuntimeException.class, () -> wati().sendMedia(PHONE, "document",
                "https://files.example.com/card?pw=" + PASSWORD, TEXT, "card.pdf", INST, null));

        assertLogged("Failed to download media for WATI session file: "
                + "url=https://files.example.com/card, error=timed out");
    }

    // ------------------------------------------------------------------ WATI, a list of people

    @Test
    void aWatiSendToAList() {
        capture(WatiService.class);
        WatiService wati = new WatiService(mock(ExternalCommunicationLogService.class));
        ReflectionTestUtils.setField(wati, "restTemplate", rest);
        String contact = "{\"result\":true,\"contact\":{\"customParams\":[{\"name\":\"2\",\"value\":\"" + PASSWORD
                + "\"}]}}";
        String unknown = contact.replace("true", "false");
        ArgumentCaptor<HttpEntity<String>> bodies = ArgumentCaptor.captor();
        when(rest.exchange(anyString(), eq(HttpMethod.POST), bodies.capture(), eq(String.class)))
                .thenAnswer(inv -> {
                    String address = inv.getArgument(0);
                    if (address.contains("/updateContactAttributes/")) {
                        return answer(address.endsWith("3210") ? contact : unknown);
                    }
                    return answer(contact);
                });

        List<Map<String, Boolean>> results = wati.sendTemplateMessages("student_login",
                List.of(Map.of(PHONE, Map.of("1", "asha", "2", PASSWORD)),
                        Map.of("919876543211", Map.of("1", "ravi", "2", PASSWORD))),
                "en", "k", "https://wati.example.com", "Login");

        assertEquals(2, results.size());
        assertTrue(results.contains(Map.of(PHONE, true)) && results.contains(Map.of("919876543211", true)));
        assertTrue(bodies.getValue().getBody().contains(PASSWORD), "the message goes out with its values");
        assertLogged("WATI updateContactAttributes ••••3210: status=200 OK, result=true",
                "WATI updateContactAttributes ••••3211: status=200 OK, result=false",
                "WATI addContact ••••3211: status=200 OK, body=" + contact.length() + " characters",
                "WATI Bulk Response: status=200 OK, body=" + contact.length() + " characters");
        verify(rest, never()).exchange(eq("https://wati.example.com/api/v1/addContact/" + PHONE),
                any(HttpMethod.class), any(), eq(String.class));
    }

    // ------------------------------------------------------------------ Meta

    @Test
    void aMetaTemplate() throws Exception {
        capture(CombotMessageProvider.class);
        sendsWith("META");
        when(rest.postForEntity(anyString(), any(), eq(String.class)))
                .thenReturn(answer("{\"messages\":[{\"id\":\"wamid.1\"}]}"));

        assertEquals("wamid.1", new CombotMessageProvider(rest, JSON, institutes).sendTemplate(PHONE,
                Map.of("templateName", "student_login", "languageCode", "en", "bodyParams", List.of("asha", PASSWORD)),
                INST, null));

        assertTrue(posted().contains(PASSWORD), "the message goes out with its values");
        assertLogged("Sending to Meta API: to=••••3210, type=template, template=student_login");
    }

    @Test
    void aMetaTextThatIsRefused() {
        capture(CombotMessageProvider.class);
        sendsWith("META");
        String refusal = "{\"error\":\"" + TEXT + "\"}";
        when(rest.postForEntity(anyString(), any(), eq(String.class)))
                .thenReturn(ResponseEntity.status(HttpStatus.BAD_REQUEST).body(refusal));

        assertThrows(RuntimeException.class,
                () -> new CombotMessageProvider(rest, JSON, institutes).sendText(PHONE, TEXT, INST, null));

        assertLogged("Sending to Meta API: to=••••3210, type=text, template=null",
                "COMBOT/META API error: status=400 BAD_REQUEST, body=" + refusal.length() + " characters");
    }

    // ------------------------------------------------------------------ the steps of a chatbot

    private static ChatbotFlowNode node(String type, String config) {
        return ChatbotFlowNode.builder().id("node-1").nodeType(type).name(type).config(config).build();
    }

    private static FlowExecutionContext conversation() {
        return FlowExecutionContext.builder().phoneNumber(PHONE).instituteId(INST).channelType("WHATSAPP_WATI")
                .sessionVariables(new LinkedHashMap<>(Map.of("password", PASSWORD))).build();
    }

    @Test
    void aMessageOfAChatbot() {
        capture(SendMessageNodeExecutor.class);
        ChatbotMessageProvider provider = mock(ChatbotMessageProvider.class);
        when(provider.supports("WHATSAPP_WATI")).thenReturn(true);
        SendMessageNodeExecutor step = new SendMessageNodeExecutor(JSON, List.of(provider),
                new VariableResolver(null, null));

        assertTrue(step.execute(node("SEND_MESSAGE", "{\"messageType\":\"text\",\"text\":\"Yours is {{password}} {{city}}\","
                + "\"variables\":[{\"name\":\"city\",\"defaultValue\":\"Pune\"}]}"), null, null, conversation())
                .isSuccess());
        assertTrue(step.execute(node("SEND_MESSAGE", "{\"text\":\"Hello\"}"), null, null, conversation()).isSuccess());

        verify(provider).sendText(PHONE, "Yours is " + PASSWORD + " Pune", INST, null);
        assertLogged("SEND_MESSAGE node node-1: phone=919876543210, text=24 characters, variables=[city], "
                        + "configKeys=[messageType, text, variables]",
                "SEND_MESSAGE node node-1: phone=919876543210, text=5 characters, variables=[], configKeys=[text]");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "[\"name\"] | [(not an object)]",
            "[7] | [(not an object)]",
            "[true] | [(not an object)]",
            "[[\"a\"]] | [(not an object)]",
            "[null] | [(not an object)]",
            "[{\"name\":\"city\"},\"name\",{\"field\":\"city\"}] | [city, (not an object), null]"})
    void aMessageOfAChatbotWhoseVariablesAreNotAllObjects(String variables, String names) {
        capture(SendMessageNodeExecutor.class);
        ChatbotMessageProvider provider = mock(ChatbotMessageProvider.class);
        when(provider.supports("WHATSAPP_WATI")).thenReturn(true);
        when(provider.sendText(PHONE, "Hello", INST, null)).thenReturn("wamid.7");
        SendMessageNodeExecutor step = new SendMessageNodeExecutor(JSON, List.of(provider),
                new VariableResolver(null, null));
        FlowExecutionContext conversation = conversation();

        NodeExecutionResult sent = step.execute(node("SEND_MESSAGE", "{\"text\":\"Hello\",\"variables\":" + variables + "}"),
                null, null, conversation);

        // The text has nothing to fill in, so no entry is read for it: the message goes out.
        assertEquals(NodeExecutionResult.builder().success(true).build(), sent);
        verify(provider).sendText(PHONE, "Hello", INST, null);
        assertEquals("wamid.7", conversation.getLastProviderMessageId());
        assertLogged("SEND_MESSAGE node node-1: phone=919876543210, text=5 characters, variables=" + names
                + ", configKeys=[text, variables]");
    }

    @Test
    void aReplyThatEndsTheTalkWithTheAi() {
        capture(AiResponseNodeExecutor.class);
        AiResponseNodeExecutor step = new AiResponseNodeExecutor(JSON, mock(InternalClientUtils.class), List.of(),
                mock(ChatbotEscalationService.class), mock(WhatsAppSendFailureService.class),
                mock(ChatbotFlowRepository.class));

        assertFalse(step.execute(node("AI_RESPONSE", "{\"exitKeywords\":[\"stop\"]}"), null,
                "Stop. " + TEXT, conversation()).isWaitForInput());

        assertLogged("AI exit keyword detected in a message of " + (TEXT.length() + 6) + " characters");
    }

    @Test
    void aCallOfAChatbotToAnotherSystem() {
        capture(HttpWebhookNodeExecutor.class);
        HttpWebhookNodeExecutor step = new HttpWebhookNodeExecutor(JSON, rest, mock(CrmLeadNodeSupport.class));
        ArgumentCaptor<String> address = ArgumentCaptor.forClass(String.class);
        when(rest.exchange(address.capture(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenReturn(answer("ok")).thenThrow(new ResourceAccessException("timed out"));
        String config = "{\"method\":\"GET\",\"url\":\"https://%s/send?pw={{password}}\"}";
        ChatbotFlowNode outside = node("HTTP_WEBHOOK", String.format(config, "203.0.113.10"));

        assertTrue(step.execute(outside, null, null, conversation()).isSuccess());
        assertEquals("https://203.0.113.10/send?pw=" + PASSWORD, address.getValue(), "the call has the value");
        assertFalse(step.execute(outside, null, null, conversation()).isSuccess());
        assertFalse(step.execute(node("HTTP_WEBHOOK", String.format(config, "127.0.0.1")), null, null, conversation())
                .isSuccess());

        assertLogged("HTTP webhook call: url=https://203.0.113.10/send, status=200 OK",
                "HTTP webhook failed: url=https://203.0.113.10/send, error=timed out",
                "Blocked webhook URL (SSRF protection): https://127.0.0.1/send");
    }

    @Test
    void aMessageThatStartsNoFlow() {
        capture(ChatbotFlowEngine.class);
        ChatbotFlowEngine engine = new ChatbotFlowEngine(mock(ChatbotFlowRepository.class),
                mock(ChatbotFlowNodeRepository.class), mock(ChatbotFlowEdgeRepository.class),
                mock(ChatbotFlowSessionRepository.class), mock(ChatbotDelayTaskRepository.class), logs, List.of(), JSON,
                mock(UserLookupService.class), mock(WhatsAppSendFailureService.class), mock(WhatsAppOptOutStore.class));

        assertFalse(engine.handleIncomingMessage(INST, "WHATSAPP_WATI", PHONE, PASSWORD, "1001", "text", null, null,
                null));

        assertLogged("No chatbot flow matched for phone=919876543210, institute=inst-1, text=10 characters");
    }

    @Test
    void aReplyARuleIsFor() {
        capture(FlowActionRouter.class);
        FlowActionRouter router = new FlowActionRouter(JSON, List.of());
        FlowContext context = FlowContext.builder().phoneNumber(PHONE).instituteId(INST).messageText(TEXT).build();

        assertTrue(router.routeActions("{\"rules\":[{\"trigger\":\"asha\",\"actions\":[]}]}", TEXT, context));
        assertFalse(router.routeActions("{\"rules\":[{\"trigger\":\"yes\",\"actions\":[]}]}", TEXT, context));

        assertLogged("Matched rule trigger='asha' for an input of " + TEXT.length() + " characters, executing 0 actions",
                "No matching rule found for an input of " + TEXT.length() + " characters");
    }

    // ------------------------------------------------------------------ Com.bot

    private static WhatsAppTemplateRequest combotTemplate() {
        WhatsAppTemplateRequest.MessageInfo message = new WhatsAppTemplateRequest.MessageInfo();
        message.setUserId("user-1");
        message.setPayload(Map.of("to", PHONE, "type", "template", "template", Map.of("name", "student_login",
                "components", List.of(Map.of("type", "body", "parameters",
                        List.of(Map.of("type", "text", "text", PASSWORD)))))));
        WhatsAppTemplateRequest request = new WhatsAppTemplateRequest();
        request.setInstituteId(INST);
        request.setMessages(List.of(message));
        return request;
    }

    private CombotMessagingService combot(CombotWebhookService history) {
        sendsWith("COMBOT");
        return new CombotMessagingService(rest, history, institutes, JSON, mock(UserAnnouncementPreferenceService.class),
                logs);
    }

    @Test
    void aCombotTemplate() throws Exception {
        capture(CombotMessagingService.class, CombotWebhookService.class);
        when(rest.postForEntity(anyString(), any(), eq(Map.class))).thenReturn(ResponseEntity.ok(Map.of(
                "message", Map.of("queue_id", "q-1", "message_status", "queued"), "sent", PASSWORD)));

        assertEquals(1, combot(history(mock(ChatbotFlowEngine.class))).sendTemplateMessages(combotTemplate())
                .getSuccessCount());

        assertTrue(posted().contains(PASSWORD), "the message goes out with its values");
        assertLogged("Sending template student_login to 919876543210 via Com.bot",
                "Com.bot API Response for 919876543210: status=200 OK",
                "Logged outgoing WhatsApp message q-1 to 919876543210: 13 characters");
    }

    @Test
    void aCombotTemplateThatIsRefused() {
        capture(CombotMessagingService.class);
        String refusal = "{\"error\":{\"message\":\"(#132000) Wrong number of values\",\"error_data\":"
                + "{\"details\":\"expected 3\"}},\"request\":\"" + PASSWORD + "\"}";
        String other = "<p>" + PASSWORD + "</p>";
        when(rest.postForEntity(anyString(), any(), eq(Map.class)))
                .thenThrow(refused(refusal)).thenThrow(refused(other)).thenThrow(refused("{\"request\":\"" + PASSWORD + "\"}"));
        CombotMessagingService combot = combot(mock(CombotWebhookService.class));

        assertEquals(refusal, combot.sendTemplateMessages(combotTemplate()).getResults().get(0).getError(),
                "the caller gets the whole answer");
        combot.sendTemplateMessages(combotTemplate());
        combot.sendTemplateMessages(combotTemplate());

        assertLogged("Com.bot API error: status=400 BAD_REQUEST, reason=(#132000) Wrong number of values - expected 3",
                "Com.bot API error: status=400 BAD_REQUEST, reason=" + other.length() + " characters",
                "Com.bot API error: status=400 BAD_REQUEST, reason=24 characters");
    }

    private static HttpClientErrorException refused(String body) {
        return HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "Bad Request", new HttpHeaders(),
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    private final InternalClientUtils adminCore = mock(InternalClientUtils.class);
    private final CombotMessagingService replies = mock(CombotMessagingService.class);
    private final ChannelFlowConfigRepository rules = mock(ChannelFlowConfigRepository.class);

    /** The person behind the number has the password among the fields of their account. */
    private CombotWebhookService history(ChatbotFlowEngine engine) {
        when(adminCore.makeHmacRequest(any(), any(), any(), any(), any())).thenReturn(answer("{\"user\":{\"id\":\"user-1\"},"
                + "\"password\":\"" + PASSWORD + "\"}"));
        CombotWebhookService history = new CombotWebhookService(adminCore, logs, channels, rules, JSON,
                mock(UserAnnouncementPreferenceService.class), mock(FlowActionRouter.class),
                mock(AdminCoreServiceClient.class), mock(WhatsAppOptOutStore.class));
        ReflectionTestUtils.setField(history, "messagingService", replies);
        ReflectionTestUtils.setField(history, "chatbotFlowEngine", engine);
        return history;
    }

    private static Map<String, Object> incoming(Map<String, Object> message) {
        return Map.of("metadata", Map.of("phone_number_id", "1001"), "messages", List.of(message));
    }

    @Test
    void aMessageThatIsAnsweredByARule() throws Exception {
        capture(CombotWebhookService.class);
        ChannelFlowConfig rule = new ChannelFlowConfig();
        rule.setChannelType("COMBOT");
        rule.setResponseTemplateConfig("{\"asha\":[\"student_login\"]}");
        rule.setVariableConfig("{\"student_login\":[\"password\"]}");
        when(rules.findByInstituteIdAndCurrentTemplateNameAndChannelTypeAndIsActiveTrue(any(), any(), any()))
                .thenReturn(Optional.of(rule));

        history(mock(ChatbotFlowEngine.class)).processIncomingMessageFromWebhook(incoming(Map.of("from", PHONE, "id",
                "wamid.2", "type", "text", "text", Map.of("body", TEXT))), Map.of());

        ArgumentCaptor<WhatsAppTemplateRequest> reply = ArgumentCaptor.forClass(WhatsAppTemplateRequest.class);
        verify(replies).sendTemplateMessages(reply.capture());
        assertTrue(JSON.writeValueAsString(reply.getValue()).contains(PASSWORD), "the reply goes out with its values");
        assertLogged("determineNextTemplates: input=" + TEXT.length() + " characters, rules=[asha]",
                "Triggering Auto-Reply: Template=student_login Params=[password] for userId=user-1");
    }

    @Test
    void aMessageWithoutAText() {
        capture(CombotWebhookService.class);
        ChatbotFlowEngine engine = mock(ChatbotFlowEngine.class);
        when(engine.handleIncomingMessage(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(true);

        history(engine).processIncomingMessageFromWebhook(incoming(Map.of("from", PHONE, "id", "wamid.3", "type",
                "document", "document", Map.of("filename", PASSWORD + ".pdf"))), Map.of());

        ArgumentCaptor<NotificationLog> row = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logs).save(row.capture());
        assertTrue(row.getValue().getBody().contains(PASSWORD), "the row says what came in");
        assertLogged("Inbound message carries no text: type=document, phone=919876543210, messageId=wamid.3");
    }

    @Test
    void aCallFromCombot() {
        capture(CombotWebhookController.class);
        CombotWebhookService history = mock(CombotWebhookService.class);
        CombotWebhookController controller = new CombotWebhookController(history, mock(WhatsAppCallingService.class),
                JSON, everyone());

        controller.handleWebhook(utf8("{\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":\"" + TEXT + "\"},"
                + "{\"value\":{\"metadata\":{\"phone_number_id\":\"1001\"},\"messages\":[{\"text\":{\"body\":\"" + TEXT
                + "\"}}]}}]}]}"), new HttpHeaders(), null);

        ArgumentCaptor<Map<String, Object>> passedOn = ArgumentCaptor.captor();
        verify(history).processIncomingMessageFromWebhook(passedOn.capture(), any());
        assertTrue(passedOn.getValue().toString().contains(TEXT), "the message is handled with its text");
        assertLogged("Webhook received: keys=[entry]",
                "Unable to resolve nested value for change: keys=[field, value]");
    }

    @Test
    void aMessageForAVideoThatWasWatched() throws Exception {
        capture(EngagementTriggerService.class);
        EngagementTriggerConfigRepository triggers = mock(EngagementTriggerConfigRepository.class);
        EngagementTriggerConfig trigger = new EngagementTriggerConfig();
        trigger.setInstituteId(INST);
        trigger.setThresholdSeconds(10);
        trigger.setTemplateName("student_login");
        trigger.setTemplateVariables("{\"student_login\":[\"password\"]}");
        when(triggers.findBySourceTypeAndSourceIdentifierAndIsActiveTrue("VIDEO", "video-1"))
                .thenReturn(List.of(trigger));
        TrackingRequest watched = new TrackingRequest();
        watched.setType("VIDEO_WATCH");
        watched.setChannelId(PHONE);
        watched.setSourceId("video-1");
        watched.setMetadata(Map.of("session_duration", 30));

        new EngagementTriggerService(triggers, logs, history(mock(ChatbotFlowEngine.class)), replies, JSON)
                .checkAndTriggerEngagement(watched);

        ArgumentCaptor<WhatsAppTemplateRequest> message = ArgumentCaptor.forClass(WhatsAppTemplateRequest.class);
        verify(replies).sendTemplateMessages(message.capture());
        assertTrue(JSON.writeValueAsString(message.getValue()).contains(PASSWORD), "the message goes out with its values");
        assertLogged("Sending engagement message: template=student_login, user=919876543210, params=[password]");
    }

    // ------------------------------------------------------------------ what comes in from Meta and WATI

    private WebhookSignatureVerifier everyone() {
        return new WebhookSignatureVerifier(channels, institutes, JSON, "off", "", "verify-me");
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static UnifiedWebhookEvent handled(WebhookEventProcessor processor, int times) {
        ArgumentCaptor<UnifiedWebhookEvent> event = ArgumentCaptor.forClass(UnifiedWebhookEvent.class);
        verify(processor, times(times)).processEvent(event.capture());
        return event.getValue();
    }

    @Test
    void aCallFromMeta() {
        capture(MetaWebhookController.class, MetaWebhookHandler.class);
        WebhookEventProcessor processor = mock(WebhookEventProcessor.class);
        MetaWebhookController controller = new MetaWebhookController(new MetaWebhookHandler(JSON), processor,
                mock(WhatsAppCallingService.class), JSON, everyone());
        String body = "{\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":"
                + "\"1001\"},\"messages\":[{\"from\":\"" + PHONE + "\",\"id\":\"wamid.4\",\"type\":\"text\","
                + "\"text\":{\"body\":\"" + TEXT + "\"}}]}}]}]}";

        controller.handleWebhook(null, utf8(body), new HttpHeaders());
        controller.handleWebhookWithPathToken("t", utf8(body), new HttpHeaders());
        controller.handleWebhookWithChannel("1001", null, utf8(body), new HttpHeaders());

        assertEquals(TEXT, handled(processor, 3).getMessageText());
        assertLogged("Received Meta webhook: " + body.length() + " characters",
                "Received Meta webhook (path token): " + body.length() + " characters",
                "Received Meta webhook for channel [1001]: " + body.length() + " characters",
                "Parsed Meta event: type=REPLY, messageId=wamid.4, channelId=1001");
    }

    @Test
    void aCallFromWati() {
        capture(WatiWebhookController.class, WatiWebhookHandler.class);
        WebhookEventProcessor processor = mock(WebhookEventProcessor.class);
        WatiWebhookController controller = new WatiWebhookController(new WatiWebhookHandler(JSON), processor, everyone());
        String body = "{\"id\":\"m-1\",\"waId\":\"" + PHONE + "\",\"type\":\"text\",\"text\":\"" + TEXT + "\"}";

        controller.handleWebhookWithChannel("1001", null, body, new HttpHeaders());
        controller.handleIncomingMessageWithChannel("1001", null, body, new HttpHeaders());
        controller.handleWebhookWithPathToken("1001", "t", body, new HttpHeaders());

        assertEquals(TEXT, handled(processor, 3).getMessageText());
        assertLogged("Received WATI webhook for channel [1001]: " + body.length() + " characters",
                "Received WATI incoming message for channel [1001]: " + body.length() + " characters",
                "Received WATI webhook for channel [1001] (path token): " + body.length() + " characters",
                "Parsed WATI event: type=REPLY, messageId=m-1, channelId=1001");
    }

    @Test
    void aCallFromWatiOfAnotherForm() {
        capture(WatiWebhookHandler.class);
        WatiWebhookHandler handler = new WatiWebhookHandler(JSON);

        assertEquals("row-1", handler.parse("{\"waId\":\"" + PHONE + "\",\"type\":\"interactive\",\"text\":null,"
                + "\"listReply\":{\"id\":\"row-1\",\"title\":\"" + PASSWORD + "\",\"description\":\"" + TEXT + "\"}}",
                new HttpHeaders()).getListReplyId());
        assertEquals(UnifiedWebhookEvent.EventType.UNKNOWN,
                handler.parse("{\"note\":\"" + TEXT + "\"}", new HttpHeaders()).getEventType());

        assertLogged("WATI listReply: id=row-1, title=10 characters", "Unknown WATI payload structure: keys=[note]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", " ", "\n\t"})
    void aCallFromWatiWithoutFields(String body) {
        capture(WatiWebhookController.class, WatiWebhookHandler.class);
        WebhookEventProcessor processor = new WebhookEventProcessor(logs, JSON, mock(FlowActionRouter.class), channels,
                rules, mock(ChatbotFlowEngine.class));
        WatiWebhookController controller = new WatiWebhookController(new WatiWebhookHandler(JSON), processor, everyone());

        ResponseEntity<Map<String, String>> answer = controller.handleWebhookWithChannel("1001", null, body,
                new HttpHeaders());

        assertEquals(HttpStatus.OK, answer.getStatusCode());
        assertEquals(Map.of("status", "success"), answer.getBody());
        ArgumentCaptor<NotificationLog> row = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logs).save(row.capture());
        NotificationLog stored = row.getValue();
        assertEquals(List.of("WEBHOOK_UNKNOWN", "WATI", "1001", INST, ""), List.of(stored.getNotificationType(),
                stored.getSource(), stored.getSenderBusinessChannelId(), stored.getInstituteId(), stored.getBody()));
        assertNull(stored.getMessagePayload());
        assertLogged("Unknown WATI payload structure: keys=null",
                "Parsed WATI event: type=UNKNOWN, messageId=null, channelId=1001");
    }

    @Test
    void whatIsDoneWithAReply() {
        capture(WebhookEventProcessor.class);
        WebhookEventProcessor processor = new WebhookEventProcessor(logs, JSON, mock(FlowActionRouter.class), channels,
                rules, mock(ChatbotFlowEngine.class));

        for (UnifiedWebhookEvent.EventType type : List.of(UnifiedWebhookEvent.EventType.REPLY,
                UnifiedWebhookEvent.EventType.VERIFICATION_RESPONSE)) {
            processor.processEvent(UnifiedWebhookEvent.builder().vendor(UnifiedWebhookEvent.Vendors.WATI)
                    .channel(UnifiedWebhookEvent.Channels.WHATSAPP).eventType(type).externalMessageId("m-" + type)
                    .phoneNumber(PHONE).messageText(TEXT).rawPayload(Map.of("text", TEXT)).build());
        }

        ArgumentCaptor<NotificationLog> rows = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logs, times(2)).save(rows.capture());
        for (NotificationLog row : rows.getAllValues()) {
            assertTrue(row.getBody().contains(TEXT), "the row has the text: " + row.getBody());
        }
        List<String> lines = lines();
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("User reply received - ")
                && line.contains("text=" + TEXT.length() + " characters")), lines::toString);
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Verification response received - ")
                && line.contains("text=" + TEXT.length() + " characters")), lines::toString);
        assertLogged();
    }
}
