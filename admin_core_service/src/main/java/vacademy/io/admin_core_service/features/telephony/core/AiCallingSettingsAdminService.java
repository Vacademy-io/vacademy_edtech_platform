package vacademy.io.admin_core_service.features.telephony.core;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallingSettingsPojo;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The whole AI_CALLING_SETTING of one institute, read and edited by Vacademy staff from the
 * health dashboard.
 *
 * <p>Field-level, not whole-blob: the caller sends only the top-level fields it changed, and
 * each replaces (or, sent as null, removes) that one field under the institute row lock
 * ({@link AiCallingSettingsMutator}). A field nobody touched is never written, so an edit
 * here cannot put back an old copy of a field the institute changed in the meantime.
 *
 * <p>Validated before it is stored. {@link AiCallingSettingsService#get} falls back to
 * defaults when the blob does not parse, and the default is {@code enabled = false}: one
 * malformed value would silently stop every AI call of the institute. So the merged result
 * must parse, and each changed field must be a value the call paths accept.
 */
@Service
@RequiredArgsConstructor
public class AiCallingSettingsAdminService {

    /** Top-level fields of AI_CALLING_SETTING.data that this endpoint may write. */
    static final Set<String> FIELDS = Set.of(
            "enabled", "showInLeadList", "provider", "defaultCampaignId", "campaigns",
            "connectThresholdSec", "engagedCallerWords", "maxRetries", "retryGapMinutes",
            "recheckMinutes", "callbackNoTimeDelayMinutes", "callingShifts", "windowStart", "windowEnd", "timezone",
            "assignOnDispositions", "stopOnDispositions", "customDispositions",
            "dispositionStatusMap", "tierOnDispositions", "assignmentMode",
            "assignExhaustedToHuman", "reassignQualifiedToPool", "inboundLeadCapture",
            AiCallLimitsService.DAILY_CAP_FIELD, AiCallLimitsService.PER_LEAD_FIELD);

    static final Set<String> ASSIGNMENT_MODES = Set.of("ROUND_ROBIN", "TIME_BASED", "MANUAL");
    static final Set<String> CAMPAIGN_DIRECTIONS = Set.of("INBOUND", "OUTBOUND");
    private static final Pattern HH_MM = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final AiCallingSettingsMutator settingsMutator;
    private final InstituteRepository instituteRepository;
    private final AiVoiceProviderRegistry providerRegistry;
    private final vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository queueRepository;

    /** The stored data object as it is (fields the server does not model included). */
    public SettingsView view(String instituteId) {
        Institute institute = instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Institute not found"));
        JsonNode data = AiCallingSettingsMutator.currentEntry(institute.getSetting()).get("data");
        SettingsView v = new SettingsView();
        v.setInstituteId(instituteId);
        v.setData(data instanceof ObjectNode o ? o : MAPPER.createObjectNode());
        v.setProviders(providers());
        v.setAssignmentModes(new TreeSet<>(ASSIGNMENT_MODES));
        v.setBuiltInDispositions(AiCallingSettingsPojo.BUILT_IN_DISPOSITIONS);
        return v;
    }

    /** Applies {@code changes} (field to new value; null removes the field) and saves. */
    public SettingsView update(String instituteId, Map<String, JsonNode> changes, String actorUserId) {
        if (changes == null || changes.isEmpty()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Nothing to change");
        }
        for (String key : changes.keySet()) {
            if (!FIELDS.contains(key)) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Unknown AI calling setting: " + key);
            }
        }
        Set<String> providers = providers();
        settingsMutator.update(instituteId, data -> {
            changes.forEach((key, value) -> {
                if (value == null || value.isNull()) data.remove(key);
                else data.set(key, value);
            });
            // Thrown inside the locked transaction, so nothing is written.
            validate(data, changes.keySet(), providers);
        }, InstituteSettingWriter.Actor.platform(actorUserId, "AI calling settings changed by Vacademy staff"));
        if (changes.containsKey(AiCallLimitsService.DAILY_CAP_FIELD)) {
            AiCallLimitsService.releaseDailyCapHold(queueRepository, instituteId);
        }
        return view(instituteId);
    }

    /**
     * The merged data must parse, and every CHANGED field must hold a value the call paths
     * accept. Fields not changed are not judged: an odd value stored long ago must not block
     * an unrelated edit.
     */
    static void validate(ObjectNode data, Set<String> changed, Set<String> providers) {
        AiCallingSettingsPojo s;
        try {
            s = MAPPER.treeToValue(data, AiCallingSettingsPojo.class);
        } catch (Exception e) {
            throw bad("These settings would not be readable, so AI calling would stop: "
                    + firstLine(e.getMessage()));
        }
        for (String key : changed) {
            switch (key) {
                case "provider" -> {
                    if (s.getProvider() == null || !providers.contains(s.getProvider())) {
                        throw bad("provider must be one of " + providers);
                    }
                }
                case "timezone" -> {
                    try {
                        ZoneId.of(s.getTimezone());
                    } catch (DateTimeException | NullPointerException e) {
                        throw bad("timezone is not a valid zone id, for example Asia/Kolkata");
                    }
                }
                case "callingShifts" -> {
                    if (s.getCallingShifts() == null || s.getCallingShifts().isEmpty()) {
                        throw bad("At least one calling shift is needed");
                    }
                    for (AiCallingSettingsPojo.Shift shift : s.getCallingShifts()) {
                        if (shift == null || !isTime(shift.getStart()) || !isTime(shift.getEnd())) {
                            throw bad("Each calling shift needs a start and end as HH:mm");
                        }
                    }
                }
                case "windowStart" -> requireTime(s.getWindowStart(), key);
                case "windowEnd" -> requireTime(s.getWindowEnd(), key);
                case "assignmentMode" -> {
                    if (!ASSIGNMENT_MODES.contains(s.getAssignmentMode())) {
                        throw bad("assignmentMode must be one of " + new TreeSet<>(ASSIGNMENT_MODES));
                    }
                }
                case "campaigns" -> {
                    for (AiCallingSettingsPojo.CampaignConfig c : s.getCampaigns()) {
                        if (c == null || c.getCampaignId() == null || c.getCampaignId().isBlank()) {
                            throw bad("Every agent row needs a campaign id");
                        }
                        if (c.getDirection() != null && !c.getDirection().isBlank()
                                && !CAMPAIGN_DIRECTIONS.contains(c.getDirection())) {
                            throw bad("An agent's direction must be INBOUND or OUTBOUND");
                        }
                    }
                }
                case "connectThresholdSec" -> range(key, s.getConnectThresholdSec(), 0, 600);
                case "engagedCallerWords" -> range(key, s.getEngagedCallerWords(), 0, 1000);
                case "maxRetries" -> range(key, s.getMaxRetries(), 0, 20);
                case "retryGapMinutes" -> range(key, s.getRetryGapMinutes(), 1, 10_080);
                case "recheckMinutes" -> range(key, s.getRecheckMinutes(), 1, 1_440);
                case "callbackNoTimeDelayMinutes" -> range(key, s.getCallbackNoTimeDelayMinutes(), 0, 1_440);
                case AiCallLimitsService.DAILY_CAP_FIELD ->
                        range(key, s.getMaxCallsPerDay(), 0, AiCallLimitsService.MAX_DAILY_CAP);
                // 0 is refused: AiCallService reads it as 3 and the workflow node as 1.
                case AiCallLimitsService.PER_LEAD_FIELD ->
                        range(key, s.getMaxCallsPerDayPerLead(), 1, AiCallLimitsService.MAX_PER_LEAD);
                default -> { /* the parse above is the check */ }
            }
        }
    }

    private Set<String> providers() {
        return new TreeSet<>(providerRegistry.outboundProviderTypes());
    }

    private static boolean isTime(String v) {
        return v != null && HH_MM.matcher(v).matches();
    }

    private static void requireTime(String v, String key) {
        if (!isTime(v)) throw bad(key + " must be HH:mm");
    }

    private static void range(String key, int v, int min, int max) {
        if (v < min || v > max) throw bad(key + " must be between " + min + " and " + max);
    }

    private static VacademyException bad(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }

    private static String firstLine(String s) {
        if (s == null) return "invalid value";
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }

    @Data
    public static class SettingsUpdate {
        /** Top-level field to its new value. A null value removes the field (its default applies). */
        private Map<String, JsonNode> changes;
    }

    @Data
    public static class SettingsView {
        private String instituteId;
        /** AI_CALLING_SETTING.data as stored. A field missing here takes its default. */
        private ObjectNode data;
        /** Providers this server can place calls with. */
        private Set<String> providers;
        private Set<String> assignmentModes;
        private List<String> builtInDispositions;
    }
}
