package vacademy.io.admin_core_service.features.fee_reminder;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An institute's payment reminder schedule: institute setting FEE_REMINDER_SETTING, saved from
 * Settings → Payment reminders. Off unless {@code enabled}. Example (Nrithya): 7 days before,
 * on the due date, then every 2 days after with no cutoff, red list at 15 days.
 *
 * <p>Optional, all off unless saved:
 * <ul>
 *   <li>{@code invoice_days_before}: raise each month's invoice (a proforma) this many days
 *       before the due date; reminders then follow the open invoices, one message per student.</li>
 *   <li>{@code paused_until}: no reminders for anyone before this day (yyyy-MM-dd).</li>
 *   <li>{@code student_popup}: the learner dashboard pops up fees due today and overdue.</li>
 *   <li>{@code messages}: the institute's own wording per message (see FeeReminderMessages).</li>
 *   <li>{@code pilot_user_ids}: when set, only these learners get invoices raised ahead and
 *       reminders (a trial before switching it on for everyone). Not shown on the screen.</li>
 * </ul>
 */
public record FeeReminderSettings(
        boolean enabled,
        List<Integer> daysBefore,
        boolean onDueDate,
        int overdueEveryDays,
        Integer stopAfterDays,
        Integer redListAfterDays,
        boolean includeAutopay,
        int sendHour,
        Integer invoiceDaysBefore,
        LocalDate pausedUntil,
        boolean studentPopup,
        Map<String, String> messages,
        List<String> pilotUserIds) {

    public static final String SETTING_KEY = "FEE_REMINDER_SETTING";

    public static FeeReminderSettings off() {
        return new FeeReminderSettings(false, List.of(7), true, 2, null, 15, false, 9, null, null, false, Map.of(), List.of());
    }

    /** Reads the setting's {@code data} object; anything missing takes the default. */
    public static FeeReminderSettings from(JsonNode data) {
        if (data == null || data.isMissingNode() || data.isNull()) return off();
        List<Integer> before = new ArrayList<>();
        if (data.path("days_before").isArray()) {
            data.path("days_before").forEach(n -> { if (n.canConvertToInt() && n.asInt() > 0 && n.asInt() <= 60) before.add(n.asInt()); });
        }
        return new FeeReminderSettings(
                data.path("enabled").asBoolean(false),
                before.isEmpty() && !data.has("days_before") ? List.of(7) : before,
                data.path("on_due_date").asBoolean(true),
                clamp(data.path("overdue_every_days").asInt(2), 0, 30),
                data.hasNonNull("stop_after_days") && data.path("stop_after_days").asInt(0) > 0
                        ? data.path("stop_after_days").asInt() : null,
                data.hasNonNull("red_list_after_days") && data.path("red_list_after_days").asInt(0) > 0
                        ? data.path("red_list_after_days").asInt() : null,
                data.path("include_autopay").asBoolean(false),
                clamp(data.path("send_hour").asInt(9), 0, 23),
                data.hasNonNull("invoice_days_before") && data.path("invoice_days_before").canConvertToInt()
                        ? clamp(data.path("invoice_days_before").asInt(), 0, 60) : null,
                date(data.path("paused_until").asText(null)),
                data.path("student_popup").asBoolean(false),
                messages(data.path("messages")),
                ids(data.path("pilot_user_ids")));
    }

    /** False for a learner left out of a trial ({@code pilot_user_ids}); true for all when none is set. */
    public boolean includes(String userId) {
        return pilotUserIds == null || pilotUserIds.isEmpty() || pilotUserIds.contains(userId);
    }

    private static List<String> ids(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) node.forEach(n -> { if (n.isTextual() && !n.asText().isBlank()) out.add(n.asText().trim()); });
        return out;
    }

    /** Invoices are raised ahead of the due date, and reminders follow them. */
    public boolean invoicesAhead() {
        return invoiceDaysBefore != null;
    }

    /** Reminders are paused for everyone on this day. */
    public boolean pausedOn(LocalDate day) {
        return pausedUntil != null && day.isBefore(pausedUntil);
    }

    private static LocalDate date(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return LocalDate.parse(text.trim().length() > 10 ? text.trim().substring(0, 10) : text.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, String> messages(JsonNode node) {
        Map<String, String> out = new HashMap<>();
        if (node != null && node.isObject()) {
            node.fields().forEachRemaining(e -> {
                if (e.getValue().isTextual() && !e.getValue().asText().isBlank()) {
                    out.put(e.getKey().toUpperCase(), e.getValue().asText());
                }
            });
        }
        return out;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * The reminder step for a membership whose due date is {@code daysToDue} days away (negative =
     * overdue), or null when nothing goes out today.
     */
    public String stepFor(long daysToDue) {
        if (daysToDue > 0) {
            return daysBefore.contains((int) daysToDue) ? "BEFORE_" + daysToDue : null;
        }
        if (daysToDue == 0) return onDueDate ? "DUE" : null;
        long overdue = -daysToDue;
        if (overdueEveryDays <= 0) return null;
        if (stopAfterDays != null && overdue > stopAfterDays) return null;
        return overdue % overdueEveryDays == 0 ? "OVERDUE_" + overdue : null;
    }

    /** Furthest day before the due date anything is sent. */
    public int maxDaysBefore() {
        return daysBefore.stream().mapToInt(Integer::intValue).max().orElse(0);
    }
}
