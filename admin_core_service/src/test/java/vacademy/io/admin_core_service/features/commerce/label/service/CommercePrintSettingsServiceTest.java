package vacademy.io.admin_core_service.features.commerce.label.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.institute.entity.Institute;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The print settings writer: version 409, one audit row per change, every other key kept. */
class CommercePrintSettingsServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STORED = """
            {"setting": {
               "COMMERCE_SETTING": {"key": "COMMERCE_SETTING", "name": "Commerce", "data": {
                  "holdMinutes": 20, "baseLocale": "hi", "limits": {"cashierDiscountPercent": 5.00},
                  "notifications": {"linkDays": 3},
                  "cod": {"enabled": false, "maxOrderValue": 4000.00, "blockedPincodes": ["190001"]}}},
               "NAMING_SETTING": {"key": "NAMING_SETTING", "data": {"x": 1}}}}
            """;

    private InstituteRepository instituteRepository;
    private InstituteSettingWriter settingWriter;
    private CommerceAuditService audit;
    private CommercePrintSettingsService service;
    private Institute institute;

    @BeforeEach
    void setUp() {
        instituteRepository = mock(InstituteRepository.class);
        settingWriter = mock(InstituteSettingWriter.class);
        audit = mock(CommerceAuditService.class);
        institute = new Institute();
        institute.setId("inst-1");
        institute.setSetting(STORED);
        when(instituteRepository.findByIdForUpdate("inst-1")).thenReturn(Optional.of(institute));
        when(instituteRepository.findById("inst-1")).thenReturn(Optional.of(institute));
        service = new CommercePrintSettingsService(instituteRepository, settingWriter, audit);
        // The setting writer stores what it is given, as the real one does.
        when(settingWriter.putSettingKey(eq(institute), eq("COMMERCE_SETTING"), any(), any())).thenAnswer(call -> {
            JsonNode root = JSON.readTree(institute.getSetting());
            ((ObjectNode) root.get("setting")).set("COMMERCE_SETTING", call.getArgument(2));
            institute.setSetting(JSON.writeValueAsString(root));
            return null;
        });
    }

    private JsonNode storedData() throws Exception {
        return JSON.readTree(institute.getSetting()).get("setting").get("COMMERCE_SETTING").get("data");
    }

    private Map<String, Object> put(String body) throws Exception {
        return service.update("inst-1", "staff-1", JSON.readTree(body));
    }

    @Test
    void aShopThatNeverSavedReadsTodaysLook() {
        Map<String, Object> answer = service.get("inst-1");
        assertEquals("STICKER_50X25", ((Map<?, ?>) answer.get("labels")).get("default_template"));
        assertEquals("both", ((Map<?, ?>) answer.get("labels")).get("default_language"));
        assertEquals(80, ((Map<?, ?>) answer.get("receipt")).get("width_mm"));
        assertEquals(false, answer.get("configured"));
        assertTrue(answer.get("version").toString().matches("^[0-9a-f]{16}$"));

        institute.setSetting("{not json");
        assertEquals(false, service.get("inst-1").get("configured"));
        when(instituteRepository.findById("inst-1")).thenReturn(Optional.empty());
        assertEquals(80, ((Map<?, ?>) service.get("inst-1").get("receipt")).get("width_mm"));
    }

    @Test
    void aSaveWritesOnlyPrintingAndKeepsEveryOtherKeyByteEqual() throws Exception {
        JsonNode before = storedData().deepCopy();
        String naming = JSON.readTree(institute.getSetting()).get("setting").get("NAMING_SETTING").toString();

        Map<String, Object> answer = put("""
                {"labels": {"default_template": "A4_65", "show_sku": false},
                 "receipt": {"footer": {"en": "Thank you", "hi": "धन्यवाद"}}}
                """);

        JsonNode data = storedData();
        for (String key : new String[]{"holdMinutes", "baseLocale", "limits", "notifications", "cod"}) {
            assertEquals(before.get(key).toString(), data.get(key).toString(), key);
        }
        assertEquals(naming, JSON.readTree(institute.getSetting()).get("setting").get("NAMING_SETTING").toString());
        JsonNode printing = data.get("printing");
        assertEquals("A4_65", printing.get("labels").get("defaultTemplate").asText());
        assertFalse(printing.get("labels").get("showSku").asBoolean());
        assertEquals("Thank you", printing.get("receipt").get("footer").get("en").asText());
        assertEquals(true, answer.get("configured"));
        assertEquals("A4_65", ((Map<?, ?>) answer.get("labels")).get("default_template"));
        // The answer's version is the one the next read gives.
        assertEquals(answer.get("version"), service.get("inst-1").get("version"));
    }

    @Test
    void theVersionOfTheReadIsAcceptedOnceAndAStaleOneIs409WritingNothing() throws Exception {
        String version = (String) service.get("inst-1").get("version");
        Map<String, Object> first = put("{\"version\": \"" + version + "\", \"labels\": {\"show_qr\": false}}");
        assertNotEquals(version, first.get("version"));
        String afterFirst = institute.getSetting();

        ConflictException e = assertThrows(ConflictException.class,
                () -> put("{\"version\": \"" + version + "\", \"labels\": {\"show_sku\": false}}"));
        assertTrue(e.getMessage().startsWith("SETTINGS_CHANGED"));
        assertEquals(afterFirst, institute.getSetting());
        verify(settingWriter, times(1)).putSettingKey(any(), anyString(), any(), any());
        verify(audit, times(1)).record(anyString(), anyString(), isNull(), anyString(), anyString(), anyString(),
                anyString(), anyString(), isNull());

        // Without a version (an older caller) the save goes through.
        put("{\"labels\": {\"show_sku\": false}}");
        assertFalse(storedData().get("printing").get("labels").get("showSku").asBoolean());
    }

    @Test
    void keysOutsidePrintingDoNotChangeTheVersion() throws Exception {
        String version = (String) service.get("inst-1").get("version");
        JsonNode root = JSON.readTree(institute.getSetting());
        ((ObjectNode) root.get("setting").get("COMMERCE_SETTING").get("data")).put("holdMinutes", 45);
        institute.setSetting(JSON.writeValueAsString(root));
        assertEquals(version, service.get("inst-1").get("version"));
        put("{\"version\": \"" + version + "\", \"receipt\": {\"show_logo\": true}}");
    }

    @Test
    void oneAuditRowWithBeforeAndAfter() throws Exception {
        put("{\"labels\": {\"default_language\": \"hi\"}}");
        ArgumentCaptor<String> old = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> now = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq("inst-1"), eq("staff-1"), isNull(), eq("PRINT_SETTINGS_CHANGED"),
                eq("COMMERCE_SETTING"), eq("COMMERCE_SETTING"), old.capture(), now.capture(), isNull());
        assertEquals("{}", old.getValue());
        assertEquals("hi", JSON.readTree(now.getValue()).get("labels").get("defaultLanguage").asText());

        put("{\"labels\": {\"default_language\": \"en\"}}");
        verify(audit, times(2)).record(anyString(), anyString(), isNull(), anyString(), anyString(), anyString(),
                old.capture(), now.capture(), isNull());
        assertEquals("hi", JSON.readTree(old.getValue()).get("labels").get("defaultLanguage").asText());
        assertEquals("en", JSON.readTree(now.getValue()).get("labels").get("defaultLanguage").asText());
    }

    @Test
    void aSaveThatChangesNothingWritesNothing() throws Exception {
        // The defaults sent to a shop that never saved: nothing is stored, printing stays as today.
        Map<String, Object> answer = put("""
                {"labels": {"default_template": "STICKER_50X25", "default_language": "both", "show_qr": true},
                 "receipt": {"width_mm": 80, "footer": {"hi": "", "en": null}, "show_logo": false}}
                """);
        assertEquals(false, answer.get("configured"));
        assertEquals(STORED, institute.getSetting());

        put("{\"receipt\": {\"footer\": {\"en\": \"Thank you\"}}}");
        put("{\"receipt\": {\"footer\": {\"en\": \" Thank you \"}}}");
        verify(settingWriter, times(1)).putSettingKey(any(), anyString(), any(), any());
        verify(audit, times(1)).record(anyString(), anyString(), isNull(), anyString(), anyString(), anyString(),
                anyString(), anyString(), isNull());
    }

    @Test
    void badValuesAre400AndNothingIsWritten() throws Exception {
        for (String body : new String[]{"{\"receipt\": {\"width_mm\": 58}}",
                "{\"receipt\": {\"footer\": {\"en\": \"" + "a".repeat(201) + "\"}}}",
                "{\"labels\": {\"show_mrp\": false}}", "[]"}) {
            assertThrows(InvalidRequestException.class, () -> put(body), body);
        }
        verify(settingWriter, never()).putSettingKey(any(), anyString(), any(), any());
        verify(audit, never()).record(anyString(), anyString(), any(), anyString(), anyString(), anyString(),
                any(), any(), any());
        assertEquals(STORED, institute.getSetting());
    }

    @Test
    void anInstituteWithoutTheSettingGetsANewEntry() throws Exception {
        institute.setSetting(null);
        org.mockito.Mockito.reset(settingWriter);
        put("{\"receipt\": {\"show_logo\": true}}");
        ArgumentCaptor<JsonNode> entry = ArgumentCaptor.forClass(JsonNode.class);
        verify(settingWriter).putSettingKey(eq(institute), eq("COMMERCE_SETTING"), entry.capture(), any());
        assertEquals("COMMERCE_SETTING", entry.getValue().get("key").asText());
        assertTrue(entry.getValue().get("data").get("printing").get("receipt").get("showLogo").asBoolean());
    }
}
