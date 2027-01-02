package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * "What each status keeps": per journey status, whether fee and class reminders continue and how
 * much of the course the learner still sees. Saved as {@code status_rules} in
 * JOURNEY_STATUS_SETTING:
 *
 * <pre>
 * "status_rules": { "break_plan": { "fee_reminders": true, "class_reminders": false,
 *                                   "materials": "ALL", "recordings": "ALL" }, ... }
 * </pre>
 *
 * <p>No {@code status_rules} at all = the rules are not set and nothing is enforced (every
 * institute whose setting predates this keeps its behaviour). A status missing from a saved map
 * keeps everything on.
 *
 * <p>A status is enforced through Breaks and holds ({@link #effect}): only reminders stop → a
 * HOLD (billing goes on); any loss of course content → a PAUSE (billing pauses too, dates move on
 * resume). Pure: no Spring, no database.
 */
public final class JourneyStatusRules {

    /** Everything the learner had. */
    public static final String ALL = "ALL";
    /** Only what was released before the restriction started; nothing new. */
    public static final String RECEIVED = "RECEIVED";
    /** Nothing. */
    public static final String NONE = "NONE";
    public static final Set<String> ACCESS = Set.of(ALL, RECEIVED, NONE);

    public static final String KIND_HOLD = "HOLD";
    public static final String KIND_PAUSE = "PAUSE";

    private JourneyStatusRules() {}

    public record Rule(boolean feeReminders, boolean classReminders, String materials, String recordings) {
        public static final Rule ALL_ON = new Rule(true, true, ALL, ALL);

        public boolean allOn() {
            return feeReminders && classReminders && ALL.equals(materials) && ALL.equals(recordings);
        }

        public boolean restrictsContent() {
            return !ALL.equals(materials) || !ALL.equals(recordings);
        }

        public Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fee_reminders", feeReminders);
            m.put("class_reminders", classReminders);
            m.put("materials", materials);
            m.put("recordings", recordings);
            return m;
        }
    }

    /**
     * The break a status needs: {@code kind} null = none (everything on). Content restrictions
     * need a PAUSE (the only break that changes access); access is switched off entirely only when
     * both materials and recordings are NONE, otherwise the learner keeps the course and the
     * content lists are filtered.
     */
    public record Effect(String kind, boolean stopClassReminders, boolean stopFeeReminders, boolean removeAccess,
                         String materials, String recordings) {
        public static final Effect NOTHING = new Effect(null, false, false, false, ALL, ALL);

        public boolean none() {
            return kind == null;
        }

        public boolean pause() {
            return KIND_PAUSE.equals(kind);
        }
    }

    public static Effect effect(Rule r) {
        if (r == null || r.allOn()) return Effect.NOTHING;
        if (r.restrictsContent()) {
            boolean removeAll = NONE.equals(r.materials()) && NONE.equals(r.recordings());
            return new Effect(KIND_PAUSE, !r.classReminders(), !r.feeReminders(), removeAll, r.materials(), r.recordings());
        }
        return new Effect(KIND_HOLD, !r.classReminders(), !r.feeReminders(), false, ALL, ALL);
    }

    /**
     * The rule suggested for a status (Nrithya's table, 28 Nov): Learning / Re-entry keep
     * everything; Break Plan, Temporary Break and At Risk stop class reminders only; Suspended
     * stops everything; Journey Pause keeps only what was already received, with no reminders.
     * By kind, so renamed statuses get the same; Journey Pause is found by its key.
     */
    public static Rule suggested(JourneyStatusConfig.Status s) {
        if (s == null) return Rule.ALL_ON;
        String key = s.key() == null ? "" : s.key();
        if (key.contains("journey_pause") || key.equals("pause")) return new Rule(false, false, RECEIVED, RECEIVED);
        return switch (s.kind()) {
            case "BREAK", "RISK" -> new Rule(true, false, ALL, ALL);
            case "STOPPED" -> new Rule(false, false, NONE, NONE);
            default -> Rule.ALL_ON;
        };
    }

    public static Map<String, Rule> suggested(List<JourneyStatusConfig.Status> statuses) {
        Map<String, Rule> out = new LinkedHashMap<>();
        for (JourneyStatusConfig.Status s : statuses) out.put(s.key(), suggested(s));
        return out;
    }

    /** Reads a saved {@code status_rules} object; null when absent (= rules not set). */
    public static Map<String, Rule> parse(JsonNode node, Set<String> keys) {
        if (node == null || node.isMissingNode() || node.isNull() || !node.isObject()) return null;
        Map<String, Rule> out = new LinkedHashMap<>();
        node.fields().forEachRemaining(e -> {
            String key = JourneyStatusConfig.normaliseKey(e.getKey());
            if (!keys.contains(key) || !e.getValue().isObject()) return;
            JsonNode v = e.getValue();
            out.put(key, new Rule(
                    !v.has("fee_reminders") || v.path("fee_reminders").asBoolean(true),
                    !v.has("class_reminders") || v.path("class_reminders").asBoolean(true),
                    access(v.path("materials").asText(null)),
                    access(v.path("recordings").asText(null))));
        });
        return out;
    }

    static String access(String v) {
        if (v == null) return ALL;
        String a = v.trim().toUpperCase(Locale.ROOT);
        return ACCESS.contains(a) ? a : ALL;
    }

    /**
     * True when a break from {@code startsOn} to {@code endsOn} (inclusive; null = open ended,
     * counted up to {@code today}) is longer than {@code longBreakDays}. Null / 0 days = rule off.
     */
    public static boolean isLongBreak(Integer longBreakDays, LocalDate startsOn, LocalDate endsOn, LocalDate today) {
        if (longBreakDays == null || longBreakDays <= 0 || startsOn == null) return false;
        LocalDate last = endsOn != null ? endsOn : today;
        if (last == null) return false;
        long days = ChronoUnit.DAYS.between(startsOn, last) + 1;
        return days > longBreakDays;
    }
}
