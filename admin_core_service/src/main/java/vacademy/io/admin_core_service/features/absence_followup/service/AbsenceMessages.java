package vacademy.io.admin_core_service.features.absence_followup.service;

import vacademy.io.admin_core_service.features.fee_reminder.FeeReminderMessages;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The wording of absence follow-up messages. Each key has a default, which the institute can replace
 * in Settings → Absence follow-up; words in {{double brackets}} are filled in per learner. The same
 * text goes by email (as HTML) and by WhatsApp (a template named {@code absence_<key>}, registered with
 * Meta, its placeholders numbered in order of first appearance).
 */
public final class AbsenceMessages {

    private AbsenceMessages() {}

    /** To the learner, right after a miss at a messaged stage (UL1 by default). */
    public static final String STUDENT_MISSED = "STUDENT_MISSED";
    /** To the learner, before their next class (UL1 by default). */
    public static final String STUDENT_REMINDER = "STUDENT_REMINDER";
    /** To staff, before the learner's next class. */
    public static final String STAFF_ALERT = "STAFF_ALERT";
    /** To staff, when a learner is still missing classes after the risk days. */
    public static final String STAFF_RISK = "STAFF_RISK";

    public static final List<String> KEYS = List.of(STUDENT_MISSED, STUDENT_REMINDER, STAFF_ALERT, STAFF_RISK);

    public static final Map<String, String> DEFAULTS = new LinkedHashMap<>();
    static {
        DEFAULTS.put(STUDENT_MISSED, "Hello {{name}},\nYou've not joined the class on {{missed_date}}. May I know the reason?");
        DEFAULTS.put(STUDENT_REMINDER, "Hello {{name}},\nYou have missed the last class. Kindly join today's class at {{next_class_time}}.");
        DEFAULTS.put(STAFF_ALERT, "Follow up: {{name}} ({{mobile}}) is at {{stage}}.\nMissed classes: {{missed_dates}}\n"
                + "Batch: {{batch}}\nTeacher: {{teacher}}\nNext class: {{next_class_time}}\nLast call: {{last_feedback}}");
        DEFAULTS.put(STAFF_RISK, "{{name}} ({{mobile}}) has not attended {{batch}} for {{days}} days, since {{first_missed_date}} ({{stage}}). "
                + "Please check and move them to At Risk if needed.");
    }

    private static final Map<String, String> SUBJECTS = Map.of(
            STUDENT_MISSED, "We missed you in class",
            STUDENT_REMINDER, "Your class today",
            STAFF_ALERT, "Follow up: {{name}} ({{stage}})",
            STAFF_RISK, "{{name}}: no response for {{days}} days");

    /** Every word that can be filled in, with what it stands for (shown in the settings). */
    public static final Map<String, String> PLACEHOLDERS = new LinkedHashMap<>();
    static {
        PLACEHOLDERS.put("name", "Student's name");
        PLACEHOLDERS.put("mobile", "Student's mobile number");
        PLACEHOLDERS.put("stage", "Stage, e.g. UL2 or F1");
        PLACEHOLDERS.put("missed_count", "Classes missed in a row");
        PLACEHOLDERS.put("missed_date", "Date of the latest missed class");
        PLACEHOLDERS.put("missed_dates", "Dates of the missed classes");
        PLACEHOLDERS.put("first_missed_date", "Date of the first missed class");
        PLACEHOLDERS.put("batch", "Batch");
        PLACEHOLDERS.put("teacher", "Teacher of the next class");
        PLACEHOLDERS.put("next_class_time", "Next class time");
        PLACEHOLDERS.put("last_feedback", "Feedback from the last call");
        PLACEHOLDERS.put("days", "Days since the first missed class");
    }

    public record Filled(String key, String subject, String text, String html,
                         String whatsappTemplate, List<String> whatsappParams) {}

    public static String template(Map<String, String> custom, String key) {
        String k = key.toUpperCase(Locale.ROOT);
        String own = custom == null ? null : custom.get(k);
        return own != null && !own.isBlank() ? own : DEFAULTS.get(k);
    }

    public static String whatsappTemplateName(String key) {
        return "absence_" + key.toLowerCase(Locale.ROOT);
    }

    /** The message for one learner (or one staff alert about a learner) with every value filled in. */
    public static Filled fill(Map<String, String> custom, String key, Map<String, String> values) {
        String tpl = template(custom, key);
        Map<String, String> v = new LinkedHashMap<>();
        PLACEHOLDERS.keySet().forEach(p -> v.put(p, "-"));
        values.forEach((k, val) -> v.put(k, val == null || val.isBlank() ? "-" : val));
        String text = FeeReminderMessages.render(tpl, v);
        String subject = FeeReminderMessages.oneLine(FeeReminderMessages.render(SUBJECTS.getOrDefault(key, "Class follow-up"), v));
        List<String> params = new ArrayList<>();
        for (String p : FeeReminderMessages.placeholders(tpl)) params.add(FeeReminderMessages.oneLine(v.getOrDefault(p, "-")));
        return new Filled(key, subject, text, FeeReminderMessages.html(text), whatsappTemplateName(key), params);
    }

    /** What to register with Meta for each key: name, body with {{1}}…, and the words in order. */
    public static List<Map<String, Object>> whatsappTemplates(Map<String, String> custom) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String key : KEYS) {
            String tpl = template(custom, key);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("name", whatsappTemplateName(key));
            m.put("body", FeeReminderMessages.whatsappBody(tpl));
            m.put("params", FeeReminderMessages.placeholders(tpl));
            out.add(m);
        }
        return out;
    }
}
