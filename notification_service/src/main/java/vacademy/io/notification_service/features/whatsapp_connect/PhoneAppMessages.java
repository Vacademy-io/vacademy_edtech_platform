package vacademy.io.notification_service.features.whatsapp_connect;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowSession;
import vacademy.io.notification_service.features.chatbot_flow.enums.ChatbotSessionStatus;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowSessionRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotEscalationService;
import vacademy.io.notification_service.features.combot.enums.CombotNotificationType;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Numbers that stay in use in the WhatsApp Business app on a phone (Meta: Coexistence). What is sent
 * there reaches us as {@code smb_message_echoes}, and the chats from before connecting as
 * {@code history}. Both only go into the Inbox: nothing here sends, starts a bot or runs a workflow.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PhoneAppMessages {

    /** {@code source} of the rows written here; the Inbox shows "Sent from the phone" for it. */
    public static final String SOURCE = "WHATSAPP_PHONE_APP";

    private static final String OUTGOING = CombotNotificationType.WHATSAPP_OUTGOING.getType();
    private static final String INCOMING = CombotNotificationType.WHATSAPP_INCOMING.getType();
    private static final int BATCH = 200;
    /** After a person answers from the phone, the bot leaves that chat alone for this long. */
    private static final Duration BOT_QUIET = Duration.ofHours(12);
    /** The business switched off sharing its old chats in Meta's window: its choice, not a fault. */
    private static final int HISTORY_NOT_SHARED = 2593109;

    private final NotificationLogRepository logs;
    private final ChannelToInstituteMappingRepository mappings;
    private final CombotWebhookService messages;
    private final ChatbotFlowSessionRepository botSessions;
    private final ChatbotEscalationService escalations;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper;

    /** Not quiet for a bot chat that staff started after that answer: it was asked for. */
    public boolean isBotQuiet(String phoneNumberId, String customerPhone) {
        NotificationLog reply = lastReplyFromPhone(logs, phoneNumberId, customerPhone, Instant.now().minus(BOT_QUIET))
                .orElse(null);
        return reply != null && botSessions.findFirstByInstituteIdAndUserPhoneAndStatusOrderByLastActivityAtDesc(
                        reply.getInstituteId(), customerPhone, ChatbotSessionStatus.ACTIVE.name())
                .filter(s -> s.getStartedAt() != null && s.getStartedAt().toInstant().isAfter(reply.getNotificationDate()))
                .isEmpty();
    }

    public static Optional<NotificationLog> lastReplyFromPhone(NotificationLogRepository logs, String phoneNumberId,
                                                               String customerPhone, Instant after) {
        return logs.findTopBySourceAndChannelIdAndSenderBusinessChannelIdAndNotificationTypeAndNotificationDateAfterOrderByNotificationDateDesc(
                SOURCE, customerPhone, phoneNumberId, OUTGOING, after);
    }

    // ------------------------------------------------------------------ sent from the phone

    /** Throws when one could not be stored, after trying the others: repeating them all is harmless. */
    public void echoes(JsonNode value) {
        Number number = numberOf(value);
        if (number == null) return;
        RuntimeException failed = null;
        for (JsonNode echo : value.path("message_echoes")) {
            try {
                handleEcho(number, echo);
            } catch (RuntimeException e) {
                failed = e;
            }
        }
        if (failed != null) throw failed;
    }

    private void handleEcho(Number number, JsonNode echo) {
        switch (echo.path("type").asText("")) {
            case "edit" -> changeBody(number, echo.path("edit").path("original_message_id").asText(""),
                    textOf(echo.path("edit").path("message")));
            case "revoke" -> changeBody(number, echo.path("revoke").path("original_message_id").asText(""),
                    "[deleted message]");
            default -> echo(number, echo);
        }
    }

    private void echo(Number number, JsonNode echo) {
        String customer = digits(echo.path("to").asText(""));
        String id = echo.path("id").asText("");
        if (customer.isEmpty() || id.isEmpty()) {
            log.info("WhatsApp phone app: a sent message without a phone number is not stored");
            return;
        }
        // First, so that a repeat after a failure still does it.
        personAnswered(number, customer);
        NotificationLog row = row(number, customer, id, OUTGOING, textOf(echo), timeOf(echo));
        logs.findTopByChannelIdAndSenderBusinessChannelIdAndNotificationTypeOrderByNotificationDateDesc(
                customer, number.id(), OUTGOING).ifPresent(previous -> row.setUserId(previous.getUserId()));
        store(row);
    }

    /** Ends what the bot was doing in this chat, its waiting steps included, and clears "needs a reply". */
    private void personAnswered(Number number, String customer) {
        for (ChatbotFlowSession session : botSessions.findByInstituteIdAndUserPhone(number.instituteId(), customer)) {
            if (!ChatbotSessionStatus.ACTIVE.name().equals(session.getStatus())) continue;
            session.setStatus(ChatbotSessionStatus.COMPLETED.name());
            session.setCompletedAt(new Timestamp(System.currentTimeMillis()));
            botSessions.save(session);
        }
        escalations.resolveForPhone(number.instituteId(), customer, SOURCE);
    }

    private void changeBody(Number number, String originalId, String body) {
        NotificationLog row = originalId.isEmpty() ? null : stored(number, List.of(originalId)).get(originalId);
        if (row == null) return;
        row.setBody(body);
        logs.save(row);
    }

    // ------------------------------------------------------------------ chats from before connecting

    public void history(JsonNode value) {
        Number number = numberOf(value);
        if (number == null) return;
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        List<NotificationLog> rows = new ArrayList<>();
        for (JsonNode part : value.path("history")) {
            for (JsonNode error : part.path("errors")) {
                int code = error.path("code").asInt();
                if (code == HISTORY_NOT_SHARED) {
                    log.info("WhatsApp phone app: institute {} did not share its old chats", number.instituteId());
                } else {
                    log.warn("WhatsApp phone app: old chats of institute {} refused with code {}", number.instituteId(), code);
                }
            }
            for (JsonNode thread : part.path("threads")) {
                String customer = digits(thread.path("id").asText(thread.path("context").path("wa_id").asText("")));
                if (customer.isEmpty()) continue;
                for (JsonNode message : thread.path("messages")) rows.add(historyRow(number, customer, message));
            }
            JsonNode progress = part.path("metadata");
            if (progress.has("progress")) {
                log.info("WhatsApp phone app: old chats of institute {}: phase {}, chunk {}, {}%", number.instituteId(),
                        progress.path("phase").asInt(), progress.path("chunk_order").asInt(), progress.path("progress").asInt());
            }
        }
        // Photos and files follow on their own, for messages that came as a placeholder before.
        for (JsonNode message : value.path("messages")) {
            String from = digits(message.path("from").asText(""));
            String customer = from.equals(number.display()) ? digits(message.path("to").asText("")) : from;
            rows.add(historyRow(number, customer, message));
        }
        rows.removeIf(r -> r.getSourceId().isEmpty());
        for (int i = 0; i < rows.size(); i += BATCH) {
            List<NotificationLog> batch = rows.subList(i, Math.min(rows.size(), i + BATCH));
            transaction.executeWithoutResult(status -> saveHistory(number, batch));
        }
    }

    private NotificationLog historyRow(Number number, String customer, JsonNode message) {
        boolean sent = digits(message.path("from").asText("")).equals(number.display());
        NotificationLog row = row(number, customer, message.path("id").asText(""), sent ? OUTGOING : INCOMING,
                textOf(message), timeOf(message));
        if (sent) {
            row.setDeliveryStatus(switch (message.path("history_context").path("status").asText("")) {
                case "READ", "PLAYED" -> "READ";
                case "DELIVERED" -> "DELIVERED";
                case "SENT" -> "SENT";
                default -> null;
            });
        } else if (!isPlaceholder(message)) {
            row.setMessagePayload(message.toString());
        }
        return row;
    }

    private void saveHistory(Number number, List<NotificationLog> rows) {
        // A message that also arrived live is there under another row id.
        Map<String, NotificationLog> stored = stored(number, rows.stream().map(NotificationLog::getSourceId).toList());
        rows.stream().filter(row -> !row.getChannelId().isEmpty())
                .filter(row -> !stored.containsKey(row.getSourceId())
                        || PLACEHOLDER.equals(stored.get(row.getSourceId()).getBody()))
                .forEach(this::store);
    }

    private void store(NotificationLog row) {
        String key = row.getInstituteId() + "/" + row.getSourceId();
        logs.savePhoneAppMessage("wa-phone-" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)), row);
    }

    // ------------------------------------------------------------------ helpers

    private static final String PLACEHOLDER = "[media]";

    /** {@code display}: the number itself, digits only, which is how Meta names the business as sender. */
    private record Number(String id, String display, String instituteId) {
    }

    private Number numberOf(JsonNode value) {
        JsonNode metadata = value.path("metadata");
        String id = metadata.path("phone_number_id").asText("");
        Number number = mappings.findById(id)
                .map(m -> new Number(id, digits(metadata.path("display_phone_number").asText("")), m.getInstituteId()))
                .orElse(null);
        if (number == null) log.warn("WhatsApp phone app: number {} belongs to no institute", id);
        return number;
    }

    private Map<String, NotificationLog> stored(Number number, List<String> messageIds) {
        Map<String, NotificationLog> byId = new HashMap<>();
        logs.findByInstituteIdAndSourceIdInAndNotificationTypeIn(number.instituteId(), messageIds,
                List.of(OUTGOING, INCOMING)).forEach(row -> byId.putIfAbsent(row.getSourceId(), row));
        return byId;
    }

    private static NotificationLog row(Number number, String customer, String messageId, String type, String body,
                                       Instant at) {
        NotificationLog row = new NotificationLog();
        row.setNotificationType(type);
        row.setChannelId(customer);
        row.setBody(body);
        row.setSource(SOURCE);
        row.setSourceId(messageId);
        row.setSenderBusinessChannelId(number.id());
        row.setInstituteId(number.instituteId());
        row.setNotificationDate(at);
        return row;
    }

    private String textOf(JsonNode message) {
        if (isPlaceholder(message)) return PLACEHOLDER;
        return messages.displayText(objectMapper.convertValue(message, new TypeReference<Map<String, Object>>() {}));
    }

    private static boolean isPlaceholder(JsonNode message) {
        return "media_placeholder".equals(message.path("type").asText());
    }

    /** The phone's clock may be ahead: a message is never newer than now. */
    private static Instant timeOf(JsonNode message) {
        Instant now = Instant.now();
        long seconds = message.path("timestamp").asLong(0);
        if (seconds <= 0) return now;
        Instant at = Instant.ofEpochSecond(seconds);
        return at.isAfter(now) ? now : at;
    }

    private static String digits(String value) {
        return value.replaceAll("\\D", "");
    }
}
