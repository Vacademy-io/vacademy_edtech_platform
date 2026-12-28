package vacademy.io.notification_service.features.whatsapp_connect;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowSession;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowSessionRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotEscalationService;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Chats from the phone land in the Inbox once, with their own time, and end what the bot was doing. */
class PhoneAppMessagesTest {

    private static final String META = "\"metadata\":{\"phone_number_id\":\"P1\",\"display_phone_number\":\"+91 90000 00001\"}";

    private final NotificationLogRepository logs = mock(NotificationLogRepository.class);
    private final ChannelToInstituteMappingRepository mappings = mock(ChannelToInstituteMappingRepository.class);
    private final CombotWebhookService messages = mock(CombotWebhookService.class);
    private final ChatbotFlowSessionRepository botSessions = mock(ChatbotFlowSessionRepository.class);
    private final ChatbotEscalationService escalations = mock(ChatbotEscalationService.class);
    private final PhoneAppMessages phoneApp = new PhoneAppMessages(logs, mappings, messages, botSessions, escalations,
            mock(PlatformTransactionManager.class), new ObjectMapper());
    /** What is in the table, saved rows included. */
    private final List<NotificationLog> table = new ArrayList<>();

    @BeforeEach
    void anInstituteWithTheNumber() {
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setInstituteId("I1");
        when(mappings.findById("P1")).thenReturn(Optional.of(mapping));
        when(messages.displayText(any())).thenAnswer(i -> {
            Map<?, ?> text = (Map<?, ?>) i.<Map<String, Object>>getArgument(0).get("text");
            return text == null ? "[image]" : text.get("body");
        });
        when(logs.findByInstituteIdAndSourceIdInAndNotificationTypeIn(any(), any(), any())).thenAnswer(i -> table.stream()
                .filter(r -> r.getInstituteId().equals(i.getArgument(0)))
                .filter(r -> i.<Collection<String>>getArgument(1).contains(r.getSourceId())).toList());
        // As the query does it; PhoneAppMessagesPostgresTest runs the query itself.
        when(logs.savePhoneAppMessage(any(), any())).thenAnswer(i -> {
            NotificationLog row = i.getArgument(1);
            row.setId(i.getArgument(0));
            NotificationLog there = table.stream().filter(x -> x.getId().equals(row.getId())).findFirst().orElse(null);
            if (there == null) {
                table.add(row);
            } else if ("[media]".equals(there.getBody())) {
                there.setBody(row.getBody());
                there.setMessagePayload(row.getMessagePayload());
            }
            return 1;
        });
    }

    private void echo(String echo) throws Exception {
        phoneApp.echoes(new ObjectMapper().readTree("{" + META + ",\"message_echoes\":[" + echo + "]}"));
    }

    private void history(String rest) throws Exception {
        phoneApp.history(new ObjectMapper().readTree("{" + META + "," + rest + "}"));
    }

    private static String thread(String messages) {
        return "\"history\":[{\"metadata\":{\"phase\":0,\"chunk_order\":1,\"progress\":50},"
                + "\"threads\":[{\"id\":\"919\",\"messages\":[" + messages + "]}]}]";
    }

    private static final String SENT = "{\"from\":\"919000000001\",\"to\":\"919\",\"id\":\"w1\",\"timestamp\":\"1700000000\","
            + "\"type\":\"text\",\"text\":{\"body\":\"Hello\"}}";

    @Test
    void aMessageFromThePhoneIsStoredOnceWithItsOwnTime() throws Exception {
        echo(SENT);
        echo(SENT);
        assertThat(table).singleElement().satisfies(row -> {
            assertThat(row.getNotificationType()).isEqualTo("WHATSAPP_MESSAGE_OUTGOING");
            assertThat(row.getSource()).isEqualTo("WHATSAPP_PHONE_APP");
            assertThat(row.getChannelId()).isEqualTo("919");
            assertThat(row.getSenderBusinessChannelId()).isEqualTo("P1");
            assertThat(row.getInstituteId()).isEqualTo("I1");
            assertThat(row.getBody()).isEqualTo("Hello");
            assertThat(row.getNotificationDate()).isEqualTo(Instant.ofEpochSecond(1700000000));
        });
    }

    @Test
    void answeringFromThePhoneEndsTheBotAndClearsTheAlert() throws Exception {
        ChatbotFlowSession active = session("ACTIVE");
        ChatbotFlowSession old = session("ERROR");
        when(botSessions.findByInstituteIdAndUserPhone("I1", "919")).thenReturn(List.of(active, old));
        echo(SENT);
        assertThat(active.getStatus()).isEqualTo("COMPLETED");
        assertThat(old.getStatus()).isEqualTo("ERROR");
        verify(botSessions, never()).save(old);
        verify(escalations).resolveForPhone("I1", "919", "WHATSAPP_PHONE_APP");
    }

    @Test
    void oneMessageThatFailsCostsNoOtherAndIsReported() {
        ChatbotFlowSession active = session("ACTIVE");
        when(botSessions.findByInstituteIdAndUserPhone("I1", "919")).thenReturn(List.of(active));
        doThrow(new IllegalStateException("db")).when(botSessions).save(active);
        assertThatThrownBy(() -> echo(SENT + "," + SENT.replace("\"to\":\"919\"", "\"to\":\"918\"").replace("w1", "w5")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(table).singleElement().extracting(NotificationLog::getSourceId).isEqualTo("w5");
    }

    @Test
    void theBotIsQuietAfterAnAnswerUnlessStaffStartedItSince() {
        assertThat(phoneApp.isBotQuiet("P1", "919")).isFalse();
        NotificationLog answer = new NotificationLog();
        answer.setInstituteId("I1");
        answer.setNotificationDate(Instant.now().minusSeconds(600));
        when(logs.findTopBySourceAndChannelIdAndSenderBusinessChannelIdAndNotificationTypeAndNotificationDateAfterOrderByNotificationDateDesc(
                eq("WHATSAPP_PHONE_APP"), eq("919"), eq("P1"), eq("WHATSAPP_MESSAGE_OUTGOING"), any())).thenReturn(Optional.of(answer));
        assertThat(phoneApp.isBotQuiet("P1", "919")).isTrue();
        ChatbotFlowSession started = session("ACTIVE");
        when(botSessions.findFirstByInstituteIdAndUserPhoneAndStatusOrderByLastActivityAtDesc("I1", "919", "ACTIVE"))
                .thenReturn(Optional.of(started));
        started.setStartedAt(Timestamp.from(Instant.now().minusSeconds(900)));
        assertThat(phoneApp.isBotQuiet("P1", "919")).isTrue();
        started.setStartedAt(Timestamp.from(Instant.now().minusSeconds(60)));
        assertThat(phoneApp.isBotQuiet("P1", "919")).isFalse();
    }

    private static ChatbotFlowSession session(String status) {
        ChatbotFlowSession session = new ChatbotFlowSession();
        session.setStatus(status);
        return session;
    }

    @Test
    void editsAndDeletionsChangeTheStoredMessage() throws Exception {
        echo(SENT);
        echo("{\"id\":\"w2\",\"to\":\"919\",\"type\":\"edit\",\"edit\":{\"original_message_id\":\"w1\","
                + "\"message\":{\"type\":\"text\",\"text\":{\"body\":\"Hi\"}}}}");
        assertThat(table).singleElement().extracting(NotificationLog::getBody).isEqualTo("Hi");
        echo("{\"id\":\"w3\",\"to\":\"919\",\"type\":\"revoke\",\"revoke\":{\"original_message_id\":\"w1\"}}");
        assertThat(table).singleElement().extracting(NotificationLog::getBody).isEqualTo("[deleted message]");
        echo("{\"id\":\"w4\",\"to\":\"919\",\"type\":\"revoke\",\"revoke\":{\"original_message_id\":\"unknown\"}}");
        assertThat(table).hasSize(1);
    }

    @Test
    void oldChatsKeepTheirSideAndTimeAndStartNothing() throws Exception {
        String received = "{\"from\":\"919\",\"id\":\"h1\",\"timestamp\":\"1700000001\",\"type\":\"text\",\"text\":{\"body\":\"Fees?\"}}";
        String sent = "{\"from\":\"919000000001\",\"id\":\"h2\",\"timestamp\":\"4000000000\",\"type\":\"text\","
                + "\"text\":{\"body\":\"500\"},\"history_context\":{\"status\":\"READ\"}}";
        history(thread(received + "," + sent));
        history(thread(received + "," + sent));
        assertThat(table).extracting(NotificationLog::getNotificationType)
                .containsExactly("WHATSAPP_MESSAGE_INCOMING", "WHATSAPP_MESSAGE_OUTGOING");
        assertThat(table).extracting(NotificationLog::getChannelId).containsOnly("919");
        assertThat(table.get(0).getNotificationDate()).isEqualTo(Instant.ofEpochSecond(1700000001));
        assertThat(table.get(1).getNotificationDate()).as("a phone clock that is ahead").isBeforeOrEqualTo(Instant.now());
        assertThat(table.get(1).getDeliveryStatus()).isEqualTo("READ");
        verify(messages, never()).processIncomingMessageFromWebhook(any(), any(), any());
        verifyNoInteractions(botSessions, escalations);
    }

    @Test
    void aPhotoReplacesItsPlaceholder() throws Exception {
        history(thread("{\"from\":\"919\",\"id\":\"h1\",\"timestamp\":\"1700000001\",\"type\":\"media_placeholder\"}"));
        assertThat(table).singleElement().extracting(NotificationLog::getBody).isEqualTo("[media]");
        history("\"messages\":[{\"from\":\"919\",\"id\":\"h1\",\"timestamp\":\"1700000001\",\"type\":\"image\",\"image\":{\"id\":\"m\"}}]");
        assertThat(table).singleElement().satisfies(row -> {
            assertThat(row.getBody()).isEqualTo("[image]");
            assertThat(row.getMessagePayload()).contains("\"id\":\"m\"");
        });
    }

    @Test
    void oldChatsThatWereNotSharedAndUnknownNumbersAreNoFault() throws Exception {
        history("\"history\":[{\"errors\":[{\"code\":2593109}]}]");
        when(mappings.findById("P1")).thenReturn(Optional.empty());
        echo(SENT);
        history(thread(SENT));
        assertThat(table).isEmpty();
    }
}
