package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;

import java.util.HashMap;
import java.util.Map;

/**
 * What the host (a MODERATOR joiner) of a Vacademy Meet class can see about the students: their
 * names and how many have joined.
 *
 * Each item is resolved as: the class's own {@code bbb_config} value, else the institute's
 * {@code LIVE_SESSION_SETTING} default, else visible. A class saved before this existed has no
 * keys, so it follows the institute setting; an institute that never set it keeps today's view.
 *
 * BBB has no moderator-side switch for the user list, so names and the count are hidden with
 * per-user CSS ({@code userdata-bbb_custom_style}) on the host's own join link only. Students, the
 * meeting and every other host control are not affected. Selectors are BBB 3.0 {@code data-test}
 * attributes (checked against the v3.0.39 client). This hides the UI; it is not access control.
 *
 * <p>Only an institute ADMIN chooses it, for the institute (LIVE_SESSION_SETTING is admin-only) and
 * for a class: a save by anyone else keeps the class's stored values ({@link #keepStoredChoice}).
 */
public record BbbHostView(boolean showParticipantList, boolean showParticipantCount) {

    static final String CLASS_LIST = "host_show_participant_list";
    static final String CLASS_COUNT = "host_show_participant_count";

    static final String SETTING_LIST = "defaultBbbHostShowParticipantList";
    static final String SETTING_COUNT = "defaultBbbHostShowParticipantCount";

    public static final BbbHostView ALL_VISIBLE = new BbbHostView(true, true);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // Rules without :has() are kept apart from rules with it: a browser that does not know
    // :has() drops the whole rule, and the plain rules must still apply there.

    /**
     * Places that show students' names: the participant rows, the raised-hands title, the
     * "who is talking" names, and the two menu items that list everyone (Save user names,
     * Learning dashboard).
     */
    private static final String HIDE_LIST_PLAIN = "[data-test=\"userListItem\"],"
            + "[data-test=\"talkingIndicator\"],"
            + "[data-test=\"raisedHandsTitle\"],"
            + "[data-test=\"downloadUserNamesList\"],"
            + "[data-test=\"learningDashboard\"]"
            + "{display:none!important}";

    /** The whole list column (own row included) and the raised-hands block with its names. */
    private static final String HIDE_LIST_HAS = "[data-test=\"userListContent\"] [role=\"list\"]"
            + ":has([data-test=\"userListItem\"],[data-test=\"userListItemCurrent\"]),"
            + "[data-test=\"userListContent\"] :has(>*>[data-test=\"raisedHandsTitle\"])"
            + "{display:none!important}";

    /** "Users (N)" in the list header, plus the two menu items that show everyone (and so the count). */
    private static final String HIDE_COUNT = "[data-test-users-count],"
            + "[data-test=\"downloadUserNamesList\"],"
            + "[data-test=\"learningDashboard\"]"
            + "{display:none!important}";

    static BbbHostView resolve(Map<String, Object> classConfig, String instituteSettingJson, ObjectMapper mapper) {
        JsonNode settings = liveSessionSettings(instituteSettingJson, mapper);
        return new BbbHostView(
                pick(classConfig, CLASS_LIST, settings, SETTING_LIST),
                pick(classConfig, CLASS_COUNT, settings, SETTING_COUNT));
    }

    /** As the join link has it: the class's own values, else the institute's setting (its whole setting JSON). */
    public static BbbHostView resolve(Map<String, Object> classConfig, String instituteSettingJson) {
        return resolve(classConfig, instituteSettingJson, MAPPER);
    }

    /** As {@link #resolve}, from the session's stored {@code bbb_config} JSON (null or broken = none). */
    public static BbbHostView resolveStored(String sessionBbbConfigJson, String instituteSettingJson) {
        return resolve(storedConfig(sessionBbbConfigJson), instituteSettingJson, MAPPER);
    }

    /**
     * For a save by someone who may not choose what the host sees: the class keeps the values it
     * already had (none on a new class, which then follows the institute setting), whatever the
     * request carried.
     */
    public static void keepStoredChoice(LiveSessionStep1RequestDTO.BbbConfigDTO incoming,
            String storedBbbConfigJson) {
        Map<String, Object> stored = storedConfig(storedBbbConfigJson);
        incoming.setHostShowParticipantList(stored.get(CLASS_LIST) instanceof Boolean list ? list : null);
        incoming.setHostShowParticipantCount(stored.get(CLASS_COUNT) instanceof Boolean count ? count : null);
    }

    /**
     * The class values for a host in a room shared by two classes (a date moved into another class's
     * room): an item is hidden when either class hides it, follows the institute setting when either
     * follows it, and is shown only when both classes show it. Only the host-view keys are returned.
     */
    public static Map<String, Object> stricterOf(Map<String, Object> roomConfig, Map<String, Object> ownConfig) {
        Map<String, Object> merged = new HashMap<>();
        merged.put(CLASS_LIST, stricterValue(roomConfig, ownConfig, CLASS_LIST));
        merged.put(CLASS_COUNT, stricterValue(roomConfig, ownConfig, CLASS_COUNT));
        return merged;
    }

    private static Boolean stricterValue(Map<String, Object> a, Map<String, Object> b, String key) {
        Object x = a != null ? a.get(key) : null;
        Object y = b != null ? b.get(key) : null;
        if (Boolean.FALSE.equals(x) || Boolean.FALSE.equals(y)) {
            return false;
        }
        return Boolean.TRUE.equals(x) && Boolean.TRUE.equals(y) ? true : null;
    }

    /** True when the host is kept from seeing the students' names or their count. */
    public boolean hidesAnything() {
        return !showParticipantList || !showParticipantCount;
    }

    /** Custom CSS for the host's join link; empty when the host sees everything. */
    String hostCss() {
        StringBuilder css = new StringBuilder();
        if (!showParticipantList) {
            css.append(HIDE_LIST_PLAIN).append(HIDE_LIST_HAS);
        }
        if (!showParticipantCount) {
            css.append(HIDE_COUNT);
        }
        return css.toString();
    }

    private static boolean pick(Map<String, Object> classConfig, String classKey, JsonNode settings,
            String settingKey) {
        Object classValue = classConfig != null ? classConfig.get(classKey) : null;
        if (classValue instanceof Boolean b) {
            return b;
        }
        JsonNode settingValue = settings != null ? settings.get(settingKey) : null;
        if (settingValue != null && settingValue.isBoolean()) {
            return settingValue.asBoolean();
        }
        return true;
    }

    private static Map<String, Object> storedConfig(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> config = MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return config != null ? config : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static JsonNode liveSessionSettings(String instituteSettingJson, ObjectMapper mapper) {
        if (instituteSettingJson == null || !instituteSettingJson.contains("defaultBbbHostShow")) {
            return null;
        }
        try {
            JsonNode data = mapper.readTree(instituteSettingJson)
                    .path("setting").path("LIVE_SESSION_SETTING").path("data");
            return data.isObject() ? data : null;
        } catch (Exception e) {
            return null;
        }
    }
}
