package vacademy.io.admin_core_service.features.workflow.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.user_subscription.dto.OutstandingLearnerDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogSummaryResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogWithUserPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.UserPlanDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void csvCarriesTheInvoiceNumberOfEachPaymentAndOfInvoiceRows() {
        PaymentLogDTO paid = new PaymentLogDTO();
        paid.setId("log-1");
        paid.setPaymentAmount(500.0);
        PaymentLogDTO unlinked = new PaymentLogDTO();
        unlinked.setId("log-2");
        unlinked.setPaymentAmount(700.0);
        PaymentLogWithUserPlanDTO invoiceRow = PaymentLogWithUserPlanDTO.builder()
                .paymentLog(new PaymentLogDTO())
                .invoice(vacademy.io.admin_core_service.features.invoice.dto.PaymentLogInvoiceDTO.builder()
                        .invoiceNumber("INV-9").build())
                .build();

        String csv = MonthlyPaymentExportService.toCsv(List.of(
                PaymentLogWithUserPlanDTO.builder().paymentLog(paid).currentPaymentStatus("PAID").build(),
                PaymentLogWithUserPlanDTO.builder().paymentLog(unlinked).currentPaymentStatus("PAID").build(),
                invoiceRow), IST, Map.of("log-1", "INV-2026-001"));

        String[] lines = csv.split("\n");
        assertTrue(lines[0].contains("Course Format,Invoice Number,HSN/SAC,Course / Membership"));
        assertTrue(lines[1].contains(",INV-2026-001,"));
        assertTrue(!lines[2].contains("INV-"));
        assertTrue(lines[3].contains(",INV-9,"));
    }

    @Test
    void csvStartsWithTheByteOrderMarkSoExcelReadsHindiNames() {
        assertEquals('\uFEFF', MonthlyPaymentExportService.toCsv(List.of(), IST).charAt(0));
        assertEquals('\uFEFF', MonthlyPaymentExportService.toDueCsv(List.of()).charAt(0));
    }

    @Test
    void csvCanPrintTheDateWithoutTheTime() {
        PaymentLogDTO log = new PaymentLogDTO();
        // 23:45 IST on the 10th is still the 10th, not the UTC day.
        log.setCreatedAt(Date.from(java.time.Instant.parse("2026-11-10T18:15:00Z")));
        log.setPaymentAmount(1500.0);
        PaymentLogWithUserPlanDTO row = PaymentLogWithUserPlanDTO.builder().paymentLog(log).build();

        String withTime = MonthlyPaymentExportService.toCsv(List.of(row), IST, Map.of(),
                new MonthlyPaymentExportService.CsvColumns(true, "", Map.of()));
        String dateOnly = MonthlyPaymentExportService.toCsv(List.of(row), IST, Map.of(),
                new MonthlyPaymentExportService.CsvColumns(false, "", Map.of()));

        assertTrue(withTime.split("\n")[0].contains("Date & Time,User Name"));
        assertTrue(withTime.split("\n")[1].startsWith("2026-11-10 23:45:00,"));
        assertTrue(dateOnly.split("\n")[0].contains("Date,User Name"));
        assertFalse(dateOnly.contains("Date & Time"));
        assertTrue(dateOnly.split("\n")[1].startsWith("2026-11-10,"));
    }

    @Test
    void csvShowsCourseFormatAndHsnSacInsteadOfPaymentMethodAndReference() {
        PaymentLogDTO log = new PaymentLogDTO();
        log.setId("log-1");
        log.setPaymentAmount(236.0);
        log.setVendor("RAZORPAY");
        log.setPaymentReference("pay_ref_123");
        PaymentLogWithUserPlanDTO single = PaymentLogWithUserPlanDTO.builder()
                .paymentLog(log).currentPaymentStatus("PAID").userPlan(plan("inv-ebook")).build();

        PaymentLogDTO groupLog = new PaymentLogDTO();
        groupLog.setPaymentAmount(900.0);
        PaymentLogWithUserPlanDTO grouped = PaymentLogWithUserPlanDTO.builder()
                .paymentLog(groupLog).currentPaymentStatus("PAID").userPlan(plan("inv-ebook"))
                .groupLines(List.of(
                        PaymentLogWithUserPlanDTO.builder().userPlan(plan("inv-ebook")).build(),
                        PaymentLogWithUserPlanDTO.builder().userPlan(plan("inv-live")).build(),
                        PaymentLogWithUserPlanDTO.builder().userPlan(plan("inv-none")).build()))
                .build();

        String csv = MonthlyPaymentExportService.toCsv(List.of(single, grouped), IST, Map.of(),
                new MonthlyPaymentExportService.CsvColumns(true, "999299",
                        Map.of("inv-ebook", "E-books", "inv-live", "Live sessions, E-books", "inv-none", "")));

        String[] lines = csv.split("\n");
        assertFalse(lines[0].contains("Payment Method"));
        assertFalse(lines[0].contains("Payment Reference"));
        assertFalse(csv.contains("RAZORPAY"));
        assertFalse(csv.contains("pay_ref_123"));
        assertTrue(lines[1].contains(",PAID,E-books,,999299,"));
        assertTrue(lines[2].contains(",PAID,\"E-books, Live sessions\",,999299,"));
    }

    @Test
    void courseFormatIsBlankForAnInstituteWithoutFormats() {
        PaymentLogWithUserPlanDTO row = PaymentLogWithUserPlanDTO.builder().userPlan(plan("inv-1")).build();
        assertEquals("", MonthlyPaymentExportService.courseFormatOf(row, Map.of()));
        assertEquals("", MonthlyPaymentExportService.courseFormatOf(row, null));
    }

    @Test
    void enrollInviteFallsBackToThePlanColumnWhenTheInviteIsNotLoaded() {
        UserPlanDTO p = new UserPlanDTO();
        p.setEnrollInviteId("inv-7");
        PaymentLogWithUserPlanDTO row = PaymentLogWithUserPlanDTO.builder().userPlan(p).build();
        assertEquals(java.util.Set.of("inv-7"), MonthlyPaymentExportService.enrollInviteIdsOf(row));
    }

    @Test
    void onlyAPaymentOfExactlyZeroIsLeftOut() {
        PaymentLogDTO zero = new PaymentLogDTO();
        zero.setPaymentAmount(0.0);
        PaymentLogDTO paid = new PaymentLogDTO();
        paid.setPaymentAmount(23.6);
        PaymentLogDTO unknown = new PaymentLogDTO();

        assertTrue(MonthlyPaymentExportService.isZeroAmount(
                PaymentLogWithUserPlanDTO.builder().paymentLog(zero).build()));
        assertFalse(MonthlyPaymentExportService.isZeroAmount(
                PaymentLogWithUserPlanDTO.builder().paymentLog(paid).build()));
        assertFalse(MonthlyPaymentExportService.isZeroAmount(
                PaymentLogWithUserPlanDTO.builder().paymentLog(unknown).build()));
        assertFalse(MonthlyPaymentExportService.isZeroAmount(PaymentLogWithUserPlanDTO.builder().build()));
    }

    @Test
    void aZeroPaymentThatHasAnInvoiceStaysInTheList() {
        PaymentLogDTO free = new PaymentLogDTO();
        free.setId("log-free");
        free.setPaymentAmount(0.0);
        PaymentLogDTO invoicedZero = new PaymentLogDTO();
        invoicedZero.setId("log-inv");
        invoicedZero.setPaymentAmount(0.0);
        PaymentLogWithUserPlanDTO zeroInvoiceRow = PaymentLogWithUserPlanDTO.builder()
                .paymentLog(free)
                .invoice(vacademy.io.admin_core_service.features.invoice.dto.PaymentLogInvoiceDTO.builder()
                        .invoiceNumber("INV-0").build())
                .build();
        Map<String, String> numbers = Map.of("log-inv", "INV-7");

        assertTrue(MonthlyPaymentExportService.isUninvoicedZero(
                PaymentLogWithUserPlanDTO.builder().paymentLog(free).build(), numbers));
        assertFalse(MonthlyPaymentExportService.isUninvoicedZero(
                PaymentLogWithUserPlanDTO.builder().paymentLog(invoicedZero).build(), numbers));
        assertFalse(MonthlyPaymentExportService.isUninvoicedZero(zeroInvoiceRow, numbers));
    }

    private static UserPlanDTO plan(String enrollInviteId) {
        EnrollInviteDTO invite = new EnrollInviteDTO();
        invite.setId(enrollInviteId);
        UserPlanDTO p = new UserPlanDTO();
        p.setEnrollInvite(invite);
        return p;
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

    // ── Windows for each frequency ──────────────────────────────────────────

    @Test
    void todayAndYesterdayAreSingleDays() {
        LocalDate d = LocalDate.of(2026, 12, 10);
        var today = MonthlyPaymentExportService.resolveWindow("TODAY", null, null, d, IST);
        assertEquals(d, today.startDate());
        assertEquals(d.plusDays(1), today.endDateExclusive());
        assertEquals("10 Dec 2026", today.label());
        var y = MonthlyPaymentExportService.resolveWindow("previous_day", null, null, d, IST);
        assertEquals(LocalDate.of(2026, 12, 9), y.startDate());
        assertEquals(d, y.endDateExclusive());
    }

    @Test
    void lastSevenDaysEndYesterdayAndTilesWithoutGaps() {
        var a = MonthlyPaymentExportService.resolveWindow("LAST_7_DAYS", null, null, LocalDate.of(2026, 12, 14), IST);
        var b = MonthlyPaymentExportService.resolveWindow("LAST_7_DAYS", null, null, LocalDate.of(2026, 12, 7), IST);
        assertEquals(LocalDate.of(2026, 12, 7), a.startDate());
        assertEquals(LocalDate.of(2026, 12, 14), a.endDateExclusive());
        assertEquals(b.endDateExclusive(), a.startDate());
        assertEquals("7 Dec 2026 – 13 Dec 2026", a.label());
    }

    @Test
    void twiceAMonthCoversEveryDayExactlyOnce() {
        // Run on the 1st: the 16th to month end. Run on the 16th: the 1st to the 15th.
        var first = MonthlyPaymentExportService.resolveWindow("PREVIOUS_HALF_MONTH", null, null, LocalDate.of(2026, 12, 1), IST);
        var sixteenth = MonthlyPaymentExportService.resolveWindow("PREVIOUS_HALF_MONTH", null, null, LocalDate.of(2026, 12, 16), IST);
        assertEquals(LocalDate.of(2026, 11, 16), first.startDate());
        assertEquals(LocalDate.of(2026, 12, 1), first.endDateExclusive());
        assertEquals(LocalDate.of(2026, 12, 1), sixteenth.startDate());
        assertEquals(LocalDate.of(2026, 12, 16), sixteenth.endDateExclusive());
        // 31-day month: the 1st-run window after December still starts on the 16th, no gap.
        var jan = MonthlyPaymentExportService.resolveWindow("PREVIOUS_HALF_MONTH", null, null, LocalDate.of(2027, 1, 1), IST);
        assertEquals(LocalDate.of(2026, 12, 16), jan.startDate());
        assertEquals(sixteenth.endDateExclusive(), jan.startDate());
    }

    @Test
    void quarterHalfYearAndYearAreWholeCalendarMonthsEndingLastMonth() {
        LocalDate jan1 = LocalDate.of(2027, 1, 1);
        var q = MonthlyPaymentExportService.resolveWindow("PREVIOUS_3_MONTHS", null, null, jan1, IST);
        assertEquals(LocalDate.of(2026, 10, 1), q.startDate());
        assertEquals(jan1, q.endDateExclusive());
        assertEquals("Oct 2026 – Dec 2026", q.label());
        var h = MonthlyPaymentExportService.resolveWindow("PREVIOUS_6_MONTHS", null, null, LocalDate.of(2026, 7, 1), IST);
        assertEquals(LocalDate.of(2026, 1, 1), h.startDate());
        assertEquals("Jan 2026 – Jun 2026", h.label());
        var y = MonthlyPaymentExportService.resolveWindow("PREVIOUS_12_MONTHS", null, null, jan1, IST);
        assertEquals(LocalDate.of(2026, 1, 1), y.startDate());
        assertEquals(jan1, y.endDateExclusive());
    }

    @Test
    void allTimeRunsFromTheFloorUpToYesterdayAndNeverShowsTheFloor() {
        var w = MonthlyPaymentExportService.resolveWindow("all_time", null, null, LocalDate.of(2026, 12, 10), IST);
        assertEquals(MonthlyPaymentExportService.ALL_TIME_FLOOR, w.startDate());
        assertEquals(LocalDate.of(2026, 12, 10), w.endDateExclusive());
        assertEquals("All time, up to 9 Dec 2026", w.label());
        assertEquals("all-time_to_2026-12-09", w.fileRange());
        // A normal window keeps its dates in the file name.
        var m = MonthlyPaymentExportService.resolveWindow("PREVIOUS_2_MONTHS", null, null, LocalDate.of(2027, 1, 1), IST);
        assertEquals(LocalDate.of(2026, 11, 1), m.startDate());
        assertEquals("2026-11-01_to_2026-12-31", m.fileRange());
    }

    @Test
    void unknownOrOutOfRangePeriodsAreRefused() {
        LocalDate d = LocalDate.of(2026, 12, 10);
        assertThrows(RuntimeException.class, () -> MonthlyPaymentExportService.resolveWindow("NEXT_WEEK", null, null, d, IST));
        assertThrows(RuntimeException.class, () -> MonthlyPaymentExportService.resolveWindow("LAST_0_DAYS", null, null, d, IST));
        assertThrows(RuntimeException.class, () -> MonthlyPaymentExportService.resolveWindow("PREVIOUS_99_MONTHS", null, null, d, IST));
    }

    // ── Status counting mirrors the Manage Payments cards ───────────────────

    private static PaymentLogSummaryResponseDTO.StatusTotal st(String status, boolean dueEligible, long n, double amt) {
        return PaymentLogSummaryResponseDTO.StatusTotal.builder()
                .status(status).currency("INR").dueEligible(dueEligible).count(n).amount(amt).build();
    }

    @Test
    void bucketsFollowTheCardRules() {
        var b = MonthlyPaymentExportService.bucketize(List.of(
                st("PAID", true, 10, 1000),
                st("FAILED", true, 2, 200),
                st("PAYMENT_PENDING", true, 3, 300),      // pending
                st("NOT_INITIATED", true, 4, 400),        // anything unsettled is pending too
                st("PAYMENT_PENDING", false, 5, 500),     // dead enrolment: abandoned
                st("ABANDONED", false, 6, 600),
                st("CANCELLED", true, 7, 700),            // counts nowhere
                st("RETRIED", true, 8, 800)));            // counts nowhere
        assertEquals(10, b.paid().count);
        assertEquals(2, b.failed().count);
        assertEquals(7, b.pending().count);
        assertEquals(11, b.abandoned().count);
        assertEquals(30, b.total().count);
        assertEquals("₹700", MonthlyPaymentExportService.amounts(b.pending().byCurrency));
    }

    @Test
    void aCheckoutTheGatewayRefundedCountsAsAbandoned() {
        var b = MonthlyPaymentExportService.bucketize(List.of(st("GATEWAY_REFUNDED", true, 1, 25)));
        assertEquals(1, b.abandoned().count);
        assertEquals(0, b.pending().count);
        assertEquals(0, b.paid().count);
    }

    @Test
    void reportTypeDefaultsToSummaryAndRejectsUnknown() {
        assertEquals(MonthlyPaymentExportService.Report.SUMMARY, MonthlyPaymentExportService.Report.of(null));
        assertEquals(MonthlyPaymentExportService.Report.DUE, MonthlyPaymentExportService.Report.of(" due "));
        assertThrows(RuntimeException.class, () -> MonthlyPaymentExportService.Report.of("sales"));
        assertEquals("failed", MonthlyPaymentExportService.Report.FAILED.bucket);
        assertTrue(!MonthlyPaymentExportService.Report.FAILED.zipByDefault);
        assertTrue(MonthlyPaymentExportService.Report.SUMMARY.zipByDefault);
    }

    @Test
    void dueReportWordsItsOwnDownloadsAndEmptyState() {
        Map<String, Object> none = new LinkedHashMap<>();
        none.put("reportKey", "DUE");
        none.put("invoiceZipUrl", "");
        none.put("paymentsCsvUrl", "");
        assertTrue(MonthlyPaymentExportService.downloadsHtml(none).contains("Nobody has an instalment overdue"));

        Map<String, Object> some = new LinkedHashMap<>();
        some.put("reportKey", "DUE");
        some.put("invoiceZipUrl", "");
        some.put("paymentsCsvUrl", "https://files.example/d.csv");
        some.put("paymentsCsvRows", 14);
        some.put("linkValidDays", 7);
        String html = MonthlyPaymentExportService.downloadsHtml(some);
        assertTrue(html.contains("learners with dues (CSV)"));
        assertTrue(html.contains("14 learners"));
    }

    @Test
    void dueCsvListsEachOverdueLearner() {
        OutstandingLearnerDTO r = OutstandingLearnerDTO.builder().fullName("Ravi, S").email("r@example.com")
                .courseName("Batch A").due(1200.0).paid(3000.0).billed(4200.0).currency("INR")
                .nextDueDate(LocalDate.of(2026, 12, 20)).build();
        String[] lines = MonthlyPaymentExportService.toDueCsv(List.of(r)).split("\n");
        assertEquals(2, lines.length);
        assertTrue(lines[0].contains("Overdue"));
        assertTrue(lines[1].startsWith("\"Ravi, S\",r@example.com"));
        assertTrue(lines[1].contains("2026-12-20,INR"));
    }

    // ── Institute branding in the mail ──────────────────────────────────────

    @Test
    void headerShowsLogoAndNameWithARuleInTheThemeColour() {
        String h = MonthlyPaymentExportService.brandHeaderHtml("Sunrise Academy", "https://cdn.example/logo.png?a=1&b=2", "#0a7");
        assertTrue(h.contains("<img src=\"https://cdn.example/logo.png?a=1&amp;b=2\""));
        assertTrue(h.contains("alt=\"Sunrise Academy\""));
        assertTrue(h.contains(">Sunrise Academy</td>"));
        assertTrue(h.contains("border-bottom:3px solid #0a7"));
    }

    @Test
    void headerFallsBackToNameOnlyAndToNothing() {
        String nameOnly = MonthlyPaymentExportService.brandHeaderHtml("Sunrise Academy", "", "#0a7");
        assertTrue(!nameOnly.contains("<img"));
        assertTrue(nameOnly.contains("Sunrise Academy"));
        assertEquals("", MonthlyPaymentExportService.brandHeaderHtml("", null, "#0a7"));
        assertTrue(MonthlyPaymentExportService.brandHeaderHtml(null, "https://x/l.png", "#0a7").contains("<img"));
    }

    @Test
    void anInstituteNameCannotInjectMarkupOrBreakOutOfAnAttribute() {
        String h = MonthlyPaymentExportService.brandHeaderHtml("A<script>x</script>\"B", "https://x/l.png\" onerror=\"x", "red;background:url(x)");
        assertTrue(!h.contains("<script>"));
        assertTrue(!h.contains("onerror=\"x"));
        assertTrue(h.contains("#007bff")); // an unsafe colour falls back
        assertEquals("#007bff", MonthlyPaymentExportService.safeColor("javascript:alert(1)"));
        assertEquals("#0a7", MonthlyPaymentExportService.safeColor("#0a7"));
    }

    @Test
    void footerListsOnlyThePartsThatExist() {
        String f = MonthlyPaymentExportService.brandFooterHtml("Sunrise Academy", "12 Main Road, Pune", "9876543210", "hello@sunrise.example", "");
        assertTrue(f.contains("Sunrise Academy"));
        assertTrue(f.contains("12 Main Road, Pune"));
        assertTrue(f.contains("9876543210 &middot; hello@sunrise.example"));
        // contact falling back to the email must not print the email twice
        String same = MonthlyPaymentExportService.brandFooterHtml("S", "", "hello@sunrise.example", "hello@sunrise.example", "");
        assertEquals(1, same.split("hello@sunrise.example", -1).length - 1);
        assertEquals("", MonthlyPaymentExportService.brandFooterHtml("", "", "", "", ""));
    }
}
