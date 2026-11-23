package vacademy.io.admin_core_service.features.commerce.storefront.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.order.cod.CommerceCodAvailability;
import vacademy.io.admin_core_service.features.commerce.storefront.model.StorefrontSettings;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.institute.entity.Institute;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

/**
 * The settings-screen keys of the checkout writer: version (409 on a stale save), delivery
 * promise, checkout hold, the COD switch read, and one audit row per changed section.
 */
class CommerceCheckoutSettingsServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STORED = """
            {"setting": {
               "COMMERCE_SETTING": {"key": "COMMERCE_SETTING", "name": "Commerce", "data": {
                  "holdMinutes": 20, "baseLocale": "hi", "limits": {"adjustmentQuantity": 20},
                  "notifications": {"linkDays": 3},
                  "cod": {"enabled": false, "maxOrderValue": 4000.00, "staffConfirmThreshold": 2500.00,
                          "blockedPincodes": ["190001"]}}},
               "NAMING_SETTING": {"key": "NAMING_SETTING", "data": {"x": 1}}}}
            """;

    private InstituteRepository instituteRepository;
    private InstituteSettingWriter settingWriter;
    private CommerceStorefrontSettings storefront;
    private CommerceAuditService audit;
    private CommerceCheckoutSettingsService service;
    private Institute institute;

    @BeforeEach
    void setUp() {
        instituteRepository = mock(InstituteRepository.class);
        settingWriter = mock(InstituteSettingWriter.class);
        storefront = mock(CommerceStorefrontSettings.class);
        audit = mock(CommerceAuditService.class);
        institute = new Institute();
        institute.setId("inst-1");
        institute.setSetting(STORED);
        when(instituteRepository.findByIdForUpdate("inst-1")).thenReturn(Optional.of(institute));
        when(instituteRepository.findById("inst-1")).thenReturn(Optional.of(institute));
        service = new CommerceCheckoutSettingsService(instituteRepository, settingWriter, storefront);
        service.setAuditService(audit);
        service.setCodAvailability(new CommerceCodAvailability(true));
        // The setting writer stores what it is given, as the real one does.
        when(settingWriter.putSettingKey(eq(institute), eq("COMMERCE_SETTING"), any(), any())).thenAnswer(call -> {
            JsonNode root = JSON.readTree(institute.getSetting());
            ((com.fasterxml.jackson.databind.node.ObjectNode) root.get("setting"))
                    .set("COMMERCE_SETTING", call.getArgument(2));
            institute.setSetting(JSON.writeValueAsString(root));
            return null;
        });
    }

    private JsonNode storedData() throws Exception {
        return JSON.readTree(institute.getSetting()).get("setting").get("COMMERCE_SETTING").get("data");
    }

    private Map<String, Object> get() throws Exception {
        when(storefront.read("inst-1")).thenReturn(StorefrontSettings.parse(storedData()));
        return service.get("inst-1");
    }

    private Map<String, Object> put(String body) throws Exception {
        return service.update("inst-1", "staff-1", JSON.readTree(body));
    }

    @Test
    void getAnswersVersionPromiseHoldAndTheCodSwitch() throws Exception {
        Map<String, Object> answer = get();
        assertEquals(20, answer.get("hold_minutes"));
        assertTrue(answer.get("version").toString().matches("^[0-9a-f]{16}$"));
        assertEquals(true, ((Map<?, ?>) answer.get("cod")).get("platform_enabled"));
        Map<?, ?> promise = (Map<?, ?>) answer.get("dispatch_promise");
        assertNull(promise.get("hi"));
        assertNull(promise.get("en"));

        service.setCodAvailability(CommerceCodAvailability.off());
        assertEquals(false, ((Map<?, ?>) get().get("cod")).get("platform_enabled"));
    }

    @Test
    void theVersionOfTheGetIsAcceptedAndThePutAnswerCarriesTheNextOne() throws Exception {
        String version = (String) get().get("version");
        Map<String, Object> answer = put("{\"version\": \"" + version + "\", \"hold_minutes\": 30}");
        assertEquals(30, answer.get("hold_minutes"));
        assertNotEquals(version, answer.get("version"));
        // The answer's version is the one a later read gives, so the next save is accepted.
        assertEquals(answer.get("version"), get().get("version"));
        put("{\"version\": \"" + answer.get("version") + "\", \"cod\": {\"max_order_value\": 4500}}");
        assertEquals(4500, storedData().get("cod").get("maxOrderValue").asInt());
    }

    @Test
    void aStaleVersionIs409AndWritesNothing() throws Exception {
        String version = (String) get().get("version");
        put("{\"hold_minutes\": 25}");
        String before = institute.getSetting();

        ConflictException e = assertThrows(ConflictException.class,
                () -> put("{\"version\": \"" + version + "\", \"hold_minutes\": 40}"));
        assertTrue(e.getMessage().startsWith("SETTINGS_CHANGED"));
        assertEquals(before, institute.getSetting());
        verify(settingWriter, times(1)).putSettingKey(any(), anyString(), any(), any());
    }

    @Test
    void keysOutsideTheCardDoNotChangeTheVersion() throws Exception {
        String version = (String) get().get("version");
        JsonNode root = JSON.readTree(institute.getSetting());
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.get("setting").get("COMMERCE_SETTING").get("data"))
                .put("lowStockThreshold", 9);
        institute.setSetting(JSON.writeValueAsString(root));
        assertEquals(version, get().get("version"));
    }

    @Test
    void dispatchPromiseIsStoredTrimmedClearedByNullAndCappedAt120() throws Exception {
        Map<String, Object> answer = put("{\"dispatch_promise\": {\"hi\": \"  2 दिन में भेजा जाता है \", \"en\": \"Ships in 2 days\"}}");
        assertEquals("2 दिन में भेजा जाता है", storedData().get("dispatchPromise").get("hi").asText());
        assertEquals("Ships in 2 days", ((Map<?, ?>) answer.get("dispatch_promise")).get("en"));

        put("{\"dispatch_promise\": {\"hi\": \"\", \"en\": \"Ships today\"}}");
        assertFalse(storedData().get("dispatchPromise").has("hi"));

        put("{\"dispatch_promise\": null}");
        assertFalse(storedData().has("dispatchPromise"));

        String ok = "x".repeat(120);
        put("{\"dispatch_promise\": {\"en\": \"" + ok + "\"}}");
        assertEquals(ok, storedData().get("dispatchPromise").get("en").asText());
        String before = institute.getSetting();
        for (String body : new String[] {
                "{\"dispatch_promise\": {\"en\": \"" + "x".repeat(121) + "\"}}",
                "{\"dispatch_promise\": {\"fr\": \"x\"}}",
                "{\"dispatch_promise\": {\"en\": 5}}",
                "{\"dispatch_promise\": \"Ships today\"}"}) {
            assertThrows(InvalidRequestException.class, () -> put(body), body);
        }
        assertEquals(before, institute.getSetting());
    }

    @Test
    void holdMinutesIsAWholeNumberFrom5To60() throws Exception {
        put("{\"hold_minutes\": 5}");
        assertEquals(5, storedData().get("holdMinutes").asInt());
        put("{\"hold_minutes\": 60}");
        assertEquals(60, storedData().get("holdMinutes").asInt());
        for (String body : new String[] {"{\"hold_minutes\": 4}", "{\"hold_minutes\": 61}",
                "{\"hold_minutes\": 15.5}", "{\"hold_minutes\": \"15\"}", "{\"hold_minutes\": null}"}) {
            assertThrows(InvalidRequestException.class, () -> put(body), body);
        }
        assertEquals(60, storedData().get("holdMinutes").asInt());
    }

    @Test
    void aBrokenStoredHoldReadsAsTheDefault() throws Exception {
        assertEquals(15, CommerceCheckoutSettingsService.holdMinutes(JSON.readTree("{\"holdMinutes\": \"soon\"}")));
        assertEquals(15, CommerceCheckoutSettingsService.holdMinutes(JSON.readTree("{\"holdMinutes\": 0}")));
        assertEquals(15, CommerceCheckoutSettingsService.holdMinutes(JSON.readTree("{\"holdMinutes\": 1441}")));
        assertEquals(15, CommerceCheckoutSettingsService.holdMinutes(JSON.readTree("{}")));
        assertEquals(90, CommerceCheckoutSettingsService.holdMinutes(JSON.readTree("{\"holdMinutes\": 90}")));
    }

    @Test
    void oneAuditRowPerChangedSectionWithBeforeAndAfter() throws Exception {
        put("""
                {"cod": {"enabled": true}, "orders": {"refund_shipping_on_rto": false},
                 "returns": {"window_days": 10}, "hold_minutes": 30}
                """);

        ArgumentCaptor<String> kind = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> was = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> now = ArgumentCaptor.forClass(String.class);
        verify(audit, times(4)).record(eq("inst-1"), eq("staff-1"), isNull(), kind.capture(),
                eq("COMMERCE_SETTING"), eq("COMMERCE_SETTING"), was.capture(), now.capture(), isNull());
        assertEquals(List.of("CHECKOUT_SETTINGS_CHANGED", "COD_SETTINGS_CHANGED", "ORDER_DESK_SETTINGS_CHANGED",
                "RETURN_POLICY_CHANGED"), kind.getAllValues());
        JsonNode codBefore = JSON.readTree(was.getAllValues().get(1));
        JsonNode codAfter = JSON.readTree(now.getAllValues().get(1));
        assertFalse(codBefore.get("cod").get("enabled").asBoolean());
        assertTrue(codAfter.get("cod").get("enabled").asBoolean());
        assertEquals(20, JSON.readTree(was.getAllValues().get(0)).get("holdMinutes").asInt());
        assertEquals(30, JSON.readTree(now.getAllValues().get(0)).get("holdMinutes").asInt());
        assertFalse(JSON.readTree(was.getAllValues().get(3)).has("returns"), "no return policy was stored");
        assertEquals(10, JSON.readTree(now.getAllValues().get(3)).get("returns").get("windowDays").asInt());
    }

    @Test
    void onlyTheChangedSectionIsAudited() throws Exception {
        put("{\"cod\": {\"blocked_pincodes\": [\"190001\", \"110001\"]}}");
        verify(audit, times(1)).record(any(), any(), any(), eq("COD_SETTINGS_CHANGED"), any(), any(), any(), any(),
                any());
        verify(audit, times(1)).record(any(), any(), any(), anyString(), any(), any(), any(), any(), any());
    }

    @Test
    void aSaveThatChangesNothingWritesNoRowAndNoSetting() throws Exception {
        // The same values as stored (4000.00 is stored and read back as 4000.0).
        put("{\"cod\": {\"enabled\": false, \"max_order_value\": 4000.00, \"staff_confirm_threshold\": 2500.00,"
                + " \"blocked_pincodes\": [\"190001\"]}, \"hold_minutes\": 20}");
        verify(settingWriter, never()).putSettingKey(any(), anyString(), any(), any());
        verify(audit, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void everyOtherKeyOfTheSettingIsKept() throws Exception {
        put("{\"hold_minutes\": 30, \"dispatch_promise\": {\"en\": \"Ships in 2 days\"}}");
        JsonNode data = storedData();
        assertEquals("hi", data.get("baseLocale").asText());
        assertEquals(20, data.get("limits").get("adjustmentQuantity").asInt());
        assertEquals(3, data.get("notifications").get("linkDays").asInt());
        assertEquals("190001", data.get("cod").get("blockedPincodes").get(0).asText());
        assertEquals(1, JSON.readTree(institute.getSetting()).get("setting").get("NAMING_SETTING").get("data")
                .get("x").asInt());
    }

    @Test
    void codLimitsAreUnchanged() throws Exception {
        for (String body : new String[] {"{\"cod\": {\"max_order_value\": 5000.01}}",
                "{\"cod\": {\"max_order_value\": 3000, \"staff_confirm_threshold\": 3500}}"}) {
            assertThrows(InvalidRequestException.class, () -> put(body), body);
        }
        List<String> pins = new java.util.ArrayList<>();
        for (int i = 0; i < 501; i++) {
            pins.add(String.valueOf(110000 + i));
        }
        String tooMany = "{\"cod\": {\"blocked_pincodes\": " + JSON.writeValueAsString(pins) + "}}";
        assertThrows(InvalidRequestException.class, () -> put(tooMany));
        verify(settingWriter, never()).putSettingKey(any(), anyString(), any(), any());
    }

    /** A misspelt top-level key is refused (400) instead of being a silent no-op; nothing is written. */
    @Test
    void anUnknownTopLevelKeyIsRefusedAndWritesNothing() throws Exception {
        String before = institute.getSetting();
        InvalidRequestException e = assertThrows(InvalidRequestException.class,
                () -> put("{\"return\": {\"window_days\": 10}}"));
        assertTrue(e.getMessage().contains("unknown field return"), e.getMessage());
        assertEquals(before, institute.getSetting());
        verify(settingWriter, times(0)).putSettingKey(any(), anyString(), any(), any());
    }
}
