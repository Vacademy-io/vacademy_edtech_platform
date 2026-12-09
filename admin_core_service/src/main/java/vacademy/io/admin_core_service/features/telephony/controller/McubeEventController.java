package vacademy.io.admin_core_service.features.telephony.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.telephony.core.CallEventBus;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.RecordingPersistenceService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeCallRowFactory;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeCallWebhookHandler;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeProviderDescriptor;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundEnvelope;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * MCUBE's account-wide On Call / On Hangup push. The admin pastes
 * {@code …/telephony/mcube/events/{instituteId}?key=<webhookSecret>} into the MCUBE
 * panel. Public (ALLOWED_PATHS); the secret is required — this endpoint can create
 * call rows, so unlike the per-call callback there is no open mode.
 *
 * <p>Joins an event to its row by our id (when MCUBE echoes {@code refid}), else by
 * MCUBE's call id, else creates the row (inbound, or dialled from the MCUBE app). The
 * same event may also arrive on the per-call callback; applyEvent is forward-only and
 * terminal-sticky, so the second copy is a no-op.
 *
 * <p>Never 5xx: answer 2xx once processed, 401 bad secret, 404 when the institute is
 * not on MCUBE.
 */
@RestController
@RequestMapping("/admin-core-service/v1/telephony/mcube")
public class McubeEventController {

    private static final Logger log = LoggerFactory.getLogger(McubeEventController.class);

    @Autowired private TelephonyConfigCache configCache;
    @Autowired private TelephonyCallLogRepository callLogRepo;
    @Autowired private McubeCallRowFactory rowFactory;
    @Autowired private CallLogService callLogService;
    @Autowired private CallEventBus eventBus;
    @Autowired private RecordingPersistenceService recordingService;

    @RequestMapping(value = "/events/{instituteId}", method = { RequestMethod.POST, RequestMethod.GET })
    public ResponseEntity<Void> events(@PathVariable("instituteId") String instituteId,
                                       HttpServletRequest req,
                                       @RequestBody(required = false) String body) {
        TelephonyConfigCache.Resolved resolved = configCache.get(instituteId).orElse(null);
        if (resolved == null || !ProviderType.MCUBE.equals(resolved.getConfig().getProviderType())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        InboundEnvelope env = InboundEnvelope.from(req, body);
        String stored = resolved.getCredentials().secret(McubeProviderDescriptor.WEBHOOK_SECRET);
        String presented = env.param("key");
        if (stored == null || stored.isBlank() || presented == null
                || !MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8),
                        stored.getBytes(StandardCharsets.UTF_8))) {
            log.warn("mcube events: bad or missing key for institute {}", instituteId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        try {
            Map<String, String> f = McubeCallWebhookHandler.fields(env);
            NormalizedCallEvent ev = McubeCallWebhookHandler.toEvent(f, null, env.getRawBody());
            String callId = ev.getProviderCallId();
            if (callId == null) {
                log.warn("mcube events: no callid for institute {}", instituteId);
                return ResponseEntity.badRequest().build();
            }
            TelephonyCallLog row = find(instituteId, ev.getCorrelationId(), callId);
            if (row == null) {
                try {
                    row = rowFactory.create(instituteId, callId, f);
                } catch (DataIntegrityViolationException dup) {
                    row = find(instituteId, null, callId); // a concurrent event created it
                }
            }
            if (row == null) return ResponseEntity.ok().build();

            callLogService.applyEvent(row, ev);
            eventBus.publish(row.getId(), ev);
            if (ev.isTerminal() && ev.getRecordingUrl() != null) {
                recordingService.persistAsync(row.getId());
            }
            log.info("mcube events: row={} status={} terminal={} recording={}",
                    row.getId(), ev.getStatus(), ev.isTerminal(), ev.getRecordingUrl() != null);
        } catch (Exception e) {
            log.error("mcube events: failed for institute {}", instituteId, e);
        }
        return ResponseEntity.ok().build();
    }

    /** By our echoed id (only an MCUBE row of THIS institute), else by MCUBE's call id. */
    private TelephonyCallLog find(String instituteId, String corr, String callId) {
        if (corr != null && !corr.isBlank()) {
            TelephonyCallLog byCorr = callLogRepo.findById(corr)
                    .filter(r -> instituteId.equals(r.getInstituteId()))
                    .filter(r -> ProviderType.MCUBE.equals(r.getProviderType()))
                    .orElse(null);
            if (byCorr != null) return byCorr;
        }
        return callLogRepo.findByProviderTypeAndProviderCallId(ProviderType.MCUBE, callId)
                .filter(r -> instituteId.equals(r.getInstituteId()))
                .orElse(null);
    }
}
