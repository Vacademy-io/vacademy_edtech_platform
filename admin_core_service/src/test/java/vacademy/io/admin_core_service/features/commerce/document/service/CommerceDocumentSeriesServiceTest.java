package vacademy.io.admin_core_service.features.commerce.document.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.document.dto.DocumentSeriesDTO;
import vacademy.io.admin_core_service.features.commerce.document.entity.CommerceDocumentSeries;
import vacademy.io.admin_core_service.features.commerce.document.repository.CommerceDocumentSeriesRepository;
import vacademy.io.admin_core_service.features.commerce.pos.entity.PosRegister;
import vacademy.io.admin_core_service.features.commerce.pos.repository.PosRegisterRepository;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxContext;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxSettingService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.institute.entity.Institute;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Series setup rules: one ACTIVE SYSTEM series per scope (on create and on reopen), a start
 * above 1 only with a reason and only for the current year, the reason in the audit row, and
 * the institute row lock before the scope check.
 */
class CommerceDocumentSeriesServiceTest {

    private static final String INST = "inst-1";
    private static final String FY = "2026-27";

    private CommerceDocumentSeriesRepository seriesRepository;
    private InstituteRepository instituteRepository;
    private CommerceAuditService audit;
    private CommerceDocumentSeriesService service;
    private final List<CommerceDocumentSeries> active = new ArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        seriesRepository = mock(CommerceDocumentSeriesRepository.class);
        CommerceTaxSettingService taxSettings = mock(CommerceTaxSettingService.class);
        CommerceSellerLookup sellerLookup = mock(CommerceSellerLookup.class);
        DocumentClock clock = mock(DocumentClock.class);
        audit = mock(CommerceAuditService.class);
        when(clock.today(INST)).thenReturn(LocalDate.of(2026, 11, 22));
        when(taxSettings.context(INST)).thenReturn(CommerceTaxContext.builder().fyStartMonth(4).build());
        when(sellerLookup.locationBelongsToInstitute(anyString(), anyString())).thenReturn(true);
        when(seriesRepository.findByInstituteIdAndPrefixAndFinancialYear(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(seriesRepository.findByInstituteIdAndDocumentTypeAndFinancialYearAndStatus(eq(INST), anyString(),
                anyString(), eq("ACTIVE"))).thenAnswer(inv -> active.stream()
                .filter(s -> s.getDocumentType().equals(inv.getArgument(1))
                        && s.getFinancialYear().equals(inv.getArgument(2)))
                .toList());
        when(seriesRepository.save(any(CommerceDocumentSeries.class))).thenAnswer(inv -> {
            CommerceDocumentSeries s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId("series-new");
            }
            return s;
        });
        service = new CommerceDocumentSeriesService(seriesRepository, mock(InvoiceRepository.class), taxSettings,
                sellerLookup, clock, audit);
        instituteRepository = mock(InstituteRepository.class);
        when(instituteRepository.findByIdForUpdate(INST)).thenReturn(Optional.of(new Institute()));
        service.setInstituteRepository(instituteRepository);

        PosRegisterRepository registers = mock(PosRegisterRepository.class);
        ObjectProvider<PosRegisterRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(registers);
        service.setRegisterRepository(provider);
        for (String id : List.of("reg-1", "reg-2")) {
            PosRegister register = new PosRegister();
            register.setId(id);
            register.setInstituteId(INST);
            register.setLocationId("loc-1");
            when(registers.findByInstituteIdAndId(INST, id)).thenReturn(Optional.of(register));
        }
    }

    private CommerceDocumentSeries existing(String id, String prefix, String location, String register,
                                            String channel, String status) {
        CommerceDocumentSeries s = new CommerceDocumentSeries();
        s.setId(id);
        s.setInstituteId(INST);
        s.setDocumentType("TAX_INVOICE");
        s.setKind("SYSTEM");
        s.setPrefix(prefix);
        s.setFinancialYear(FY);
        s.setChannel(channel);
        s.setLocationId(location);
        s.setRegisterId(register);
        s.setNextValue(1L);
        s.setStatus(status);
        if ("ACTIVE".equals(status)) {
            active.add(s);
        }
        return s;
    }

    private static DocumentSeriesDTO.DocumentSeriesDTOBuilder request(String prefix) {
        return DocumentSeriesDTO.builder().documentType("TAX_INVOICE").kind("SYSTEM").channel("POS").prefix(prefix)
                .financialYear(FY).locationId("loc-1");
    }

    @Test
    void aSecondActiveSeriesWithTheSameScopeIsRefused() {
        existing("s-1", "TS", "loc-1", null, "POS", "ACTIVE");
        ConflictException e = assertThrows(ConflictException.class,
                () -> service.createFromSetup(INST, "user-1", request("TT").build()));
        assertTrue(e.getMessage().startsWith("SERIES_SCOPE_TAKEN: TS"), e.getMessage());
        verify(seriesRepository, never()).save(any());
        // The same rule holds for the register setup's own create.
        assertThrows(ConflictException.class, () -> service.create(INST, "user-1", request("TT").build()));
    }

    @Test
    void theScopeCheckRunsUnderTheInstituteRowLock() {
        existing("s-1", "TS", "loc-1", null, "POS", "ACTIVE");
        assertThrows(ConflictException.class, () -> service.createFromSetup(INST, "user-1", request("TT").build()));
        InOrder order = inOrder(instituteRepository, seriesRepository);
        order.verify(instituteRepository).findByIdForUpdate(INST);
        order.verify(seriesRepository).findByInstituteIdAndDocumentTypeAndFinancialYearAndStatus(INST, "TAX_INVOICE",
                FY, "ACTIVE");
    }

    @Test
    void distinctScopesAreAllowed() {
        existing("s-1", "TS", "loc-1", "reg-1", "POS", "ACTIVE");
        DocumentSeriesDTO other = service.createFromSetup(INST, "user-1", request("TU").registerId("reg-2").build());
        assertEquals("reg-2", other.getRegisterId());
        // Another channel, or a closed series with the same scope, does not block either.
        existing("s-2", "TV", "loc-1", null, "POS", "CLOSED");
        service.createFromSetup(INST, "user-1", request("TW").channel("ALL").build());
        DocumentSeriesDTO same = service.createFromSetup(INST, "user-1", request("TX").build());
        assertEquals("TX2627-00001", same.getNextNumber());
    }

    @Test
    void aBillBookIsNotHeldToTheScopeRule() {
        CommerceDocumentSeries system = existing("s-1", "TS", "loc-1", null, "ALL", "ACTIVE");
        system.setKind("MANUAL_BOOK");
        DocumentSeriesDTO book = service.createFromSetup(INST, "user-1", request("BK").kind("MANUAL_BOOK")
                .channel("ALL").bookFrom(1L).bookTo(100L).build());
        assertEquals("MANUAL_BOOK", book.getKind());
        assertEquals(null, book.getNextNumber());
    }

    @Test
    void reopeningIntoATakenScopeIsRefused() {
        CommerceDocumentSeries closed = existing("s-old", "TS", "loc-1", null, "POS", "CLOSED");
        existing("s-new", "TT", "loc-1", null, "POS", "ACTIVE");
        when(seriesRepository.findByInstituteIdAndId(INST, "s-old")).thenReturn(Optional.of(closed));
        ConflictException e = assertThrows(ConflictException.class,
                () -> service.setStatus(INST, "user-1", "s-old", "ACTIVE"));
        assertTrue(e.getMessage().startsWith("SERIES_SCOPE_TAKEN: TT"), e.getMessage());
        assertEquals("CLOSED", closed.getStatus());
        verify(seriesRepository, never()).save(any());
    }

    @Test
    void reopeningIntoAFreeScopeAndClosingWork() {
        CommerceDocumentSeries closed = existing("s-old", "TS", "loc-1", null, "POS", "CLOSED");
        when(seriesRepository.findByInstituteIdAndId(INST, "s-old")).thenReturn(Optional.of(closed));
        assertEquals("ACTIVE", service.setStatus(INST, "user-1", "s-old", "ACTIVE").getStatus());
        assertEquals("CLOSED", service.setStatus(INST, "user-1", "s-old", "CLOSED").getStatus());
    }

    @Test
    void aStartAboveOneNeedsAReason() {
        InvalidRequestException e = assertThrows(InvalidRequestException.class,
                () -> service.createFromSetup(INST, "user-1", request("TS").nextValue(812L).build()));
        assertTrue(e.getMessage().contains("needs a reason"), e.getMessage());
        assertThrows(InvalidRequestException.class, () -> service.createFromSetup(INST, "user-1",
                request("TS").nextValue(812L).reason("x".repeat(201)).build()));
        verify(seriesRepository, never()).save(any());
    }

    @Test
    void aStartAboveOneIsOnlyForTheCurrentYear() {
        InvalidRequestException e = assertThrows(InvalidRequestException.class, () -> service.createFromSetup(INST,
                "user-1", request("TS").financialYear("2027-28").nextValue(812L).reason("earlier numbering").build()));
        assertTrue(e.getMessage().contains("current financial year (2026-27)"), e.getMessage());
    }

    @Test
    void theReasonIsKeptInTheAuditRow() {
        DocumentSeriesDTO created = service.createFromSetup(INST, "user-1",
                request("TS").nextValue(812L).reason("continues the earlier numbering").build());
        assertEquals("TS2627-00812", created.getNextNumber());
        assertEquals(812L, created.getNextValue());
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq(INST), eq("user-1"), eq("loc-1"), eq("DOCUMENT_SERIES_CREATED"),
                eq("DOCUMENT_SERIES"), eq("series-new"), isNull(), after.capture(), isNull());
        assertTrue(after.getValue().contains("\"reason\":\"continues the earlier numbering\""), after.getValue());
        assertTrue(after.getValue().contains("\"next_value\":812"), after.getValue());
    }

    @Test
    void aStartOfOneNeedsNoReasonAndAnyReasonIsDropped() {
        service.createFromSetup(INST, "user-1", request("TS").reason("not needed").build());
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq(INST), eq("user-1"), eq("loc-1"), eq("DOCUMENT_SERIES_CREATED"),
                eq("DOCUMENT_SERIES"), eq("series-new"), isNull(), after.capture(), isNull());
        assertFalse(after.getValue().contains("reason"), after.getValue());
    }

    // ================================================================== carry-over (financial year roll-over)

    private CommerceDocumentSeries seriesOfYear(String id, String prefix, String year) {
        CommerceDocumentSeries s = new CommerceDocumentSeries();
        s.setId(id);
        s.setInstituteId(INST);
        s.setDocumentType("TAX_INVOICE");
        s.setKind("SYSTEM");
        s.setPrefix(prefix);
        s.setFinancialYear(year);
        s.setChannel("POS");
        s.setLocationId("loc-1");
        s.setNextValue(40L);
        s.setStatus("ACTIVE");
        when(seriesRepository.findByInstituteIdAndDocumentType(INST, "TAX_INVOICE")).thenReturn(List.of(s));
        return s;
    }

    /**
     * INV of 2025-26 has the scope and 2026-27 (the current year) has no INV row yet: the year's first document
     * carries INV over at any moment, so a new TI of the same scope for 2026-27 is refused, as the issuing code
     * would otherwise end up with two ACTIVE series of one scope.
     */
    @Test
    void aSeriesThatWouldBeCarriedOverIntoTheCurrentYearHoldsItsScope() {
        seriesOfYear("s-inv", "INV", "2025-26");
        ConflictException e = assertThrows(ConflictException.class,
                () -> service.createFromSetup(INST, "user-1", request("TI").build()));
        assertTrue(e.getMessage().startsWith("SERIES_SCOPE_TAKEN: INV (2025-26)"), e.getMessage());
        verify(seriesRepository, never()).save(any());
        // Another location is free.
        service.createFromSetup(INST, "user-1", request("TI").locationId("loc-2").build());
    }

    /** Set up in March for the coming year: accepted; at that year's first document it takes over from INV. */
    @Test
    void aSeriesForTheComingYearIsAcceptedBesideThisYearsSeriesOfTheSameScope() {
        seriesOfYear("s-inv", "INV", FY);
        DocumentSeriesDTO created = service.createFromSetup(INST, "user-1",
                request("TI").financialYear("2027-28").build());
        assertEquals("2027-28", created.getFinancialYear());
    }
}
