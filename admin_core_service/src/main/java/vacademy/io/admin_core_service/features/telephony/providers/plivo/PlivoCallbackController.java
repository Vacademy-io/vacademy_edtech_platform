package vacademy.io.admin_core_service.features.telephony.providers.plivo;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.telephony.core.CallEventBus;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.InboundRoutingService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.ivr.IvrMenuService;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.IvrMenu;
import vacademy.io.admin_core_service.features.telephony.enums.IvrNodeType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.IvrNode;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Public Plivo call-flow applet surface (registered in ApplicationSecurityConfig).
 * Plivo fetches the answer XML for the outbound bridge here: when the counsellor's
 * leg is answered, Plivo POSTs to {@code /answer/outbound?corr=...}; we mark the
 * call COUNSELLOR_ANSWERED and return {@code <Dial><Number>lead</Number></Dial>} so
 * Plivo bridges to the lead — recording the two-party audio and posting the
 * recording + lead-leg events back to the status webhook.
 *
 * <p>Auth: the unguessable {@code ?corr=} call-log UUID, plus an optional
 * shared-secret {@code ?token=} when the institute configured one (open mode
 * otherwise — same model as the inbound applet).
 */
@RestController
@RequestMapping("/admin-core-service/v1/telephony/plivo")
public class PlivoCallbackController {

    private static final Logger log = LoggerFactory.getLogger(PlivoCallbackController.class);

    private static final String HANGUP_XML =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Hangup/></Response>";

    /** Max DIAL-fallback legs before we stop and take a message — bounds a mis-configured
     *  fallback cycle (A→B→A) from ringing forever. */
    private static final int MAX_DIAL_HOPS = 5;

    @Autowired private TelephonyCallLogRepository callLogRepo;
    @Autowired private TelephonyConfigCache configCache;
    @Autowired private CallLogService callLogService;
    @Autowired private CallEventBus eventBus;
    @Autowired private InboundRoutingService inboundRoutingService;
    @Autowired private IvrMenuService ivrMenuService;
    @Autowired private PlivoIvrRenderer ivrRenderer;
    @Autowired private PlivoInboundResponseRenderer inboundResponseRenderer;

    @Value("${telephony.webhook.callback-base:}")
    private String webhookBase;

    @RequestMapping(value = "/answer/outbound",
            method = { RequestMethod.POST, RequestMethod.GET },
            produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> answerOutbound(
            @RequestParam("corr") String corr,
            @RequestParam(value = "token", required = false) String token) {

        // Plivo echoes URL query params into its POST body — Spring then joins the
        // duplicates with a comma. Normalize before any lookup (all endpoints here).
        corr = firstValue(corr);
        token = firstValue(token);

        TelephonyCallLog row = callLogRepo.findById(corr).orElse(null);
        if (row == null) {
            log.warn("plivo answer/outbound: no row for corr={}", corr);
            return xml(HANGUP_XML);
        }

        TelephonyConfigCache.Resolved resolved = configCache.get(row.getInstituteId()).orElse(null);
        if (resolved == null) return xml(HANGUP_XML);

        if (!verifyToken(resolved.getWebhookToken(), token)) {
            log.warn("plivo answer/outbound: token mismatch corr={}", corr);
            return xml(HANGUP_XML);
        }

        // The counsellor's (parent) leg was answered — advance the row + push to SSE.
        try {
            NormalizedCallEvent answered = NormalizedCallEvent.builder()
                    .correlationId(corr)
                    .status(CallStatus.COUNSELLOR_ANSWERED)
                    .build();
            callLogService.applyEvent(row, answered);
            eventBus.publish(corr, answered);
        } catch (Exception e) {
            log.warn("plivo answer/outbound: could not record COUNSELLOR_ANSWERED for {}", corr, e);
        }

        boolean record = Boolean.TRUE.equals(resolved.getConfig().getRecordCalls());
        String statusBase = buildStatusUrl(ProviderType.PLIVO, resolved.getWebhookToken(), corr);
        return xml(buildDialXml(row.getCallerId(), row.getToNumber(), statusBase, record));
    }

    /**
     * Inbound entry. Plivo's Application answer_url for the institute's DID hits this:
     * resolve the institute by the dialled number, log an INBOUND call, then play the
     * institute's IVR menu (or fall back to the routing chain when no IVR is authored).
     * All subsequent callbacks echo {@code corr} (the call-log id) so recording + hangup
     * flow through the existing webhook pipeline.
     */
    @RequestMapping(value = "/answer/inbound",
            method = { RequestMethod.POST, RequestMethod.GET },
            produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> answerInbound(HttpServletRequest req) {
        String from = firstNonBlank(req.getParameter("From"), req.getParameter("CallerNumber"));
        String to = req.getParameter("To");
        String callUuid = req.getParameter("CallUUID");
        if (to == null || to.isBlank()) {
            return xml(HANGUP_XML);
        }

        InboundRoutingService.RoutedInbound routed = inboundRoutingService.route(
                ProviderType.PLIVO, from, to, callUuid);
        if (!routed.isRouted()) {
            log.warn("plivo answer/inbound: could not attribute institute for To={}", to);
            return xml(HANGUP_XML);
        }
        String instituteId = routed.getInstituteId();
        String corr = routed.getCallLogId();

        TelephonyConfigCache.Resolved resolved = configCache.get(instituteId).orElse(null);
        boolean record = resolved != null && Boolean.TRUE.equals(resolved.getConfig().getRecordCalls());
        String token = resolved == null ? null : resolved.getWebhookToken();

        // Multi-level IVR: the dialled number's own menu first (managed per number
        // on the Numbers card), else the DID-specific / default menu.
        IvrMenu menu = ivrMenuService.resolveMenu(instituteId, to, routed.getPreferredIvrMenuId())
                .orElse(null);
        if (menu != null && menu.getRootNodeId() != null) {
            IvrNode root = ivrMenuService.getNode(menu.getRootNodeId()).orElse(null);
            if (root != null) {
                return xml(ivrRenderer.render(root, corr, instituteId, from, record, token));
            }
        }
        // No IVR authored — route straight to a counsellor / voicemail leg. Pass the
        // status base so this leg records too: institutes with a Plivo DID and no IVR
        // menu take THIS path for every inbound call, not the IvrRenderer one.
        // The Dial's callbackUrl hangup brings the talk time (and so the bill); its action,
        // /dial-next with no nodeId, labels the call answered or missed. Before, this Dial
        // had neither, so these rows never got a duration.
        Object body = inboundResponseRenderer.render(routed.getDecision(), to,
                buildStatusUrl(ProviderType.PLIVO, token, corr), buildDialNextUrl(token, corr));
        return xml(body == null ? HANGUP_XML : body.toString());
    }

    /**
     * IVR digit handler. A GATHER node's {@code <GetDigits>} action points here; we look
     * up the pressed digit in the node's digit map and render the next node — or replay
     * the current menu on an invalid press.
     */
    @RequestMapping(value = "/dtmf",
            method = { RequestMethod.POST, RequestMethod.GET },
            produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> dtmf(
            @RequestParam("menuId") String menuId,
            @RequestParam("nodeId") String nodeId,
            @RequestParam("corr") String corr,
            @RequestParam(value = "token", required = false) String token,
            HttpServletRequest req) {

        menuId = firstValue(menuId);
        nodeId = firstValue(nodeId);
        corr = firstValue(corr);
        token = firstValue(token);

        TelephonyCallLog row = callLogRepo.findById(corr).orElse(null);
        if (row == null) return xml(HANGUP_XML);
        TelephonyConfigCache.Resolved resolved = configCache.get(row.getInstituteId()).orElse(null);
        if (resolved == null) return xml(HANGUP_XML);
        if (!verifyToken(resolved.getWebhookToken(), token)) return xml(HANGUP_XML);

        IvrNode current = ivrMenuService.getNode(nodeId).orElse(null);
        if (current == null) return xml(HANGUP_XML);

        boolean record = Boolean.TRUE.equals(resolved.getConfig().getRecordCalls());
        String digits = firstNonBlank(req.getParameter("Digits"), req.getParameter("digits"));
        Map<String, String> digitMap = ivrMenuService.digitMap(current);
        String nextId = digits == null ? null : digitMap.get(digits.trim());
        IvrNode next = (nextId == null) ? null : ivrMenuService.getNode(nextId).orElse(null);

        // Record the caller's menu choice on the call log (e.g. "1 · Shivir Info") so the
        // team sees the category on the Call Log and can call back accordingly. Only on a
        // valid press; best-effort — never blocks routing.
        if (next != null && digits != null) {
            try {
                callLogRepo.updateIvrSelection(corr, ivrSelectionLabel(digits.trim(), next));
            } catch (Exception e) {
                log.warn("plivo dtmf: could not record IVR selection for corr={}: {}", corr, e.getMessage());
            }
        }

        // Invalid / no match → replay the current menu so the caller can retry.
        IvrNode toRender = next != null ? next : current;
        return xml(ivrRenderer.render(toRender, corr, row.getInstituteId(), row.getFromNumber(), record,
                resolved.getWebhookToken()));
    }

    /**
     * Continuation point after a Vacademy AI bot stream ends. The bot's answer XML
     * is {@code <Stream>…</Stream><Redirect>THIS</Redirect>}: when the WebSocket
     * closes, Plivo falls through here. If the bot registered a human-handoff
     * target (V354 {@code ai_handoff_target}, set via the internal handoff
     * endpoint), we bridge the caller to that person; otherwise the conversation
     * is over — hang up. Auth: unguessable {@code ?corr=} + optional {@code ?token=}.
     */
    @RequestMapping(value = "/ai-next",
            method = { RequestMethod.POST, RequestMethod.GET },
            produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> aiNext(
            @RequestParam("corr") String corr,
            @RequestParam(value = "token", required = false) String token) {

        corr = firstValue(corr);
        token = firstValue(token);

        TelephonyCallLog row = callLogRepo.findById(corr).orElse(null);
        if (row == null) return xml(HANGUP_XML);
        // The AI carrier that placed this call — see TelephonyConfigCache#forCallProvider.
        // The token we must verify against is the one the bot's answer XML embedded, which
        // came from THIS config; the primary provider's token would never match on an
        // institute running a dedicated AI line.
        TelephonyConfigCache.Resolved resolved =
                configCache.forCallProvider(row.getInstituteId(), row.getProviderType()).orElse(null);
        if (resolved == null) return xml(HANGUP_XML);
        if (!verifyToken(resolved.getWebhookToken(), token)) return xml(HANGUP_XML);

        java.util.List<String> targets = parseHandoffNumbers(row.getAiHandoffTarget());
        if (targets.isEmpty()) {
            return xml(HANGUP_XML);
        }
        log.info("plivo ai-next: corr={} handing off to {} (of {} target(s))",
                corr, targets.get(0), targets.size());
        return xml(aiHandoffDialXml(row, resolved, targets.get(0), 0));
    }

    /**
     * The AI handoff's Dial {@code action}: Plivo posts here once a handoff leg ends. If
     * the person answered, the call is over. If not (busy, no answer, rejected), dial the
     * agent's NEXT handoff number. When all have been tried, tell the caller someone will
     * call back instead of dropping the line.
     *
     * <p>This used to be the status webhook, which answers JSON. Plivo needs XML from a
     * Dial action, so every unanswered handoff ended "Invalid Action XML": a silent drop
     * (call a6515d47, 2026-12-07).
     *
     * <p>Unlike {@link #dialNext}, nothing is written to the call log. The row is the AI
     * conversation, already COMPLETED with its own duration and billing; a missed transfer
     * must not relabel it NO_ANSWER or BUSY.
     */
    @RequestMapping(value = "/ai-handoff-next",
            method = { RequestMethod.POST, RequestMethod.GET },
            produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> aiHandoffNext(
            @RequestParam("corr") String corr,
            @RequestParam(value = "idx", required = false) String idxRaw,
            @RequestParam(value = "token", required = false) String token,
            HttpServletRequest req) {

        corr = firstValue(corr);
        token = firstValue(token);

        TelephonyCallLog row = callLogRepo.findById(corr).orElse(null);
        if (row == null) return xml(HANGUP_XML);
        TelephonyConfigCache.Resolved resolved =
                configCache.forCallProvider(row.getInstituteId(), row.getProviderType()).orElse(null);
        if (resolved == null) return xml(HANGUP_XML);
        if (!verifyToken(resolved.getWebhookToken(), token)) return xml(HANGUP_XML);

        // Same "answered" test as dialNext: talk time, or DialStatus=="completed". Never
        // substring-match "answer": Plivo's ring-out value is "no-answer".
        String dialStatus = lower(firstNonBlank(req.getParameter("DialStatus"), req.getParameter("DialBLegStatus")));
        boolean answered = parsePositive(req.getParameter("DialBLegDuration"))
                || "completed".equals(dialStatus);
        int idx = parseIntOr(firstValue(idxRaw), 0);
        java.util.List<String> targets = parseHandoffNumbers(row.getAiHandoffTarget());
        if (answered) {
            log.info("plivo ai-handoff-next: corr={} answered by target #{}", corr, idx + 1);
            return xml(HANGUP_XML);
        }

        int next = idx + 1;
        if (next >= targets.size() || next >= MAX_DIAL_HOPS) {
            log.info("plivo ai-handoff-next: corr={} dialStatus={} cause={} — none of {} target(s) answered",
                    corr, dialStatus, req.getParameter("DialHangupCause"), targets.size());
            return xml("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>"
                    + "<Speak>Sorry, no one is available right now. Our team will call you back shortly.</Speak>"
                    + "<Hangup/></Response>");
        }
        log.info("plivo ai-handoff-next: corr={} target #{} not answered ({}) — trying #{} {}",
                corr, idx + 1, dialStatus, next + 1, targets.get(next));
        return xml(aiHandoffDialXml(row, resolved, targets.get(next), next));
    }

    /** Ring time per handoff number: long enough to pick up, short enough that the
     *  caller is not left waiting a minute per person before the next one rings. */
    private static final int AI_HANDOFF_RING_SECONDS = 25;

    private String aiHandoffDialXml(TelephonyCallLog row, TelephonyConfigCache.Resolved resolved,
                                    String target, int idx) {
        String token = resolved.getWebhookToken();
        // Caller-ID: inbound rows carry the dialled DID; outbound AI rows have no
        // caller_id, so fall back to the carrier's own number — the dedicated AI line's
        // configured caller-ID (null on a primary row), else the institute's first
        // enabled Voice number, exactly as before.
        String callerId = firstNonBlank(row.getCallerId(),
                firstNonBlank(resolved.getAiCallerId(),
                        resolved.getEnabledNumbers().stream()
                                .filter(n -> Boolean.TRUE.equals(n.getEnabled()))
                                .findFirst().map(n -> n.getPhoneNumber()).orElse(null)));
        String statusBase = buildStatusUrl(ProviderType.PLIVO, resolved.getWebhookToken(), row.getId());
        String base = (webhookBase == null || webhookBase.isBlank()) ? "https://api.vacademy.io" : webhookBase;
        StringBuilder action = new StringBuilder(base)
                .append("/admin-core-service/v1/telephony/plivo/ai-handoff-next?corr=").append(row.getId())
                .append("&idx=").append(idx);
        if (token != null && !token.isBlank()) action.append("&token=").append(token);
        // No <Record>: the whole session is already captured by the bot's
        // <Record recordSession> — a second recording would double-store audio.
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Response>"
                + "<Dial callerId=\"" + esc(PlivoNumbers.dial(callerId)) + "\""
                + " timeout=\"" + AI_HANDOFF_RING_SECONDS + "\""
                + " callbackUrl=\"" + esc(statusBase + "&plivoEvent=dial_callback") + "\" callbackMethod=\"POST\""
                + " action=\"" + esc(action.toString()) + "\" method=\"POST\""
                + ">"
                + "<Number>" + esc(PlivoNumbers.dial(target)) + "</Number>"
                + "</Dial>"
                + "</Response>";
    }

    /**
     * Post-dial continuation for an IVR DIAL node — the Dial's {@code action} URL. Plivo
     * hits this once the ring finishes: if the call was ANSWERED we're done → hang up; if
     * NOBODY answered (no-answer / busy / failed) we follow the DIAL node's fallback
     * ({@code next_node_id} → another DIAL to try the next person, or a Voicemail to take a
     * message), so a missed redirect doesn't just drop the caller. No fallback configured →
     * a short "we'll call you back" message. Auth: unguessable {@code ?corr=} + optional token.
     *
     * <p>Also the action of the no-IVR inbound {@code <Dial>} (no {@code nodeId}): it marks the
     * call answered or missed, then hangs up with no message, as that path always did. The
     * talk time comes from that Dial's callbackUrl hangup, not from here.
     */
    @RequestMapping(value = "/dial-next",
            method = { RequestMethod.POST, RequestMethod.GET },
            produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> dialNext(
            @RequestParam("corr") String corr,
            @RequestParam(value = "nodeId", required = false) String nodeId,
            @RequestParam(value = "token", required = false) String token,
            @RequestParam(value = "hop", required = false) String hopRaw,
            HttpServletRequest req) {

        corr = firstValue(corr);
        nodeId = firstValue(nodeId);
        token = firstValue(token);

        TelephonyCallLog row = callLogRepo.findById(corr).orElse(null);
        if (row == null) return xml(HANGUP_XML);
        TelephonyConfigCache.Resolved resolved = configCache.get(row.getInstituteId()).orElse(null);
        if (resolved == null) return xml(HANGUP_XML);
        if (!verifyToken(resolved.getWebhookToken(), token)) return xml(HANGUP_XML);

        // Answered ONLY on a real connect: the b-leg had talk time, or DialStatus=="completed"
        // (someone picked up, then it ended). NEVER substring-match "answer" — Plivo's ring-out
        // value is "no-answer", which contains "answer" and would wrongly skip the fallback.
        String dialStatus = lower(firstNonBlank(req.getParameter("DialStatus"), req.getParameter("DialBLegStatus")));
        boolean answered = parsePositive(req.getParameter("DialBLegDuration"))
                || "completed".equals(dialStatus);
        if (answered) {
            // Record the connect BEFORE hanging up: this action callback is the ONLY event
            // that ever carries the human conversation's talk time (DialBLegDuration) for an
            // inbound IVR <Dial> — Plivo's dial_callback events map to IN_PROGRESS with no
            // duration, and there is no a-leg hangup ingestion wired for inbound. Without
            // this the row stays IN_PROGRESS forever: invisible as a completed call AND
            // structurally unbillable (the voice meter gates on COMPLETED + duration).
            try {
                Integer blegSecs = parseIntOrNull(req.getParameter("DialBLegDuration"));
                callLogService.applyEvent(row, NormalizedCallEvent.builder()
                        .correlationId(corr)
                        .status(CallStatus.COMPLETED)
                        .durationSeconds(blegSecs)
                        .build());
            } catch (Exception e) {
                log.warn("plivo dial-next: could not record answered dial for corr={}: {}",
                        corr, e.getMessage());
            }
            return xml(HANGUP_XML);
        }

        // Nobody answered → follow the DIAL node's fallback (next person / voicemail), bounded
        // by a hop cap so a mis-configured cycle (A→B→A) can't ring forever.
        int hop = parseIntOr(firstValue(hopRaw), 0);
        IvrNode node = ivrMenuService.getNode(nodeId).orElse(null);
        String fallbackId = node == null ? null : node.getNextNodeId();
        IvrNode fallback = (fallbackId == null || fallbackId.isBlank())
                ? null : ivrMenuService.getNode(fallbackId).orElse(null);

        if (fallback == null || hop >= MAX_DIAL_HOPS) {
            // Chain exhausted — definitively nobody in the redirect picked up (we only get
            // here when no leg connected, else we'd have hung up above). Label the row so
            // "which redirects weren't answered" is answerable on the Call Log, then sign off.
            // applyEvent is rank-ordered, so it never regresses a genuine terminal already set.
            try {
                callLogService.applyEvent(row, NormalizedCallEvent.builder()
                        .correlationId(corr).status(mapDialMiss(dialStatus)).build());
            } catch (Exception e) {
                log.warn("plivo dial-next: could not record dial miss for corr={}: {}", corr, e.getMessage());
            }
            // No-IVR inbound leg: it never played a message after the ring, keep it that way.
            if (nodeId == null || nodeId.isBlank()) return xml(HANGUP_XML);
            return xml("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>"
                    + "<Speak>Sorry, no one is available right now. Our team will call you back shortly.</Speak>"
                    + "<Hangup/></Response>");
        }
        boolean record = Boolean.TRUE.equals(resolved.getConfig().getRecordCalls());
        log.info("plivo dial-next: corr={} dialStatus={} hop={} → fallback node {}",
                corr, dialStatus, hop, fallback.getId());
        return xml(ivrRenderer.render(fallback, corr, row.getInstituteId(), row.getFromNumber(), record,
                resolved.getWebhookToken(), hop + 1));
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase();
    }

    private static boolean parsePositive(String s) {
        if (s == null || s.isBlank()) return false;
        try {
            return Integer.parseInt(s.trim()) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static int parseIntOr(String s, int fallback) {
        if (s == null || s.isBlank()) return fallback;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    /** Positive int or null — applyEvent's duration is null-guarded first-write-wins. */
    private static Integer parseIntOrNull(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            int v = Integer.parseInt(s.trim());
            return v > 0 ? v : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Terminal status for an unanswered redirect leg, from Plivo's DialStatus. */
    private static CallStatus mapDialMiss(String dialStatus) {
        String s = dialStatus == null ? "" : dialStatus;
        if (s.contains("busy")) return CallStatus.BUSY;
        if (s.contains("fail") || s.contains("error")) return CallStatus.FAILED;
        return CallStatus.NO_ANSWER; // no-answer / timeout / cancel / unknown
    }

    /**
     * The handoff targets in dial order from {@code ai_handoff_target}:
     * {@code {"number":..,"numbers":[..]}}. A row written before fallbacks existed has only
     * {@code "number"}, which is read as a one-item list.
     */
    static java.util.List<String> parseHandoffNumbers(String json) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (json == null || json.isBlank()) return out;
        try {
            com.fasterxml.jackson.databind.JsonNode n =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            for (com.fasterxml.jackson.databind.JsonNode e : n.path("numbers")) {
                String s = e.asText("").trim();
                if (!s.isEmpty() && !out.contains(s)) out.add(s);
            }
            if (out.isEmpty()) {
                String number = n.path("number").asText("").trim();
                if (!number.isEmpty()) out.add(number);
            }
        } catch (Exception e) {
            return out;
        }
        return out;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a;
        if (b != null && !b.isBlank()) return b;
        return null;
    }

    /** Human-readable IVR selection for the call log: "{digit} · {node label or type}". */
    private static String ivrSelectionLabel(String digit, IvrNode target) {
        String label = target.getLabel();
        if (label == null || label.isBlank()) label = friendlyType(IvrNodeType.parseOrNull(target.getNodeType()));
        String s = digit + " · " + label;
        return s.length() > 160 ? s.substring(0, 160) : s;
    }

    private static String friendlyType(IvrNodeType t) {
        if (t == null) return "Option";
        return switch (t) {
            case AI_AGENT -> "AI Assistant";
            case DIAL -> "Call team";
            case VOICEMAIL -> "Voicemail";
            case GATHER -> "Submenu";
            case PLAY -> "Message";
            case HANGUP -> "End call";
        };
    }

    /** First value of a possibly comma-joined duplicated request param (Plivo
     *  echoes URL query params into its POST body; Spring joins the duplicates). */
    private static String firstValue(String s) {
        if (s == null) return null;
        int i = s.indexOf(',');
        return (i < 0 ? s : s.substring(0, i)).trim();
    }

    /**
     * Counsellor-answered bridge XML: optionally start recording, then dial the lead.
     *
     * <p>The {@code <Record>} is a SIBLING placed BEFORE {@code <Dial>} — it is not a
     * {@code <Dial>} attribute. See {@link PlivoRecordXml} for why (and for what the
     * old {@code record="true"} attribute silently cost us).
     */
    private String buildDialXml(String callerId, String leadNumber, String statusBase, boolean record) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Response>"
                + (record ? PlivoRecordXml.bridgeRecord(statusBase) : "")
                + "<Dial callerId=\"" + esc(PlivoNumbers.dial(callerId)) + "\""
                + " callbackUrl=\"" + esc(statusBase + "&plivoEvent=dial_callback") + "\" callbackMethod=\"POST\""
                + " action=\"" + esc(statusBase + "&plivoEvent=dial_action") + "\" method=\"POST\""
                + ">"
                + "<Number>" + esc(PlivoNumbers.dial(leadNumber)) + "</Number>"
                + "</Dial>"
                + "</Response>";
    }

    /** Dial action for the no-IVR inbound leg: {@code /plivo/dial-next} without a nodeId. */
    private String buildDialNextUrl(String token, String corr) {
        String base = (webhookBase == null || webhookBase.isBlank())
                ? "https://api.vacademy.io" : webhookBase;
        StringBuilder url = new StringBuilder(base)
                .append("/admin-core-service/v1/telephony/plivo/dial-next?corr=").append(corr);
        if (token != null && !token.isBlank()) {
            url.append("&token=").append(token);
        }
        return url.toString();
    }

    private String buildStatusUrl(String providerType, String token, String corr) {
        String base = (webhookBase == null || webhookBase.isBlank())
                ? "https://api.vacademy.io" : webhookBase;
        StringBuilder url = new StringBuilder(base)
                .append("/admin-core-service/v1/telephony/webhook/status")
                .append("?provider=").append(providerType)
                .append("&corr=").append(corr);
        if (token != null && !token.isBlank()) {
            url.append("&token=").append(token);
        }
        return url.toString();
    }

    private static boolean verifyToken(String stored, String presented) {
        if (stored == null || stored.isBlank()) return true; // open mode
        if (presented == null) return false;
        return MessageDigest.isEqual(
                presented.getBytes(StandardCharsets.UTF_8),
                stored.getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseEntity<String> xml(String body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML).body(body);
    }

    /** XML-escape attribute/text values (the URLs carry &, which must be &amp; in XML). */
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
