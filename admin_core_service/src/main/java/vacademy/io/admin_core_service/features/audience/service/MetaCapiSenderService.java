package vacademy.io.admin_core_service.features.audience.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.entity.FormWebhookConnector;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiConfig;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiEventLog;
import vacademy.io.admin_core_service.features.audience.repository.FormWebhookConnectorRepository;
import vacademy.io.admin_core_service.features.audience.repository.MetaCapiConfigRepository;
import vacademy.io.admin_core_service.features.audience.repository.MetaCapiEventLogRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Sends Meta Instant Form leads' CRM stages to the Meta Conversions API (Conversion
 * Leads), so Meta learns which leads became real students and can optimise ad delivery.
 * Design: docs/capi/META_CONVERSIONS_API_FOR_CRM.md.
 *
 * <p>Set up once per institute (MetaCapiConfig): one dataset and token cover every
 * active Meta lead form of the institute, including forms connected later, except forms
 * the admin left out (form_webhook_connector.capi_excluded).
 *
 * <p>What is sent, per lead from a covered form:
 * <ul>
 *   <li>{@value #INITIAL_EVENT_NAME} at the lead's creation time: the raw-lead stage
 *       Meta requires. Named apart from the website Pixel's standard {@code Lead} event
 *       so the two never mix in one dataset.</li>
 *   <li>each lead stage the lead reached (lead_status.group_key: the status key of a stage
 *       or standalone status, the stage key for a sub-status, so fifteen loss reasons under
 *       Lost are one LOST event, not fifteen), at the first time it reached any status of
 *       the stage. Keys stay the same when an admin renames a label. An excluded key leaves
 *       out that status: a stage key the whole stage, a sub-status key only that reason.</li>
 * </ul>
 * Only events from the last 7 days (Meta discards older ones), each (lead, stage) once.
 *
 * <p>Matching: the Meta lead id (user_data.lead_id) when the lead has one, otherwise
 * SHA-256 hashed email / phone. Raw email or phone never leaves the system.
 *
 * <p>Meta discards a whole batch when one event in it is invalid, so a batch Meta
 * rejects for its data is split in halves and resent until only the bad events fail.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MetaCapiSenderService {

    public static final String VENDOR = "META_LEAD_ADS";
    public static final String INITIAL_EVENT_NAME = "CRM_LEAD";

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_TOKEN_INVALID = "TOKEN_INVALID";
    public static final String STATUS_DISABLED = "DISABLED";

    /** Meta discards events older than 7 days. One hour of margin for slow runs and clock skew. */
    static final int EVENT_WINDOW_HOURS = 7 * 24 - 1;

    /** Events per request. Below Meta's 1,000 so a split on a bad event costs fewer calls. */
    static final int BATCH_SIZE = 500;

    /** Meta lead ids are 15 to 17 digits. Anything else goes by hashed email / phone. */
    private static final Pattern META_LEAD_ID = Pattern.compile("^\\d{15,17}$");

    private final MetaCapiConfigRepository configRepository;
    private final FormWebhookConnectorRepository connectorRepository;
    private final MetaCapiEventLogRepository eventLogRepository;
    private final MetaCapiClient capiClient;
    private final TokenEncryptionService tokenEncryptionService;
    private final PlaceholderEmailService placeholderEmailService;
    private final ObjectMapper objectMapper;

    @Value("${meta.capi.max-events-per-run:2000}")
    private int maxEventsPerRun;

    @Value("${meta.capi.max-attempts:5}")
    private int maxAttempts;

    @Value("${meta.capi.lead-lookback-days:45}")
    private int leadLookbackDays;

    /** CRM name Meta shows for these events (custom_data.lead_event_source). */
    @Value("${meta.capi.lead-event-source:Vacademy}")
    private String leadEventSource;

    // ── Scheduled run ────────────────────────────────────────────────────────

    /** One sender pass over every institute with conversion tracking on. Returns events accepted by Meta. */
    public int runOnce() {
        eventLogRepository.skipExpiredFailures(EVENT_WINDOW_HOURS);

        int accepted = 0;
        int budget = maxEventsPerRun;
        int institutes = 0;
        Set<String> claimedFormIds = new HashSet<>();   // a form connected in two institutes is sent once
        for (MetaCapiConfig config : configRepository.findByEnabledTrue()) {
            if (budget <= 0) break;
            InstituteContext ctx = prepare(config, claimedFormIds);
            if (ctx == null || ctx.connectorByFormId().isEmpty()) continue;

            List<Candidate> candidates = new ArrayList<>();
            eventLogRepository.findPendingInitialEvents(ctx.connectorByFormId().keySet(), INITIAL_EVENT_NAME,
                    EVENT_WINDOW_HOURS, budget).forEach(r -> candidates.add(toCandidate(r)));
            eventLogRepository.findPendingStatusEvents(ctx.connectorByFormId().keySet(), leadLookbackDays,
                    EVENT_WINDOW_HOURS, budget).forEach(r -> candidates.add(toCandidate(r)));
            candidates.removeIf(c -> isExcluded(c, ctx.excludedStatusKeys()));
            List<Candidate> unique = earliestPerLeadAndEvent(candidates);
            if (unique.isEmpty()) continue;

            // Oldest first, so a lead's raw stage always goes before its later stages.
            unique.sort(Comparator.comparing(Candidate::eventTime));
            List<Candidate> list = unique.size() > budget ? unique.subList(0, budget) : unique;
            budget -= list.size();
            institutes++;
            accepted += sendForInstitute(ctx, list);
        }
        if (accepted > 0) log.info("Meta CAPI: {} event(s) accepted across {} institute(s)", accepted, institutes);
        return accepted;
    }

    /**
     * Decrypt the token, read the settings and find the covered forms, or null when the
     * institute can't send. Forms already claimed by an earlier institute are skipped.
     */
    private InstituteContext prepare(MetaCapiConfig config, Set<String> claimedFormIds) {
        if (STATUS_TOKEN_INVALID.equals(config.getStatus())) return null;   // waits for the admin
        if (!MetaCapiClient.isValidDatasetId(config.getDatasetId()) || !StringUtils.hasText(config.getAccessTokenEnc())) {
            configRepository.updateStatus(config.getId(), STATUS_TOKEN_INVALID,
                    "Dataset ID or access token missing. Open Meta conversion tracking and save them again.");
            return null;
        }
        String token;
        try {
            token = tokenEncryptionService.decrypt(config.getAccessTokenEnc());
        } catch (Exception ex) {
            configRepository.updateStatus(config.getId(), STATUS_TOKEN_INVALID,
                    "Stored access token could not be read. Paste the token again.");
            return null;
        }
        Map<String, String> connectorByFormId = new LinkedHashMap<>();
        for (FormWebhookConnector c : coveredConnectors(config.getInstituteId())) {
            if (claimedFormIds.add(c.getPlatformFormId())) connectorByFormId.put(c.getPlatformFormId(), c.getId());
        }
        return new InstituteContext(config.getId(), config.getInstituteId(), config.getDatasetId().trim(), token,
                excludedStatusKeys(config.getStageConfigJson()), connectorByFormId);
    }

    /** Active Meta lead form connectors of the institute that the admin did not leave out. */
    public List<FormWebhookConnector> coveredConnectors(String instituteId) {
        return connectorRepository.findByInstituteIdAndIsActiveTrue(instituteId).stream()
                .filter(c -> VENDOR.equals(c.getVendor()))
                .filter(c -> !Boolean.TRUE.equals(c.getCapiExcluded()))
                .filter(c -> StringUtils.hasText(c.getPlatformFormId()))
                .toList();
    }

    private int sendForInstitute(InstituteContext ctx, List<Candidate> candidates) {
        List<Prepared> sendable = new ArrayList<>();
        for (Candidate cand : candidates) {
            Prepared p = buildEvent(cand);
            if (p == null) {
                record(ctx, cand, MetaCapiEventLog.MATCH_NONE, MetaCapiEventLog.STATUS_SKIPPED, 0,
                        "No Meta lead id, email or phone to match this lead", null);
            } else {
                sendable.add(p);
            }
        }
        int accepted = 0;
        try {
            for (int i = 0; i < sendable.size(); i += BATCH_SIZE) {
                accepted += sendSplitting(ctx, sendable.subList(i, Math.min(i + BATCH_SIZE, sendable.size())));
            }
        } catch (StopInstitute stop) {
            log.warn("Meta CAPI: stopped institute {} for this run: {}", ctx.instituteId(), stop.getMessage());
        }
        if (accepted > 0) configRepository.markSent(ctx.configId());
        return accepted;
    }

    /**
     * Send a batch. A batch Meta rejects for its data is split in halves until each bad
     * event fails alone and every good one is sent. Throws {@link StopInstitute} when no
     * further event of this institute can succeed in this run.
     */
    private int sendSplitting(InstituteContext ctx, List<Prepared> batch) {
        MetaCapiClient.Result result = capiClient.send(ctx.datasetId(), ctx.token(),
                batch.stream().map(Prepared::event).toList(), null);
        switch (result.kind()) {
            case OK -> {
                batch.forEach(p -> record(ctx, p.candidate(), p.matchKey(), MetaCapiEventLog.STATUS_SENT, 1,
                        null, result.fbtraceId()));
                return batch.size();
            }
            case AUTH -> {
                // Nothing is logged: these events stay pending and go out once the admin fixes the token.
                configRepository.updateStatus(ctx.configId(), STATUS_TOKEN_INVALID,
                        "Meta refused the access token or dataset: " + result.describe()
                                + ". Generate a new token in Events Manager and save it again.");
                throw new StopInstitute(result.describe());
            }
            case TRANSIENT -> {
                batch.forEach(p -> recordFailure(ctx, p, result));
                throw new StopInstitute(result.describe());
            }
            default -> {
                if (batch.size() == 1) {
                    recordFailure(ctx, batch.get(0), result);
                    return 0;
                }
                int mid = batch.size() / 2;
                return sendSplitting(ctx, batch.subList(0, mid)) + sendSplitting(ctx, batch.subList(mid, batch.size()));
            }
        }
    }

    private void recordFailure(InstituteContext ctx, Prepared p, MetaCapiClient.Result result) {
        boolean lastTry = p.candidate().attempts() + 1 >= maxAttempts;
        record(ctx, p.candidate(), p.matchKey(),
                lastTry ? MetaCapiEventLog.STATUS_SKIPPED : MetaCapiEventLog.STATUS_FAILED, 1,
                (lastTry ? "Gave up after " + maxAttempts + " attempts. " : "") + result.describe(),
                result.fbtraceId());
    }

    private void record(InstituteContext ctx, Candidate c, String matchKey, String status, int attemptsAdded,
                        String error, String fbtraceId) {
        try {
            String connectorId = ctx.connectorByFormId().getOrDefault(c.formId(), "");
            eventLogRepository.upsert(UUID.randomUUID().toString(), ctx.instituteId(), connectorId,
                    c.responseId(), c.historyId(), c.eventName(), c.eventTime(), matchKey, status, attemptsAdded,
                    error, fbtraceId);
        } catch (Exception e) {
            // An unrecorded SENT event is sent again next run. Meta only counts it once per lead stage.
            log.error("Meta CAPI: could not log {} for response {}: {}", c.eventName(), c.responseId(), e.getMessage());
        }
    }

    // ── Admin test send ──────────────────────────────────────────────────────

    /**
     * Send one test event with a Test Events code from Events Manager. With the code,
     * Meta shows the event under Test Events and does not use it for ads. Uses the given
     * lead id, or else the newest lead of the covered forms from the last 90 days.
     * Nothing is logged.
     */
    public TestOutcome sendTest(MetaCapiConfig config, String testEventCode, String leadIdOverride) {
        if (config == null || !MetaCapiClient.isValidDatasetId(config.getDatasetId())
                || !StringUtils.hasText(config.getAccessTokenEnc())) {
            return TestOutcome.failed("Save the Dataset ID and access token first.");
        }
        String token;
        try {
            token = tokenEncryptionService.decrypt(config.getAccessTokenEnc());
        } catch (Exception e) {
            return TestOutcome.failed("The stored access token could not be read. Paste it again.");
        }

        Candidate cand;
        if (StringUtils.hasText(leadIdOverride)) {
            String id = leadIdOverride.trim();
            if (id.startsWith("l:")) id = id.substring(2);   // Ads Manager CSV prefix
            if (!META_LEAD_ID.matcher(id).matches()) {
                return TestOutcome.failed("A Meta lead id is 15 to 17 digits (first column of the leads CSV).");
            }
            cand = new Candidate(null, id, null, null, null, null,
                    INITIAL_EVENT_NAME, new Timestamp(System.currentTimeMillis()), 0);
        } else {
            List<String> formIds = coveredConnectors(config.getInstituteId()).stream()
                    .map(FormWebhookConnector::getPlatformFormId).toList();
            List<Object[]> rows = formIds.isEmpty() ? List.of()
                    : eventLogRepository.findLatestLeadForTest(formIds, INITIAL_EVENT_NAME);
            if (rows.isEmpty()) {
                return TestOutcome.failed("No lead from your Meta forms in the last 90 days. Paste a lead id from "
                        + "the Ads Manager leads CSV instead.");
            }
            Candidate latest = toCandidate(rows.get(0));
            cand = new Candidate(latest.responseId(), latest.platformLeadId(), latest.email(), latest.phone(),
                    latest.formId(), null, INITIAL_EVENT_NAME, new Timestamp(System.currentTimeMillis()), 0);
        }

        Prepared p = buildEvent(cand);
        if (p == null) return TestOutcome.failed("The latest lead has no Meta lead id, email or phone to match.");

        MetaCapiClient.Result r = capiClient.send(config.getDatasetId().trim(), token, List.of(p.event()), testEventCode);
        if (r.ok()) {
            configRepository.updateStatus(config.getId(), STATUS_ACTIVE, null);
        } else if (r.kind() == MetaCapiClient.Kind.AUTH) {
            configRepository.updateStatus(config.getId(), STATUS_TOKEN_INVALID,
                    "Meta refused the access token or dataset: " + r.describe());
        }
        return new TestOutcome(r.ok(), r.eventsReceived(), r.fbtraceId(), p.matchKey(),
                r.ok() ? "Meta accepted the test event. Check Events Manager → Test Events." : r.describe());
    }

    // ── Event building ───────────────────────────────────────────────────────

    /** The Meta event for one candidate, or null when the lead has nothing to match on. */
    Prepared buildEvent(Candidate c) {
        ObjectNode userData = objectMapper.createObjectNode();
        String matchKey;
        if (c.platformLeadId() != null && META_LEAD_ID.matcher(c.platformLeadId()).matches()) {
            // A number, as in Meta's examples. 17 digits fit in a long.
            userData.put("lead_id", Long.parseLong(c.platformLeadId()));
            matchKey = MetaCapiEventLog.MATCH_LEAD_ID;
        } else {
            String em = normalizedEmail(c.email());
            String ph = normalizedPhone(c.phone());
            if (em == null && ph == null) return null;
            if (em != null) userData.putArray("em").add(sha256(em));
            if (ph != null) userData.putArray("ph").add(sha256(ph));
            matchKey = MetaCapiEventLog.MATCH_EMAIL_PHONE;
        }

        long nowSec = System.currentTimeMillis() / 1000;
        long eventSec = Math.min(c.eventTime().getTime() / 1000, nowSec);   // never in the future

        ObjectNode event = objectMapper.createObjectNode();
        event.put("event_name", c.eventName());
        event.put("event_time", eventSec);
        event.put("action_source", "system_generated");
        event.set("user_data", userData);
        ObjectNode custom = event.putObject("custom_data");
        custom.put("event_source", "crm");
        custom.put("lead_event_source", leadEventSource);
        return new Prepared(c, event, matchKey);
    }

    private String normalizedEmail(String email) {
        if (!StringUtils.hasText(email) || placeholderEmailService.isPlaceholder(email)) return null;
        String e = email.trim().toLowerCase(Locale.ROOT);
        return e.contains("@") ? e : null;
    }

    /** Digits only, country code included (Meta intake already stores 91 + number). */
    private static String normalizedPhone(String phone) {
        if (!StringUtils.hasText(phone)) return null;
        String digits = phone.replaceAll("[^0-9]", "");
        return digits.length() >= 7 ? digits : null;
    }

    static String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Excluded by its stage key (the event name) or by the sub-status key it actually reached. */
    static boolean isExcluded(Candidate c, Set<String> excluded) {
        if (excluded == null || excluded.isEmpty()) return false;
        return excluded.contains(c.eventName()) || (c.statusKey() != null && excluded.contains(c.statusKey()));
    }

    /**
     * One candidate per (lead, event name), the earliest. Two sub-statuses of one stage come
     * back as two rows with the same stage event name; Meta gets the stage once, at the first
     * time the lead reached it, and the log keeps one row per (lead, event name).
     */
    static List<Candidate> earliestPerLeadAndEvent(List<Candidate> candidates) {
        Map<String, Candidate> byKey = new LinkedHashMap<>();
        for (Candidate c : candidates) {
            String key = c.responseId() + "|" + c.eventName();
            Candidate seen = byKey.get(key);
            if (seen == null || c.eventTime().before(seen.eventTime())) byKey.put(key, c);
        }
        return new ArrayList<>(byKey.values());
    }

    /** Status keys the admin chose not to send, from {"excluded_status_keys":[...]}. */
    Set<String> excludedStatusKeys(String json) {
        Set<String> out = new HashSet<>();
        if (!StringUtils.hasText(json)) return out;
        try {
            JsonNode arr = objectMapper.readTree(json).path("excluded_status_keys");
            arr.forEach(n -> { if (StringUtils.hasText(n.asText())) out.add(n.asText().trim()); });
        } catch (Exception e) {
            log.warn("Meta CAPI: unreadable stage_config_json, sending every status");
        }
        out.remove(INITIAL_EVENT_NAME);   // the raw-lead stage is required by Meta
        return out;
    }

    /** Row shape documented on MetaCapiEventLogRepository (column 9, the leaf status key, is optional). */
    static Candidate toCandidate(Object[] r) {
        return new Candidate((String) r[0], (String) r[1], (String) r[2], (String) r[3], (String) r[4],
                (String) r[5], (String) r[6], toTimestamp(r[7]), r[8] == null ? 0 : ((Number) r[8]).intValue(),
                r.length > 9 ? (String) r[9] : null);
    }

    private static Timestamp toTimestamp(Object o) {
        if (o instanceof Timestamp t) return t;
        if (o instanceof java.time.LocalDateTime ldt) return Timestamp.valueOf(ldt);
        if (o instanceof java.time.Instant i) return Timestamp.from(i);
        if (o instanceof java.time.OffsetDateTime odt) return Timestamp.from(odt.toInstant());
        if (o instanceof java.util.Date d) return new Timestamp(d.getTime());
        throw new IllegalArgumentException("Unexpected timestamp type: " + (o == null ? "null" : o.getClass()));
    }

    // ── Types ────────────────────────────────────────────────────────────────

    /** connectorByFormId: covered Meta form id to its connector id, for the log. */
    record InstituteContext(String configId, String instituteId, String datasetId, String token,
                            Set<String> excludedStatusKeys, Map<String, String> connectorByFormId) {
        // The token must not show up in toString or logs.
        @Override public String toString() { return "InstituteContext[" + instituteId + "]"; }
    }

    /**
     * eventName: the Meta event (CRM_LEAD, or the stage key of the status reached). statusKey:
     * the status actually reached, null for the raw-lead stage and test sends.
     */
    record Candidate(String responseId, String platformLeadId, String email, String phone, String formId,
                     String historyId, String eventName, Timestamp eventTime, int attempts, String statusKey) {

        Candidate(String responseId, String platformLeadId, String email, String phone, String formId,
                  String historyId, String eventName, Timestamp eventTime, int attempts) {
            this(responseId, platformLeadId, email, phone, formId, historyId, eventName, eventTime, attempts, null);
        }
    }

    record Prepared(Candidate candidate, JsonNode event, String matchKey) {}

    public record TestOutcome(boolean success, int eventsReceived, String fbtraceId, String matchKey, String message) {
        static TestOutcome failed(String message) {
            return new TestOutcome(false, 0, null, null, message);
        }
    }

    private static class StopInstitute extends RuntimeException {
        StopInstitute(String message) { super(message, null, false, false); }
    }
}
