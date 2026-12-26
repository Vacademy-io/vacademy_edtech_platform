package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * An institute's journey statuses: institute setting {@code JOURNEY_STATUS_SETTING.data}, saved
 * from Settings → Journey status. Off unless {@code enabled}. Every rule works on a status's
 * {@code kind}, never its name, so a school can rename "Temporary Break" without breaking anything.
 *
 * <pre>
 * { "enabled": true,
 *   "statuses": [ { "key": "learning", "label": "Learning", "color": "#16a34a", "kind": "ACTIVE" }, ... ],
 *   "default_status": "learning",          // a learner-in-batch with no row has this status
 *   "status_on_pause": "temporary_break",  // set when a pause starts (Breaks and holds)
 *   "status_on_resume": "learning",        // set when the pause ends, if the learner is still on a break status
 *   "auto_risk": { "enabled": true, "status": "at_risk", "missed_classes": 3,
 *                  "fee_overdue_days": 15, "auto_return": true },
 *   "reentry_auto_return": true,           // a Re-entry learner goes back to the default status after its date
 *   "status_rules": { "suspended": { "fee_reminders": false, ... } },  // what each status keeps (JourneyStatusRules)
 *   "long_break_days": 45,                 // a pause longer than this sets status_on_long_break instead
 *   "status_on_long_break": "suspended",
 *   "long_break_from": ["temporary_break"],  // statuses the long-break rule moves; absent = plain break statuses
 *   "status_reasons": { "at_risk": { "options": ["Medical Issue", ...], "required": true } },
 *   "auto_reasons": { "missed_classes": "Disengagement / Low Attendance", "fee_overdue": "...",
 *                     "absence": "Uninformed Leave", "long_break": "Long break of 45 days or more" },
 *   "next_statuses": { "suspended": ["re_entry"], "re_entry": ["learning"] },  // where staff can move a learner next
 *   "no_next_action_date": ["learning"] }  // statuses that never ask for (or keep) a next action date
 * </pre>
 *
 * <p>status_rules and long_break_days are off when absent, so a setting saved before they existed
 * behaves exactly as before. So are status_reasons (a status with no list keeps the free-text
 * reason only) and auto_reasons (an automatic change stores a reason from the list only when it
 * is on the list of the status it sets).
 *
 * <p>next_statuses limits changes made by staff only: a status missing from it can move to any
 * status, and automatic changes (pauses, long break, At Risk check, imports) are never limited.
 */
public record JourneyStatusConfig(
        boolean enabled,
        List<Status> statuses,
        String defaultStatus,
        String statusOnPause,
        String statusOnResume,
        AutoRisk autoRisk,
        boolean reentryAutoReturn,
        Map<String, JourneyStatusRules.Rule> statusRules,
        Integer longBreakDays,
        String statusOnLongBreak,
        List<String> longBreakFrom,
        Map<String, Reasons> statusReasons,
        Map<String, String> autoReasons,
        Map<String, List<String>> nextStatuses,
        List<String> noNextActionDate) {

    public static final String SETTING_KEY = "JOURNEY_STATUS_SETTING";
    public static final Set<String> KINDS = Set.of("ACTIVE", "BREAK", "RISK", "STOPPED", "REENTRY");
    /** Most severe first: which of a learner's batches the list badge shows. */
    public static final List<String> SEVERITY = List.of("STOPPED", "RISK", "BREAK", "REENTRY", "ACTIVE");

    public record Status(String key, String label, String color, String kind) {}

    /** The reasons staff choose from when they move a learner to a status; {@code required} = must choose one. */
    public record Reasons(List<String> options, boolean required) {}

    /** Automatic changes that can store a reason from the list: At Risk check (two rules), absence follow-up, long break. */
    public static final List<String> AUTO_TRIGGERS = List.of("missed_classes", "fee_overdue", "absence", "long_break");
    static final int MAX_REASON = 120;
    static final int MAX_REASONS_PER_STATUS = 40;

    /** missedClasses / feeOverdueDays of 0 switch that rule off. */
    public record AutoRisk(boolean enabled, String status, int missedClasses, int feeOverdueDays, boolean autoReturn) {}

    /** Nrithya's seven statuses, offered to every institute that switches the feature on. */
    public static List<Status> defaultStatuses() {
        return List.of(
                new Status("learning", "Learning", "#16a34a", "ACTIVE"),
                new Status("break_plan", "Break Plan", "#0ea5e9", "BREAK"),
                new Status("temporary_break", "Temporary Break", "#f59e0b", "BREAK"),
                new Status("at_risk", "At Risk", "#dc2626", "RISK"),
                new Status("suspended", "Suspended", "#6b7280", "STOPPED"),
                new Status("journey_pause", "Journey Pause", "#8b5cf6", "BREAK"),
                new Status("re_entry", "Re-entry", "#14b8a6", "REENTRY"));
    }

    public static JourneyStatusConfig off() {
        return from(null);
    }

    /** Reads the setting's {@code data} object; anything missing or invalid takes the default. */
    public static JourneyStatusConfig from(JsonNode data) {
        boolean missing = data == null || data.isMissingNode() || data.isNull();
        List<Status> statuses = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        if (!missing && data.path("statuses").isArray()) {
            for (JsonNode s : data.path("statuses")) {
                String key = normaliseKey(s.path("key").asText(""));
                String label = s.path("label").asText("").trim();
                String kind = s.path("kind").asText("").trim().toUpperCase(Locale.ROOT);
                if (key.isEmpty() || label.isEmpty() || !KINDS.contains(kind) || !keys.add(key)) continue;
                String color = s.path("color").asText("").trim();
                statuses.add(new Status(key, label.length() > 60 ? label.substring(0, 60) : label,
                        color.matches("#[0-9a-fA-F]{3,8}") ? color : "#6b7280", kind));
            }
        }
        if (statuses.isEmpty()) {
            statuses = new ArrayList<>(defaultStatuses());
            statuses.forEach(s -> keys.add(s.key()));
        }
        String firstActive = firstOfKind(statuses, "ACTIVE");
        String defaultStatus = pick(missing ? null : data.path("default_status").asText(null), keys,
                firstActive != null ? firstActive : statuses.get(0).key());
        String onPause = pick(missing ? null : data.path("status_on_pause").asText(null), keys,
                keys.contains("temporary_break") ? "temporary_break" : firstOfKind(statuses, "BREAK"));
        String onResume = pick(missing ? null : data.path("status_on_resume").asText(null), keys, defaultStatus);

        JsonNode r = missing ? null : data.path("auto_risk");
        boolean rMissing = r == null || r.isMissingNode() || r.isNull();
        AutoRisk risk = new AutoRisk(
                !rMissing && r.path("enabled").asBoolean(false),
                pick(rMissing ? null : r.path("status").asText(null), keys,
                        keys.contains("at_risk") ? "at_risk" : firstOfKind(statuses, "RISK")),
                rMissing || !r.has("missed_classes") ? 3 : clamp(r.path("missed_classes").asInt(3), 0, 20),
                rMissing || !r.has("fee_overdue_days") ? 15 : clamp(r.path("fee_overdue_days").asInt(15), 0, 365),
                rMissing || r.path("auto_return").asBoolean(true));
        Map<String, JourneyStatusRules.Rule> rules = missing ? null : JourneyStatusRules.parse(data.path("status_rules"), keys);
        Integer longDays = null;
        if (!missing && data.path("long_break_days").canConvertToInt()) {
            int d = data.path("long_break_days").asInt(0);
            if (d > 0) longDays = Math.min(d, 366);
        }
        String stopped = firstOfKind(statuses, "STOPPED");
        String onLong = pick(missing ? null : data.path("status_on_long_break").asText(null), keys,
                keys.contains("suspended") ? "suspended" : stopped);
        List<String> longFrom = null;
        if (!missing && data.path("long_break_from").isArray()) {
            List<String> l = new java.util.ArrayList<>();
            for (JsonNode n : data.path("long_break_from")) {
                String k = n.asText(null);
                if (k != null && keys.contains(k) && !k.equals(onLong) && !l.contains(k)) l.add(k);
            }
            longFrom = List.copyOf(l);
        }
        Map<String, Reasons> reasons = new LinkedHashMap<>();
        if (!missing && data.path("status_reasons").isObject()) {
            for (String k : keys) {
                JsonNode n = data.path("status_reasons").path(k);
                if (!n.isObject()) continue;
                List<String> opts = new ArrayList<>();
                Set<String> seen = new LinkedHashSet<>();
                for (JsonNode o : n.path("options")) {
                    String t = cleanReason(o.asText(null));
                    if (t != null && opts.size() < MAX_REASONS_PER_STATUS && seen.add(t.toLowerCase(Locale.ROOT))) opts.add(t);
                }
                if (!opts.isEmpty()) reasons.put(k, new Reasons(List.copyOf(opts), n.path("required").asBoolean(false)));
            }
        }
        Map<String, String> auto = new LinkedHashMap<>();
        if (!missing && data.path("auto_reasons").isObject()) {
            for (String t : AUTO_TRIGGERS) {
                String v = cleanReason(data.path("auto_reasons").path(t).asText(null));
                if (v != null) auto.put(t, v);
            }
        }
        Map<String, List<String>> next = new LinkedHashMap<>();
        if (!missing && data.path("next_statuses").isObject()) {
            for (String k : keys) {
                List<String> to = keyList(data.path("next_statuses").path(k), keys);
                to.remove(k);
                if (!to.isEmpty()) next.put(k, List.copyOf(to)); // nothing chosen = any status, never a dead end
            }
        }
        List<String> noDate = missing ? List.of() : List.copyOf(keyList(data.path("no_next_action_date"), keys));
        return new JourneyStatusConfig(!missing && data.path("enabled").asBoolean(false), List.copyOf(statuses),
                defaultStatus, onPause, onResume, risk,
                missing || !data.has("reentry_auto_return") || data.path("reentry_auto_return").asBoolean(true),
                rules == null ? null : Map.copyOf(rules), longDays, onLong, longFrom,
                Collections.unmodifiableMap(reasons), Collections.unmodifiableMap(auto),
                Collections.unmodifiableMap(next), noDate);
    }

    /** The known status keys in a JSON array, once each, in order. */
    private static List<String> keyList(JsonNode array, Set<String> keys) {
        List<String> out = new ArrayList<>();
        if (array == null || !array.isArray()) return out;
        for (JsonNode n : array) {
            String k = normaliseKey(n.asText(""));
            if (keys.contains(k) && !out.contains(k)) out.add(k);
        }
        return out;
    }

    /**
     * Whether staff can move a learner from one status to another. Always true for the same status
     * (editing its reason or date), for a status with no choices saved, and for a current status
     * that is no longer on the list.
     */
    public boolean canMove(String fromKey, String toKey) {
        String from = fromKey == null ? defaultStatus : fromKey;
        if (nextStatuses == null || from.equals(toKey)) return true;
        List<String> to = nextStatuses.get(from);
        return to == null || to.contains(toKey);
    }

    /** "From Suspended, a learner can only move to Re-entry." for a move {@link #canMove} refuses. */
    public String moveRefusal(String fromKey) {
        String from = fromKey == null ? defaultStatus : fromKey;
        List<String> labels = nextStatuses.getOrDefault(from, List.of()).stream().map(this::labelOf).toList();
        String list = labels.size() < 2 ? String.join("", labels)
                : String.join(", ", labels.subList(0, labels.size() - 1)) + " or " + labels.get(labels.size() - 1);
        return "From " + labelOf(from) + ", a learner can only move to " + list + ".";
    }

    /** False for a status that never asks for a next action date. */
    public boolean asksNextActionDate(String key) {
        return noNextActionDate == null || !noNextActionDate.contains(key);
    }

    /** The reason list of a status, or null when it has none (free-text reason only). */
    public Reasons reasonsFor(String key) {
        return key == null || statusReasons == null ? null : statusReasons.get(key);
    }

    /** {@code text} as written in the status's list (case and spacing ignored), or null when not on it. */
    public String matchReason(String key, String text) {
        Reasons r = reasonsFor(key);
        String t = cleanReason(text);
        if (r == null || t == null) return null;
        for (String o : r.options()) if (o.equalsIgnoreCase(t)) return o;
        return null;
    }

    /**
     * The reason an automatic change ({@link #AUTO_TRIGGERS}) stores when it sets {@code toKey}: the
     * saved one, when it is on that status's list; else null (nothing chosen, or the list changed).
     */
    public String autoReason(String trigger, String toKey) {
        if (trigger == null || autoReasons == null) return null;
        return matchReason(toKey, autoReasons.get(trigger));
    }

    /** Trimmed, spaces collapsed, at most MAX_REASON characters; null when blank. */
    static String cleanReason(String s) {
        if (s == null) return null;
        String t = s.trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) return null;
        return t.length() > MAX_REASON ? t.substring(0, MAX_REASON).trim() : t;
    }

    /** True when the institute has saved "What each status keeps" (else nothing is enforced). */
    public boolean rulesSet() {
        return statusRules != null;
    }

    /**
     * What this status keeps; null when the rules are not set (nothing to enforce). A status
     * missing from the saved rules keeps everything.
     */
    public JourneyStatusRules.Rule ruleFor(String key) {
        if (statusRules == null) return null;
        JourneyStatusRules.Rule r = key == null ? null : statusRules.get(key);
        return r == null ? JourneyStatusRules.Rule.ALL_ON : r;
    }

    /** The status a pause of {@code days} gets: the long-break status beyond long_break_days, else the pause status. */
    public String statusForPause(java.time.LocalDate startsOn, java.time.LocalDate endsOn, java.time.LocalDate today) {
        if (statusOnLongBreak != null && JourneyStatusRules.isLongBreak(longBreakDays, startsOn, endsOn, today)
                && (longBreakFrom == null || longBreakFrom.contains(statusOnPause))) {
            return statusOnLongBreak;
        }
        return statusOnPause;
    }

    public Status status(String key) {
        if (key == null) return null;
        for (Status s : statuses) if (s.key().equals(key)) return s;
        return null;
    }

    /** The kind of a status key; an unknown key (removed from the list) counts as the default's kind. */
    public String kindOf(String key) {
        Status s = status(key == null ? defaultStatus : key);
        if (s == null) s = status(defaultStatus);
        return s == null ? "ACTIVE" : s.kind();
    }

    /** The first status of kind REENTRY (what the re-entry flow sets), or null when there is none. */
    public String reentryStatus() {
        return firstOfKind(statuses, "REENTRY");
    }

    public String labelOf(String key) {
        Status s = status(key);
        return s == null ? key : s.label();
    }

    /** A status key from its key or its label ("Temporary Break", "temporary-break"), or null. */
    public String resolve(String keyOrLabel) {
        if (keyOrLabel == null || keyOrLabel.isBlank()) return null;
        String k = normaliseKey(keyOrLabel);
        for (Status s : statuses) {
            if (s.key().equals(k) || normaliseKey(s.label()).equals(k)) return s.key();
        }
        return null;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Status s : statuses) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("key", s.key());
            x.put("label", s.label());
            x.put("color", s.color());
            x.put("kind", s.kind());
            list.add(x);
        }
        m.put("statuses", list);
        m.put("default_status", defaultStatus);
        m.put("status_on_pause", statusOnPause);
        m.put("status_on_resume", statusOnResume);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("enabled", autoRisk.enabled());
        r.put("status", autoRisk.status());
        r.put("missed_classes", autoRisk.missedClasses());
        r.put("fee_overdue_days", autoRisk.feeOverdueDays());
        r.put("auto_return", autoRisk.autoReturn());
        m.put("auto_risk", r);
        m.put("reentry_auto_return", reentryAutoReturn);
        if (statusRules != null) {
            Map<String, Object> rules = new LinkedHashMap<>();
            for (Status s : statuses) rules.put(s.key(), ruleFor(s.key()).toJson());
            m.put("status_rules", rules);
        } else {
            m.put("status_rules", null);
        }
        Map<String, Object> suggested = new LinkedHashMap<>();
        JourneyStatusRules.suggested(statuses).forEach((k, rule) -> suggested.put(k, rule.toJson()));
        m.put("suggested_rules", suggested);
        m.put("long_break_days", longBreakDays);
        m.put("status_on_long_break", statusOnLongBreak);
        m.put("long_break_from", longBreakFrom);
        Map<String, Object> reasons = new LinkedHashMap<>();
        for (Status s : statuses) {
            Reasons sr = reasonsFor(s.key());
            if (sr == null) continue;
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("options", sr.options());
            x.put("required", sr.required());
            reasons.put(s.key(), x);
        }
        m.put("status_reasons", reasons);
        m.put("auto_reasons", autoReasons == null ? Map.of() : autoReasons);
        m.put("next_statuses", nextStatuses == null ? Map.of() : nextStatuses);
        m.put("no_next_action_date", noNextActionDate == null ? List.of() : noNextActionDate);
        return m;
    }

    /** "Temporary Break" / "temporary-break" → "temporary_break". */
    public static String normaliseKey(String s) {
        if (s == null) return "";
        String k = s.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        return k.length() > 64 ? k.substring(0, 64) : k;
    }

    private static String firstOfKind(List<Status> statuses, String kind) {
        for (Status s : statuses) if (s.kind().equals(kind)) return s.key();
        return null;
    }

    private static String pick(String wanted, Set<String> keys, String fallback) {
        if (wanted != null) {
            String k = normaliseKey(wanted);
            if (keys.contains(k)) return k;
        }
        return fallback;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
