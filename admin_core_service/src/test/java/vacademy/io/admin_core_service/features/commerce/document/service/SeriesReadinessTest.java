package vacademy.io.admin_core_service.features.commerce.document.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.commerce.document.entity.CommerceDocumentSeries;
import vacademy.io.admin_core_service.features.commerce.tax.enums.TaxMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "What is missing before you can bill": the cases a sale can hit and the series each would use. */
class SeriesReadinessTest {

    private static final String FY = "2026-27";
    private static final String GSTIN = "08ABCDE1234F1Z5";
    private static final SeriesReadiness.LocationFact ONLINE_STORE =
            new SeriesReadiness.LocationFact("loc-1", "Test Store", null, true, true, true);
    private static final SeriesReadiness.LocationFact COUNTER =
            new SeriesReadiness.LocationFact("loc-2", "Sample Shop", null, false, true, true);
    private static final SeriesReadiness.RegisterFact R1 =
            new SeriesReadiness.RegisterFact("reg-1", "C1", "Counter 1", "loc-2", true);
    private static final SeriesReadiness.RegisterFact R2 =
            new SeriesReadiness.RegisterFact("reg-2", "C2", "Counter 2", "loc-2", true);

    private int ids;

    private CommerceDocumentSeries series(String type, String prefix, String year, String channel,
                                          String location, String register) {
        CommerceDocumentSeries s = new CommerceDocumentSeries();
        s.setId("s-" + (++ids));
        s.setInstituteId("inst-1");
        s.setDocumentType(type);
        s.setKind("SYSTEM");
        s.setPrefix(prefix);
        s.setFinancialYear(year);
        s.setChannel(channel);
        s.setLocationId(location);
        s.setRegisterId(register);
        s.setNextValue(1L);
        s.setStatus("ACTIVE");
        return s;
    }

    private static SeriesReadiness.Result run(TaxMode mode, boolean orders, boolean pos,
                                              List<CommerceDocumentSeries> series, Map<String, Long> used) {
        return SeriesReadiness.evaluate(new SeriesReadiness.Input(FY, mode, true, GSTIN, orders, pos, series,
                List.of(ONLINE_STORE, COUNTER), List.of(R1, R2), used));
    }

    private static SeriesReadiness.Case find(SeriesReadiness.Result result, String type, String channel,
                                             String register) {
        return result.cases().stream()
                .filter(c -> c.documentType().equals(type) && c.channel().equals(channel)
                        && java.util.Objects.equals(c.registerId(), register))
                .findFirst().orElseThrow();
    }

    @Test
    void regularNeedsATaxInvoiceAndACreditNoteSeries() {
        SeriesReadiness.Result empty = run(TaxMode.REGULAR, true, false, List.of(), Map.of());
        assertEquals("TAX_INVOICE", empty.saleDocumentType());
        // ONLINE + ADMIN at the online location, for the invoice and the credit note.
        assertEquals(4, empty.cases().size());
        assertEquals(4, empty.missing());

        SeriesReadiness.Result invoiceOnly = run(TaxMode.REGULAR, true, false,
                List.of(series("TAX_INVOICE", "TS", FY, "ALL", null, null)), Map.of());
        assertEquals(2, invoiceOnly.missing());
        assertEquals("MISSING", find(invoiceOnly, "CREDIT_NOTE", "ONLINE", null).status());
        SeriesReadiness.Case online = find(invoiceOnly, "TAX_INVOICE", "ONLINE", null);
        assertEquals("READY", online.status());
        assertEquals("TS2627-00001", online.nextNumber());
        assertEquals(GSTIN, online.sellerGstin());
        assertEquals("loc-1", online.locationId());
    }

    @Test
    void unregisteredNeedsAPlainInvoiceSeries() {
        SeriesReadiness.Result wrongType = run(TaxMode.UNREGISTERED, true, false,
                List.of(series("TAX_INVOICE", "TS", FY, "ALL", null, null),
                        series("CREDIT_NOTE", "CN", FY, "ALL", null, null)), Map.of());
        assertEquals("INVOICE", wrongType.saleDocumentType());
        assertEquals("MISSING", find(wrongType, "INVOICE", "ONLINE", null).status());
        assertEquals("READY", find(wrongType, "CREDIT_NOTE", "ONLINE", null).status());

        SeriesReadiness.Result ready = run(TaxMode.UNREGISTERED, true, false,
                List.of(series("INVOICE", "TS", FY, "ALL", null, null),
                        series("CREDIT_NOTE", "CN", FY, "ALL", null, null)), Map.of());
        assertEquals(0, ready.missing());
    }

    @Test
    void aRegisterSeriesCoversItsRegisterOnly() {
        SeriesReadiness.Result result = run(TaxMode.UNREGISTERED, false, true,
                List.of(series("INVOICE", "TS", FY, "POS", "loc-2", "reg-1")), Map.of());
        assertEquals("READY", find(result, "INVOICE", "POS", "reg-1").status());
        assertEquals("MISSING", find(result, "INVOICE", "POS", "reg-2").status());
        // A credit note carries no register: the register series does not cover it.
        assertEquals("MISSING", find(result, "CREDIT_NOTE", "POS", null).status());
        assertEquals(2, result.activeRegisters());
    }

    @Test
    void aSeriesForEveryPlaceAndChannelCoversEveryCase() {
        SeriesReadiness.Result result = run(TaxMode.REGULAR, true, true,
                List.of(series("TAX_INVOICE", "TS", FY, "ALL", null, null),
                        series("CREDIT_NOTE", "CN", FY, "ALL", null, null)), Map.of());
        // ONLINE + ADMIN (×2 types) + 2 registers (invoice) + 1 counter location (credit note).
        assertEquals(7, result.cases().size());
        assertEquals(0, result.missing());
    }

    @Test
    void aClosedSeriesIsIgnored() {
        CommerceDocumentSeries closed = series("INVOICE", "TS", FY, "ALL", null, null);
        closed.setStatus("CLOSED");
        SeriesReadiness.Result result = run(TaxMode.UNREGISTERED, true, false, List.of(closed), Map.of());
        assertEquals("MISSING", find(result, "INVOICE", "ONLINE", null).status());
    }

    @Test
    void aSeriesOfALaterYearIsIgnored() {
        SeriesReadiness.Result result = run(TaxMode.UNREGISTERED, true, false,
                List.of(series("INVOICE", "TS", "2027-28", "ALL", null, null)), Map.of());
        assertEquals("MISSING", find(result, "INVOICE", "ONLINE", null).status());
    }

    @Test
    void anActiveSeriesOfTheYearBeforeIsCarriedOverFromOne() {
        CommerceDocumentSeries lastYear = series("INVOICE", "TS", "2025-26", "ALL", null, null);
        lastYear.setNextValue(812L);
        SeriesReadiness.Case online = find(run(TaxMode.UNREGISTERED, true, false, List.of(lastYear), Map.of()),
                "INVOICE", "ONLINE", null);
        assertEquals("READY", online.status());
        assertTrue(online.carriedOver());
        assertEquals("TS2627-00001", online.nextNumber());
        assertNull(online.seriesId());

        // Once the year has its own row of that prefix, nothing is carried over.
        CommerceDocumentSeries closedThisYear = series("INVOICE", "TS", FY, "ALL", null, null);
        closedThisYear.setStatus("CLOSED");
        assertEquals("MISSING", find(run(TaxMode.UNREGISTERED, true, false,
                List.of(lastYear, closedThisYear), Map.of()), "INVOICE", "ONLINE", null).status());
    }

    @Test
    void aCounterOnlyShopHasNoOnlineCasesAndListsItsBillBooks() {
        CommerceDocumentSeries book = series("INVOICE", "BK", FY, "ALL", "loc-2", null);
        book.setKind("MANUAL_BOOK");
        book.setBookFrom(1L);
        book.setBookTo(100L);
        CommerceDocumentSeries otherYear = series("INVOICE", "BJ", "2025-26", "ALL", "loc-2", null);
        otherYear.setKind("MANUAL_BOOK");
        otherYear.setBookFrom(1L);
        otherYear.setBookTo(50L);
        List<CommerceDocumentSeries> all = new ArrayList<>(List.of(book, otherYear));
        SeriesReadiness.Result result = run(TaxMode.UNREGISTERED, false, true, all, Map.of(book.getId(), 30L));
        assertFalse(result.cases().stream().anyMatch(c -> c.channel().equals("ONLINE") || c.channel().equals("ADMIN")));
        // A bill book is no system series: the counter still has no series.
        assertEquals("MISSING", find(result, "INVOICE", "POS", "reg-1").status());
        // Two counter locations (the online store also has the counter on); the book is at loc-2.
        SeriesReadiness.BillBooks counter = result.billBooks().stream()
                .filter(b -> b.locationId().equals("loc-2")).findFirst().orElseThrow();
        assertEquals(1, counter.activeBooks());
        assertEquals(70L, counter.pagesLeft());
    }

    @Test
    void withoutAnOnlineLocationTheOnlineCaseHasNoLocation() {
        SeriesReadiness.Result result = SeriesReadiness.evaluate(new SeriesReadiness.Input(FY, TaxMode.UNREGISTERED,
                false, null, true, false, List.of(series("INVOICE", "TS", FY, "ALL", null, null)),
                List.of(COUNTER), List.of(), Map.of()));
        SeriesReadiness.Case online = find(result, "INVOICE", "ONLINE", null);
        assertNull(online.locationId());
        assertEquals("READY", online.status());
        assertEquals(0, result.onlineLocations());
        assertFalse(result.taxConfigured());
    }

    /** Readiness agrees with the number service: a series of this year holding the scope wins over a carry-over. */
    @Test
    void aSeriesOfThisYearHoldingTheScopeIsShownInsteadOfLastYearsCarryOver() {
        CommerceDocumentSeries lastYear = series("INVOICE", "INV", "2025-26", "ALL", null, null);
        CommerceDocumentSeries thisYear = series("INVOICE", "TI", FY, "ALL", null, null);
        SeriesReadiness.Case online = find(run(TaxMode.UNREGISTERED, true, false, List.of(lastYear, thisYear),
                Map.of()), "INVOICE", "ONLINE", null);
        assertEquals("READY", online.status());
        assertEquals("TI", online.prefix());
        assertFalse(online.carriedOver());
    }
}
