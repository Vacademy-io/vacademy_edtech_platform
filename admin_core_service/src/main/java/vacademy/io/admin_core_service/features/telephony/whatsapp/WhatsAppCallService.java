package vacademy.io.admin_core_service.features.telephony.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.call_intelligence.core.CallIntelligenceEnqueueService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.telephony.core.AiAgentService;
import vacademy.io.admin_core_service.features.telephony.core.AiCallingSettingsService;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.CallTimelineWriter;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyMultipartBytes;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallingSettingsPojo;
import vacademy.io.admin_core_service.features.telephony.enums.CallDirection;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Incoming voice calls on an institute's own WhatsApp number, answered by its AI agent.
 *
 * <p>notification_service receives Meta's webhook, checks its signature and passes the event
 * here. We keep the call row and do all the talking to Meta; the voice bot only does media.
 * The end-of-call report then follows the same path as every other AI call (lead matching,
 * outcome, AI-minute billing). There is no carrier leg, so no voice minutes are charged.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WhatsAppCallService {

    private static final int MAX_RECORDING_BYTES = 60 * 1024 * 1024;

    private final TelephonyCallLogRepository callLogRepo;
    private final CallLogService callLogService;
    private final AiCallingSettingsService settingsService;
    private final AiAgentService agentService;
    private final AudienceResponseRepository audienceResponseRepo;
    private final InstituteRepository instituteRepo;
    private final InstituteSettingService instituteSettingService;
    private final WhatsAppCallMetaClient meta;
    private final WhatsAppCallBotClient bot;
    private final MediaService mediaService;
    private final CallTimelineWriter timelineWriter;
    private final CallIntelligenceEnqueueService intelligence;
    private final ObjectMapper mapper = new ObjectMapper();

    public record CallEvent(String instituteId, String phoneNumberId, String displayNumber, String event,
                            String callId, String from, String sdp, String status, Integer durationSeconds) {}

    // ── events from Meta ─────────────────────────────────────────────────────

    @Async("whatsAppCallExecutor")
    public void handleAsync(CallEvent e) {
        try {
            if ("connect".equals(e.event())) {
                answer(e);
            } else if ("terminate".equals(e.event())) {
                ended(e);
            }
        } catch (Exception ex) {
            log.error("whatsapp call {}: {} failed: {}", e.callId(), e.event(), ex.getMessage(), ex);
        }
    }

    /** Whether our AI agent takes this new call: answering is on, with an enabled agent, on the saved number. */
    public boolean willAnswer(CallEvent e) {
        if (e.callId() == null || e.sdp() == null || !answers(e.instituteId())) return false;
        WhatsAppCallCredentials creds = credentials(e.instituteId());
        return creds != null && creds.phoneNumberId().equals(e.phoneNumberId());
    }

    void answer(CallEvent e) {
        AiCallingSettingsPojo.WhatsAppCalls cfg = settingsService.get(e.instituteId()).getWhatsappCalls();
        if (!willAnswer(e)) {
            // Settings changed in the moment since willAnswer said yes. Nobody else is ringing,
            // so refuse rather than leave the caller hanging.
            WhatsAppCallCredentials c = credentials(e.instituteId());
            if (c != null) endQuietly(c, e.callId(), "reject");
            return;
        }
        WhatsAppCallCredentials creds = credentials(e.instituteId());
        TelephonyCallLog row;
        try {
            row = callLogRepo.save(newRow(e));
        } catch (DataIntegrityViolationException dup) {
            // Meta may deliver an event twice; (provider_type, provider_call_id) is unique.
            log.info("whatsapp call {}: already being handled", e.callId());
            return;
        }
        String corr = row.getId();
        try {
            String answerSdp = bot.offer(corr, cfg.getAgentId(), e.callId(), e.sdp(), cfg.isRecord());
            meta.answer(creds, e.callId(), "pre_accept", answerSdp);
            meta.answer(creds, e.callId(), "accept", answerSdp);
            apply(corr, NormalizedCallEvent.builder().status(CallStatus.IN_PROGRESS)
                    .answerTime(Timestamp.from(Instant.now())).build());
            log.info("whatsapp call {}: answered corr={} institute={}", e.callId(), corr, e.instituteId());
        } catch (Exception ex) {
            log.error("whatsapp call {}: could not be answered corr={}: {}", e.callId(), corr, ex.getMessage());
            apply(corr, NormalizedCallEvent.builder().status(CallStatus.FAILED)
                    .terminationReason(cut(ex.getMessage())).endTime(Timestamp.from(Instant.now())).build());
            // Better an immediate "unavailable" than a minute of ringing.
            endQuietly(creds, e.callId(), "reject");
        }
    }

    void ended(CallEvent e) {
        TelephonyCallLog row = callLogRepo
                .findByProviderTypeAndProviderCallId(ProviderType.WHATSAPP, e.callId())
                .filter(r -> r.getInstituteId().equals(e.instituteId())).orElse(null);
        if (row == null) return;
        boolean talked = row.getAnswerTime() != null
                && e.durationSeconds() != null && e.durationSeconds() > 0;
        apply(row.getId(), NormalizedCallEvent.builder()
                .status(talked ? CallStatus.COMPLETED : CallStatus.NO_ANSWER)
                .durationSeconds(talked ? e.durationSeconds() : null)
                .endTime(Timestamp.from(Instant.now())).build());
    }

    private TelephonyCallLog newRow(CallEvent e) {
        String responseId = null;
        String userId = null;
        String digits = e.from() == null ? "" : e.from().replaceAll("\\D", "");
        if (digits.length() >= 10) {
            List<Object[]> lead = audienceResponseRepo.findLeadIdAndUserByInstituteAndPhoneLast10(
                    e.instituteId(), digits.substring(digits.length() - 10));
            if (!lead.isEmpty()) {
                responseId = (String) lead.get(0)[0];
                userId = (String) lead.get(0)[1];
            }
        }
        return TelephonyCallLog.builder()
                .id(UUID.randomUUID().toString())
                .instituteId(e.instituteId())
                .providerType(ProviderType.WHATSAPP)
                .providerCallId(e.callId())
                .responseId(responseId)
                .userId(userId == null ? "UNKNOWN" : userId)
                .direction(CallDirection.INBOUND.name())
                .fromNumber(e164(e.from()))
                .toNumber(e164(e.displayNumber()))
                .callerId(e164(e.displayNumber()))
                .status(CallStatus.INITIATED.name())
                .startTime(Timestamp.from(Instant.now()))
                .recordingFetchAttempts(0)
                .recordingLogged(false)
                .build().markNew();
    }

    // ── calls from the voice bot ─────────────────────────────────────────────

    public Map<String, Object> state(String corr) {
        CallStatus status = CallStatus.parseOrDefault(require(corr).getStatus());
        return Map.of("accepted", status == CallStatus.IN_PROGRESS, "ended", status.isTerminal());
    }

    /** The bot is done (or gave up). Meta is told either way; its terminate event then closes the row. */
    public void hangup(String corr, String reason) {
        TelephonyCallLog row = require(corr);
        if (CallStatus.parseOrDefault(row.getStatus()).isTerminal()) return;
        WhatsAppCallCredentials creds = credentials(row.getInstituteId());
        if (creds != null) endQuietly(creds, row.getProviderCallId(), "terminate");
        if ("not_accepted".equals(reason) || "no_media".equals(reason)) {
            // No conversation took place, so no report is coming to close this call.
            apply(corr, NormalizedCallEvent.builder().status(CallStatus.FAILED).terminationReason(reason)
                    .endTime(Timestamp.from(Instant.now())).build());
        }
    }

    public void saveRecording(String corr, byte[] mp3) {
        TelephonyCallLog row = require(corr);
        if (mp3 == null || mp3.length == 0 || mp3.length > MAX_RECORDING_BYTES) {
            throw new VacademyException("The recording is empty or too large");
        }
        if (Boolean.TRUE.equals(row.getRecordingLogged())) return;
        String fileId;
        try {
            var uploaded = mediaService.uploadPrivateFileV2(new TelephonyMultipartBytes(
                    "file", "call-recording-" + corr + ".mp3", "audio/mpeg", mp3));
            fileId = uploaded == null ? null : uploaded.getId();
        } catch (java.io.IOException e) {
            throw new VacademyException("The recording could not be stored");
        }
        if (fileId == null) throw new VacademyException("The recording could not be stored");
        TelephonyCallLog fresh = require(corr);
        fresh.setRecordingStorageKey(fileId);
        fresh.setRecordingPrivate(true);
        fresh.setRecordingLogged(true);
        callLogRepo.save(fresh);
        timelineWriter.write(fresh);
        intelligence.enqueueIfEligible(fresh);
    }

    // ── settings screen ──────────────────────────────────────────────────────

    /** What stands between this institute and answering WhatsApp calls. Live from Meta. */
    public Map<String, Object> readiness(String instituteId) {
        Map<String, Object> out = new LinkedHashMap<>();
        WhatsAppCallCredentials c = credentials(instituteId);
        out.put("connected", c != null);
        if (c == null) return out;
        out.put("hasAppSecret", c.hasAppSecret());
        try {
            JsonNode number = meta.number(c);
            out.put("number", number.path("display_phone_number").asText(null));
            out.put("onWhatsAppBusinessApp", number.path("is_on_biz_app").asBoolean(false));
            out.put("messagingLimit", number.path("whatsapp_business_manager_messaging_limit").asText(null));
            out.put("callingOn", "ENABLED".equals(meta.settings(c).path("calling").path("status").asText()));
            JsonNode app = meta.tokenApp(c);
            out.put("appName", app.path("name").asText(null));
            // Meta signs calls with the token's app. With another app's secret saved, every
            // call event would fail the signature check.
            out.put("appMatches", app.path("id").asText("").equals(c.appId()));
        } catch (WhatsAppCallMetaClient.MetaCallException e) {
            out.put("error", e.getMessage());
        }
        return out;
    }

    public Map<String, Object> setCalling(String instituteId, boolean on) {
        WhatsAppCallCredentials c = credentials(instituteId);
        if (c == null) throw new VacademyException("Connect a WhatsApp number directly with Meta first");
        try {
            meta.setCalling(c, on);
        } catch (WhatsAppCallMetaClient.MetaCallException e) {
            throw new VacademyException(e.getMessage());
        }
        return readiness(instituteId);
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private boolean answers(String instituteId) {
        AiCallingSettingsPojo.WhatsAppCalls cfg = settingsService.get(instituteId).getWhatsappCalls();
        return cfg != null && cfg.isEnabled() && cfg.getAgentId() != null && agentService
                .find(cfg.getAgentId(), instituteId).filter(a -> Boolean.TRUE.equals(a.getEnabled())).isPresent();
    }

    WhatsAppCallCredentials credentials(String instituteId) {
        return instituteRepo.findById(instituteId)
                .map(i -> instituteSettingService.getSettingData(i, "WHATSAPP_SETTING"))
                .map(data -> WhatsAppCallCredentials.from(mapper.valueToTree(data)))
                .orElse(null);
    }

    /** Always from a fresh row: the bot, Meta and the report all write to it. */
    private void apply(String corr, NormalizedCallEvent event) {
        callLogService.applyEvent(require(corr), event);
    }

    private TelephonyCallLog require(String corr) {
        return callLogRepo.findById(corr).filter(r -> ProviderType.WHATSAPP.equals(r.getProviderType()))
                .orElseThrow(() -> new VacademyException("Unknown WhatsApp call " + corr));
    }

    private void endQuietly(WhatsAppCallCredentials creds, String callId, String action) {
        try {
            meta.end(creds, callId, action);
        } catch (RuntimeException e) {
            log.info("whatsapp call {}: {} not applied ({})", callId, action, e.getMessage());
        }
    }

    private static String e164(String number) {
        String digits = number == null ? "" : number.replaceAll("\\D", "");
        return digits.isEmpty() ? null : "+" + digits;
    }

    private static String cut(String s) {
        return s == null ? null : s.substring(0, Math.min(s.length(), 200));
    }
}
