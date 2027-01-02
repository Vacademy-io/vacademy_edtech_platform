package vacademy.io.admin_core_service.features.commerce.storefront.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.ConflictException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The optimistic version: canonical JSON, 16 hex characters, and the 409 on a stale save. */
class SettingsVersionTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode read(String json) throws Exception {
        return JSON.readTree(json);
    }

    @Test
    void keyOrderAndWhitespaceDoNotChangeTheVersion() throws Exception {
        String a = SettingsVersion.of(read("{\"cod\": {\"enabled\": true, \"maxOrderValue\": 5000}, \"holdMinutes\": 15}"));
        String b = SettingsVersion.of(read("{ \"holdMinutes\":15,\n  \"cod\":{\"maxOrderValue\":5000,\"enabled\":true} }"));
        assertEquals(a, b);
        assertEquals(16, a.length());
        assertTrue(a.matches("^[0-9a-f]{16}$"));
    }

    @Test
    void aChangedValueOrListOrderChangesTheVersion() throws Exception {
        String base = SettingsVersion.of(read("{\"holdMinutes\": 15, \"pins\": [\"110001\", \"110002\"]}"));
        assertNotEquals(base, SettingsVersion.of(read("{\"holdMinutes\": 16, \"pins\": [\"110001\", \"110002\"]}")));
        assertNotEquals(base, SettingsVersion.of(read("{\"holdMinutes\": 15, \"pins\": [\"110002\", \"110001\"]}")));
    }

    @Test
    void onlyTheNamedKeysCountAndAMissingKeyEqualsNull() throws Exception {
        List<String> keys = List.of("cod", "holdMinutes");
        String a = SettingsVersion.of(read("{\"cod\": {\"enabled\": false}, \"limits\": {\"x\": 1}}"), keys);
        String b = SettingsVersion.of(read("{\"cod\": {\"enabled\": false}, \"limits\": {\"x\": 2}, \"holdMinutes\": null}"), keys);
        assertEquals(a, b);
        assertEquals(SettingsVersion.of(JSON.createObjectNode(), keys), SettingsVersion.of(null, keys));
    }

    @Test
    void aStaleVersionIsRefusedAndNoVersionPasses() throws Exception {
        String current = SettingsVersion.of(read("{\"holdMinutes\": 15}"));
        assertDoesNotThrow(() -> SettingsVersion.check(read("{}"), current));
        assertDoesNotThrow(() -> SettingsVersion.check(read("{\"version\": null}"), current));
        assertDoesNotThrow(() -> SettingsVersion.check(read("{\"version\": \"" + current + "\"}"), current));
        ConflictException e = assertThrows(ConflictException.class,
                () -> SettingsVersion.check(read("{\"version\": \"0000000000000000\"}"), current));
        assertTrue(e.getMessage().startsWith(SettingsVersion.SETTINGS_CHANGED + ":"));
        assertThrows(ConflictException.class, () -> SettingsVersion.check(read("{\"version\": 12}"), current));
    }
}
