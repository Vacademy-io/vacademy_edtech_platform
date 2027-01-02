package vacademy.io.admin_core_service.features.telephony.core;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.enums.ConfigRole;
import vacademy.io.admin_core_service.features.telephony.ivr.IvrMenuService;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.InstituteTelephonyConfig;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.IvrMenu;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyProviderNumber;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.InstituteTelephonyConfigRepository;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Whose callback is it, when several institutes dial from one number?
 *
 * <p>An institute is on a number either through a number row or as the caller-ID of its
 * dedicated AI line. This only applies when at least two of them have an inbound menu for
 * the number: the one that called this person last (within {@link #LOOKBACK}) takes the
 * call, so the same AI that rang them answers. An institute with no inbound menu is never
 * picked: it has not set up answering, and picking it would take calls away from one that
 * has. It picks the institute only; the lead on the call is resolved as for any inbound.
 */
@Component
public class SharedNumberCallbackResolver {

    static final Duration LOOKBACK = Duration.ofDays(30);

    @Autowired private InstituteTelephonyConfigRepository configRepo;
    @Autowired private TelephonyCallLogRepository callLogRepo;
    @Autowired private IvrMenuService ivrMenus;

    /**
     * The institute that should take this callback. Empty when fewer than two institutes
     * answer this number, or none of them called this person: the caller then keeps the
     * number's first owner.
     */
    public Optional<String> lastCaller(List<TelephonyProviderNumber> numberRows, String dialledNumber,
                                       String callerNumber) {
        String dialled = last10(dialledNumber);
        if (dialled == null || last10(callerNumber) == null) return Optional.empty();

        // institute -> the IVR menu its own number row asks for (null = its default menu)
        Map<String, String> sharers = new LinkedHashMap<>();
        for (TelephonyProviderNumber n : numberRows) {
            if (!sharers.containsKey(n.getInstituteId())) {
                sharers.put(n.getInstituteId(), n.getInboundIvrMenuId());
            }
        }
        for (InstituteTelephonyConfig c : configRepo.findByRoleAndEnabledTrue(ConfigRole.AI_VOICE)) {
            if (!sharers.containsKey(c.getInstituteId())
                    && dialled.equals(last10(TelephonyJson.read(c.getProviderConfig()).get("callerId")))) {
                sharers.put(c.getInstituteId(), null);
            }
        }
        if (sharers.size() < 2) return Optional.empty(); // the usual case: no menu lookups

        List<String> answering = sharers.entrySet().stream()
                .filter(e -> ivrMenus.resolveMenu(e.getKey(), dialledNumber, e.getValue())
                        .map(IvrMenu::getRootNodeId).isPresent())
                .map(Map.Entry::getKey)
                .toList();
        if (answering.size() < 2) return Optional.empty();

        return callLogRepo.findLastOutboundAmongInstitutes(
                        answering, callerNumber, Timestamp.from(Instant.now().minus(LOOKBACK)))
                .stream().findFirst();
    }

    private static String last10(String number) {
        if (number == null) return null;
        String digits = number.replaceAll("[^0-9]", "");
        return digits.length() < 10 ? null : digits.substring(digits.length() - 10);
    }
}
