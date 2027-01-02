package vacademy.io.admin_core_service.features.whatsapp_account_alert.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * An institute's WHATSAPP_ACCOUNT_ALERT_SETTING: who is told when the WhatsApp provider rejects
 * every message of the account. Edited on Settings, WhatsApp; saved through the generic institute
 * settings endpoint:
 *
 * <pre>
 * { "enabled": true,
 *   "recipient_roles": ["ADMIN"],
 *   "recipient_user_ids": ["..."],
 *   "recipient_emails": ["accounts@example.com"] }
 * </pre>
 *
 * Never saved: on, to every ADMIN. Once saved, exactly what was saved (an empty role list means
 * no role). Malformed values are dropped, never fatal. Members are re-checked against the
 * institute at send time; extra emails get the email only (they have no bell).
 */
public record WhatsAppAccountAlertSetting(
        boolean enabled,
        List<String> recipientRoles,
        List<String> recipientUserIds,
        List<String> recipientEmails) {

    public static final String SETTING_KEY = "WHATSAPP_ACCOUNT_ALERT_SETTING";
    static final int MAX_EXTRA_EMAILS = 20;
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    public static WhatsAppAccountAlertSetting defaults() {
        return new WhatsAppAccountAlertSetting(true, List.of("ADMIN"), List.of(), List.of());
    }

    /** Parse the setting's {@code data} node. Never throws. */
    public static WhatsAppAccountAlertSetting from(JsonNode data) {
        if (data == null || !data.isObject()) return defaults();
        boolean enabled = !data.has("enabled") || data.path("enabled").asBoolean(true);
        List<String> roles = data.has("recipient_roles")
                ? strings(data.path("recipient_roles"), false)
                : List.of("ADMIN");
        List<String> userIds = strings(data.path("recipient_user_ids"), false);
        List<String> emails = new ArrayList<>();
        for (String e : strings(data.path("recipient_emails"), true)) {
            if (EMAIL.matcher(e).matches() && emails.size() < MAX_EXTRA_EMAILS) emails.add(e);
        }
        return new WhatsAppAccountAlertSetting(enabled, roles, userIds, List.copyOf(emails));
    }

    private static List<String> strings(JsonNode node, boolean lowerCase) {
        Set<String> out = new LinkedHashSet<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                if (!n.isTextual()) continue;
                String v = n.asText().trim();
                if (v.isEmpty()) continue;
                out.add(lowerCase ? v.toLowerCase(Locale.ROOT) : v);
            }
        }
        return List.copyOf(out);
    }
}
