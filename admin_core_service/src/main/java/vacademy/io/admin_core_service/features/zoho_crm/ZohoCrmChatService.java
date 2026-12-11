package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * WhatsApp for Zoho records: starts the institute's chatbot flow for a new record or after an AI
 * call, then keeps the Zoho record up to date with the chat.
 *
 * <p>The chat itself runs in notification_service like any other, so staff see it in the WhatsApp
 * inbox. Here it is only looked at now and then: a note once it goes quiet, answers into their
 * fields, and a task as soon as the bot asks for a person.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZohoCrmChatService {

    static final String NEW_LEAD = "NEW_LEAD";
    static final String AFTER_CALL = "AFTER_CALL";
    /** Key in the result→flow map for a call nobody answered. */
    static final String NOT_CONNECTED = "not_connected";
    /** Key in the status map for "this person replied on WhatsApp". */
    static final String REPLIED = "whatsapp_replied";

    /** A message this late would make no sense to the person. */
    static final Duration TOO_LATE = Duration.ofHours(48);
    /** No message for this long and the chat is written down; more talk later adds another note. */
    static final Duration QUIET = Duration.ofMinutes(30);
    static final Duration NO_REPLY = Duration.ofHours(24);
    static final Duration FOLLOW_FOR = Duration.ofDays(7);
    private static final Duration CHECK = Duration.ofMinutes(5);
    private static final Duration CHECK_SLOWLY = Duration.ofMinutes(30);
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private final ZohoCrmChatStore chats;
    private final ZohoCrmStore store;
    private final ZohoCrmClient zoho;
    private final ZohoCrmAccess access;
    private final ZohoWhatsAppClient whatsapp;

    // ── What asks for a chat ─────────────────────────────────────────────────────

    void newRecord(ZohoCrmConnection c, JsonNode r) {
        String recordId = r.path("id").asText("");
        String phone = ZohoCrmMapping.phoneOf(r, c.countryCode());
        if (recordId.isEmpty() || phone == null) return;
        Map<String, String> v = new LinkedHashMap<>();
        ZohoCrmMapping.variables(r, c.variableMap()).forEach((k, x) -> v.put(k, String.valueOf(x)));
        put(v, "email", ZohoCrmMapping.text(r.path("Email")));
        chats.queue(c, c.module(), recordId, ZohoCrmMapping.nameOf(r), NEW_LEAD, c.newLeadFlow(), phone, v);
    }

    @SuppressWarnings("unchecked")
    void afterCall(ZohoCrmConnection c, ZohoCrmStore.CallRow row, Map<String, Object> call) {
        String flow = flowFor(call, c.resultFlows());
        Object phone = call.get("phone_number");
        if (flow == null || phone == null) return;
        Map<String, Object> o = ZohoCrmMapping.outcome(call);
        Map<String, String> v = new LinkedHashMap<>();
        if (call.get("variables") instanceof Map<?, ?> m) m.forEach((k, x) -> put(v, String.valueOf(k), x));
        if (call.get("contact") instanceof Map<?, ?> m) put(v, "email", m.get("email"));
        put(v, "call_result", o.get("disposition") == null ? null : String.valueOf(o.get("disposition")).replace('_', ' '));
        put(v, "call_summary", o.get("summary"));
        chats.queue(c, row.module(), row.recordId(), row.recordName(), AFTER_CALL, flow, String.valueOf(phone), v);
    }

    /** The flow chosen for how this call ended, or null for none. */
    static String flowFor(Map<String, Object> call, Map<String, String> flows) {
        if (!ZohoCrmMapping.connected(call)) {
            // Cancelled or never dialled is not "they did not pick up".
            return Set.of("no_answer", "busy").contains(String.valueOf(call.get("status"))) ? flows.get(NOT_CONNECTED) : null;
        }
        return ZohoCrmMapping.mapped(call, flows);
    }

    private static void put(Map<String, String> m, String k, Object v) {
        if (v != null && !String.valueOf(v).isBlank()) m.put(k, String.valueOf(v));
    }

    // ── Starting ─────────────────────────────────────────────────────────────────

    @Scheduled(fixedDelayString = "${zoho.crm.chat-start-delay-ms:20000}", initialDelay = 80000)
    @SchedulerLock(name = "ZohoCrmChatStart", lockAtMostFor = "PT15M", lockAtLeastFor = "PT5S")
    public void startPass() {
        if (!zoho.isConfigured()) return;
        for (ZohoCrmChatStore.ChatRow row : chats.due("NEW")) {
            if (Thread.currentThread().isInterrupted()) return;
            try {
                start(row);
            } catch (RuntimeException e) {
                // The reference makes starting again safe even if this one did go out.
                log.warn("zoho-crm: whatsapp start {} failed: {}", row.id(), e.toString());
                chats.later(row.id(), CHECK, "WhatsApp could not be reached. It will be tried again.");
            }
        }
    }

    void start(ZohoCrmChatStore.ChatRow row) {
        ZohoCrmConnection c = store.connection(row.instituteId()).filter(ZohoCrmConnection::isConnected).orElse(null);
        if (c == null || !access.allowed(row.instituteId())) return;
        if (row.createdAt().isBefore(Instant.now().minus(TOO_LATE))) {
            chats.finish(row.id(), "SKIPPED", row.reason() == null ? "Waited too long." : row.reason());
            return;
        }
        if (c.testMode()) {
            chats.finish(row.id(), "SKIPPED", "Test mode is on, so no WhatsApp message was sent.");
            return;
        }
        if (chats.startedSince(c.instituteId(), Instant.now().minus(Duration.ofHours(24))) >= c.dailyLimit()) {
            chats.later(row.id(), CHECK_SLOWLY, "Daily limit of " + c.dailyLimit() + " WhatsApp chats reached.");
            return;
        }
        JsonNode r;
        try {
            r = whatsapp.start(row.instituteId(), row.flowId(), row.phone(), row.recordName(), row.variables(),
                    "zoho:" + row.orgId() + ":" + row.module() + ":" + row.recordId() + ":" + row.moment());
        } catch (ZohoWhatsAppClient.Refused e) {
            chats.finish(row.id(), "FAILED", e.getMessage());
            return;
        }
        String reason = ZohoCrmMapping.text(r.path("reason"));
        switch (r.path("status").asText()) {
            case "STARTED", "ALREADY_STARTED" -> chats.started(row.id(), r.path("sessionId").asText(), CHECK);
            case "BUSY" -> chats.later(row.id(), CHECK_SLOWLY, reason);
            case "OPTED_OUT" -> chats.finish(row.id(), "SKIPPED", reason);
            default -> chats.finish(row.id(), "FAILED", reason == null ? "WhatsApp did not accept the message." : reason);
        }
    }

    // ── Writing back ─────────────────────────────────────────────────────────────

    @Scheduled(fixedDelayString = "${zoho.crm.chat-follow-delay-ms:30000}", initialDelay = 90000)
    @SchedulerLock(name = "ZohoCrmChatFollow", lockAtMostFor = "PT15M", lockAtLeastFor = "PT5S")
    public void followPass() {
        if (!zoho.isConfigured()) return;
        for (ZohoCrmChatStore.ChatRow row : chats.due("CHATTING")) {
            if (Thread.currentThread().isInterrupted()) return;
            try {
                follow(row, Instant.now());
            } catch (ZohoWhatsAppClient.Refused e) {
                chats.finish(row.id(), "FAILED", e.getMessage());
            } catch (ZohoCrmException e) {
                chats.later(row.id(), CHECK_SLOWLY, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("zoho-crm: whatsapp follow {} failed: {}", row.id(), e.toString());
                chats.later(row.id(), CHECK_SLOWLY, "Saving the WhatsApp chat to Zoho failed. It will be tried again.");
            }
        }
    }

    /** Every step is remembered as soon as Zoho takes it, so a retry never adds it twice. */
    void follow(ZohoCrmChatStore.ChatRow row, Instant now) {
        ZohoCrmConnection c = store.connection(row.instituteId()).filter(ZohoCrmConnection::isConnected).orElse(null);
        if (c == null) return;
        JsonNode chat = whatsapp.outcome(row.instituteId(), row.sessionId());
        boolean replied = chat.path("replied").asBoolean();
        Set<String> done = new LinkedHashSet<>(List.of(row.stepsDone().split(",")));
        done.remove("");
        String problem = null;
        boolean noteLost = false;

        String status = ZohoCrmMapping.LEADS.equals(row.module()) ? c.statusMap().get(REPLIED) : null;
        if (replied && status != null && !status.isBlank() && !done.contains("status")) {
            problem = attempt(problem, () -> zoho.update(c, row.module(), row.recordId(), Map.of("Lead_Status", status)));
            step(row, done, "status");
        }
        JsonNode handover = chat.path("handover");
        if (handover.isObject() && c.createTasks() && !done.contains("task")) {
            problem = attempt(problem, () -> zoho.create(c, "Tasks", ZohoCrmMapping.chatTask(row.module(), row.recordId(),
                    row.recordName(), ZohoCrmMapping.text(handover.path("message")), LocalDate.now(ZONE))));
            step(row, done, "task");
        }

        JsonNode messages = chat.path("messages");
        Instant last = ZohoCrmMapping.instant(chat.path("lastMessageAt"), now);
        Instant started = row.startedAt() == null ? row.createdAt() : row.startedAt();
        boolean over = started.isBefore(now.minus(FOLLOW_FOR));
        boolean settled = last.isBefore(now.minus(replied ? QUIET : NO_REPLY)) || over;
        if (settled && messages.size() > row.notedMessages()) {
            Map<String, Object> values = ZohoCrmMapping.answers(chat.path("answers"), c.answerMap());
            if (!values.isEmpty()) {
                problem = attempt(problem, () -> zoho.update(c, row.module(), row.recordId(), values));
            }
            String refused = attempt(null, () -> zoho.create(c, "Notes",
                    ZohoCrmMapping.chatNote(row.module(), row.recordId(), chat, row.notedMessages())));
            noteLost = refused != null;
            if (noteLost) problem = refused;
            chats.noted(row.id(), messages.size());
        }
        if (over || (settled && replied && !chat.path("open").asBoolean() && !handover.isObject())) {
            chats.finish(row.id(), noteLost ? "FAILED" : "WRITTEN", problem);
        } else {
            boolean fresh = replied && started.isAfter(now.minus(NO_REPLY));
            chats.later(row.id(), fresh ? CHECK : CHECK_SLOWLY, problem);
        }
    }

    private void step(ZohoCrmChatStore.ChatRow row, Set<String> done, String name) {
        done.add(name);
        chats.stepDone(row.id(), String.join(",", done));
    }

    /** Passing trouble goes up and is retried; what Zoho will always refuse is noted and passed over. */
    private static String attempt(String problem, Runnable write) {
        try {
            write.run();
            return problem;
        } catch (ZohoCrmException e) {
            if (e.isRetryable() || e.isReconnectNeeded()) throw e;
            return problem == null ? e.getMessage() : problem;
        }
    }
}
