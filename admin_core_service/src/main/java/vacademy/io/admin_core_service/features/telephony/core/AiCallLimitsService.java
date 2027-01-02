package vacademy.io.admin_core_service.features.telephony.core;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallingSettingsPojo;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueDrainJob;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * An institute's daily AI-call limits, read and changed by Vacademy staff from the health
 * dashboard: the institute-wide cap ({@code maxCallsPerDay}) and the per-lead cap
 * ({@code maxCallsPerDayPerLead}), both stored in {@code AI_CALLING_SETTING}.
 *
 * <p>The view also says how much of the cap is used and when the next call may go out.
 * The cap is a ROLLING 24h window, not a calendar day (see {@code AiCallService.placeCall}
 * and {@code CallAiNodeHandler}), so an institute that dialled hard yesterday evening is
 * still capped this morning without having dialled today. Without these numbers that looks
 * like a bug.
 *
 * <p>Writes go through {@link AiCallingSettingsMutator}: only the two fields change, under a
 * row lock, and every other field of the blob stays as stored.
 */
@Service
@RequiredArgsConstructor
public class AiCallLimitsService {

    public static final String DAILY_CAP_FIELD = "maxCallsPerDay";
    public static final String PER_LEAD_FIELD = "maxCallsPerDayPerLead";

    static final int MAX_DAILY_CAP = 100_000;
    static final int MAX_PER_LEAD = 50;
    private static final Duration WINDOW = Duration.ofHours(24);

    private final AiCallingSettingsService settingsService;
    private final AiCallingSettingsMutator settingsMutator;
    private final TelephonyCallLogRepository callLogRepo;
    private final AiCallQueueItemRepository queueRepository;

    /** Same property and default as AiCallService and CallAiNodeHandler. */
    @Value("${telephony.ai.max-calls-per-day-default:500}")
    private int globalMaxCallsPerDay;

    /** What the cap is, what is used, and when the next slot frees. */
    public CallLimitsView view(String instituteId) {
        AiCallingSettingsPojo s = settingsService.get(instituteId);
        String provider = s.getProvider() == null || s.getProvider().isBlank()
                ? ProviderType.AAVTAAR : s.getProvider();
        int effectiveCap = s.getMaxCallsPerDay() > 0 ? s.getMaxCallsPerDay() : globalMaxCallsPerDay;

        Instant now = Instant.now();
        Timestamp since = Timestamp.from(now.minus(WINDOW));
        long placed = callLogRepo.countOutboundSince(instituteId, provider, since);

        CallLimitsView v = new CallLimitsView();
        v.setInstituteId(instituteId);
        v.setProvider(provider);
        v.setMaxCallsPerDay(s.getMaxCallsPerDay());
        v.setServerDefaultMaxCallsPerDay(globalMaxCallsPerDay);
        v.setEffectiveMaxCallsPerDay(effectiveCap);
        v.setMaxCallsPerDayPerLead(s.getMaxCallsPerDayPerLead());
        v.setPlacedLast24h(placed);
        boolean capped = effectiveCap > 0 && placed >= effectiveCap;
        v.setCapReached(capped);
        if (capped) {
            // The count drops below the cap once (placed - cap + 1) dials have aged out, so
            // the dial at 0-based position (placed - cap) is the one to wait for.
            int position = (int) Math.min(Integer.MAX_VALUE, placed - effectiveCap);
            List<Timestamp> times = callLogRepo.findOutboundTimesSince(
                    instituteId, provider, since, PageRequest.of(position, 1));
            if (!times.isEmpty() && times.get(0) != null) {
                v.setNextSlotFreesAt(times.get(0).toInstant().plus(WINDOW).toString());
            }
        }
        return v;
    }

    /**
     * Sets either cap; a null field is left as it is. {@code maxCallsPerDay = 0} returns the
     * institute to the server default.
     */
    public CallLimitsView update(String instituteId, CallLimitsUpdate body, String actorUserId) {
        if (body == null || (body.getMaxCallsPerDay() == null && body.getMaxCallsPerDayPerLead() == null)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Nothing to change");
        }
        Integer daily = body.getMaxCallsPerDay();
        Integer perLead = body.getMaxCallsPerDayPerLead();
        if (daily != null && (daily < 0 || daily > MAX_DAILY_CAP)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "maxCallsPerDay must be between 0 (server default) and " + MAX_DAILY_CAP);
        }
        // 0 is refused: AiCallService reads it as 3 and the workflow node as 1.
        if (perLead != null && (perLead < 1 || perLead > MAX_PER_LEAD)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "maxCallsPerDayPerLead must be between 1 and " + MAX_PER_LEAD);
        }
        settingsMutator.update(instituteId, data -> {
            if (daily != null) data.put(DAILY_CAP_FIELD, daily);
            if (perLead != null) data.put(PER_LEAD_FIELD, perLead);
        }, InstituteSettingWriter.Actor.platform(actorUserId, "AI-call daily limits changed by Vacademy staff"));
        if (daily != null) releaseDailyCapHold(queueRepository, instituteId);
        return view(instituteId);
    }

    /**
     * A new daily cap takes effect at once: the calls the old cap held for up to an hour go at
     * the next tick. Kashi Institute, 2026-12-12: the cap was raised four minutes after it was
     * hit, and nothing would have dialled for the rest of that hour. Best effort: the setting is
     * already saved, and the hold still ends on its own.
     */
    static void releaseDailyCapHold(AiCallQueueItemRepository repository, String instituteId) {
        try {
            int released = repository.releaseDailyCapHold(instituteId, AiCallQueueDrainJob.DAILY_CAP_HOLD_REASON);
            if (released > 0) {
                org.slf4j.LoggerFactory.getLogger(AiCallLimitsService.class).info(
                        "ai-call limits: daily cap changed for institute {}, released {} held call(s)",
                        instituteId, released);
            }
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(AiCallLimitsService.class).warn(
                    "ai-call limits: could not release the daily-cap hold for institute {}: {}",
                    instituteId, e.getMessage());
        }
    }

    @Data
    public static class CallLimitsUpdate {
        private Integer maxCallsPerDay;
        private Integer maxCallsPerDayPerLead;
    }

    @Data
    public static class CallLimitsView {
        private String instituteId;
        /** The provider the cap is counted on: the institute's AI_CALLING_SETTING provider. */
        private String provider;
        /** As stored. 0 = no override, the server default applies. */
        private int maxCallsPerDay;
        private int serverDefaultMaxCallsPerDay;
        /** The cap actually enforced. 0 = no cap. */
        private int effectiveMaxCallsPerDay;
        private int maxCallsPerDayPerLead;
        /** Outbound dials on {@link #provider} in the last 24h, failed and unanswered included. */
        private long placedLast24h;
        private boolean capReached;
        /** When capped: when the next dial may go out (ISO-8601 UTC). Null otherwise. */
        private String nextSlotFreesAt;
    }
}
