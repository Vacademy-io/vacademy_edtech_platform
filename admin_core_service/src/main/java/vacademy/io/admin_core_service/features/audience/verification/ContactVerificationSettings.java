package vacademy.io.admin_core_service.features.audience.verification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Value;

/**
 * A lead list's OTP settings, read from {@code audience.setting_json.contactVerification}.
 * Written by the admin dashboard's lead list form. Absent or unreadable means "off",
 * which is how every list created before this feature behaves.
 *
 * <pre>
 * "contactVerification": {
 *   "email": { "enabled", "onForm", "onStaffEntry", "emailType", "templateId" },
 *   "phone": { "enabled", "onForm", "onStaffEntry", "sender": "INSTITUTE"|"VACADEMY", "provider": "META"|"WATI",
 *              "templateName", "languageCode", "bodyVariableCount", "hasCodeButton" }
 * }
 * </pre>
 */
@Value
@Builder
public class ContactVerificationSettings {

    public static final String KEY = "contactVerification";
    public static final String SENDER_VACADEMY = "VACADEMY";

    Email email;
    Phone phone;

    @Value
    @Builder
    public static class Email {
        boolean enabled;
        boolean onForm;
        boolean onStaffEntry;
        /** Sender key in the institute EMAIL_SETTING; blank means the utility sender. */
        String emailType;
        /** Institute EMAIL template id; blank means the built-in OTP email. */
        String templateId;

        public boolean isActive() {
            return enabled && (onForm || onStaffEntry);
        }
    }

    @Value
    @Builder
    public static class Phone {
        boolean enabled;
        boolean onForm;
        boolean onStaffEntry;
        /**
         * Legacy INSTITUTE / VACADEMY choice. The institute's own WhatsApp is always used when
         * it has one, so VACADEMY now only describes an institute with none linked.
         */
        String sender;
        /** META or WATI: which linked account sends, when the institute has more than one. */
        String provider;
        /** Approved WhatsApp template; blank means the institute's OTP_REQUEST config. */
        String templateName;
        String languageCode;
        /** How many body placeholders the template has; each is filled with the code. */
        int bodyVariableCount;
        /** Whether the template has a copy-code / one-tap button that takes the code. */
        boolean hasCodeButton;

        public boolean isActive() {
            return enabled && (onForm || onStaffEntry);
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static ContactVerificationSettings parse(String settingJson) {
        JsonNode root = null;
        if (settingJson != null && !settingJson.isBlank()) {
            try {
                root = MAPPER.readTree(settingJson).path(KEY);
            } catch (Exception ignored) {
                // An unreadable blob is treated as "no verification", never as an error.
            }
        }
        JsonNode e = root == null ? MAPPER.createObjectNode() : root.path("email");
        JsonNode p = root == null ? MAPPER.createObjectNode() : root.path("phone");
        return ContactVerificationSettings.builder()
                .email(Email.builder()
                        .enabled(e.path("enabled").asBoolean(false))
                        .onForm(e.path("onForm").asBoolean(true))
                        .onStaffEntry(e.path("onStaffEntry").asBoolean(false))
                        .emailType(text(e, "emailType"))
                        .templateId(text(e, "templateId"))
                        .build())
                .phone(Phone.builder()
                        .enabled(p.path("enabled").asBoolean(false))
                        .onForm(p.path("onForm").asBoolean(true))
                        .onStaffEntry(p.path("onStaffEntry").asBoolean(false))
                        .sender(text(p, "sender"))
                        .provider(text(p, "provider"))
                        .templateName(text(p, "templateName"))
                        .languageCode(text(p, "languageCode"))
                        .bodyVariableCount(Math.max(0, p.path("bodyVariableCount").asInt(1)))
                        .hasCodeButton(p.path("hasCodeButton").asBoolean(false))
                        .build())
                .build();
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.asText("").trim();
        return s.isEmpty() ? null : s;
    }
}
