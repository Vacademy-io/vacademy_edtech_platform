package vacademy.io.admin_core_service.features.institute.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PublicSettingRedactorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void blanksProviderCredentialsButKeepsConfiguration() throws Exception {
        String raw = """
                {"institute_id":"i1","setting":{
                  "EMAIL_SETTING":{"key":"EMAIL_SETTING","data":{"UTILITY_EMAIL":{"host":"smtp.x","username":"u","password":"p@ss"}}},
                  "WHATSAPP_SETTING":{"data":{"UTILITY_WHATSAPP":{"wati":{"apiKey":"k-123","api_url":"https://w"}}}},
                  "LMS_SETTING":{"data":{"moodle":{"wstoken":"t1","refresh_token":"r1","client_secret":"s1","applicationPassword":"a1"}}},
                  "STUDENT_DISPLAY_SETTINGS":{"data":{"signup":{"passwordStrategy":"AUTO","passwordDelivery":"EMAIL"},"allowViewPassword":true}},
                  "NAMING_SETTING":{"data":[{"key":"Course","customValue":"Program"}]}
                }}""";

        JsonNode out = mapper.readTree(PublicSettingRedactor.redact(raw));
        JsonNode s = out.get("setting");

        assertEquals("", s.at("/EMAIL_SETTING/data/UTILITY_EMAIL/password").asText());
        assertEquals("smtp.x", s.at("/EMAIL_SETTING/data/UTILITY_EMAIL/host").asText());
        assertEquals("u", s.at("/EMAIL_SETTING/data/UTILITY_EMAIL/username").asText());
        assertEquals("", s.at("/WHATSAPP_SETTING/data/UTILITY_WHATSAPP/wati/apiKey").asText());
        assertEquals("https://w", s.at("/WHATSAPP_SETTING/data/UTILITY_WHATSAPP/wati/api_url").asText());
        assertEquals("", s.at("/LMS_SETTING/data/moodle/wstoken").asText());
        assertEquals("", s.at("/LMS_SETTING/data/moodle/refresh_token").asText());
        assertEquals("", s.at("/LMS_SETTING/data/moodle/client_secret").asText());
        assertEquals("", s.at("/LMS_SETTING/data/moodle/applicationPassword").asText());

        assertEquals("AUTO", s.at("/STUDENT_DISPLAY_SETTINGS/data/signup/passwordStrategy").asText());
        assertEquals("EMAIL", s.at("/STUDENT_DISPLAY_SETTINGS/data/signup/passwordDelivery").asText());
        assertTrue(s.at("/STUDENT_DISPLAY_SETTINGS/data/allowViewPassword").asBoolean());
        assertEquals("Program", s.at("/NAMING_SETTING/data/0/customValue").asText());
        assertEquals("i1", out.get("institute_id").asText());
    }

    @Test
    void blankInputPassesThroughAndGarbageNeverLeaksRaw() {
        assertNull(PublicSettingRedactor.redact(null));
        assertEquals("", PublicSettingRedactor.redact(""));
        assertNull(PublicSettingRedactor.redact("{not json \"password\":\"x\""));
    }

    @Test
    void publicOutputDropsTheWhatsAppAlertRecipients() throws Exception {
        String json = "{\"setting\":{\"WHATSAPP_ACCOUNT_ALERT_SETTING\":{\"data\":{\"recipient_emails\":"
                + "[\"a@x.io\"]}},\"NAMING_SETTING\":{\"data\":{\"x\":1}}},"
                + "\"WHATSAPP_ACCOUNT_ALERT_SETTING\":{\"data\":{}}}";

        JsonNode out = new ObjectMapper().readTree(PublicSettingRedactor.redactForPublic(json));

        assertFalse(out.has("WHATSAPP_ACCOUNT_ALERT_SETTING"));
        assertFalse(out.path("setting").has("WHATSAPP_ACCOUNT_ALERT_SETTING"));
        assertEquals(1, out.path("setting").path("NAMING_SETTING").path("data").path("x").asInt());
        // The settings-history view keeps the key: it only blanks credentials.
        assertTrue(PublicSettingRedactor.redact(json).contains("WHATSAPP_ACCOUNT_ALERT_SETTING"));
        assertNull(PublicSettingRedactor.redactForPublic(null));
    }

    @Test
    void aLiveKeyIsBlankedUnderAnyFieldName() throws Exception {
        String key = "vac_live_" + "0".repeat(32);
        String json = "{\"setting\":{\"X\":{\"key\":\"X\",\"data\":{\"keys\":[{\"name\":\"default\",\"key\":\"" + key
                + "\"}],\"list\":[\"" + key + "\",\"kept\"]}}}}";

        JsonNode x = mapper.readTree(PublicSettingRedactor.redact(json)).at("/setting/X");

        assertEquals("X", x.get("key").asText());
        assertEquals("", x.at("/data/keys/0/key").asText());
        assertEquals("default", x.at("/data/keys/0/name").asText());
        assertEquals("", x.at("/data/list/0").asText());
        assertEquals("kept", x.at("/data/list/1").asText());
        assertEquals("", PublicSettingRedactor.redactValue(java.util.Map.of("key", key)).get("key").asText());
    }

    @Test
    void eachReaderGetsItsOwnCopy() throws Exception {
        String json = """
                {"EMAIL_SETTING":{"data":{}},"setting":{
                  "EMAIL_SETTING":{"data":{"UTILITY_EMAIL":{"password":"p"}}},
                  "VIDEO_API_KEYS":{"data":{"keys":[]}},
                  "LEAD_SETTING":{"data":{"a":1}},
                  "CUSTOM_ROLE_DISPLAY_SETTINGS_r1":{"data":{"a":1}},
                  "INVOICE_SETTING":{"data":{"addTaxAtCheckout":true}},
                  "STUDENT_DISPLAY_SETTINGS":{"data":{"a":1}}
                }}""";

        JsonNode open = mapper.readTree(PublicSettingRedactor.redactForPublic(json));
        JsonNode member = mapper.readTree(PublicSettingRedactor.redactForMembers(json));

        assertEquals(java.util.List.of("INVOICE_SETTING", "STUDENT_DISPLAY_SETTINGS"), names(open.get("setting")));
        assertEquals(java.util.List.of("LEAD_SETTING", "CUSTOM_ROLE_DISPLAY_SETTINGS_r1", "INVOICE_SETTING",
                "STUDENT_DISPLAY_SETTINGS"), names(member.get("setting")));
        assertFalse(open.has("EMAIL_SETTING"));
        assertFalse(member.has("EMAIL_SETTING"));
        assertNull(PublicSettingRedactor.redactForMembers("{not json"));
        assertNull(PublicSettingRedactor.redactForPublic("{not json"));
    }

    private static java.util.List<String> names(JsonNode node) {
        java.util.List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
