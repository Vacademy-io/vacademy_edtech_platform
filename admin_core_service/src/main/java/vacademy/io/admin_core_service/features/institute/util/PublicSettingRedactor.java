package vacademy.io.admin_core_service.features.institute.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What of {@code institutes.setting_json} may leave the server.
 *
 * <p>The text holds every setting of the institute at once, provider logins and keys included, and
 * the institute details carry it to browsers and phones. Each reader gets the copy meant for it:
 * <ul>
 *   <li>{@link #redactForPublic}: the learner app and the pages without a sign-in;</li>
 *   <li>{@link #redactForMembers}: the details for a signed-in member (the staff portal);</li>
 *   <li>{@link #redact}: single settings and their history, every setting kept, credentials blanked.</li>
 * </ul>
 * Services of ours that need the credentials read them over the internal route.
 *
 * <p>A credential is recognised by its field name or by the shape of the value. Structure, booleans
 * (e.g. {@code allowViewPassword}) and every other field are kept, so readers of the display, theme
 * and naming settings see no change.
 */
@Slf4j
public final class PublicSettingRedactor {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Suffixes of credential field names, compared against the name lower-cased with '_' and
     * '-' removed. A suffix (not a substring) match keeps configuration such as the learner
     * signup's {@code passwordStrategy} / {@code passwordDelivery} intact.
     */
    private static final List<String> SECRET_NAME_SUFFIXES = List.of(
            "password", "passwd", "secret", "apikey", "token", "privatekey", "credential",
            "credentials", "authkey");

    /** How the platform's own live keys begin: such a value is a credential under any field name. */
    private static final List<String> LIVE_KEY_PREFIXES = List.of("vac_live_");

    /**
     * Settings that exist to hold a login or a key. No screen reads them from the institute details,
     * so they are in no copy of them.
     */
    private static final Set<String> CREDENTIAL_SETTING_KEYS = Set.of(
            "EMAIL_SETTING", "WHATSAPP_SETTING", "LMS_SETTING", "MOODLE_SETTING", "VIDEO_API_KEYS");

    /**
     * Settings for staff: contact details, telephony, leads, and what each staff role sees and may do.
     * The learner app and the pages without a sign-in read none of them.
     */
    private static final Set<String> STAFF_SETTING_KEYS = Set.of(
            "WHATSAPP_ACCOUNT_ALERT_SETTING", "CLASSROOM_NOTIFY_SETTING", "TEST_PHONE_NUMBER",
            "VOICE_CALLING_SETTING", "AI_CALLING_SETTING", "AI_VIDEO_POLICY",
            "LEAD_SETTING", "LEADS_FILTER_SETTING", "CRM_INTELLIGENCE_SETTING",
            "ASSISTANT_TOOLS_SETTING", "MCP_SERVER_SETTING",
            "ADMIN_DISPLAY_SETTINGS", "TEACHER_DISPLAY_SETTINGS", "ROLE_DISPLAY_SETTINGS",
            "AUDIENCE_ROLE_ACCESS", "BRANCH_ACCESS_SETTING", "TEACHER_SCOPE_SETTING",
            "FEE_CONTROL_SETTING", "FEE_ADJUSTMENT_SETTINGS");

    /** One key per custom staff role ({@code CUSTOM_ROLE_DISPLAY_SETTINGS_<roleId>}). */
    private static final String CUSTOM_ROLE_DISPLAY_PREFIX = "CUSTOM_ROLE_DISPLAY_SETTINGS";

    private PublicSettingRedactor() {
    }

    /** For the learner app and the pages without a sign-in: no credential and no staff setting. */
    public static String redactForPublic(String settingJson) {
        return rewrite(settingJson, key -> isCredentialSetting(key) || isStaffSetting(key));
    }

    /** For a signed-in member of the institute: no credential. */
    public static String redactForMembers(String settingJson) {
        return rewrite(settingJson, PublicSettingRedactor::isCredentialSetting);
    }

    /** Every setting kept, credential values blanked; null when the text is unreadable. */
    public static String redact(String settingJson) {
        return rewrite(settingJson, key -> false);
    }

    /** One setting, or its data, with credential values blanked. */
    public static JsonNode redactValue(Object value) {
        JsonNode node = MAPPER.valueToTree(value);
        redactNode(node);
        return node;
    }

    private static String rewrite(String settingJson, Predicate<String> dropped) {
        if (!StringUtils.hasText(settingJson)) {
            return settingJson;
        }
        try {
            JsonNode root = MAPPER.readTree(settingJson);
            if (root instanceof ObjectNode rootObject) {
                drop(rootObject, dropped);
                if (rootObject.get("setting") instanceof ObjectNode settings) {
                    drop(settings, dropped);
                }
            }
            redactNode(root);
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            // Never fall back to the text as stored. Its parser message can quote it, so only the kind is logged.
            log.warn("Could not read an institute's settings for its details: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static void drop(ObjectNode node, Predicate<String> dropped) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(name -> {
            if (dropped.test(name)) {
                names.add(name);
            }
        });
        node.remove(names);
    }

    private static boolean isCredentialSetting(String key) {
        return CREDENTIAL_SETTING_KEYS.contains(key.toUpperCase(Locale.ROOT));
    }

    private static boolean isStaffSetting(String key) {
        String name = key.toUpperCase(Locale.ROOT);
        return STAFF_SETTING_KEYS.contains(name) || name.startsWith(CUSTOM_ROLE_DISPLAY_PREFIX);
    }

    /** Whether a field of this name holds a password, a key or a token. */
    public static boolean isSecretFieldName(String fieldName) {
        if (fieldName == null) {
            return false;
        }
        String normalized = fieldName.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        for (String suffix : SECRET_NAME_SUFFIXES) {
            if (normalized.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCredential(String fieldName, JsonNode value) {
        if (!value.isTextual() || value.asText().isEmpty()) {
            return false;
        }
        return isSecretFieldName(fieldName) || isLiveKey(value);
    }

    private static boolean isLiveKey(JsonNode value) {
        return value.isTextual() && LIVE_KEY_PREFIXES.stream().anyMatch(value.asText()::startsWith);
    }

    private static void redactNode(JsonNode node) {
        if (node instanceof ObjectNode object) {
            Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                if (isCredential(field.getKey(), value)) {
                    field.setValue(object.textNode(""));
                } else {
                    redactNode(value);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                if (isLiveKey(array.get(i))) {
                    array.set(i, array.textNode(""));
                } else {
                    redactNode(array.get(i));
                }
            }
        }
    }
}
