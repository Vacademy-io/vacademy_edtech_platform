package vacademy.io.admin_core_service.features.commerce.pos.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.order.enums.TenderMode;
import vacademy.io.admin_core_service.features.commerce.pos.dto.PosDtos;
import vacademy.io.admin_core_service.features.commerce.storefront.service.SettingsVersion;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The counter's payment modes in {@code COMMERCE_SETTING.pos.tenders}: CASH always on, only the
 * five counter modes, a broken stored value reads as all five, one audit row per changed part,
 * none when nothing changed, a stale version refused, and the limits untouched by a tender save.
 */
class PosSettingsServiceTest {

    private static final String INST = "inst-1";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InstituteSettingService instituteSettings = mock(InstituteSettingService.class);
    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final InstituteSettingWriter writer = mock(InstituteSettingWriter.class);
    private final CommerceAuditService audit = mock(CommerceAuditService.class);
    private final PosAccess access = mock(PosAccess.class);
    private final Institute institute = new Institute();
    private PosSettingsService service;

    @BeforeEach
    void setUp() {
        service = new PosSettingsService(instituteSettings, institutes, writer, audit, access);
        institute.setId(INST);
        when(institutes.findByIdForUpdate(INST)).thenReturn(Optional.of(institute));
    }

    private static CustomUserDetails admin() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("admin-1");
        dto.setUsername("admin-1");
        dto.setAuthorities(List.of("ADMIN"));
        return new CustomUserDetails(dto);
    }

    /** Stores {@code data} as the institute's COMMERCE_SETTING (for the writer and the reader). */
    private void stored(String dataJson) throws Exception {
        JsonNode data = MAPPER.readTree(dataJson);
        institute.setSetting("{\"setting\":{\"COMMERCE_SETTING\":{\"key\":\"COMMERCE_SETTING\",\"name\":\"Commerce "
                + "Settings\",\"data\":" + dataJson + "}}}");
        when(instituteSettings.getSettingByInstituteIdAndKey(INST, "COMMERCE_SETTING"))
                .thenReturn(MAPPER.convertValue(data, Object.class));
    }

    private static PosDtos.SettingsRequest tenders(String... modes) {
        return new PosDtos.SettingsRequest(null, null, null, List.of(modes), null);
    }

    private ObjectNode savedData() {
        ArgumentCaptor<ObjectNode> entry = ArgumentCaptor.forClass(ObjectNode.class);
        verify(writer).putSettingKey(eq(institute), eq("COMMERCE_SETTING"), entry.capture(), any());
        return (ObjectNode) entry.getValue().get("data");
    }

    @Test
    void cashMissingOrAnUnknownModeIsRefusedAndNothingIsWritten() throws Exception {
        stored("{}");
        InvalidRequestException noCash = assertThrows(InvalidRequestException.class,
                () -> service.update(admin(), INST, tenders("UPI", "CARD")));
        assertTrue(noCash.getMessage().startsWith("VALIDATION: CASH stays on"), noCash.getMessage());
        for (String bad : List.of("GATEWAY", "COD", "CREDIT_NOTE", "WALLET", "")) {
            InvalidRequestException e = assertThrows(InvalidRequestException.class,
                    () -> service.update(admin(), INST, tenders("CASH", bad)));
            assertTrue(e.getMessage().startsWith("VALIDATION: tenders"), bad + " → " + e.getMessage());
        }
        assertThrows(InvalidRequestException.class, () -> service.update(admin(), INST,
                new PosDtos.SettingsRequest(null, null, null, null, null)), "nothing to save");
        verify(writer, never()).putSettingKey(any(), anyString(), any(), any());
        verify(audit, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aTenderSaveStoresTheListAuditsItAndLeavesTheLimitsAlone() throws Exception {
        String limits = "{\"cashierDiscountPercent\":7.5,\"cashRefundLimit\":500,\"cashVarianceLimit\":0,"
                + "\"lowStockThreshold\":4}";
        stored("{\"limits\":" + limits + ",\"cod\":{\"enabled\":true}}");

        PosDtos.SettingsView view = service.update(admin(), INST, tenders("UPI", "CASH", "UPI"));

        ObjectNode data = savedData();
        assertEquals(MAPPER.readTree("[\"CASH\",\"UPI\"]"), data.path("pos").path("tenders"), "merged, fixed order");
        assertEquals(MAPPER.readTree(limits), data.get("limits"), "limits byte-equal");
        assertEquals(MAPPER.readTree("{\"enabled\":true}"), data.get("cod"), "other keys untouched");
        assertEquals(List.of("CASH", "UPI"), view.tenders());
        assertTrue(view.tendersConfigured());
        assertEquals(SettingsVersion.of(data, List.of("limits", "pos")), view.version());
        ArgumentCaptor<String> before = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq(INST), eq("admin-1"), isNull(), eq("POS_TENDERS_CHANGED"), eq("INSTITUTE"),
                eq(INST), before.capture(), after.capture(), isNull());
        assertTrue(before.getValue().contains("\"BANK_TRANSFER\""), before.getValue());
        assertEquals(MAPPER.readTree("{\"tenders\":[\"CASH\",\"UPI\"],\"configured\":true}"),
                MAPPER.readTree(after.getValue()));
        verify(audit, never()).record(any(), any(), any(), eq("POS_LIMITS_CHANGED"), any(), any(), any(), any(),
                any());
    }

    @Test
    void aSaveThatChangesNothingWritesNothing() throws Exception {
        stored("{\"pos\":{\"tenders\":[\"CASH\",\"UPI\"]}}");
        PosDtos.SettingsView view = service.update(admin(), INST, tenders("CASH", "UPI"));
        assertEquals(List.of("CASH", "UPI"), view.tenders());
        verify(writer, never()).putSettingKey(any(), anyString(), any(), any());
        verify(audit, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aStaleVersionIsRefusedAndTheCurrentOnePasses() throws Exception {
        stored("{\"pos\":{\"tenders\":[\"CASH\",\"UPI\"]}}");
        String current = service.get(admin(), INST).version();
        ConflictException stale = assertThrows(ConflictException.class, () -> service.update(admin(), INST,
                new PosDtos.SettingsRequest(null, null, null, List.of("CASH"), "0000000000000000")));
        assertTrue(stale.getMessage().startsWith("SETTINGS_CHANGED"), stale.getMessage());
        verify(writer, never()).putSettingKey(any(), anyString(), any(), any());

        PosDtos.SettingsView saved = service.update(admin(), INST,
                new PosDtos.SettingsRequest(null, null, null, List.of("CASH"), current));
        assertEquals(List.of("CASH"), saved.tenders());
        assertFalse(current.equals(saved.version()), "the version moves with the value");
    }

    @Test
    void theLimitsStillSaveAloneAndGoTogether() throws Exception {
        stored("{\"pos\":{\"tenders\":[\"CASH\"]}}");
        PosDtos.SettingsView view = service.update(admin(), INST, new PosDtos.SettingsRequest(new BigDecimal("10"),
                new BigDecimal("100"), new BigDecimal("0"), null, null));
        ObjectNode data = savedData();
        assertEquals(MAPPER.readTree("{\"tenders\":[\"CASH\"]}"), data.get("pos"), "tenders untouched");
        assertEquals(List.of("CASH"), view.tenders());
        verify(audit).record(eq(INST), eq("admin-1"), isNull(), eq("POS_LIMITS_CHANGED"), eq("INSTITUTE"), eq(INST),
                anyString(), anyString(), isNull());
        verify(audit, never()).record(any(), any(), any(), eq("POS_TENDERS_CHANGED"), any(), any(), any(), any(),
                any());
        // A part of the limits alone is refused, as before.
        assertThrows(InvalidRequestException.class, () -> service.update(admin(), INST,
                new PosDtos.SettingsRequest(new BigDecimal("10"), null, null, null, null)));
    }

    @Test
    void aBrokenStoredValueReadsAsAllFiveAndAListWithoutCashGetsCash() throws Exception {
        EnumSet<TenderMode> all = EnumSet.copyOf(TenderMode.STAFF_RECEIVED);
        for (String broken : List.of("{}", "{\"pos\":\"x\"}", "{\"pos\":{\"tenders\":\"CASH\"}}",
                "{\"pos\":{\"tenders\":[]}}", "{\"pos\":{\"tenders\":[\"CASH\",\"BOGUS\"]}}",
                "{\"pos\":{\"tenders\":[1]}}", "{\"pos\":{\"tenders\":[\"CASH\",\"GATEWAY\"]}}")) {
            PosSettingsService.Tenders read = PosSettingsService.parseTenders(MAPPER.readTree(broken).get("pos"));
            assertEquals(all, read.on(), broken);
            assertFalse(read.configured(), broken);
        }
        PosSettingsService.Tenders upiOnly = PosSettingsService.parseTenders(
                MAPPER.readTree("{\"tenders\":[\"upi\"]}"));
        assertEquals(EnumSet.of(TenderMode.CASH, TenderMode.UPI), upiOnly.on());

        when(instituteSettings.getSettingByInstituteIdAndKey(INST, "COMMERCE_SETTING"))
                .thenThrow(new IllegalStateException("unreadable"));
        assertEquals(all, service.tenders(INST).on(), "an unreadable setting: all on");
    }

    @Test
    void anOffModeIsRefusedWith422AndAnOnModePasses() throws Exception {
        stored("{\"pos\":{\"tenders\":[\"CASH\",\"UPI\"]}}");
        VacademyException off = assertThrows(VacademyException.class,
                () -> service.requireTendersEnabled(INST, List.of(TenderMode.UPI, TenderMode.CARD)));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, off.getStatus());
        assertTrue(off.getMessage().startsWith("TENDER_NOT_ENABLED: CARD"), off.getMessage());
        assertDoesNotThrow(() -> service.requireTendersEnabled(INST, List.of(TenderMode.CASH, TenderMode.UPI)));
        assertDoesNotThrow(() -> service.requireTendersEnabled(INST, List.of()));
    }

    @Test
    void theReadShowsTendersAndAVersion() throws Exception {
        stored("{}");
        PosDtos.SettingsView view = service.get(admin(), INST);
        assertEquals(List.of("CASH", "UPI", "CARD", "BANK_TRANSFER", "CHEQUE"), view.tenders());
        assertFalse(view.tendersConfigured());
        assertEquals(16, view.version().length());
        verify(access).require(any(), eq(INST), eq(PosAccess.TILL));
    }

    /** The version a limits save answers equals the next read's (the stored 500.00 reads back as 500.0). */
    @Test
    void theVersionALimitsSaveAnswersIsTheNextReadsVersion() throws Exception {
        stored("{\"pos\":{\"tenders\":[\"CASH\",\"UPI\"]}}");
        PosDtos.SettingsView saved = service.update(admin(), INST, new PosDtos.SettingsRequest(new BigDecimal("5"),
                new BigDecimal("500"), new BigDecimal("100"), null, null));
        stored(MAPPER.writeValueAsString(savedData()));
        assertEquals(service.get(admin(), INST).version(), saved.version());
        // A second save sent with that version passes.
        service.update(admin(), INST, new PosDtos.SettingsRequest(new BigDecimal("6"), new BigDecimal("500"),
                new BigDecimal("100"), null, saved.version()));
    }

    /** A stored list that is present but broken still reads as every mode on, and says so in a WARN line. */
    @Test
    void aDiscardedStoredTenderListIsLoggedAsAWarning() throws Exception {
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs =
                new ch.qos.logback.core.read.ListAppender<>();
        logs.start();
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(PosSettingsService.class);
        logger.addAppender(logs);
        try {
            stored("{\"pos\":{\"tenders\":[\"CASH\",\"BOGUS\"]}}");
            assertEquals(EnumSet.copyOf(TenderMode.STAFF_RECEIVED), service.tenders(INST).on());
            assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN
                    && e.getFormattedMessage().contains(INST)
                    && e.getFormattedMessage().contains("discarded")), logs.list.toString());

            // Nothing stored is not broken: no warning.
            logs.list.clear();
            stored("{}");
            service.tenders(INST);
            assertTrue(logs.list.isEmpty(), logs.list.toString());
        } finally {
            logger.detachAppender(logs);
        }
    }
}
