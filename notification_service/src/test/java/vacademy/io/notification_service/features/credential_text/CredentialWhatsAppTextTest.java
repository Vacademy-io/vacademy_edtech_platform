package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.chatbot_flow.engine.ChatbotFlowEngine;
import vacademy.io.notification_service.features.chatbot_flow.engine.VariableResolver;
import vacademy.io.notification_service.features.chatbot_flow.engine.executors.SendTemplateNodeExecutor;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.ChatbotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.CombotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowNode;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowSession;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotDelayTaskRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowEdgeRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowNodeRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowSessionRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.UserLookupService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppOptOutStore;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppSendFailureService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppTemplateRenderer;
import vacademy.io.notification_service.features.combot.action.service.FlowActionRouter;
import vacademy.io.notification_service.features.combot.dto.WhatsAppTemplateRequest;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelFlowConfigRepository;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotMessagingService;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.dto.UnifiedSendResponse;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.features.send.service.BatchProcessorService;
import vacademy.io.notification_service.features.send.service.EmailCcResolver;
import vacademy.io.notification_service.features.send.service.UnifiedSendService;
import vacademy.io.notification_service.features.webhook.handler.WatiWebhookHandler;
import vacademy.io.notification_service.features.webhook.service.WebhookEventProcessor;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.service.WatiService;
import vacademy.io.notification_service.service.WhatsAppService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code credential-messages.whatsapp-text}: with {@code drop} the history holds a mark in place of
 * the password of a WhatsApp message, and a note for a message of ours that the provider reports
 * back. The real send services build the message and its row; the providers are mocked.
 */
class CredentialWhatsAppTextTest {

    private static final String INST = "inst-1";
    private static final String PHONE = "15550100";
    private static final String PASSWORD = "kestrel-42";
    private static final String MARK = "[password not kept]";
    private static final String TEXT = "Hi {{1}}, your username is {{2}} and your password is {{3}}.";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CombotMessageProvider meta = mock(CombotMessageProvider.class);
    private final WatiService wati = mock(WatiService.class);
    private final NotificationTemplateRepository templates = mock(NotificationTemplateRepository.class);
    private final NotificationLogRepository logs = mock(NotificationLogRepository.class);
    private final List<NotificationLog> rows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(meta.sendTemplate(anyString(), any(), anyString(), any())).thenReturn("wamid.1");
        when(wati.sendTemplateMessages(anyString(), any(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(List.of(Map.of(PHONE, true)));
        when(templates.findByInstituteIdAndNameAndLanguage(any(), any(), any())).thenReturn(Optional.empty());
        when(logs.saveAll(any())).thenAnswer(inv -> {
            Iterable<NotificationLog> saved = inv.getArgument(0);
            saved.forEach(rows::add);
            return inv.getArgument(0);
        });
        when(logs.save(any(NotificationLog.class))).thenAnswer(inv -> {
            rows.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
    }

    private NotificationTemplate onFile(String name, String text, String variableNames) {
        NotificationTemplate template = NotificationTemplate.builder().instituteId(INST).name(name).language("en")
                .channelType("WHATSAPP").bodyText(text).bodyVariableNames(variableNames).build();
        when(templates.findByInstituteIdAndNameAndLanguage(INST, name, "en")).thenReturn(Optional.of(template));
        when(templates.findByInstituteIdAndName(INST, name)).thenReturn(List.of(template));
        lenient().when(templates.findByInstituteIdOrderByUpdatedAtDesc(INST)).thenReturn(List.of(template));
        return template;
    }

    /** {@code value} null builds the send service as it is built without the switch. */
    private UnifiedSendService sender(String provider, String value) {
        InstituteInternalService institutes = mock(InstituteInternalService.class);
        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setSetting("{\"setting\":{\"WHATSAPP_SETTING\":{\"data\":{\"UTILITY_WHATSAPP\":{\"provider\":\""
                + provider + "\",\"wati\":{\"apiKey\":\"k\",\"apiUrl\":\"https://wati.example.com\"}}}}}}");
        when(institutes.getInstituteByInstituteId(INST)).thenReturn(institute);
        WhatsAppService whatsApp = new WhatsAppService(meta, wati, institutes, logs,
                mock(ChannelToInstituteMappingRepository.class));
        if (value != null) whatsApp.setCredentialWhatsAppText(new CredentialWhatsAppText(value, templates));
        return new UnifiedSendService(whatsApp, mock(EmailService.class), mock(PushNotificationService.class),
                mock(SendBatchRepository.class), JSON, mock(BatchProcessorService.class), templates,
                mock(UserAnnouncementPreferenceService.class), mock(EmailCcResolver.class), logs,
                mock(AdminCoreServiceClient.class), mock(EmailBillingGate.class), mock(BlockedEmailStore.class));
    }

    private static UnifiedSendRequest message(String template, Map<String, String> variables) {
        return UnifiedSendRequest.builder().instituteId(INST).channel("WHATSAPP").templateName(template)
                .languageCode("en")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder().phone(PHONE).variables(variables).build()))
                .options(UnifiedSendRequest.SendOptions.builder().source("event:LEARNER_CREDENTIALS_SHARED").build())
                .build();
    }

    /** What admin-core hands over for shared credentials: every value it knows, by name. */
    private static Map<String, String> credentials() {
        return new HashMap<>(Map.of("name", "Person One", "user_full_name", "Person One", "username", "name-1",
                "user_name", "name-1", "password", PASSWORD, "user_password", PASSWORD, "userPassword", PASSWORD));
    }

    private Object handedToMeta() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(meta).sendTemplate(eq(PHONE), payload.capture(), eq(INST), any());
        clearInvocations(meta);
        return payload.getValue();
    }

    private Object handedToWati() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Map<String, Map<String, String>>>> people = ArgumentCaptor.forClass(List.class);
        verify(wati).sendTemplateMessages(anyString(), people.capture(), anyString(), anyString(), anyString(),
                anyString());
        clearInvocations(wati);
        return people.getValue();
    }

    private Map<String, Object> theRow() throws Exception {
        assertEquals(1, rows.size());
        return MailRig.row(rows.remove(0));
    }

    private static Map<?, ?> bodyParams(Map<String, Object> row) {
        return (Map<?, ?>) ((Map<?, ?>) row.get("messagePayload")).get("bodyParams");
    }

    // ==================== What the row of a send holds ====================

    @ParameterizedTest
    @ValueSource(strings = {"META", "WATI"})
    @DisplayName("keep: message and row are those of a service without the switch, and no template is looked up")
    void keepStoresTheMessageAsItWasSent(String provider) throws Exception {
        onFile("login_details", TEXT, "[\"name\",\"username\",\"password\"]");
        List<Object> sent = new ArrayList<>();
        List<Map<String, Object>> stored = new ArrayList<>();
        for (String value : new String[] {null, "keep"}) {
            assertEquals("SENT", sender(provider, value).send(message("login_details", credentials()))
                    .getResults().get(0).getStatus());
            sent.add("META".equals(provider) ? handedToMeta() : handedToWati());
            stored.add(theRow());
        }
        assertEquals(sent.get(0), sent.get(1));
        assertEquals(stored.get(0), stored.get(1));
        assertEquals(PASSWORD, bodyParams(stored.get(1)).get("3"));
        assertTrue(stored.get(1).get("body").toString().contains(PASSWORD));
        verify(templates, never()).findByInstituteIdAndName(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"META", "WATI"})
    @DisplayName("drop: the provider gets the same message, the row the mark in place of the password")
    void dropStoresTheMark(String provider) throws Exception {
        onFile("login_details", TEXT, "[\"name\",\"username\",\"password\"]");
        sender(provider, "keep").send(message("login_details", credentials()));
        Object kept = "META".equals(provider) ? handedToMeta() : handedToWati();
        Map<String, Object> keptRow = theRow();

        sender(provider, "drop").send(message("login_details", credentials()));

        assertEquals(kept, "META".equals(provider) ? handedToMeta() : handedToWati());
        assertTrue(kept.toString().contains(PASSWORD));
        String stored = MailRig.values(rows.get(0)).toString();
        assertFalse(stored.contains(PASSWORD));
        assertEquals(JSON.writeValueAsString(keptRow).replace(PASSWORD, MARK), JSON.writeValueAsString(theRow()));
        verify(templates).findByInstituteIdAndName(INST, "login_details");
    }

    @Test
    @DisplayName("drop: the inbox shows the message with the mark in it")
    void whatTheInboxShows() {
        onFile("login_details", TEXT, "[\"name\",\"username\",\"password\"]");
        WhatsAppTemplateRenderer inbox = new WhatsAppTemplateRenderer(templates);

        sender("META", "keep").send(message("login_details", credentials()));
        sender("META", "drop").send(message("login_details", credentials()));

        assertEquals("Hi Person One, your username is name-1 and your password is kestrel-42.",
                inbox.displayBody(rows.get(0), INST, inbox.newCache()));
        assertEquals("Hi Person One, your username is name-1 and your password is [password not kept].",
                inbox.displayBody(rows.get(1), INST, inbox.newCache()));
    }

    @Test
    @DisplayName("drop: without the template on file the names of the values tell the password")
    void theNamesTellThePassword() throws Exception {
        sender("WATI", "drop").send(message("unknown_template", credentials()));
        Map<?, ?> params = bodyParams(theRow());
        for (String name : List.of("password", "user_password", "userPassword")) {
            assertEquals(MARK, params.get(name));
        }
        assertEquals("name-1", params.get("username"));
        assertEquals("Person One", params.get("name"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Username: {{1}} Password: {{2}}|2",
            "Your password for {{1}} is *{{2}}*|2",
            "Password: {{1}} and your username is {{2}}|1",
            "Reset done. New password - {{2}} (for {{1}})|2",
            "Welcome {{1}}! Pass word : {{2}}|2"})
    @DisplayName("drop: numbered values are told by what the template calls them")
    void theTemplateTellsThePassword(String text, String slot) throws Exception {
        onFile("numbered", text, null);
        String other = "1".equals(slot) ? "2" : "1";
        sender("META", "drop").send(message("numbered", Map.of(slot, PASSWORD, other, "name-1")));
        Map<?, ?> params = bodyParams(theRow());
        assertEquals(MARK, params.get(slot));
        assertEquals("name-1", params.get(other));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Username / Password: {{1}} / {{2}}",
            "Login ID and Password: {{1}}, {{2}}",
            "ID & Password - {{1}} & {{2}}",
            "Username - Password\n{{1}} - {{2}}"})
    @DisplayName("drop: one label before two values keeps neither of them, and the provider gets the same message")
    void oneLabelBeforeTwoValues(String text) throws Exception {
        onFile("two_values", text, null);
        UnifiedSendRequest request = message("two_values", Map.of("1", "asha-1", "2", PASSWORD));
        for (String provider : List.of("META", "WATI")) {
            assertEquals("SENT", sender(provider, "keep").send(request).getResults().get(0).getStatus());
            Object kept = "META".equals(provider) ? handedToMeta() : handedToWati();
            Map<String, Object> keptRow = theRow();
            assertEquals(Map.of("1", "asha-1", "2", PASSWORD), bodyParams(keptRow));

            assertEquals("SENT", sender(provider, "drop").send(request).getResults().get(0).getStatus());

            assertEquals(kept, "META".equals(provider) ? handedToMeta() : handedToWati());
            assertFalse(MailRig.values(rows.get(0)).toString().contains(PASSWORD));
            // The row differs from the one with keep in these two values only.
            assertEquals(JSON.writeValueAsString(keptRow).replace(PASSWORD, MARK).replace("asha-1", MARK),
                    JSON.writeValueAsString(theRow()));
        }
    }

    @Test
    @DisplayName("drop: a value after the one with the label, with words between them, is kept")
    void aValueAfterWords() throws Exception {
        onFile("with_a_link", "Password: {{1}}\nLogin at {{2}} or ask {{3}}", null);
        sender("META", "drop").send(message("with_a_link",
                Map.of("1", PASSWORD, "2", "learner.example.com", "3", "Person Two")));
        assertEquals(Map.of("1", MARK, "2", "learner.example.com", "3", "Person Two"), bodyParams(theRow()));
    }

    @Test
    @DisplayName("drop: with a word between the label and its values the names on file tell the password, the text does not")
    void aWordBetweenTheLabelAndItsValues() throws Exception {
        UnifiedSendRequest request = message("for_a_person", Map.of("1", "asha-1", "2", PASSWORD));
        onFile("for_a_person", "Password for {{1}}: {{2}}", null);
        sender("META", "drop").send(request);
        assertEquals(Map.of("1", "asha-1", "2", PASSWORD), bodyParams(theRow()));

        onFile("for_a_person", "Password for {{1}}: {{2}}", "[\"username\",\"password\"]");
        sender("META", "drop").send(request);
        assertEquals(Map.of("1", "asha-1", "2", MARK), bodyParams(theRow()));
    }

    // ==================== A template that takes its labels as values ====================

    @ParameterizedTest
    @ValueSource(strings = {"Password", "password:", "*Password*", "PASSWORD -", "Your password",
            "Temporary Password :", "Pass word", "Passwd", "पासवर्ड", "Contraseña"})
    @DisplayName("drop: the value after one that is the word for a password is not kept, and the provider gets the same message")
    void aLabelSentAsAValue(String label) throws Exception {
        onFile("labels_as_values", "Hi {{1}}, your login for {{2}}:\n{{3}}: {{4}}\n{{5}}: {{6}}", null);
        Map<String, String> values = Map.of("1", "Person One", "2", "Course One", "3", "Username", "4", "name-1",
                "5", label, "6", PASSWORD);
        UnifiedSendRequest request = message("labels_as_values", values);
        sender("META", "keep").send(request);
        Object kept = handedToMeta();
        assertEquals(values, bodyParams(theRow()));

        sender("META", "drop").send(request);

        assertEquals(kept, handedToMeta());
        Map<String, String> expected = new HashMap<>(values);
        expected.put("6", MARK);
        assertFalse(MailRig.values(rows.get(0)).toString().contains(PASSWORD));
        assertEquals(expected, bodyParams(theRow()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Password@123", "password", "PASSWORD1", "pwd"})
    @DisplayName("drop: a password that reads like the word for one is not kept after its label, with the text on file or without")
    void aPasswordThatReadsLikeALabel(String password) throws Exception {
        Map<String, String> values = Map.of("1", "Username", "2", "name-1", "3", "Password:", "4", password);
        Map<String, String> expected = Map.of("1", "Username", "2", "name-1", "3", "Password:", "4", MARK);

        sender("WATI", "drop").send(message("unknown_template", values));
        assertEquals(expected, bodyParams(theRow()));

        onFile("labels_as_values", "{{1}}: {{2}}\n{{3}}: {{4}}", null);
        sender("META", "drop").send(message("labels_as_values", values));
        assertEquals(expected, bodyParams(theRow()));
    }

    @Test
    @DisplayName("drop: a password that is the very word of its label: neither is kept")
    void aPasswordThatIsTheWordOfItsLabel() throws Exception {
        sender("WATI", "drop").send(message("unknown_template", Map.of("1", "Password:", "2", "Password")));
        assertEquals(Map.of("1", MARK + ":", "2", MARK), bodyParams(theRow()));
    }

    @Test
    @DisplayName("drop: a label sent as a value: the text on file tells which value it stands before")
    void theTextTellsWhatALabelStandsBefore() throws Exception {
        // The value the text puts after the label is not the next one in the count.
        onFile("label_then_a_later_value", "{{1}}: {{3}}\nYour name: {{2}}", null);
        sender("META", "drop").send(message("label_then_a_later_value",
                Map.of("1", "Password", "2", "Person One", "3", PASSWORD)));
        assertEquals(Map.of("1", "Password", "2", "Person One", "3", MARK), bodyParams(theRow()));

        // One label before two values keeps neither, as with a label written in the text.
        onFile("labels_then_values", "{{1}} / {{2}}: {{3}} / {{4}}", null);
        sender("META", "drop").send(message("labels_then_values",
                Map.of("1", "Username", "2", "Password", "3", "name-1", "4", PASSWORD)));
        assertEquals(Map.of("1", "Username", "2", "Password", "3", MARK, "4", MARK), bodyParams(theRow()));

        // With other words between the label and the next value the text tells no password.
        onFile("label_then_words", "{{1}} help: ask {{2}} at the office.", null);
        Map<String, String> other = Map.of("1", "Password", "2", "Person Two");
        sender("META", "drop").send(message("label_then_words", other));
        assertEquals(other, bodyParams(theRow()));
    }

    @Test
    @DisplayName("drop: a label sent as a value, without the template on file: the next numbered value is not kept")
    void aLabelSentAsAValueOfAnUnknownTemplate() throws Exception {
        sender("WATI", "drop").send(message("unknown_template",
                Map.of("1", "Person One", "2", "Username", "3", "name-1", "4", "Password", "5", PASSWORD)));
        assertEquals(Map.of("1", "Person One", "2", "Username", "3", "name-1", "4", "Password", "5", MARK),
                bodyParams(theRow()));
    }

    @Test
    @DisplayName("drop: a label sent as a value before a link, as the last value, or under a name, changes nothing")
    void aLabelSentAsAValueBeforeNoPassword() throws Exception {
        for (Map<String, String> values : List.of(
                Map.of("1", "Password", "2", "https://learner.example.com/reset"),
                Map.of("1", "Person One", "2", "Password"),
                Map.of("label", "Password", "value", "name-1"))) {
            sender("WATI", "drop").send(message("unknown_template", values));
            assertEquals(values, bodyParams(theRow()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Meeting password", "Zoom Password:", "Reset password", "Forgot password?",
            "Password policy", "My password is not working", "Passwords", "Wifi password", "passwordless",
            "The password of your account, as sent to you by the office"})
    @DisplayName("drop: a value that says something else about a password is not a label")
    void notALabel(String value) throws Exception {
        Map<String, String> values = Map.of("1", value, "2", "name-1");
        sender("WATI", "drop").send(message("unknown_template", values));
        assertEquals(values, bodyParams(theRow()));
    }

    @Test
    @DisplayName("drop: a message built by an automation with a label sent as a value holds the mark after it")
    void aMessageBuiltByAnAutomationWithALabelAsAValue() throws Exception {
        onFile("labels_as_values", "{{1}}: {{2}}\n{{3}}: {{4}}", null);
        Map.Entry<Object, NotificationLog> keep =
                sentByAnAutomation("keep", "labels_as_values", "Username", "name-1", "Password", PASSWORD);
        Map.Entry<Object, NotificationLog> drop =
                sentByAnAutomation("drop", "labels_as_values", "Username", "name-1", "Password", PASSWORD);

        assertEquals(keep.getKey(), drop.getKey());
        assertTrue(keep.getValue().getMessagePayload().contains(PASSWORD));
        assertFalse(MailRig.values(drop.getValue()).toString().contains(PASSWORD));
        assertEquals(JSON.readTree(keep.getValue().getMessagePayload().replace(PASSWORD, MARK)),
                JSON.readTree(drop.getValue().getMessagePayload()));
    }

    @Test
    @DisplayName("drop: a message that tells nobody a password is stored as with keep")
    void otherMessagesAreStored() throws Exception {
        onFile("class_today", "Hi {{1}}, class at {{2}}. Forgot your password? Ask {{3}}.", "[\"name\",\"time\",\"office\"]");
        onFile("class_link", "Meeting password: join at {{1}}", "[\"live_class_password\"]");
        for (UnifiedSendRequest request : List.of(
                message("class_today", Map.of("name", "Person One", "time", "17:00", "office", "Person Two")),
                message("reset", Map.of("reset_password_link", "https://learner.example.com/r", "name", "Person One")),
                message("reset_done", Map.of("password", "https://learner.example.com/r")))) {
            sender("META", "keep").send(request);
            handedToMeta();
            Map<String, Object> kept = theRow();
            sender("META", "drop").send(request);
            handedToMeta();
            assertEquals(kept, theRow());
        }
    }

    @Test
    @DisplayName("drop: the reason of a refusal is stored without the password, and answered as it came")
    void theReasonOfARefusal() throws Exception {
        when(meta.sendTemplate(anyString(), any(), anyString(), any()))
                .thenThrow(new IllegalStateException("Parameter kestrel-42 is not allowed"));
        for (String value : List.of("keep", "drop")) {
            UnifiedSendResponse.RecipientResult result = sender("META", value)
                    .send(message("unknown_template", Map.of("password", PASSWORD))).getResults().get(0);
            assertEquals("Parameter kestrel-42 is not allowed", result.getError());
            Map<String, Object> row = theRow();
            String expected = "keep".equals(value) ? PASSWORD : MARK;
            assertEquals("Parameter " + expected + " is not allowed", ((Map<?, ?>) row.get("messagePayload")).get("error"));
            assertTrue(row.get("body").toString().endsWith("Error: Parameter " + expected + " is not allowed"));
            assertEquals("keep".equals(value), row.toString().contains(PASSWORD));
        }
    }

    @Test
    @DisplayName("a password inside a longer value is marked there; a very short one only as a whole value")
    void aPasswordInsideALongerValue() {
        Map<String, String> params = Map.of("1", "kestrel-42", "2", "Use kestrel-42 or kestrel-42x", "3", "Person One");
        assertEquals(Map.of("1", MARK, "2", "Use " + MARK + " or " + MARK + "x", "3", "Person One"),
                CredentialWhatsAppText.without(java.util.Set.of(PASSWORD), params));
        assertEquals(Map.of("1", MARK, "2", "a1b"),
                CredentialWhatsAppText.without(java.util.Set.of("a1"), Map.of("1", "a1", "2", "a1b")));
        assertSame(params, CredentialWhatsAppText.without(null, params));
        assertSame(params, CredentialWhatsAppText.without(java.util.Set.of(), params));
    }

    @ParameterizedTest
    @CsvSource({"META, userId", "WATI, userId", "META, user_id", "WATI, user_id"})
    @DisplayName("drop: a short password that is also a part of an id leaves the ids of the person and the sender whole")
    void aPasswordThatIsAPartOfAnId(String provider, String idParam) throws Exception {
        String person = "7c21234a-0f3e-4b7d-9a01-5d2f6c8e1b20";
        UnifiedSendRequest request = message("unknown_template",
                Map.of(idParam, person, "password", "1234", "note", "Use 1234 today"));
        request.getOptions().setOriginType("WORKFLOW");
        request.getOptions().setOriginId("wf-1234-9");
        request.getOptions().setOriginName("Batch 1234");
        sender(provider, "keep").send(request);
        Map<String, Object> kept = theRow();

        sender(provider, "drop").send(request);

        Map<String, Object> row = theRow();
        assertEquals(person, row.get("userId"));
        Map<?, ?> payload = (Map<?, ?>) row.get("messagePayload");
        assertEquals(List.of("WORKFLOW", "wf-1234-9", "Batch 1234"),
                List.of(payload.get("originType"), payload.get("originId"), payload.get("originName")));
        // Only the password and what quotes it differ from the row with keep, in the text of the row too.
        assertEquals(Map.of(idParam, person, "password", MARK, "note", "Use " + MARK + " today"), bodyParams(row));
        String text = kept.get("body").toString();
        assertTrue(text.contains("password=1234") && text.contains(idParam + "=" + person));
        assertEquals(sorted(text.replace("password=1234", "password=" + MARK).replace("Use 1234", "Use " + MARK)),
                sorted(row.get("body").toString()));
        for (String field : List.of("userId", "channelId", "source", "sourceId", "notificationType")) {
            assertEquals(kept.get(field), row.get(field), field);
        }
    }

    /** The parts of a row's text: the order of its values is not fixed. */
    private static List<String> sorted(String text) {
        return Stream.of(text.split("[{},|]")).map(String::trim).sorted().toList();
    }

    @Test
    @DisplayName("drop: each person's own password is marked in each person's own row")
    void severalPeopleInOneRequest() throws Exception {
        UnifiedSendRequest request = message("unknown_template", Map.of("password", PASSWORD, "note", "heron-17"));
        request.setRecipients(new ArrayList<>(request.getRecipients()));
        request.getRecipients().add(UnifiedSendRequest.Recipient.builder().phone("15550101")
                .variables(Map.of("password", "heron-17", "note", PASSWORD)).build());
        sender("META", "drop").send(request);
        assertEquals(Map.of("password", MARK, "note", "heron-17"), bodyParams(MailRig.row(rows.get(0))));
        assertEquals(Map.of("password", MARK, "note", PASSWORD), bodyParams(MailRig.row(rows.get(1))));
    }

    @Test
    @DisplayName("drop: a template that cannot be looked up does not stop the message")
    void aFailedLookupDoesNotStopTheMessage() throws Exception {
        when(templates.findByInstituteIdAndName(any(), any())).thenThrow(new IllegalStateException("no answer"));
        assertEquals("SENT", sender("META", "drop").send(message("login_details", credentials()))
                .getResults().get(0).getStatus());
        assertEquals(MARK, bodyParams(theRow()).get("password"));
    }

    // ==================== Sent again ====================

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("a stored message with the mark is not sent again as if it were the message; others in the request are")
    void aMarkedMessageIsNotSentAgain(String value) {
        UnifiedSendRequest request = message("login_details", Map.of("1", "Person One", "2", "name-1", "3", MARK));
        request.setRecipients(new ArrayList<>(request.getRecipients()));
        request.getRecipients().add(UnifiedSendRequest.Recipient.builder().phone("15550101")
                .variables(Map.of("1", "Person Two", "2", "name-2", "3", "heron-17")).build());

        UnifiedSendResponse response = sender("META", value).send(request);

        assertEquals(1, response.getAccepted());
        assertEquals(1, response.getFailed());
        UnifiedSendResponse.RecipientResult refused = response.getResults().stream()
                .filter(r -> PHONE.equals(r.getPhone())).findFirst().orElseThrow();
        assertFalse(refused.isSuccess());
        assertEquals("FAILED", refused.getStatus());
        assertEquals("This message held login details, so its text is not kept. Share the credentials to send them again",
                refused.getError());
        verify(meta, never()).sendTemplate(eq(PHONE), any(), any(), any());
        verify(meta).sendTemplate(eq("15550101"), any(), eq(INST), any());
        assertEquals(1, rows.size());
    }

    @Test
    @DisplayName("a request with nothing but marked messages sends and stores nothing")
    void onlyMarkedMessages() {
        UnifiedSendResponse response = sender("WATI", "drop").send(message("login_details", Map.of("3", MARK)));
        assertEquals(0, response.getAccepted());
        verifyNoInteractions(wati, meta);
        assertEquals(List.of(), rows);
    }

    // ==================== A message an automation builds in the provider's own form ====================

    /** Sends it; the request the provider gets, and the row it leaves. */
    private Map.Entry<Object, NotificationLog> sentByAnAutomation(String value, String template, String... values)
            throws Exception {
        List<Map<String, String>> params = Stream.of(values).map(v -> Map.of("type", "text", "text", v)).toList();
        WhatsAppTemplateRequest.MessageInfo message = new WhatsAppTemplateRequest.MessageInfo();
        message.setUserId("u-1");
        message.setPayload(Map.of("to", PHONE, "type", "template", "template", Map.of("name", template,
                "language", Map.of("code", "en"), "components", List.of(
                        Map.of("type", "header", "parameters", List.of(Map.of("type", "image",
                                "image", Map.of("link", "https://files.example.com/a.png")))),
                        Map.of("type", "body", "parameters", params)))));
        WhatsAppTemplateRequest request = new WhatsAppTemplateRequest();
        request.setInstituteId(INST);
        request.setMessages(List.of(message));

        ChannelToInstituteMappingRepository channels = channelOfTheInstitute();
        CombotWebhookService history = new CombotWebhookService(mock(InternalClientUtils.class), logs, channels,
                mock(ChannelFlowConfigRepository.class), JSON, mock(UserAnnouncementPreferenceService.class),
                mock(FlowActionRouter.class), mock(AdminCoreServiceClient.class), mock(WhatsAppOptOutStore.class));
        if (value != null) {
            ReflectionTestUtils.setField(history, "credentialWhatsAppText", new CredentialWhatsAppText(value, templates));
        }
        InstituteInternalService institutes = mock(InstituteInternalService.class);
        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setSetting("{\"setting\":{\"WHATSAPP_SETTING\":{\"data\":{\"UTILITY_WHATSAPP\":{\"provider\":\"COMBOT\","
                + "\"combot\":{\"apiUrl\":\"https://combot.example.com\",\"apiKey\":\"k\",\"phone_number_id\":\"channel-1\"}}}}}}");
        when(institutes.getInstituteByInstituteId(INST)).thenReturn(institute);
        RestTemplate provider = mock(RestTemplate.class);
        when(provider.postForEntity(anyString(), any(), eq(Map.class))).thenReturn(ResponseEntity.ok(
                Map.of("message", Map.of("queue_id", "q-1", "message_status", "queued"))));

        assertEquals(1, new CombotMessagingService(provider, history, institutes, JSON,
                mock(UserAnnouncementPreferenceService.class), logs).sendTemplateMessages(request).getSuccessCount());

        ArgumentCaptor<HttpEntity<?>> sent = ArgumentCaptor.captor();
        verify(provider).postForEntity(anyString(), sent.capture(), eq(Map.class));
        assertEquals(1, rows.size());
        return Map.entry(sent.getValue().getBody(), rows.remove(0));
    }

    @Test
    @DisplayName("a message built by an automation: keep stores what was sent, drop the mark in place of the password")
    void aMessageBuiltByAnAutomation() throws Exception {
        onFile("login_details", TEXT, "[\"name\",\"username\",\"password\"]");
        Map.Entry<Object, NotificationLog> without = sentByAnAutomation(null, "login_details", "Person One", "name-1", PASSWORD);
        Map.Entry<Object, NotificationLog> keep = sentByAnAutomation("keep", "login_details", "Person One", "name-1", PASSWORD);
        Map.Entry<Object, NotificationLog> drop = sentByAnAutomation("drop", "login_details", "Person One", "name-1", PASSWORD);

        assertTrue(without.getKey().toString().contains(PASSWORD));
        assertEquals(without.getKey(), keep.getKey());
        assertEquals(without.getKey(), drop.getKey());
        assertEquals(MailRig.row(without.getValue()), MailRig.row(keep.getValue()));
        assertTrue(keep.getValue().getMessagePayload().contains(PASSWORD));

        assertFalse(MailRig.values(drop.getValue()).toString().contains(PASSWORD));
        assertEquals(JSON.readTree(keep.getValue().getMessagePayload().replace(PASSWORD, MARK)),
                JSON.readTree(drop.getValue().getMessagePayload()));
        Map<String, Object> expected = MailRig.row(keep.getValue());
        expected.put("messagePayload", MailRig.row(drop.getValue()).get("messagePayload"));
        assertEquals(expected, MailRig.row(drop.getValue()));
    }

    @Test
    @DisplayName("drop: a message built by an automation without a password is stored as with keep")
    void anotherMessageBuiltByAnAutomation() throws Exception {
        onFile("class_today", "Hi {{1}}, class at {{2}}. Forgot your password? Ask us.", "[\"name\",\"time\"]");
        assertEquals(MailRig.row(sentByAnAutomation("keep", "class_today", "Person One", "17:00").getValue()),
                MailRig.row(sentByAnAutomation("drop", "class_today", "Person One", "17:00").getValue()));
    }

    // ==================== The template step of a chatbot ====================

    /** What a flow that opens with a template leaves: its answer, what the provider got, and its row. */
    private record Opened(String answer, Object sent, NotificationLog row) {
    }

    /**
     * Starts a flow whose first step sends {@code template} with two values of the conversation, through
     * the real engine and step. {@code refusal} is what the provider refuses the send with; null when it
     * takes it.
     */
    private Opened openedByAChatbot(String value, String template, String refusal) throws Exception {
        ChatbotMessageProvider provider = mock(ChatbotMessageProvider.class);
        when(provider.supports("WHATSAPP_META")).thenReturn(true);
        if (refusal == null) {
            when(provider.sendTemplate(anyString(), any(), anyString(), any())).thenReturn("wamid.9");
        } else {
            when(provider.sendTemplate(anyString(), any(), anyString(), any()))
                    .thenThrow(new IllegalStateException(refusal));
        }
        ChatbotFlowEngine engine = new ChatbotFlowEngine(mock(ChatbotFlowRepository.class),
                mock(ChatbotFlowNodeRepository.class), mock(ChatbotFlowEdgeRepository.class),
                mock(ChatbotFlowSessionRepository.class), mock(ChatbotDelayTaskRepository.class), logs,
                List.of(new SendTemplateNodeExecutor(JSON, List.of(provider), new VariableResolver(null, null))), JSON,
                mock(UserLookupService.class), new WhatsAppSendFailureService(logs, JSON), mock(WhatsAppOptOutStore.class));
        if (value != null) engine.setCredentialWhatsAppText(new CredentialWhatsAppText(value, templates));
        ChatbotFlowSession conversation = ChatbotFlowSession.builder().id("s-1").flowId("flow-1").instituteId(INST)
                .userPhone(PHONE).userId("u-1").channelType("WHATSAPP_META").businessChannelId("channel-1")
                .context("{\"username\":\"asha-1\",\"login_code\":\"kestrel-42\"}").build();
        ChatbotFlowNode opening = ChatbotFlowNode.builder().id("node-1").flowId("flow-1").nodeType("SEND_TEMPLATE")
                .name("Login").config("""
                        {"templateName":"%s","languageCode":"en",
                         "bodyParams":[{"index":1,"value":"{{session.username}}"},{"index":2,"value":"{{session.login_code}}"}],
                         "headerConfig":{"type":"image","url":"https://files.example.com/a.png"},
                         "buttonConfig":[{"type":"url","index":0,"urlSuffix":"?code={{session.login_code}}"}]}"""
                        .formatted(template)).build();

        String answer = engine.startOutbound(conversation, opening);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(provider).sendTemplate(eq(PHONE), sent.capture(), eq(INST), eq("channel-1"));
        assertEquals(1, rows.size());
        return new Opened(answer, sent.getValue(), rows.remove(0));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("the template step of a chatbot, taken or refused: keep stores what was sent, drop the mark in place of the password")
    void theTemplateStepOfAChatbot(boolean refused) throws Exception {
        onFile("login_details", "Username: {{1}} Password: {{2}}", null);
        String refusal = refused ? "Parameter kestrel-42 is not allowed" : null;
        Opened without = openedByAChatbot(null, "login_details", refusal);
        Opened keep = openedByAChatbot("keep", "login_details", refusal);
        verify(templates, never()).findByInstituteIdAndName(any(), any());
        Opened drop = openedByAChatbot("drop", "login_details", refusal);
        verify(templates).findByInstituteIdAndName(INST, "login_details");

        // The person gets the same message and the caller the same answer, whatever the switch says.
        assertEquals(List.of("asha-1", PASSWORD), ((Map<?, ?>) without.sent()).get("bodyParams"));
        assertEquals(without.sent(), keep.sent());
        assertEquals(without.sent(), drop.sent());
        assertEquals(refused ? "Failed to send template: Parameter kestrel-42 is not allowed" : null, without.answer());
        assertEquals(without.answer(), keep.answer());
        assertEquals(without.answer(), drop.answer());

        assertEquals(MailRig.values(without.row()).toString().replaceAll("notificationDate=[^,}]+", ""),
                MailRig.values(keep.row()).toString().replaceAll("notificationDate=[^,}]+", ""));
        Map<String, Object> kept = MailRig.row(keep.row());
        assertEquals(Map.of("1", "asha-1", "2", PASSWORD), bodyParams(kept));
        assertEquals(Map.of("0", "?code=" + PASSWORD), ((Map<?, ?>) kept.get("messagePayload")).get("buttonParams"));
        assertEquals(refused ? "FAILED" : null, ((Map<?, ?>) kept.get("messagePayload")).get("deliveryStatus"));

        assertFalse(MailRig.values(drop.row()).toString().contains(PASSWORD));
        // The row differs from the one with keep in the password only, wherever it stood.
        assertEquals(JSON.writeValueAsString(kept).replace(PASSWORD, MARK), JSON.writeValueAsString(MailRig.row(drop.row())));
        assertEquals(keep.row().getSourceId(), drop.row().getSourceId());
        assertEquals(refused ? null : "wamid.9", drop.row().getSourceId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("drop: the template step of a chatbot whose template tells nobody a password is stored as with keep")
    void anotherTemplateStepOfAChatbot(boolean refused) throws Exception {
        onFile("class_today", "Hi {{1}}, the code of your class is {{2}}. Forgot your password? Ask us.", "[\"name\",\"code\"]");
        String refusal = refused ? "Parameter kestrel-42 is not allowed" : null;
        Opened keep = openedByAChatbot("keep", "class_today", refusal);
        Opened drop = openedByAChatbot("drop", "class_today", refusal);

        assertEquals(keep.sent(), drop.sent());
        assertEquals(keep.answer(), drop.answer());
        assertEquals(MailRig.row(keep.row()), MailRig.row(drop.row()));
        assertEquals(Map.of("1", "asha-1", "2", PASSWORD), bodyParams(MailRig.row(drop.row())));
    }

    // ==================== What the provider reports back ====================

    private static ChannelToInstituteMappingRepository channelOfTheInstitute() {
        ChannelToInstituteMappingRepository channels = mock(ChannelToInstituteMappingRepository.class);
        ChannelToInstituteMapping channel = new ChannelToInstituteMapping();
        channel.setInstituteId(INST);
        when(channels.findById("channel-1")).thenReturn(Optional.of(channel));
        return channels;
    }

    /** An event as WATI posts it, processed; the row it leaves. */
    private Map<String, Object> reported(String value, String event) throws Exception {
        WebhookEventProcessor processor = new WebhookEventProcessor(logs, JSON, mock(FlowActionRouter.class),
                channelOfTheInstitute(), mock(ChannelFlowConfigRepository.class), mock(ChatbotFlowEngine.class));
        if (value != null) {
            ReflectionTestUtils.setField(processor, "credentialWhatsAppText", new CredentialWhatsAppText(value, templates));
        }
        processor.processEvent(new WatiWebhookHandler(JSON).parse(event, new HttpHeaders(),
                new vacademy.io.notification_service.features.webhook.handler.VendorWebhookHandler.WebhookContext("channel-1")));
        return theRow();
    }

    private static String ours(String eventType, String template, String text) {
        return """
                {"eventType":"%s","id":"%s","waId":"15550100","owner":true,"type":"template","templateName":"%s",
                 "text":"%s","timestamp":"1766400000","buttons":[{"text":"%s"}]}"""
                .formatted(eventType, eventType + template, template, text, text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"templateMessageSent", "sentMessageDELIVERED", "sentMessageREAD"})
    @DisplayName("our message about a login, reported back: keep stores it as it came, drop a note")
    void ourMessageReportedBack(String eventType) throws Exception {
        onFile("login_details", TEXT, "[\"name\",\"username\",\"password\"]");
        String event = ours(eventType, "login_details", "Your password is kestrel-42");

        Map<String, Object> without = reported(null, event);
        assertEquals(without, reported("keep", event));
        assertEquals("Your password is kestrel-42", without.get("body"));
        assertTrue(without.get("messagePayload").toString().contains(PASSWORD));

        Map<String, Object> dropped = reported("drop", event);
        assertEquals("This message contained login details. Its text is not kept.", dropped.get("body"));
        assertFalse(dropped.toString().contains(PASSWORD));
        // Everything that says which message it is, to whom and how it fared stays.
        for (String field : List.of("notificationType", "channelId", "source", "instituteId", "deliveryStatus",
                "senderBusinessChannelId")) {
            assertEquals(without.get(field), dropped.get(field), field);
        }
        assertEquals("login_details", ((Map<?, ?>) dropped.get("messagePayload")).get("templateName"));
        assertEquals("15550100", ((Map<?, ?>) dropped.get("messagePayload")).get("waId"));
    }

    @Test
    @DisplayName("drop: a message of ours whose template is not on file is told by the word itself")
    void ourMessageWithoutATemplate() throws Exception {
        assertEquals("This message contained login details. Its text is not kept.",
                reported("drop", ours("sessionMessageSent", "", "Username: name-1 Password: kestrel-42")).get("body"));
        assertEquals("Class at 5", reported("drop", ours("sessionMessageSent", "", "Class at 5")).get("body"));
    }

    @Test
    @DisplayName("drop: a template on file without a password is kept, whatever its words")
    void ourMessageAboutSomethingElse() throws Exception {
        onFile("class_today", "Hi {{1}}. Forgot your password? Ask us.", "[\"name\"]");
        String event = ours("templateMessageSent", "class_today", "Hi Person One. Forgot your password? Ask us.");
        assertEquals(reported("keep", event), reported("drop", event));
    }

    @Test
    @DisplayName("drop: what a learner writes is stored as it came")
    void whatALearnerWrites() throws Exception {
        String event = """
                {"eventType":"message","id":"in-1","waId":"15550100","owner":false,"type":"text",
                 "text":"My password kestrel-42 does not work","timestamp":"1766400000"}""";
        Map<String, Object> dropped = reported("drop", event);
        assertEquals(reported("keep", event), dropped);
        assertEquals("My password kestrel-42 does not work", dropped.get("body"));
        assertEquals("WHATSAPP_MESSAGE_INCOMING", dropped.get("notificationType"));
    }
}
