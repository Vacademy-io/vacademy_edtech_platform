package vacademy.io.admin_core_service.features.telephony.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.config.db.ReplicaThenPrimary;
import vacademy.io.admin_core_service.features.telephony.core.CallEventBus;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.RecordingPersistenceService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyProviderRegistry;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeCallWebhookHandler;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeEventIngest;
import vacademy.io.admin_core_service.features.telephony.spi.CallWebhookHandler;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundEnvelope;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderSecrets;

import java.util.Map;

/**
 * Public — registered in ApplicationSecurityConfig under ALLOWED_PATHS so
 * Exotel (and friends) can POST without a JWT. Auth is the shared-secret
 * token on ?token=, validated by the matching provider handler.
 *
 * Hot path: 3–5 callbacks per call. Heavy lift work (recording fetch +
 * media_service upload + S3 PUT + TimelineEvent write) is fully off the
 * webhook thread via @Async — Exotel times webhooks out at ~5s.
 *
 * Avoids DB reads where possible by routing through TelephonyConfigCache
 * (5-min Caffeine TTL): saves one SELECT and three AES-GCM decrypts per hit.
 *
 * Never throws past the boundary — providers retry aggressively on non-2xx,
 * which would cause a thundering-herd. Always return 2xx for "processed",
 * 401 for "invalid auth", 410 for "no such call".
 */
@RestController
@RequestMapping("/admin-core-service/v1/telephony/webhook")
public class TelephonyWebhookController {

    private static final Logger log = LoggerFactory.getLogger(TelephonyWebhookController.class);

    @Autowired private TelephonyCallLogRepository callLogRepo;
    @Autowired private ReplicaThenPrimary replicaThenPrimary;
    @Autowired private TelephonyConfigCache configCache;
    @Autowired private TelephonyProviderRegistry registry;
    @Autowired private CallLogService callLogService;
    @Autowired private CallEventBus eventBus;
    @Autowired private RecordingPersistenceService recordingService;
    @Autowired private McubeEventIngest mcubeIngest;

    @RequestMapping(value = "/status", method = { RequestMethod.POST, RequestMethod.GET })
    public ResponseEntity<Void> status(
            @RequestParam("provider") String providerType,
            @RequestParam(value = "corr", required = false) String correlationId,
            HttpServletRequest req,
            @RequestBody(required = false) String body) {

        // Plivo echoes the callback URL's query params INTO its POST body, and
        // Spring joins duplicated params with a comma ("PLIVO,PLIVO") — which made
        // every Plivo callback 410 on findById("id,id"). Keep the first value.
        providerType = firstValue(providerType);
        correlationId = firstValue(correlationId);

        if (correlationId == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }

        // A call that ends within a second of starting reports here before the read replica
        // has its row. It was answered 410 and the row never got its status: a miss on the
        // replica is checked on the primary first.
        final String corrId = correlationId;
        TelephonyCallLog row = replicaThenPrimary.find(() -> callLogRepo.findById(corrId)).orElse(null);
        if (row == null) {
            log.warn("telephony webhook: no row for corr={} provider={}", correlationId, providerType);
            return ResponseEntity.status(HttpStatus.GONE).build();
        }

        // Resolve against the carrier that actually PLACED this call: a VACADEMY_AI row
        // ran on the AI line, which may be a different Plivo subaccount from the one the
        // institute's humans use (or a Plivo line at an institute whose humans are on
        // Airtel). Using the primary config here would verify the callback against the
        // wrong webhook token and later fetch the recording with the wrong credentials.
        TelephonyConfigCache.Resolved resolved =
                configCache.forCallProvider(row.getInstituteId(), row.getProviderType()).orElse(null);
        if (resolved == null) return ResponseEntity.status(HttpStatus.GONE).build();

        // The authoritative provider is our STORED state, not the attacker-controllable
        // ?provider= param. Reject a mismatch and resolve the handler from it (also makes
        // provider-type case-insensitive).
        //
        // For a Vacademy AI call the authoritative value is the CARRIER, not the row's own
        // VACADEMY_AI marker: the bot's answer XML asks Plivo to post its status and
        // recording callbacks, so they are Plivo events and PlivoCallWebhookHandler parses
        // them. Reading it off the config instead would 400 every one of those callbacks
        // for an institute whose primary provider is Airtel.
        String configProvider = ProviderType.VACADEMY_AI.equals(row.getProviderType())
                ? ProviderType.PLIVO
                : resolved.getConfig().getProviderType();
        if (configProvider != null && providerType != null
                && !configProvider.equalsIgnoreCase(providerType.trim())) {
            log.warn("telephony webhook: ?provider={} != configured {} for corr={}",
                    providerType, configProvider, correlationId);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        CallWebhookHandler handler;
        try {
            handler = registry.handler(configProvider);
        } catch (Exception e) {
            log.warn("telephony webhook: no handler for configured provider {}", configProvider);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }

        InboundEnvelope env = InboundEnvelope.from(req, body);
        if (!handler.verify(env, ProviderSecrets.builder()
                .webhookToken(resolved.getWebhookToken())
                .secrets(resolved.getCredentials().getSecrets())
                .build())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (ProviderType.MCUBE.equals(configProvider) && mcubeElsewhere(row, env)) {
            return ResponseEntity.ok().build();
        }

        try {
            NormalizedCallEvent ev = handler.parse(env);
            log.info("telephony webhook: corr={} status={} terminal={} hasRecording={} provider={}",
                    row.getId(),
                    ev.getStatus(),
                    ev.isTerminal(),
                    ev.getRecordingUrl() != null,
                    providerType);
            callLogService.applyEvent(row, ev);
            eventBus.publish(row.getId(), ev);
            if (ev.isTerminal() && ev.getRecordingUrl() != null) {
                recordingService.persistAsync(row.getId());
            }
        } catch (Exception e) {
            log.error("telephony webhook: parse/apply failed for call {}", row.getId(), e);
            // 2xx — provider should NOT retry an event we already half-stored.
        }
        return ResponseEntity.ok().build();
    }

    /**
     * MCUBE events that do not belong to {@code row}: true when handled here. On 12 Dec 2026
     * MCUBE was given one call's link as the account-wide push, so every call's event arrived
     * on it; those are filed under their own call, as the account-wide push would. An event
     * without a call id (a chat app previewing the link) is ignored rather than moving the
     * call to "in progress". The corr already matched a real MCUBE row of this institute.
     */
    private boolean mcubeElsewhere(TelephonyCallLog row, InboundEnvelope env) {
        try {
            Map<String, String> f = McubeCallWebhookHandler.fields(env);
            String callId = McubeCallWebhookHandler.get(f, "callid");
            if (callId == null) {
                log.info("telephony webhook: MCUBE event without callid for corr={}, ignored", row.getId());
                return true;
            }
            if (row.getProviderCallId() == null || callId.equals(row.getProviderCallId())) return false;
            mcubeIngest.ingest(row.getInstituteId(), f, env.getRawBody());
        } catch (Exception e) {
            log.error("telephony webhook: MCUBE event for another call failed (corr={})", row.getId(), e);
        }
        return true;
    }

    /** First value of a possibly comma-joined duplicated request param. */
    private static String firstValue(String s) {
        if (s == null) return null;
        int i = s.indexOf(',');
        return (i < 0 ? s : s.substring(0, i)).trim();
    }
}
