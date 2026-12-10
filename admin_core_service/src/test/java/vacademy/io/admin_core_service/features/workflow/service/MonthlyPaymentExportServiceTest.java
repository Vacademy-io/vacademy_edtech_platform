package vacademy.io.admin_core_service.features.workflow.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogWithUserPlanDTO;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MonthlyPaymentExportServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Test
    void previousMonthIsTheWholeCalendarMonthBeforeToday() {
        var w = MonthlyPaymentExportService.resolveWindow(null, null, null, LocalDate.of(2026, 12, 1), IST);
        assertEquals(LocalDate.of(2026, 11, 1), w.startDate());
        assertEquals(LocalDate.of(2026, 12, 1), w.endDateExclusive());
        assertEquals("November 2026", w.label());
    }

    @Test
    void previousMonthRollsOverTheYear() {
        var w = MonthlyPaymentExportService.resolveWindow("previous_month", null, null, LocalDate.of(2027, 1, 15), IST);
        assertEquals(LocalDate.of(2026, 12, 1), w.startDate());
        assertEquals(LocalDate.of(2027, 1, 1), w.endDateExclusive());
        assertEquals("December 2026", w.label());
    }

    @Test
    void windowBoundsAreConvertedFromInstituteZoneToUtc() {
        var w = MonthlyPaymentExportService.resolveWindow(null, null, null, LocalDate.of(2026, 12, 1), IST);
        // 1 Nov 00:00 IST = 31 Oct 18:30 UTC; the window ends one second before 1 Dec 00:00 IST.
        assertEquals(LocalDateTime.of(2026, 10, 31, 18, 30, 0), w.startUtc());
        assertEquals(LocalDateTime.of(2026, 11, 30, 18, 29, 59), w.endUtc());
    }

    @Test
    void explicitDatesAreInclusiveAndWinOverPeriod() {
        var w = MonthlyPaymentExportService.resolveWindow("LAST_30_DAYS",
                LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 7), LocalDate.of(2026, 12, 1), IST);
        assertEquals(LocalDate.of(2026, 11, 8), w.endDateExclusive());
        assertThrows(RuntimeException.class, () -> MonthlyPaymentExportService.resolveWindow(null,
                LocalDate.of(2026, 11, 7), LocalDate.of(2026, 11, 5), LocalDate.of(2026, 12, 1), IST));
    }

    @Test
    void last30DaysEndsYesterday() {
        var w = MonthlyPaymentExportService.resolveWindow("LAST_30_DAYS", null, null, LocalDate.of(2026, 12, 10), IST);
        assertEquals(LocalDate.of(2026, 11, 10), w.startDate());
        assertEquals(LocalDate.of(2026, 12, 10), w.endDateExclusive());
    }

    @Test
    void amountsNeverAddAcrossCurrencies() {
        Map<String, Double> m = new LinkedHashMap<>();
        m.put("INR", 24589.0);
        m.put("USD", 120.5);
        assertEquals("₹24,589 + $120.50", MonthlyPaymentExportService.amounts(m));
        assertEquals("0", MonthlyPaymentExportService.amounts(Map.of()));
    }

    @Test
    void csvQuotesCommasAndNeutralisesFormulas() {
        assertEquals("\"a,b\"", MonthlyPaymentExportService.cell("a,b"));
        assertEquals("'=SUM(A1)", MonthlyPaymentExportService.cell("=SUM(A1)"));
        assertEquals("-5", MonthlyPaymentExportService.cell("-5"));
        assertEquals("\"say \"\"hi\"\"\"", MonthlyPaymentExportService.cell("say \"hi\""));
    }

    @Test
    void csvHasHeaderAndOneLinePerPayment() {
        UserDTO u = new UserDTO();
        u.setFullName("Asha, K");
        u.setEmail("asha@example.com");
        PaymentLogDTO log = new PaymentLogDTO();
        log.setCreatedAt(Date.from(java.time.Instant.parse("2026-11-10T04:30:00Z")));
        log.setPaymentAmount(1500.0);
        log.setCurrency("INR");
        PaymentLogWithUserPlanDTO row = PaymentLogWithUserPlanDTO.builder()
                .paymentLog(log).user(u).currentPaymentStatus("PAID").build();

        String csv = MonthlyPaymentExportService.toCsv(List.of(row), IST);
        String[] lines = csv.split("\n");
        assertEquals(2, lines.length);
        assertTrue(lines[0].contains("Date & Time"));
        assertTrue(lines[1].startsWith("2026-11-10 10:00:00,\"Asha, K\",asha@example.com"));
        assertTrue(lines[1].contains("1500.0,INR,PAID"));
    }

    @Test
    void downloadsBlockOnlyShowsLinksThatExistAndEscapesThem() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoiceZipUrl", "https://files.example/a.zip?x=1&y=2");
        out.put("invoiceCount", 12);
        out.put("paymentsCsvUrl", "");
        out.put("paymentsCsvRows", 0);
        out.put("linkValidDays", 7);
        String html = MonthlyPaymentExportService.downloadsHtml(out);
        assertTrue(html.contains("x=1&amp;y=2"));
        assertTrue(html.contains("12 invoices"));
        assertTrue(!html.contains("payments (CSV)"));
        assertTrue(html.contains("expire in 7 days"));
    }

    @Test
    void downloadsBlockSaysSoWhenThereIsNothing() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoiceZipUrl", "");
        out.put("paymentsCsvUrl", "");
        assertTrue(MonthlyPaymentExportService.downloadsHtml(out).contains("No invoices or payments"));
    }
}
