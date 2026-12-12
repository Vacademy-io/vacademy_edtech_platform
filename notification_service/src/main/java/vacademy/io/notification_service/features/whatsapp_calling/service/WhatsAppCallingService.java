package vacademy.io.notification_service.features.whatsapp_calling.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.CombotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.ProviderCallingCredentials;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.whatsapp_calling.dto.CallDTO;
import vacademy.io.notification_service.features.whatsapp_calling.dto.CallingEligibility;
import vacademy.io.notification_service.features.whatsapp_calling.entity.WhatsAppCall;
import vacademy.io.notification_service.features.whatsapp_calling.repository.WhatsAppCallRepository;
import vacademy.io.notification_service.util.LogMask;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * WhatsApp calling (Meta Cloud API Calling) for the Inbox.
 *
 * <p>The audio never touches our servers: the counsellor's browser holds the WebRTC connection to
 * Meta. We only relay the session descriptions (SDP) — the browser's offer goes to Meta through
 * {@code POST /{phone-number-id}/calls}, Meta's answer comes back on the {@code calls} webhook and
 * is handed to the browser through the call row. For a call a learner places it is the other way
 * round: Meta's offer arrives on the webhook, the browser answers, and we send that answer to Meta.
 *
 * <p>Meta only lets a business ring someone who has agreed to it, so the first call to a learner
 * starts with a permission request message (see {@link #requestPermission}).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WhatsAppCallingService {

    /** An SDP is a couple of KB; this only stops someone posting megabytes into our table. */
    private static final int MAX_SDP_CHARS = 20_000;
    /** A learner's call stops ringing after 30-60 s on Meta's side; show it that long at most. */
    static final long RINGING_WINDOW_MS = 90_000L;
    static final long MISSED_LOOKBACK_MS = 7L * 24 * 3600 * 1000;
    static final int MISSED_MAX = 50;

    private final CombotMessageProvider metaProvider;
    private final WhatsAppCallRepository callRepository;
    private final ChannelToInstituteMappingRepository channelMappingRepository;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final WhatsAppCallAiHandoff aiHandoff;
    private final NotificationLogRepository notificationLogRepository;

    // ==================== Eligibility and setup ====================

    /** What the call icon should do for this conversation right now. */
    public CallingEligibility eligibility(String instituteId, String rawPhone) {
        return eligibility(instituteId, rawPhone, null);
    }

    /**
     * Same, plus: when {@code askedAfterMs} (epoch ms of a permission request just sent) is given
     * and WhatsApp has since refused a message to this person, say why. Meta accepts the request at
     * send time and only reports a refusal (outside the 24-hour window, for one) on a later webhook.
     */
    public CallingEligibility eligibility(String instituteId, String rawPhone, Long askedAfterMs) {
        ProviderCallingCredentials creds = metaProvider.callingCredentials(instituteId);
        if (creds == null) {
            return CallingEligibility.builder()
                    .available(false)
                    .unavailableReason("Calling needs the institute's own WhatsApp Cloud API connection")
                    .build();
        }

        CallingEligibility.CallingEligibilityBuilder out = CallingEligibility.builder().available(true);

        try {
            JsonNode settings = graph(HttpMethod.GET, creds, "/" + creds.phoneNumberId() + "/settings", null);
            out.callingEnabled("ENABLED".equalsIgnoreCase(settings.path("calling").path("status").asText("")));
        } catch (WhatsAppCallingException e) {
            // Leave it unknown rather than claiming calling is off: Meta may just be busy.
            out.settingsError(e.getMessage());
        }

        String phone = digits(rawPhone);
        out.permission("no_permission").canRequestPermission(true);
        try {
            JsonNode perm = graph(HttpMethod.GET, creds,
                    "/" + creds.phoneNumberId() + "/call_permissions?user_wa_id=" + phone, null);
            out.permission(perm.path("permission").path("status").asText("no_permission"));
            JsonNode exp = perm.path("permission").path("expiration_time");
            if (exp.canConvertToLong() && exp.asLong() > 0) out.permissionExpiresAt(exp.asLong());
            boolean canStart = false;
            boolean canAsk = true;
            for (JsonNode action : perm.path("actions")) {
                String name = action.path("action_name").asText("");
                boolean can = action.path("can_perform_action").asBoolean(false);
                if ("start_call".equals(name)) canStart = can;
                if ("send_call_permission_request".equals(name)) canAsk = can;
            }
            out.canStartCall(canStart).canRequestPermission(canAsk);
        } catch (WhatsAppCallingException e) {
            // No permission lookup (calling off, or number not callable): treat as no permission.
            log.info("Call permission lookup failed for {}: {}", LogMask.phone(phone), e.getMessage());
        }
        if (askedAfterMs != null && askedAfterMs > 0) {
            attachPermissionRequestFailure(out, instituteId, phone, askedAfterMs);
        }
        return out.build();
    }

    private void attachPermissionRequestFailure(CallingEligibility.CallingEligibilityBuilder out,
            String instituteId, String phone, long askedAfterMs) {
        try {
            // A little before the click: the status webhook can carry a timestamp a second early.
            Instant since = Instant.ofEpochMilli(askedAfterMs - 5_000L);
            Optional<NotificationLog> failed = notificationLogRepository
                    .findFirstByInstituteIdAndChannelIdAndNotificationTypeAndDeliveryStatusAndDeliveryUpdatedAtAfterOrderByDeliveryUpdatedAtDesc(
                            instituteId, phone, "WHATSAPP_STATUS_EVENT", "FAILED", since);
            failed.ifPresent(row -> out.permissionRequestErrorCode(row.getDeliveryErrorCode())
                    .permissionRequestErrorMessage(row.getDeliveryErrorMessage()));
        } catch (Exception e) {
            log.warn("Could not look up a refused permission request for {}: {}", LogMask.phone(phone), e.getMessage());
        }
    }

    /** Switch calling on for the institute's number (call button visible, call-back permission on). */
    public void enableCalling(String instituteId) {
        ProviderCallingCredentials creds = requireCreds(instituteId);
        Map<String, Object> calling = new LinkedHashMap<>();
        calling.put("status", "ENABLED");
        calling.put("call_icon_visibility", "DEFAULT");
        calling.put("callback_permission_status", "ENABLED");
        graph(HttpMethod.POST, creds, "/" + creds.phoneNumberId() + "/settings", Map.of("calling", calling));
        log.info("WhatsApp calling enabled for institute {}", instituteId);
    }

    /**
     * Ask the learner for permission to call them. A message inside the 24-hour window — Meta
     * refuses it outside the window, and the error says so.
     */
    public void requestPermission(String instituteId, String rawPhone, String bodyText) {
        ProviderCallingCredentials creds = requireCreds(instituteId);
        String phone = digits(rawPhone);
        Map<String, Object> interactive = new LinkedHashMap<>();
        interactive.put("type", "call_permission_request");
        interactive.put("action", Map.of("name", "call_permission_request"));
        if (bodyText != null && !bodyText.isBlank()) {
            interactive.put("body", Map.of("text", bodyText.length() > 1024 ? bodyText.substring(0, 1024) : bodyText));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messaging_product", "whatsapp");
        body.put("recipient_type", "individual");
        body.put("to", phone);
        body.put("type", "interactive");
        body.put("interactive", interactive);
        graph(HttpMethod.POST, creds, "/" + creds.phoneNumberId() + "/messages", body);
        log.info("Call permission requested from {} (institute {})", LogMask.phone(phone), instituteId);
    }

    // ==================== Calls we place ====================

    /** Ring the learner. The browser's SDP offer goes to Meta; the answer arrives on the webhook. */
    public CallDTO startCall(String instituteId, String rawPhone, String sdpOffer, String userId) {
        ProviderCallingCredentials creds = requireCreds(instituteId);
        String phone = digits(rawPhone);
        requireSdp(sdpOffer);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messaging_product", "whatsapp");
        body.put("to", phone);
        body.put("action", "connect");
        body.put("session", Map.of("sdp_type", "offer", "sdp", sdpOffer));
        JsonNode res = graph(HttpMethod.POST, creds, "/" + creds.phoneNumberId() + "/calls", body);

        String callId = res.path("calls").path(0).path("id").asText(null);
        if (callId == null || callId.isBlank()) {
            throw new WhatsAppCallingException(HttpStatus.BAD_GATEWAY, "NO_CALL_ID",
                    "WhatsApp did not return a call id");
        }

        // The answer webhook can beat this insert on a fast network: keep whatever it already wrote.
        WhatsAppCall call = callRepository.findById(callId).orElseGet(() -> WhatsAppCall.builder()
                .id(callId).instituteId(instituteId).phone(phone)
                .direction(WhatsAppCall.BUSINESS_INITIATED).status(WhatsAppCall.INITIATED).build());
        call.setStartedBy(userId);
        callRepository.save(call);
        log.info("WhatsApp call {} placed to {} (institute {})", callId, LogMask.phone(phone), instituteId);
        return CallDTO.from(call, true);
    }

    // ==================== Calls a learner places ====================

    /** Learner calls that are still ringing, newest first. */
    public List<CallDTO> ringing(String instituteId) {
        Timestamp since = new Timestamp(System.currentTimeMillis() - RINGING_WINDOW_MS);
        return callRepository
                .findByInstituteIdAndDirectionAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
                        instituteId, WhatsAppCall.USER_INITIATED, WhatsAppCall.RINGING, since)
                .stream().filter(c -> !takenByAi(c)).toList()
                .stream().map(c -> CallDTO.from(c, true)).toList();
    }

    /**
     * Learner calls nobody picked up since {@code sinceMs} (epoch ms), newest first. Looks back at
     * most a week and returns at most 50, so a long-idle browser cannot ask for the whole table.
     */
    public List<CallDTO> missed(String instituteId, long sinceMs) {
        long weekAgo = System.currentTimeMillis() - MISSED_LOOKBACK_MS;
        Timestamp since = new Timestamp(Math.max(sinceMs, weekAgo));
        return callRepository
                .findByInstituteIdAndDirectionAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
                        instituteId, WhatsAppCall.USER_INITIATED, WhatsAppCall.MISSED, since)
                .stream().limit(MISSED_MAX).map(c -> CallDTO.from(c, false)).toList();
    }

    /** Pick up: Meta wants the same SDP answer on pre-accept and accept. */
    public CallDTO acceptCall(String instituteId, String callId, String sdpAnswer, String userId) {
        ProviderCallingCredentials creds = requireCreds(instituteId);
        WhatsAppCall call = ownedCall(instituteId, callId);
        requireSdp(sdpAnswer);
        if (!WhatsAppCall.USER_INITIATED.equals(call.getDirection()) || call.isFinished() || takenByAi(call)) {
            throw new WhatsAppCallingException(HttpStatus.CONFLICT, "CALL_NOT_RINGING",
                    "This call is not ringing any more");
        }
        Map<String, Object> session = Map.of("sdp_type", "answer", "sdp", sdpAnswer);
        for (String action : new String[] {"pre_accept", "accept"}) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("messaging_product", "whatsapp");
            body.put("call_id", callId);
            body.put("action", action);
            body.put("session", session);
            graph(HttpMethod.POST, creds, "/" + creds.phoneNumberId() + "/calls", body);
        }
        call.setStatus(WhatsAppCall.ACCEPTED);
        call.setStartedBy(userId);
        call.setStartedAt(new Timestamp(System.currentTimeMillis()));
        call.setSdpOffer(null);
        return CallDTO.from(callRepository.save(call), false);
    }

    /** Decline a ringing learner call. */
    public void rejectCall(String instituteId, String callId) {
        ProviderCallingCredentials creds = requireCreds(instituteId);
        WhatsAppCall call = ownedCall(instituteId, callId);
        if (takenByAi(call)) {
            throw new WhatsAppCallingException(HttpStatus.CONFLICT, "CALL_NOT_RINGING",
                    "The AI agent has answered this call");
        }
        sendCallAction(creds, callId, "reject");
        if (!call.isFinished()) {
            call.setStatus(WhatsAppCall.REJECTED);
            call.setEndedAt(new Timestamp(System.currentTimeMillis()));
            call.setSdpOffer(null);
            callRepository.save(call);
        }
    }

    // ==================== Both directions ====================

    /** Hang up. Meta wants this even when the media connection has already dropped. */
    public void terminate(String instituteId, String callId) {
        ProviderCallingCredentials creds = requireCreds(instituteId);
        WhatsAppCall call = ownedCall(instituteId, callId);
        if (call.isFinished()) return;
        try {
            sendCallAction(creds, callId, "terminate");
        } catch (WhatsAppCallingException e) {
            // The learner hung up first, or Meta already ended it: the terminate webhook settles the row.
            log.info("Terminate for call {} refused: {}", callId, e.getMessage());
        }
    }

    public CallDTO get(String instituteId, String callId) {
        return CallDTO.from(ownedCall(instituteId, callId), true);
    }

    /** A conversation's recent calls (no SDP), for the call lines in the thread. */
    public List<CallDTO> history(String instituteId, String rawPhone, int limit) {
        return callRepository.findByInstituteIdAndPhoneOrderByCreatedAtDesc(
                        instituteId, digits(rawPhone), PageRequest.of(0, Math.max(1, Math.min(limit, 100))))
                .stream().map(c -> CallDTO.from(c, false)).toList();
    }

    // ==================== Webhook ====================

    /** Whether one webhook change is a calling event (a call, or a call's ringing/accepted status). */
    public static boolean isCallingChange(JsonNode change) {
        if ("calls".equals(change.path("field").asText())) return true;
        JsonNode statuses = change.path("value").path("statuses");
        return statuses.isArray() && statuses.size() > 0 && "call".equals(statuses.get(0).path("type").asText());
    }

    /** Whether a webhook body carries calling events, so the webhook paths can divert it. */
    public static boolean isCallingPayload(JsonNode root) {
        for (JsonNode entry : root.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                if (isCallingChange(change)) return true;
            }
        }
        return false;
    }

    /** True when every change in the body is a calling one (nothing else left for the message path). */
    public static boolean isCallingOnly(JsonNode root) {
        boolean any = false;
        for (JsonNode entry : root.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                if (!isCallingChange(change)) return false;
                any = true;
            }
        }
        return any;
    }

    /** Apply every calling change in a Meta webhook body. */
    public void handleWebhook(JsonNode root) {
        handleWebhook(root, null);
    }

    /**
     * Same, for a body that came straight from Meta with its signature: only such a call can be
     * answered by the AI agent ({@link WhatsAppCallAiHandoff}).
     */
    public void handleWebhook(JsonNode root, WhatsAppCallAiHandoff.Signed signed) {
        for (JsonNode entry : root.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                if (isCallingChange(change)) handleCallChange(change, signed);
            }
        }
    }

    /** Apply one calls / call-status change to our call rows. */
    public void handleCallChange(JsonNode change) {
        handleCallChange(change, null);
    }

    private void handleCallChange(JsonNode change, WhatsAppCallAiHandoff.Signed signed) {
        JsonNode value = change.path("value");
        String channelId = value.path("metadata").path("phone_number_id").asText(null);
        Optional<ChannelToInstituteMapping> mapping =
                channelId == null ? Optional.empty() : channelMappingRepository.findById(channelId);
        if (mapping.isEmpty()) {
            log.debug("Call webhook for unmapped channel {}", channelId);
            return;
        }
        String instituteId = mapping.get().getInstituteId();
        for (JsonNode call : value.path("calls")) {
            try {
                applyCallEvent(instituteId, call, value.path("metadata"), signed);
            } catch (Exception e) {
                log.error("Could not apply call event {}: {}", call.path("id").asText(), e.getMessage(), e);
            }
        }
        for (JsonNode status : value.path("statuses")) {
            if (!"call".equals(status.path("type").asText())) continue;
            try {
                applyCallStatus(instituteId, status);
            } catch (Exception e) {
                log.error("Could not apply call status {}: {}", status.path("id").asText(), e.getMessage(), e);
            }
        }
    }

    private void applyCallEvent(String instituteId, JsonNode ev, JsonNode metadata,
                                WhatsAppCallAiHandoff.Signed signed) {
        String callId = ev.path("id").asText(null);
        if (callId == null || callId.isBlank()) return;
        String event = ev.path("event").asText("");

        WhatsAppCall call = callRepository.findById(callId).orElse(null);
        if (call != null && !instituteId.equals(call.getInstituteId())) {
            log.warn("Call {} belongs to another institute; ignoring webhook", callId);
            return;
        }

        // Which way the call went: the row if we have it, else Meta's own field, else the SDP type
        // (Meta sends an OFFER for a learner's call and an ANSWER to ours).
        String directionField = ev.path("direction").asText("");
        boolean fromLearner;
        if (call != null) {
            fromLearner = WhatsAppCall.USER_INITIATED.equals(call.getDirection());
        } else if (!directionField.isBlank()) {
            fromLearner = "USER_INITIATED".equalsIgnoreCase(directionField);
        } else {
            fromLearner = "offer".equalsIgnoreCase(ev.path("session").path("sdp_type").asText(""));
        }
        String direction = fromLearner ? WhatsAppCall.USER_INITIATED : WhatsAppCall.BUSINESS_INITIATED;
        String learnerPhone = digits(fromLearner ? ev.path("from").asText("") : ev.path("to").asText(""));

        if ("connect".equalsIgnoreCase(event)) {
            if (call == null) {
                call = WhatsAppCall.builder().id(callId).instituteId(instituteId).phone(learnerPhone)
                        .direction(direction)
                        .status(fromLearner ? WhatsAppCall.RINGING : WhatsAppCall.INITIATED).build();
                // Asked before the row is saved, so the call never shows as ringing in the Inbox.
                if (fromLearner && aiHandoff.offer(instituteId, signed, metadata, ev)) {
                    call.setStartedBy(WhatsAppCallAiHandoff.AI_AGENT);
                }
            }
            String sdp = ev.path("session").path("sdp").asText(null);
            if (fromLearner) {
                if (!call.isFinished()) call.setSdpOffer(sdp);
            } else {
                call.setSdpAnswer(sdp);
            }
            callRepository.save(call);
            return;
        }

        if ("terminate".equalsIgnoreCase(event)) {
            if (call == null) {
                call = WhatsAppCall.builder().id(callId).instituteId(instituteId).phone(learnerPhone)
                        .direction(direction).status(WhatsAppCall.INITIATED).build();
            }
            boolean answered = ev.has("start_time") || ev.path("duration").asInt(0) > 0
                    || WhatsAppCall.ACCEPTED.equals(call.getStatus());
            boolean failed = "FAILED".equalsIgnoreCase(ev.path("status").asText(""));
            if (!call.isFinished()) {
                call.setStatus(failed && !answered ? WhatsAppCall.FAILED
                        : answered ? WhatsAppCall.COMPLETED : WhatsAppCall.MISSED);
            }
            if (ev.path("duration").canConvertToInt()) call.setDurationSeconds(ev.path("duration").asInt());
            call.setStartedAt(epoch(ev.path("start_time"), call.getStartedAt()));
            call.setEndedAt(epoch(ev.path("end_time"), new Timestamp(System.currentTimeMillis())));
            JsonNode err = ev.path("errors").path(0);
            if (!err.isMissingNode()) {
                call.setErrorCode(err.path("code").asText(null));
                call.setErrorMessage(err.path("error_data").path("details").asText(err.path("message").asText(null)));
            }
            call.setSdpOffer(null);
            call.setSdpAnswer(null);
            callRepository.save(call);
            if (takenByAi(call)) aiHandoff.ended(instituteId, metadata, ev);
        }
    }

    private void applyCallStatus(String instituteId, JsonNode st) {
        String callId = st.path("id").asText(null);
        if (callId == null) return;
        // Webhooks are not ordered: a late RINGING must not reopen a call that already ended.
        callRepository.findById(callId).filter(c -> instituteId.equals(c.getInstituteId())).ifPresent(call -> {
            if (call.isFinished()) return;
            switch (st.path("status").asText("").toUpperCase()) {
                case "RINGING" -> call.setStatus(WhatsAppCall.RINGING);
                case "ACCEPTED" -> {
                    call.setStatus(WhatsAppCall.ACCEPTED);
                    if (call.getStartedAt() == null) call.setStartedAt(epoch(st.path("timestamp"), null));
                }
                case "REJECTED" -> {
                    call.setStatus(WhatsAppCall.REJECTED);
                    call.setEndedAt(new Timestamp(System.currentTimeMillis()));
                }
                default -> { return; }
            }
            callRepository.save(call);
        });
    }

    // ==================== Plumbing ====================

    private static boolean takenByAi(WhatsAppCall call) {
        return WhatsAppCallAiHandoff.AI_AGENT.equals(call.getStartedBy());
    }

    private void sendCallAction(ProviderCallingCredentials creds, String callId, String action) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messaging_product", "whatsapp");
        body.put("call_id", callId);
        body.put("action", action);
        graph(HttpMethod.POST, creds, "/" + creds.phoneNumberId() + "/calls", body);
    }

    private WhatsAppCall ownedCall(String instituteId, String callId) {
        return callRepository.findById(callId)
                .filter(c -> instituteId != null && instituteId.equals(c.getInstituteId()))
                .orElseThrow(() -> new WhatsAppCallingException(HttpStatus.NOT_FOUND, "CALL_NOT_FOUND", "Call not found"));
    }

    private ProviderCallingCredentials requireCreds(String instituteId) {
        ProviderCallingCredentials creds = metaProvider.callingCredentials(instituteId);
        if (creds == null) {
            throw new WhatsAppCallingException(HttpStatus.CONFLICT, "CALLING_NOT_AVAILABLE",
                    "Calling needs the institute's own WhatsApp Cloud API connection");
        }
        return creds;
    }

    private static void requireSdp(String sdp) {
        if (sdp == null || !sdp.startsWith("v=0") || sdp.length() > MAX_SDP_CHARS) {
            throw new WhatsAppCallingException(HttpStatus.BAD_REQUEST, "BAD_SDP", "Invalid call session description");
        }
    }

    /** One Graph API call with the institute's token; Meta's error becomes a WhatsAppCallingException. */
    private JsonNode graph(HttpMethod method, ProviderCallingCredentials creds, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(creds.token());
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            String res = restTemplate.exchange(trimSlash(creds.apiUrl()) + path, method,
                    new HttpEntity<>(body, headers), String.class).getBody();
            return res == null || res.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(res);
        } catch (HttpStatusCodeException e) {
            JsonNode err = parseQuietly(e.getResponseBodyAsString()).path("error");
            String code = err.path("code").asText(String.valueOf(e.getStatusCode().value()));
            String message = err.path("error_data").path("details").asText(
                    err.path("message").asText("WhatsApp refused the request"));
            log.warn("Meta calling {} {} -> {} {}", method, path.replaceAll("\\?.*", ""), code, message);
            // 422, not 502: a gateway in front may swallow a 502 body, and the code is what the UI needs.
            throw new WhatsAppCallingException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
        } catch (WhatsAppCallingException e) {
            throw e;
        } catch (Exception e) {
            log.error("Meta calling {} {} failed: {}", method, path.replaceAll("\\?.*", ""), e.getMessage());
            throw new WhatsAppCallingException(HttpStatus.BAD_GATEWAY, "PROVIDER_UNREACHABLE",
                    "WhatsApp did not answer. Try again in a moment.");
        }
    }

    private JsonNode parseQuietly(String json) {
        try {
            return json == null || json.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(json);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private static Timestamp epoch(JsonNode node, Timestamp fallback) {
        if (node != null && !node.isMissingNode() && !node.isNull()) {
            long v = node.asLong(0);
            if (v > 0) return Timestamp.from(Instant.ofEpochSecond(v));
        }
        return fallback;
    }

    private static String trimSlash(String s) {
        return s != null && s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    static String digits(String phone) {
        return phone == null ? "" : phone.replaceAll("\\D", "");
    }
}
