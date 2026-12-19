package vacademy.io.admin_core_service.features.commerce.storefront.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import vacademy.io.common.exceptions.ConflictException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;

/**
 * The optimistic version of a settings section: the first 16 hex characters of the SHA-256 of
 * the section's canonical JSON as stored (object keys sorted at every level, no whitespace). A
 * settings screen reads it with the values and sends it back with its save; a save whose version
 * no longer matches the stored one is refused with {@code SETTINGS_CHANGED} and writes nothing,
 * so two people saving the same card cannot silently overwrite each other.
 *
 * <p>Pure: no database, no clock. The version is optional on the wire, so a caller that sends
 * none keeps today's last-write-wins behaviour.
 */
public final class SettingsVersion {

    /** The refusal code of a save made on values that changed since they were read. */
    public static final String SETTINGS_CHANGED = "SETTINGS_CHANGED";
    /** The request key that carries the version. */
    public static final String FIELD = "version";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int LENGTH = 16;

    private SettingsVersion() {
    }

    /** The version of one JSON value; a missing value and JSON null have the same version. */
    public static String of(JsonNode node) {
        String canonical = canonical(node == null || node.isMissingNode() ? MAPPER.nullNode() : node);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * The version of the named keys of a stored settings object: an object holding just those
     * keys (a key that is not stored is left out, so it reads the same as before it was ever
     * written).
     */
    public static String of(JsonNode data, List<String> keys) {
        ObjectNode section = MAPPER.createObjectNode();
        if (data != null && data.isObject()) {
            for (String key : keys) {
                JsonNode value = data.get(key);
                if (value != null && !value.isNull()) {
                    section.set(key, value);
                }
            }
        }
        return of(section);
    }

    /**
     * Refuses a save whose {@code version} is not the current one. A body without a version (or
     * with JSON null) passes.
     *
     * @throws ConflictException {@code SETTINGS_CHANGED: ...} (409)
     */
    public static void check(JsonNode body, String current) {
        JsonNode sent = body == null ? null : body.get(FIELD);
        if (sent == null || sent.isNull()) {
            return;
        }
        if (!sent.isTextual() || !sent.asText().equals(current)) {
            throw new ConflictException(SETTINGS_CHANGED
                    + ": someone else saved these settings since you opened them; reload to see their values");
        }
    }

    /** Keys sorted at every level, arrays in their order, no whitespace. */
    static String canonical(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(sorted(node));
        } catch (Exception e) {
            throw new IllegalStateException("settings are not serialisable", e);
        }
    }

    private static JsonNode sorted(JsonNode node) {
        if (node.isObject()) {
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            ObjectNode out = MAPPER.createObjectNode();
            for (String name : names) {
                out.set(name, sorted(node.get(name)));
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = MAPPER.createArrayNode();
            node.forEach(item -> out.add(sorted(item)));
            return out;
        }
        return node;
    }
}
