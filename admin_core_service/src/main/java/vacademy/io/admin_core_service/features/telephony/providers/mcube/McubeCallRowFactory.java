package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.telephony.core.LeadDirectoryResolver;
import vacademy.io.admin_core_service.features.telephony.enums.CallDirection;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCounsellorEndpoint;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCounsellorEndpointRepository;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Creates the call-log row for an MCUBE call the CRM did not start — an inbound call,
 * or one a counsellor dialled from the MCUBE app. The counsellor is found by matching
 * {@code emp_phone} to an agent number mapped in this institute; the lead by the
 * customer's number. Unmatched sides are kept (counsellor null, lead "UNKNOWN"), the
 * same as Airtel's imported calls, so the call is still visible in the call log.
 *
 * <p>Own transaction, so a duplicate insert from two concurrent events for the same
 * call (unique index on provider + call id) fails alone and the caller re-reads.
 */
@Component
public class McubeCallRowFactory {

    private static final Logger log = LoggerFactory.getLogger(McubeCallRowFactory.class);

    @Autowired private TelephonyCallLogRepository callLogRepo;
    @Autowired private TelephonyCounsellorEndpointRepository endpointRepo;
    @Autowired private LeadDirectoryResolver leadDirectoryResolver;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public TelephonyCallLog create(String instituteId, String callId, Map<String, String> f) {
        boolean inbound = "inbound".equalsIgnoreCase(McubeCallWebhookHandler.get(f, "direction"));
        String agent = McubeCallWebhookHandler.get(f, "emp_phone");
        String customer = McubeCallWebhookHandler.get(f, "callto");
        String did = McubeCallWebhookHandler.get(f, "clicktocalldid");

        String counsellor = counsellorFor(instituteId, agent);
        String c10 = McubeNumbers.last10(customer);
        Optional<LeadDirectoryResolver.LeadRef> lead = c10 == null
                ? Optional.empty()
                : leadDirectoryResolver.findByPhoneLast10(instituteId, c10);

        TelephonyCallLog row = TelephonyCallLog.builder()
                .id(UUID.randomUUID().toString())
                .instituteId(instituteId)
                .providerType(ProviderType.MCUBE)
                .providerCallId(callId)
                .responseId(lead.map(LeadDirectoryResolver.LeadRef::responseId).orElse(null))
                .userId(lead.map(LeadDirectoryResolver.LeadRef::userId)
                        .filter(s -> s != null && !s.isBlank()).orElse("UNKNOWN"))
                .counsellorUserId(counsellor)
                .direction(inbound ? CallDirection.INBOUND.name() : CallDirection.OUTBOUND.name())
                .fromNumber(clip(inbound ? customer : agent))
                .toNumber(clip(inbound ? (did != null ? did : agent) : customer))
                .callerId(clip(did))
                .status(CallStatus.QUEUED.name())
                .recordingFetchAttempts(0)
                .recordingLogged(false)
                .build();
        row.markNew();
        TelephonyCallLog saved = callLogRepo.saveAndFlush(row);
        log.info("mcube: logged {} call {} for institute {} (counsellor {}, lead {})",
                row.getDirection(), callId, instituteId,
                counsellor == null ? "unmatched" : counsellor,
                lead.isPresent() ? "matched" : "unknown");
        return saved;
    }

    /** The one counsellor in this institute whose MCUBE agent number is {@code agent}. */
    String counsellorFor(String instituteId, String agent) {
        String a10 = McubeNumbers.last10(agent);
        if (a10 == null) return null;
        Set<String> users = new HashSet<>();
        for (TelephonyCounsellorEndpoint e : endpointRepo.findByInstituteIdAndProviderType(instituteId, ProviderType.MCUBE)) {
            if (Boolean.TRUE.equals(e.getEnabled()) && a10.equals(McubeNumbers.last10(e.getExtension()))) {
                users.add(e.getCounsellorUserId());
            }
        }
        if (users.size() > 1) {
            log.warn("mcube: agent number ending {} is mapped to {} people; not attributing",
                    a10.substring(6), users.size());
            return null;
        }
        return users.isEmpty() ? null : users.iterator().next();
    }

    private static String clip(String s) {
        if (s == null) return null;
        return s.length() > 20 ? s.substring(0, 20) : s;
    }
}
