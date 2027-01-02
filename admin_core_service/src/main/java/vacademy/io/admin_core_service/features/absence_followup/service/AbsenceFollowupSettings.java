package vacademy.io.admin_core_service.features.absence_followup.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * ABSENCE_FOLLOWUP_SETTING (Settings → Absence follow-up). Off unless {@code enabled}.
 *
 * <ul>
 *   <li>{@code count_from}: classes before this day never count (set when the feature is switched on,
 *       so old absences do not flood staff on day one).</li>
 *   <li>{@code max_stage}: the stage number stops here (UL4 = the 4th miss in a row and every one after).</li>
 *   <li>{@code student_message_stages}: right after a miss at these stages the learner gets the
 *       "you missed class" message (default UL1).</li>
 *   <li>{@code student_reminder_stages}: before the next class the learner gets a reminder (default UL1).</li>
 *   <li>{@code staff_alert_stages}: before the next class staff get a follow-up alert (default 2, 3, 4).
 *       {@code first_class_alert}: a learner who missed their first class (F1, F2…) is always alerted.</li>
 *   <li>{@code minutes_before}: how long before the next class (default 30).</li>
 *   <li>{@code risk_after_days}/{@code risk_action}: still missing this many days after the first miss
 *       → ALERT staff, or AUTO set the journey status to At Risk (0 = off).</li>
 *   <li>{@code staff}: who gets staff alerts: the batch's teachers, named users, users with roles.</li>
 *   <li>{@code channels}: in-app bell, push, email. WhatsApp goes through the automation (templates).</li>
 *   <li>{@code messages}: the wording, by key (see {@link AbsenceMessages}).</li>
 *   <li>{@code pilot_user_ids}: hidden; when set, only these learners are looked at.</li>
 * </ul>
 */
public record AbsenceFollowupSettings(boolean enabled, LocalDate countFrom, int maxStage,
                                      Set<Integer> studentMessageStages, Set<Integer> studentReminderStages,
                                      Set<Integer> staffAlertStages, boolean firstClassAlert, int minutesBefore,
                                      int riskAfterDays, String riskAction,
                                      boolean batchTeachers, List<String> staffUserIds, List<String> staffRoles,
                                      boolean bell, boolean push, boolean email,
                                      Map<String, String> messages, List<String> pilotUserIds) {

    public static final String SETTING_KEY = "ABSENCE_FOLLOWUP_SETTING";
    public static final String RISK_AUTO = "AUTO";
    public static final String RISK_ALERT = "ALERT";

    public static AbsenceFollowupSettings off() {
        return from(null);
    }

    public static AbsenceFollowupSettings from(JsonNode d) {
        if (d == null || d.isMissingNode() || d.isNull()) d = com.fasterxml.jackson.databind.node.MissingNode.getInstance();
        int max = clamp(d.path("max_stage").asInt(4), 1, 10);
        LocalDate from = null;
        String f = d.path("count_from").asText("");
        if (!f.isBlank()) {
            try { from = LocalDate.parse(f.length() > 10 ? f.substring(0, 10) : f); } catch (Exception ignored) { }
        }
        JsonNode staff = d.path("staff");
        JsonNode ch = d.path("channels");
        String risk = d.path("risk_action").asText(RISK_ALERT).trim().toUpperCase(Locale.ROOT);
        Map<String, String> messages = new LinkedHashMap<>();
        d.path("messages").fields().forEachRemaining(e -> {
            String v = e.getValue().asText("");
            if (!v.isBlank()) messages.put(e.getKey().toUpperCase(Locale.ROOT), v);
        });
        return new AbsenceFollowupSettings(
                d.path("enabled").asBoolean(false), from, max,
                stages(d.path("student_message_stages"), Set.of(1), max),
                stages(d.path("student_reminder_stages"), Set.of(1), max),
                stages(d.path("staff_alert_stages"), Set.of(2, 3, 4), max),
                d.path("first_class_alert").asBoolean(true),
                clamp(d.path("minutes_before").asInt(30), 5, 240),
                clamp(d.path("risk_after_days").asInt(14), 0, 120),
                RISK_AUTO.equals(risk) ? RISK_AUTO : RISK_ALERT,
                staff.path("batch_teachers").asBoolean(true), texts(staff.path("user_ids")), texts(staff.path("roles")),
                ch.path("bell").asBoolean(true), ch.path("push").asBoolean(true), ch.path("email").asBoolean(false),
                messages, texts(d.path("pilot_user_ids")));
    }

    public boolean includes(String userId) {
        return pilotUserIds.isEmpty() || pilotUserIds.contains(userId);
    }

    /** UL stage number shown for a run of {@code missed} classes ("UL4" also for 5, 6…). */
    public int stageNumber(int missed) {
        return Math.max(1, Math.min(missed, maxStage));
    }

    public static String stageLabel(boolean firstClass, int number) {
        return (firstClass ? "F" : "UL") + number;
    }

    /** Staff are alerted before the next class for this run of missed classes. */
    public boolean alertsStaff(boolean firstClass, int missed) {
        return (firstClass && firstClassAlert) || staffAlertStages.contains(stageNumber(missed));
    }

    private static Set<Integer> stages(JsonNode n, Set<Integer> fallback, int max) {
        if (!n.isArray()) return fallback;
        Set<Integer> out = new LinkedHashSet<>();
        n.forEach(x -> { int v = x.asInt(0); if (v >= 1 && v <= max) out.add(v); });
        return out;
    }

    private static List<String> texts(JsonNode n) {
        List<String> out = new ArrayList<>();
        if (n.isArray()) n.forEach(x -> { String v = x.asText("").trim(); if (!v.isEmpty() && !out.contains(v)) out.add(v); });
        return out;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
