package vacademy.io.admin_core_service.features.audience.util;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * The counsellor account ids a lead list can carry in its own {@code setting_json}, in the
 * allocation block {@code SCHOOL_SETTING.data.COUNSELLOR_ALLOCATION_SETTING.data}:
 * {@code counsellorIds} (a list of account ids) and {@code counsellorWeights} (account id to
 * weight). Every other key of the text is left as it is, and a text that holds neither key, or
 * that is not a JSON object, is returned as the same string.
 */
public final class CampaignCounsellorIds {

    private static final List<String> KEYS = List.of("counsellorIds", "counsellorWeights");

    /** Numbers keep the digits they were written with. */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));

    private CampaignCounsellorIds() {
    }

    /** The text without the two keys. */
    public static String without(String settingJson) {
        ObjectNode root = object(settingJson);
        ObjectNode allocation = allocation(root);
        if (allocation == null) {
            return settingJson;
        }
        boolean changed = false;
        for (String key : KEYS) {
            if (allocation.has(key)) {
                allocation.remove(key);
                changed = true;
            }
        }
        return changed ? write(root, settingJson) : settingJson;
    }

    /**
     * {@code incoming} with each of the two keys taken from {@code stored} where the allocation
     * block of {@code incoming} does not have that key. A key that is present, with an empty
     * list or map as well, stays as it was sent, and so does a text without an allocation block.
     */
    public static String keepStored(String incoming, String stored) {
        ObjectNode root = object(incoming);
        ObjectNode into = allocation(root);
        ObjectNode from = allocation(object(stored));
        if (into == null || from == null) {
            return incoming;
        }
        boolean changed = false;
        for (String key : KEYS) {
            if (!into.has(key) && from.has(key)) {
                into.set(key, from.get(key));
                changed = true;
            }
        }
        return changed ? write(root, incoming) : incoming;
    }

    private static ObjectNode object(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(json) instanceof ObjectNode object ? object : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static ObjectNode allocation(ObjectNode root) {
        if (root == null) {
            return null;
        }
        JsonNode data = root.path("SCHOOL_SETTING").path("data").path("COUNSELLOR_ALLOCATION_SETTING").path("data");
        return data instanceof ObjectNode object ? object : null;
    }

    private static String write(ObjectNode root, String unchanged) {
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            return unchanged;
        }
    }
}
