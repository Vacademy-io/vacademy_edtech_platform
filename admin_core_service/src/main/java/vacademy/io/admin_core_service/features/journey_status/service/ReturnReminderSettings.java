package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The return reminder rule, {@code JOURNEY_STATUS_SETTING.data.return_reminder}, saved from
 * Settings → Journey status. Off unless {@code enabled} (and journey status itself on).
 *
 * <pre>
 * "return_reminder": { "enabled": false, "days_before": 2, "notify_learner": true, "notify_staff": true }
 * </pre>
 *
 * Read straight from the setting JSON so {@link JourneyStatusConfig} stays as it is.
 */
public record ReturnReminderSettings(boolean enabled, int daysBefore, boolean notifyLearner, boolean notifyStaff) {

    public static final String KEY = "return_reminder";
    public static final int DEFAULT_DAYS_BEFORE = 2;
    public static final int MAX_DAYS_BEFORE = 30;

    public static ReturnReminderSettings off() {
        return new ReturnReminderSettings(false, DEFAULT_DAYS_BEFORE, true, true);
    }

    /** Reads from the setting's {@code data} object; anything missing or invalid takes the default. */
    public static ReturnReminderSettings from(JsonNode data) {
        if (data == null || data.isMissingNode() || data.isNull()) return off();
        JsonNode r = data.path(KEY);
        if (r.isMissingNode() || r.isNull() || !r.isObject()) return off();
        int days = r.has("days_before") && r.path("days_before").canConvertToInt()
                ? clampDays(r.path("days_before").asInt(DEFAULT_DAYS_BEFORE)) : DEFAULT_DAYS_BEFORE;
        return new ReturnReminderSettings(
                r.path("enabled").asBoolean(false),
                days,
                !r.has("notify_learner") || r.path("notify_learner").asBoolean(true),
                !r.has("notify_staff") || r.path("notify_staff").asBoolean(true));
    }

    public static int clampDays(int days) {
        return Math.max(1, Math.min(MAX_DAYS_BEFORE, days));
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled);
        m.put("days_before", daysBefore);
        m.put("notify_learner", notifyLearner);
        m.put("notify_staff", notifyStaff);
        return m;
    }
}
