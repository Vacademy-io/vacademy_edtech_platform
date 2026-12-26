package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.core.CallEventBus;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.RecordingPersistenceService;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;

import java.util.Map;

/**
 * Files one MCUBE call event under the right call of an institute: by our id when MCUBE
 * echoes {@code refid}, else by MCUBE's call id, else a new row (an inbound call, or one
 * dialled from the MCUBE app). Used by the account-wide push and by a per-call callback
 * URL that MCUBE was wrongly given as the account-wide push (12 Dec 2026: every call's
 * event arrived on one test call's link).
 *
 * <p>applyEvent is forward-only and terminal-sticky, so a repeated event is a no-op.
 */
@Component
public class McubeEventIngest {

    private static final Logger log = LoggerFactory.getLogger(McubeEventIngest.class);

    @Autowired private TelephonyCallLogRepository callLogRepo;
    @Autowired private McubeCallRowFactory rowFactory;
    @Autowired private CallLogService callLogService;
    @Autowired private CallEventBus eventBus;
    @Autowired private RecordingPersistenceService recordingService;

    /** @return false when the event has no call id (nothing to file it under). */
    public boolean ingest(String instituteId, Map<String, String> f, String rawBody) {
        NormalizedCallEvent ev = McubeCallWebhookHandler.toEvent(f, null, rawBody);
        String callId = ev.getProviderCallId();
        if (callId == null) return false;

        TelephonyCallLog row = find(instituteId, ev.getCorrelationId(), callId);
        if (row == null) {
            try {
                row = rowFactory.create(instituteId, callId, f);
            } catch (DataIntegrityViolationException dup) {
                row = find(instituteId, null, callId); // a concurrent event created it
            }
        }
        if (row == null) return true;

        callLogService.applyEvent(row, ev);
        eventBus.publish(row.getId(), ev);
        if (ev.isTerminal() && ev.getRecordingUrl() != null) {
            recordingService.persistAsync(row.getId());
        }
        log.info("mcube events: row={} status={} terminal={} recording={}",
                row.getId(), ev.getStatus(), ev.isTerminal(), ev.getRecordingUrl() != null);
        return true;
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
