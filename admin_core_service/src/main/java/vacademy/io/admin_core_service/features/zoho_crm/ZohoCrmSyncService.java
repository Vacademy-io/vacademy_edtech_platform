package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute_api.service.InstituteApiKeyService;
import vacademy.io.admin_core_service.features.telephony.publicapi.AiCallingApiAuth;
import vacademy.io.admin_core_service.features.telephony.publicapi.AiCallingApiException;
import vacademy.io.admin_core_service.features.telephony.publicapi.AiCallingApiService;
import vacademy.io.admin_core_service.features.telephony.publicapi.AiCallingApiViews;
import vacademy.io.admin_core_service.features.telephony.publicapi.repository.AiCallApiCallRepository;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The two passes of the Zoho CRM connector: new Zoho records become AI calls, and finished
 * calls are written back to their record.
 *
 * <p>Calls go through the public AI calling API's own service, so calling hours, per-number
 * caps, credits and the queue apply exactly as they do to any API call. A client's own webhook
 * is not involved and keeps working.
 *
 * <p>Zoho is polled rather than asked to notify us: that needs nothing set up in the client's
 * Zoho and works on every edition with API access. One request a minute is about 1,440 of the
 * 5,000 daily credits the free edition has.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZohoCrmSyncService {

    /** Looked at again every pass, so a record Zoho lists late or a freed claim is not lost. */
    static final Duration OVERLAP = Duration.ofHours(1);
    /** A lead that waited longer than this (no credits, daily limit) is too stale to ring. */
    static final Duration MAX_AGE = Duration.ofHours(48);
    static final int MAX_PAGES = 10;
    static final List<Duration> RETRY_AFTER = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
            Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(6));
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final List<String> BASE_FIELDS = List.of("First_Name", "Last_Name", "Email", "Phone", "Mobile",
            "Created_Time");

    private final ZohoCrmStore store;
    private final ZohoCrmClient zoho;
    private final ZohoCrmAccess access;
    private final AiCallingApiService calls;
    private final AiCallingApiViews views;
    private final AiCallApiCallRepository callRepository;
    private final ZohoCrmChatService chats;

    // ── Zoho → calls ─────────────────────────────────────────────────────────────

    @Scheduled(fixedDelayString = "${zoho.crm.poll-delay-ms:60000}", initialDelay = 60000)
    @SchedulerLock(name = "ZohoCrmPoll", lockAtMostFor = "PT15M", lockAtLeastFor = "PT10S")
    public void pollPass() {
        if (!zoho.isConfigured()) return;
        store.releaseStale();
        for (ZohoCrmConnection c : store.watched()) {
            if (Thread.currentThread().isInterrupted()) return;
            if (!access.allowed(c.instituteId())) continue;
            try {
                pollOne(c);
            } catch (ZohoCrmException e) {
                // recordPoll must not hide the "connect again" message markReconnect just saved.
                store.recordPoll(c.instituteId(), null, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("zoho-crm: poll failed for institute={}: {}", c.instituteId(), e.toString());
                store.recordPoll(c.instituteId(), null, "Checking Zoho failed. It will be tried again.");
            }
        }
    }

    void pollOne(ZohoCrmConnection c) {
        Instant now = Instant.now();
        Instant floor = floor(c, now);
        Set<String> fields = new LinkedHashSet<>(BASE_FIELDS);
        fields.addAll(c.variableMap().values());
        List<JsonNode> fresh = new ArrayList<>();
        boolean more = true;
        for (int page = 1; more && page <= MAX_PAGES; page++) {
            JsonNode body = zoho.newest(c, List.copyOf(fields), page);
            more = body.path("info").path("more_records").asBoolean(false);
            for (JsonNode r : body.path("data")) {
                Instant created = ZohoCrmMapping.time(r.path("Created_Time"));
                if (created == null) continue;
                if (created.isBefore(floor)) {
                    more = false;
                    break;
                }
                fresh.add(r);
            }
        }
        Collections.reverse(fresh); // oldest first: whoever enquired first is called first

        Instant cursor = null;
        if (c.messagesNewLeads()) {
            for (JsonNode r : fresh) {
                Instant created = ZohoCrmMapping.time(r.path("Created_Time"));
                if (c.newLeadFlowSince() != null && !created.isBefore(c.newLeadFlowSince())) chats.newRecord(c, r);
                cursor = created;
            }
        }
        if (!c.calls()) {
            store.recordPoll(c.instituteId(), cursor, null);
            return;
        }

        int room = c.dailyLimit() - store.placedSince(c.instituteId(), now.minus(Duration.ofHours(24)));
        // From here the cursor follows the calls: a lead still waiting to be called is looked at again.
        cursor = null;
        String stopped = null;
        for (JsonNode r : fresh) {
            if (c.autoCallSince() != null && ZohoCrmMapping.time(r.path("Created_Time")).isBefore(c.autoCallSince())) continue;
            Result result = callRecord(c, r, room);
            if (result.stop() != null) {
                stopped = result.stop();
                break;
            }
            if (result.placed()) room--;
            cursor = ZohoCrmMapping.time(r.path("Created_Time"));
        }
        store.recordPoll(c.instituteId(), cursor, stopped);
    }

    /** Only records made after calling or the new-lead message was switched on, and not older than MAX_AGE. */
    static Instant floor(ZohoCrmConnection c, Instant now) {
        Instant floor = now;
        if (c.calls() && c.autoCallSince() != null) floor = c.autoCallSince();
        if (c.messagesNewLeads() && c.newLeadFlowSince() != null && c.newLeadFlowSince().isBefore(floor)) {
            floor = c.newLeadFlowSince();
        }
        if (c.cursorAt() != null && c.cursorAt().minus(OVERLAP).isAfter(floor)) floor = c.cursorAt().minus(OVERLAP);
        return floor.isBefore(now.minus(MAX_AGE)) ? now.minus(MAX_AGE) : floor;
    }

    /** {@code stop} set = leave this record and the rest for a later pass. */
    record Result(boolean placed, String stop) {
        static final Result DONE = new Result(false, null);
    }

    private Result callRecord(ZohoCrmConnection c, JsonNode r, int room) {
        String recordId = r.path("id").asText("");
        if (recordId.isEmpty()) return Result.DONE;
        String name = ZohoCrmMapping.nameOf(r);
        Optional<String> claim = store.claim(c, recordId, name);
        if (claim.isEmpty()) return Result.DONE;
        String id = claim.get();

        String phone = ZohoCrmMapping.phoneOf(r, c.countryCode());
        if (phone == null) {
            store.finish(id, "SKIPPED", "No usable phone number.");
            return Result.DONE;
        }
        if (room <= 0) {
            store.release(id);
            return new Result(false, "Daily limit of " + c.dailyLimit() + " calls reached. New leads wait for up to 48 hours.");
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "zoho_crm");
        metadata.put("zoho_module", c.module());
        metadata.put("zoho_org", c.orgId());
        try {
            Map<String, Object> call = calls.createCall(
                    new AiCallingApiAuth.Principal(c.instituteId(), "zoho_crm", InstituteApiKeyService.AI_CALLING_SCOPES),
                    new AiCallingApiService.CallInput(c.agentId(), phone, name, ZohoCrmMapping.text(r.path("Email")),
                            recordId, ZohoCrmMapping.variables(r, c.variableMap()), metadata),
                    c.testMode(), "zoho:" + c.orgId() + ":" + c.module() + ":" + recordId);
            store.placed(id, String.valueOf(call.get("id")));
            return new Result(true, null);
        } catch (AiCallingApiException e) {
            if (blocksEveryCall(e)) {
                store.release(id);
                return new Result(false, e.getMessage());
            }
            store.finish(id, "SKIPPED", e.getMessage());
            return Result.DONE;
        } catch (RuntimeException e) {
            log.warn("zoho-crm: call failed for institute={} record={}: {}", c.instituteId(), recordId, e.toString());
            store.release(id);
            return new Result(false, "A call could not be placed. It will be tried again.");
        }
    }

    /** Out of credits, trial over, agent off or missing, test limit: the next lead would fail too. */
    static boolean blocksEveryCall(AiCallingApiException e) {
        HttpStatus s = e.getStatus();
        return s == HttpStatus.PAYMENT_REQUIRED || s == HttpStatus.TOO_MANY_REQUESTS || s.is5xxServerError()
                || String.valueOf(e.getCode()).startsWith("agent_");
    }

    // ── Calls → Zoho ─────────────────────────────────────────────────────────────

    @Scheduled(fixedDelayString = "${zoho.crm.write-delay-ms:20000}", initialDelay = 70000)
    @SchedulerLock(name = "ZohoCrmWriteBack", lockAtMostFor = "PT15M", lockAtLeastFor = "PT5S")
    public void writeBackPass() {
        if (!zoho.isConfigured()) return;
        for (ZohoCrmStore.CallRow row : store.dueForWriteBack()) {
            if (Thread.currentThread().isInterrupted()) return;
            try {
                writeBack(row);
            } catch (RuntimeException e) {
                log.warn("zoho-crm: write-back of {} failed: {}", row.callId(), e.toString());
                retry(row, "Saving to Zoho failed.");
            }
        }
    }

    void writeBack(ZohoCrmStore.CallRow row) {
        ZohoCrmConnection c = store.connection(row.instituteId()).filter(ZohoCrmConnection::isConnected).orElse(null);
        if (c == null) return; // waits until Zoho is connected again
        Map<String, Object> call = callRepository.findByIdAndInstituteId(row.callId(), row.instituteId())
                .map(x -> views.call(x, false)).orElse(null);
        if (call == null) {
            store.finish(row.id(), "FAILED", "The call no longer exists.");
            return;
        }
        Set<String> done = new LinkedHashSet<>(List.of(row.stepsDone().split(",")));
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, Runnable> step : steps(c, row, call).entrySet()) {
            if (done.contains(step.getKey())) continue;
            try {
                step.getValue().run();
            } catch (ZohoCrmException e) {
                if (e.isReconnectNeeded()) return;
                if (e.isRetryable()) {
                    retry(row, e.getMessage());
                    return;
                }
                // Zoho will refuse this one every time (a field was removed, say). The rest still goes.
                problems.add(step.getKey() + ": " + e.getMessage());
            }
            // Saved after each step, so a retry never adds the same note or task twice.
            done.add(step.getKey());
            done.remove("");
            store.stepDone(row.id(), String.join(",", done));
        }
        boolean noteFailed = problems.stream().anyMatch(p -> p.startsWith("note:"));
        store.finish(row.id(), noteFailed ? "FAILED" : "WRITTEN", problems.isEmpty() ? null : String.join(" ", problems));
    }

    private Map<String, Runnable> steps(ZohoCrmConnection c, ZohoCrmStore.CallRow row, Map<String, Object> call) {
        String module = row.module();
        String record = row.recordId();
        Map<String, Runnable> steps = new LinkedHashMap<>();
        // First and only a queued row, so trouble saving the rest to Zoho does not delay the message.
        steps.put("whatsapp", () -> chats.afterCall(c, row, call));
        steps.put("note", () -> zoho.create(c, "Notes", ZohoCrmMapping.note(module, record, call)));
        if (ZohoCrmMapping.connected(call) && ZohoCrmMapping.seconds(call) > 0) {
            steps.put("call", () -> zoho.create(c, "Calls",
                    ZohoCrmMapping.callActivity(module, record, row.recordName(), call)));
        }
        String status = ZohoCrmMapping.LEADS.equals(module) ? ZohoCrmMapping.mappedStatus(call, c.statusMap()) : null;
        if (status != null) steps.put("status", () -> zoho.update(c, module, record, Map.of("Lead_Status", status)));
        Map<String, Object> task = c.createTasks() ? ZohoCrmMapping.task(module, record, row.recordName(), call, ZONE) : null;
        if (task != null) steps.put("task", () -> zoho.create(c, "Tasks", task));
        return steps;
    }

    private void retry(ZohoCrmStore.CallRow row, String reason) {
        int attempts = row.attempts() + 1;
        if (attempts > RETRY_AFTER.size()) {
            store.finish(row.id(), "FAILED", reason);
        } else {
            store.retryAt(row.id(), attempts, Instant.now().plus(RETRY_AFTER.get(attempts - 1)), reason);
        }
    }
}
