package vacademy.io.admin_core_service.features.commerce.order.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.capabilities.service.CapabilityResolver;
import vacademy.io.admin_core_service.features.commerce.order.cod.CommerceCodAvailability;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosSettingsService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffLocationRepository;
import vacademy.io.admin_core_service.features.institute.entity.InstitutePaymentGatewayMapping;
import vacademy.io.admin_core_service.features.institute.repository.InstitutePaymentGatewayMappingRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The payment setup read: gateway NOT_SET / INACTIVE / ACTIVE with the LIVE/TEST hint, and the
 * serialised answer carrying no value of the mapping's stored fields except the last four
 * characters of the public key id. The real mapping service reads the fixture, so the
 * open-details path the answer uses is the one production uses.
 */
class CommercePaymentSetupServiceTest {

    private static final String INST = "inst-1";
    private static final String KEY_ID = "rzp_live_PUBLICID00Q7x2";
    private static final String KEY_SECRET = "KEYSECRET-unique-4f1d9c";
    private static final String WEBHOOK_SECRET = "WEBHOOKSECRET-unique-8a2b7e";
    private static final String MERCHANT = "MERCHANTNOTE-unique-33aa01";

    private final CapabilityResolver capabilities = mock(CapabilityResolver.class);
    private final InstitutePaymentGatewayMappingRepository mappings =
            mock(InstitutePaymentGatewayMappingRepository.class);
    private final InstituteSettingService instituteSettings = mock(InstituteSettingService.class);
    private final PosSettingsService posSettings = mock(PosSettingsService.class);
    private final List<InstitutePaymentGatewayMapping> rows = new ArrayList<>();
    private CommercePaymentSetupService service;

    @BeforeEach
    void setUp() {
        service = new CommercePaymentSetupService(
                new CommerceAccessGuard(capabilities, mock(CommerceStaffLocationRepository.class)), mappings,
                instituteSettings, new CommerceCodAvailability(true), posSettings);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INST);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        lenient().when(capabilities.isFeatureGranted(INST, "commerce.orders")).thenReturn(true);
        // The projection as the database answers it: vendor, status and apiKey (else keyId) cut out of the JSON.
        lenient().when(mappings.findStatusRows(eq(INST), anyList())).thenAnswer(call -> {
            List<String> statuses = call.getArgument(1);
            return rows.stream().filter(r -> statuses.contains(r.getStatus())).map(CommercePaymentSetupServiceTest::statusRow)
                    .toList();
        });
        lenient().when(mappings.findAllByInstituteIdAndStatusIn(eq(INST), anyList())).thenAnswer(call -> rows);
        lenient().when(mappings.findByInstituteIdAndVendorAndStatusIn(eq(INST), eq("RAZORPAY"), anyList()))
                .thenAnswer(call -> {
                    List<String> statuses = call.getArgument(2);
                    return rows.stream().filter(r -> statuses.contains(r.getStatus())).findFirst();
                });
        lenient().when(posSettings.tenders(INST)).thenReturn(new PosSettingsService.Tenders(
                Set.of(vacademy.io.admin_core_service.features.commerce.order.enums.TenderMode.CASH), true));
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    static CustomUserDetails admin() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("admin-1");
        dto.setUsername("admin-1");
        dto.setAuthorities(List.of("ADMIN"));
        return new CustomUserDetails(dto);
    }

    private static String cut(String data, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(data == null ? "" : data);
        return m.find() ? m.group(1) : null;
    }

    private static InstitutePaymentGatewayMappingRepository.GatewayStatusRow statusRow(
            InstitutePaymentGatewayMapping row) {
        String apiKey = cut(row.getPaymentGatewaySpecificData(), "apiKey");
        String keyId = apiKey != null ? apiKey : cut(row.getPaymentGatewaySpecificData(), "keyId");
        return new InstitutePaymentGatewayMappingRepository.GatewayStatusRow() {
            @Override
            public String getVendor() {
                return row.getVendor();
            }

            @Override
            public String getStatus() {
                return row.getStatus();
            }

            @Override
            public String getPublicKeyId() {
                return keyId;
            }
        };
    }

    /** The read never loads a whole mapping row (with its credential JSON): only the status projection. */
    @Test
    void theReadUsesTheStatusProjectionAndNeverLoadsTheCredentialRow() {
        mapping("ACTIVE", KEY_ID);
        assertEquals("…Q7x2", service.get(admin(), INST).online().keyHint());
        org.mockito.Mockito.verify(mappings).findStatusRows(eq(INST), anyList());
        org.mockito.Mockito.verify(mappings, org.mockito.Mockito.never()).findAllByInstituteIdAndStatusIn(any(),
                any());
        org.mockito.Mockito.verify(mappings, org.mockito.Mockito.never()).findByInstituteIdAndVendorAndStatusIn(any(),
                any(), any());
    }

    private void mapping(String status, String keyId) {
        InstitutePaymentGatewayMapping row = new InstitutePaymentGatewayMapping();
        row.setId("map-1");
        row.setInstituteId(INST);
        row.setVendor("RAZORPAY");
        row.setStatus(status);
        row.setPaymentGatewaySpecificData("{\"apiKey\":\"" + keyId + "\",\"keySecret\":\"" + KEY_SECRET
                + "\",\"webhookSecret\":\"" + WEBHOOK_SECRET + "\",\"merchantNote\":\"" + MERCHANT + "\"}");
        rows.add(row);
    }

    @Test
    void noMappingIsNotSet() {
        CommercePaymentSetupService.PaymentSetup setup = service.get(admin(), INST);
        assertEquals(CommercePaymentSetupService.GatewayStatus.NOT_SET, setup.online().status());
        assertEquals("RAZORPAY", setup.online().vendor());
        assertNull(setup.online().keyHint());
        assertEquals(CommercePaymentSetupService.KeyMode.UNKNOWN, setup.online().mode());
    }

    @Test
    void aSwitchedOffMappingIsInactiveWithNoHint() {
        mapping("INACTIVE", KEY_ID);
        CommercePaymentSetupService.PaymentSetup setup = service.get(admin(), INST);
        assertEquals(CommercePaymentSetupService.GatewayStatus.INACTIVE, setup.online().status());
        assertNull(setup.online().keyHint());
    }

    @Test
    void anotherVendorsMappingDoesNotCount() {
        mapping("ACTIVE", KEY_ID);
        rows.get(0).setVendor("OTHER_GATEWAY");
        assertEquals(CommercePaymentSetupService.GatewayStatus.NOT_SET, service.get(admin(), INST).online().status());
    }

    @Test
    void anActiveLiveMappingShowsTheLastFourOfThePublicKeyOnly() throws Exception {
        mapping("ACTIVE", KEY_ID);
        CommercePaymentSetupService.PaymentSetup setup = service.get(admin(), INST);
        assertEquals(CommercePaymentSetupService.GatewayStatus.ACTIVE, setup.online().status());
        assertEquals("…Q7x2", setup.online().keyHint());
        assertEquals(CommercePaymentSetupService.KeyMode.LIVE, setup.online().mode());

        String body = new ObjectMapper().writeValueAsString(setup);
        for (String stored : List.of(KEY_SECRET, WEBHOOK_SECRET, MERCHANT, KEY_ID, "rzp_live_")) {
            assertFalse(body.contains(stored), "the answer carries a stored value: " + stored);
        }
        // No field of the answer is named after a credential.
        for (String name : List.of("secret", "webhook", "api_key", "apiKey", "key_id", "keyId", "password")) {
            assertFalse(body.toLowerCase().contains(name.toLowerCase()), "field name " + name + " in " + body);
        }
        assertTrue(body.contains("\"key_hint\":\"…Q7x2\""), body);
    }

    @Test
    void aTestKeyIsTestAndAnOddKeyIsUnknown() {
        mapping("ACTIVE", "rzp_test_ABCDEFGH1234");
        CommercePaymentSetupService.PaymentSetup setup = service.get(admin(), INST);
        assertEquals(CommercePaymentSetupService.KeyMode.TEST, setup.online().mode());
        assertEquals("…1234", setup.online().keyHint());

        assertEquals(CommercePaymentSetupService.KeyMode.UNKNOWN, CommercePaymentSetupService.mode("pk_other_1"));
        assertNull(CommercePaymentSetupService.keyHint("short"), "a key too short to hint at gets none");
        assertNull(CommercePaymentSetupService.keyHint(null));
    }

    @Test
    void anActiveMappingWithUnreadableDataIsStillActiveWithoutAHint() {
        mapping("ACTIVE", KEY_ID);
        rows.get(0).setPaymentGatewaySpecificData("not json " + KEY_SECRET);
        CommercePaymentSetupService.PaymentSetup setup = service.get(admin(), INST);
        assertEquals(CommercePaymentSetupService.GatewayStatus.ACTIVE, setup.online().status());
        assertNull(setup.online().keyHint());
        assertEquals(CommercePaymentSetupService.KeyMode.UNKNOWN, setup.online().mode());
    }

    @Test
    void codSummaryTenderListAndAccountsFlag() {
        when(instituteSettings.getSettingByInstituteIdAndKey(INST, "COMMERCE_SETTING")).thenReturn(Map.of(
                "cod", Map.of("enabled", true, "maxOrderValue", 4000, "staffConfirmThreshold", 2500)));
        when(capabilities.isFeatureGranted(INST, "commerce.accounts")).thenReturn(true);
        CommercePaymentSetupService.PaymentSetup setup = service.get(admin(), INST);
        assertTrue(setup.cod().enabled());
        assertTrue(setup.cod().platformEnabled());
        assertEquals(0, setup.cod().maxOrderValue().compareTo(new java.math.BigDecimal("4000")));
        assertEquals(0, setup.cod().staffConfirmThreshold().compareTo(new java.math.BigDecimal("2500")));
        assertEquals(List.of("CASH", "UPI", "CARD", "BANK_TRANSFER", "CHEQUE"), setup.pos().tendersAll());
        assertEquals(List.of("CASH"), setup.pos().tendersOn());
        assertTrue(setup.pos().tendersConfigured());
        assertTrue(setup.accountsOn());
    }

    @Test
    void unreadableCodSettingsShowCodOff() {
        when(instituteSettings.getSettingByInstituteIdAndKey(any(), any())).thenThrow(new IllegalStateException("x"));
        CommercePaymentSetupService.PaymentSetup setup = service.get(admin(), INST);
        assertFalse(setup.cod().enabled());
        assertFalse(setup.accountsOn());
        assertEquals(Optional.empty(), Optional.ofNullable(setup.online().keyHint()));
    }
}
