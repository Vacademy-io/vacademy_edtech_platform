package vacademy.io.admin_core_service.features.workflow.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.invoice.dto.PaymentLogInvoiceDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceBulkExportService;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.invoice.util.CourseFormatResolver;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification_service.utils.StripeInvoiceEmailBody;
import vacademy.io.admin_core_service.features.user_subscription.dto.BillingSummaryRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.BillingSummaryResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.OutstandingLearnerDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogFilterRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogSummaryResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogWithUserPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.UserPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.media.dto.FileDetailsDTO;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Backs the {@code fetch_monthly_payment_export} workflow query (the key predates the other report
 * types and stays so saved automations keep working): a payments report for a window, as the
 * numbers an admin wants in a mail plus the same exports Manage Payments offers.
 *
 * <p>{@code report} picks what is reported — SUMMARY (paid / pending / failed / abandoned + the
 * Invoices ZIP + the payments CSV), PAID, FAILED, PENDING, ABANDONED (the same numbers, with the
 * CSV narrowed to that status) or DUE (instalments overdue and coming up, as of today).
 * {@code period} picks the window: TODAY, PREVIOUS_DAY, LAST_N_DAYS, PREVIOUS_HALF_MONTH,
 * PREVIOUS_MONTH or PREVIOUS_N_MONTHS, all in the institute's zone.
 *
 * <p>Status counting mirrors the Manage Payments cards (see {@link #bucketize}), so a mailed
 * number is the number on the screen. Files go to the PRIVATE bucket and come back as time-limited
 * links, never attached or made public: they name learners, and a month of invoice PDFs is far too
 * large for a mail. Each part is best-effort: a failed upload leaves that link blank and the
 * numbers still arrive, rather than failing the whole run and sending nothing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonthlyPaymentExportService {

    /** Presigned links cannot outlive 7 days on S3. */
    static final int LINK_EXPIRY_DAYS = 7;

    private static final String DEFAULT_ZONE = "Asia/Kolkata";
    private static final int CSV_PAGE_SIZE = 500;
    /** InvoiceService.getInvoicesForPaymentLogs silently drops ids past 500, so ask in slices of this. */
    private static final int INVOICE_LOOKUP_BATCH = 500;
    /** Same ceiling as the browser export (20 x 500); beyond this the CSV says it is partial. */
    private static final int CSV_MAX_PAGES = 20;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE_ONLY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_SHORT = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    /**
     * "All time" starts here. No payment can predate the platform, so one fixed floor avoids a
     * lookup for the first payment of each institute; it is never shown (see {@link Window#allTime}).
     */
    static final LocalDate ALL_TIME_FLOOR = LocalDate.of(2020, 1, 1);

    private static final Pattern LAST_DAYS = Pattern.compile("LAST_(\\d{1,3})_DAYS");
    private static final Pattern PREVIOUS_MONTHS = Pattern.compile("PREVIOUS_(\\d{1,2})_MONTHS?");

    private final PaymentLogService paymentLogService;
    private final InvoiceBulkExportService invoiceBulkExportService;
    private final InvoiceService invoiceService;
    private final MediaService mediaService;
    private final InstituteRepository instituteRepository;
    private final InstituteSettingService instituteSettingService;
    private final CourseFormatResolver courseFormatResolver;

    /** What one run reports. {@code bucket} narrows the CSV to that Manage Payments tab. */
    enum Report {
        SUMMARY("Payments summary", null, true),
        PAID("Paid payments", "paid", true),
        FAILED("Failed payments", "failed", false),
        PENDING("Pending payments", "pending", false),
        ABANDONED("Abandoned checkouts", "abandoned", false),
        DUE("Instalments due", null, false);

        final String title;
        final String bucket;
        /** Whether the Invoices ZIP is built unless the caller says otherwise. */
        final boolean zipByDefault;

        Report(String title, String bucket, boolean zipByDefault) {
            this.title = title;
            this.bucket = bucket;
            this.zipByDefault = zipByDefault;
        }

        static Report of(String raw) {
            if (raw == null) return SUMMARY;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new VacademyException("Unknown report '" + raw + "'. Use SUMMARY, PAID, FAILED, "
                        + "PENDING, ABANDONED or DUE.");
            }
        }
    }

    /** A reporting window in the institute's zone: {@code [startDate, endDateExclusive)}. */
    record Window(LocalDate startDate, LocalDate endDateExclusive, ZoneId zone, String label, boolean allTime) {

        Window(LocalDate startDate, LocalDate endDateExclusive, ZoneId zone, String label) {
            this(startDate, endDateExclusive, zone, label, false);
        }

        /** "2026-11-01_to_2026-11-30", or "all-time_to_2026-12-09" so a file never shows the floor date. */
        String fileRange() {
            String end = endDateExclusive.minusDays(1).toString();
            return allTime ? "all-time_to_" + end : startDate + "_to_" + end;
        }

        /** UTC wall-clock start, the shape the payment and invoice filters take. */
        LocalDateTime startUtc() {
            return startDate.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        }

        /** Last second of the window in UTC — both filters treat their end bound as inclusive. */
        LocalDateTime endUtc() {
            return endDateExclusive.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC)
                    .toLocalDateTime().minusSeconds(1);
        }
    }

    /**
     * Tokens (case-insensitive): TODAY (so far), PREVIOUS_DAY, LAST_N_DAYS (the N days ending
     * yesterday), PREVIOUS_HALF_MONTH (the 16th to month end, or the 1st to the 15th, whichever
     * half just finished), PREVIOUS_MONTH, PREVIOUS_N_MONTHS (whole calendar months ending last
     * month), ALL_TIME (the very first payment up to yesterday). Default PREVIOUS_MONTH. An explicit {@code from}/{@code to} (both inclusive) wins.
     */
    static Window resolveWindow(String period, LocalDate from, LocalDate to, LocalDate today, ZoneId zone) {
        if (from != null && to != null) {
            if (to.isBefore(from)) {
                throw new VacademyException("endDate must not be before startDate");
            }
            return window(from, to.plusDays(1), zone);
        }
        String p = period == null || period.isBlank() ? "PREVIOUS_MONTH" : period.trim().toUpperCase(Locale.ROOT);
        LocalDate firstOfThisMonth = today.withDayOfMonth(1);
        switch (p) {
            case "TODAY":
                return window(today, today.plusDays(1), zone);
            case "PREVIOUS_DAY":
            case "YESTERDAY":
                return window(today.minusDays(1), today, zone);
            case "ALL_TIME":
                return new Window(ALL_TIME_FLOOR, today, zone, "All time, up to " + DAY.format(today.minusDays(1)), true);
            case "PREVIOUS_MONTH":
                return window(firstOfThisMonth.minusMonths(1), firstOfThisMonth, zone);
            case "PREVIOUS_HALF_MONTH":
                return today.getDayOfMonth() <= 15
                        ? window(firstOfThisMonth.minusMonths(1).withDayOfMonth(16), firstOfThisMonth, zone)
                        : window(firstOfThisMonth, firstOfThisMonth.withDayOfMonth(16), zone);
            default:
                break;
        }
        Matcher days = LAST_DAYS.matcher(p);
        if (days.matches()) {
            int n = Integer.parseInt(days.group(1));
            if (n < 1 || n > 366) throw new VacademyException("LAST_N_DAYS needs N between 1 and 366");
            return window(today.minusDays(n), today, zone);
        }
        Matcher months = PREVIOUS_MONTHS.matcher(p);
        if (months.matches()) {
            int n = Integer.parseInt(months.group(1));
            if (n < 1 || n > 24) throw new VacademyException("PREVIOUS_N_MONTHS needs N between 1 and 24");
            return window(firstOfThisMonth.minusMonths(n), firstOfThisMonth, zone);
        }
        throw new VacademyException("Unknown period '" + period + "'");
    }

    private static Window window(LocalDate start, LocalDate endExclusive, ZoneId zone) {
        return new Window(start, endExclusive, zone, labelFor(start, endExclusive));
    }

    /** "10 Dec 2026", "November 2026", "Sep 2026 – Nov 2026" or "3 Dec 2026 – 9 Dec 2026". */
    static String labelFor(LocalDate start, LocalDate endExclusive) {
        LocalDate last = endExclusive.minusDays(1);
        if (start.equals(last)) return DAY.format(start);
        boolean wholeMonths = start.getDayOfMonth() == 1 && endExclusive.getDayOfMonth() == 1;
        if (wholeMonths) {
            LocalDate lastMonth = last.withDayOfMonth(1);
            return start.equals(lastMonth) ? MONTH.format(start)
                    : MONTH_SHORT.format(start) + " – " + MONTH_SHORT.format(lastMonth);
        }
        return DAY.format(start) + " – " + DAY.format(last);
    }

    // ── Entry point ─────────────────────────────────────────────────────────

    public Map<String, Object> build(Map<String, Object> params) {
        String instituteId = str(params.get("instituteId"));
        if (instituteId == null) {
            return Map.of("error", "instituteId is required");
        }
        Report report = Report.of(str(params.get("report")));
        ZoneId zone = zoneOf(str(params.get("timezone")));
        LocalDate today = LocalDate.now(zone);

        Map<String, Object> out = defaults(report);
        addBrand(out, instituteId);
        if (report == Report.DUE) {
            out.put("periodLabel", "As of " + DAY.format(today));
            out.put("periodStart", today.toString());
            out.put("periodEnd", today.toString());
            addDue(out, instituteId, zone);
            out.put("hasPaymentsCsv", str(out.get("paymentsCsvUrl")) != null);
            out.put("downloadsHtml", downloadsHtml(out));
            return out;
        }

        Window window = resolveWindow(
                str(params.get("period")),
                parseDate(params.get("startDate")),
                parseDate(params.get("endDate")),
                today, zone);
        boolean wantZip = flag(params.get("includeInvoiceZip"), report.zipByDefault);
        boolean wantCsv = flag(params.get("includePaymentsCsv"), true);
        // The automation form's "show the time" tick; off = the CSV's date column has the day only.
        boolean withTime = flag(params.get("includeTime"), true);

        out.put("periodLabel", window.label());
        out.put("periodStart", window.allTime() ? "" : window.startDate().toString());
        out.put("periodEnd", window.endDateExclusive().minusDays(1).toString());

        PaymentLogFilterRequestDTO filter = PaymentLogFilterRequestDTO.builder()
                .instituteId(instituteId)
                .startDateInUtc(window.startUtc())
                .endDateInUtc(window.endUtc())
                .groupPayments(true)
                .build();

        addSummary(out, filter, report);

        if (wantZip) {
            addInvoiceZip(out, instituteId, window);
        }
        out.put("hasInvoiceZip", str(out.get("invoiceZipUrl")) != null);

        if (wantCsv) {
            // The list follows the report's tab (Failed shows failed rows); the summary above does not.
            PaymentLogFilterRequestDTO listFilter = report.bucket == null ? filter
                    : PaymentLogFilterRequestDTO.builder()
                            .instituteId(filter.getInstituteId())
                            .startDateInUtc(filter.getStartDateInUtc())
                            .endDateInUtc(filter.getEndDateInUtc())
                            .groupPayments(true)
                            .statusBucket(report.bucket)
                            .build();
            addPaymentsCsv(out, listFilter, instituteId, window, withTime);
        }
        out.put("hasPaymentsCsv", str(out.get("paymentsCsvUrl")) != null);
        out.put("downloadsHtml", downloadsHtml(out));
        return out;
    }

    /** Every key a template can read, present from the start so an unused one renders as 0 or blank. */
    private static Map<String, Object> defaults(Report report) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reportKey", report.name());
        out.put("reportTitle", report.title);
        out.put("periodLabel", "");
        out.put("periodStart", "");
        out.put("periodEnd", "");
        out.put("linkValidDays", LINK_EXPIRY_DAYS);
        for (String s : List.of("total", "paid", "pending", "failed", "abandoned", "focus")) {
            out.put(s + "Count", 0L);
            out.put(s + "Amount", "0");
        }
        out.put("totalPayments", 0L);
        out.put("invoiceCount", 0);
        out.put("invoiceZipUrl", "");
        out.put("hasInvoiceZip", false);
        out.put("paymentsCsvUrl", "");
        out.put("paymentsCsvRows", 0);
        out.put("paymentsCsvPartial", false);
        out.put("hasPaymentsCsv", false);
        out.put("dueAmount", "0");
        out.put("dueLearners", 0L);
        out.put("upcomingAmount", "0");
        out.put("upcomingLearners", 0L);
        out.put("upcomingDays", 0);
        out.put("outstandingAmount", "0");
        out.put("outstandingLearners", 0L);
        out.put("nextDueDate", "");
        out.put("downloadsHtml", "");
        // Branding blocks for the mail: filled by addBrand, blank when the institute cannot be read.
        for (String k : List.of("instituteLogoUrl", "instituteThemeColor", "instituteAddress", "instituteContact",
                "instituteEmail", "instituteWebsite", "brandHeaderHtml", "brandFooterHtml")) {
            out.put(k, "");
        }
        return out;
    }

    // ── Branding ────────────────────────────────────────────────────────────

    /**
     * The institute's name, logo, theme colour and contact lines, and a ready-made header and
     * footer for the mail. The logo is the permanent public link (a signed link would stop working
     * the day after the mail is sent and the logo would vanish from the inbox). Best-effort: a
     * missing institute or logo leaves those parts blank and the report still goes out.
     */
    private void addBrand(Map<String, Object> out, String instituteId) {
        try {
            Institute inst = instituteRepository.findById(instituteId).orElse(null);
            if (inst == null) return;
            String name = nz(inst.getInstituteName());
            String logo = logoUrl(inst);
            String color = safeColor(StripeInvoiceEmailBody.getThemeColorHex(inst.getInstituteThemeCode()));
            String contact = str(inst.getMobileNumber()) != null ? inst.getMobileNumber() : nz(inst.getEmail());
            out.put("instituteLogoUrl", logo);
            out.put("instituteThemeColor", color);
            out.put("instituteAddress", nz(inst.getAddress()));
            out.put("instituteContact", contact);
            out.put("instituteEmail", nz(inst.getEmail()));
            out.put("instituteWebsite", nz(inst.getWebsiteUrl()));
            out.put("brandHeaderHtml", brandHeaderHtml(name, logo, color));
            out.put("brandFooterHtml", brandFooterHtml(name, nz(inst.getAddress()), contact,
                    nz(inst.getEmail()), nz(inst.getWebsiteUrl())));
        } catch (Exception e) {
            log.warn("[payment-report] branding unavailable for institute {}: {}", instituteId, e.getMessage());
        }
    }

    private String logoUrl(Institute inst) {
        if (str(inst.getLogoFileId()) == null) return "";
        try {
            String permanent = str(mediaService.getFilePublicUrlByIdWithoutExpiry(inst.getLogoFileId()));
            if (permanent != null) return permanent;
        } catch (Exception e) {
            log.debug("[payment-report] permanent logo link failed, trying a signed one", e);
        }
        try {
            return nz(mediaService.getFileUrlById(inst.getLogoFileId()));
        } catch (Exception e) {
            return "";
        }
    }

    /** Only a plain hex colour is allowed into a style attribute. */
    static String safeColor(String c) {
        return c != null && c.matches("#[0-9a-fA-F]{3,8}") ? c : "#007bff";
    }

    /** Logo and name on a line, with a rule in the institute's colour underneath. Blank with neither. */
    static String brandHeaderHtml(String name, String logoUrl, String color) {
        boolean hasLogo = str(logoUrl) != null;
        boolean hasName = str(name) != null;
        if (!hasLogo && !hasName) return "";
        StringBuilder sb = new StringBuilder("<table role=\"presentation\" width=\"100%\" cellspacing=\"0\" cellpadding=\"0\" "
                + "style=\"border-bottom:3px solid ").append(safeColor(color)).append(";margin-bottom:20px\"><tr>");
        if (hasLogo) {
            sb.append("<td style=\"padding:0 12px 12px 0;width:1%\"><img src=\"").append(escAttr(logoUrl))
                    .append("\" alt=\"").append(escAttr(nz(name)))
                    .append("\" style=\"max-height:48px;max-width:160px;display:block\" /></td>");
        }
        if (hasName) {
            sb.append("<td style=\"padding:0 0 12px 0;font-family:Arial,sans-serif;font-size:18px;font-weight:bold;"
                    + "color:#1a1a1a\">").append(escText(name)).append("</td>");
        }
        return sb.append("</tr></table>").toString();
    }

    /** Name, address and contact lines in small grey type; only the parts that exist. */
    static String brandFooterHtml(String name, String address, String contact, String email, String website) {
        List<String> lines = new ArrayList<>();
        if (str(name) != null) lines.add("<strong style=\"color:#444\">" + escText(name) + "</strong>");
        if (str(address) != null) lines.add(escText(address));
        List<String> reach = new ArrayList<>();
        if (str(contact) != null) reach.add(escText(contact));
        if (str(email) != null && !email.equals(contact)) reach.add(escText(email));
        if (str(website) != null) reach.add(escText(website));
        if (!reach.isEmpty()) lines.add(String.join(" &middot; ", reach));
        if (lines.isEmpty()) return "";
        return "<div style=\"margin-top:32px;padding-top:12px;border-top:1px solid #e5e7eb;"
                + "font-family:Arial,sans-serif;font-size:12px;line-height:1.6;color:#888\">"
                + String.join("<br>", lines) + "</div>";
    }

    private static String escText(String v) {
        return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ── Numbers ─────────────────────────────────────────────────────────────

    /** Count and per-currency amount of one card. */
    static final class Tally {
        long count;
        final Map<String, Double> byCurrency = new LinkedHashMap<>();

        void add(long n, double amount, String currency) {
            count += n;
            if (amount != 0d) {
                byCurrency.merge(currency == null || currency.isBlank() ? "UNSPECIFIED" : currency, amount, Double::sum);
            }
        }
    }

    record Buckets(Tally total, Tally paid, Tally failed, Tally pending, Tally abandoned) {
    }

    /**
     * The Manage Payments card rules (paymentSummary.ts, summaryFromStatusTotals): cancelled and
     * retried rows count nowhere; PAID, FAILED and ABANDONED are their own cards (a checkout the
     * gateway refunded, GATEWAY_REFUNDED, counts as abandoned); every other
     * status is pending, except an unsettled record on a dead enrolment, which is abandoned.
     */
    static Buckets bucketize(List<PaymentLogSummaryResponseDTO.StatusTotal> totals) {
        Buckets b = new Buckets(new Tally(), new Tally(), new Tally(), new Tally(), new Tally());
        if (totals == null) return b;
        for (PaymentLogSummaryResponseDTO.StatusTotal t : totals) {
            String status = t.getStatus() == null ? "" : t.getStatus().toUpperCase(Locale.ROOT);
            if ("CANCELLED".equals(status) || "RETRIED".equals(status)) continue;
            b.total().add(t.getCount(), t.getAmount(), t.getCurrency());
            Tally target = switch (status) {
                case "PAID" -> b.paid();
                case "FAILED" -> b.failed();
                case "ABANDONED", "GATEWAY_REFUNDED" -> b.abandoned();
                default -> t.isDueEligible() ? b.pending() : b.abandoned();
            };
            target.add(t.getCount(), t.getAmount(), t.getCurrency());
        }
        return b;
    }

    private void addSummary(Map<String, Object> out, PaymentLogFilterRequestDTO filter, Report report) {
        try {
            Buckets b = bucketize(paymentLogService.getPaymentLogSummary(filter).getStatusTotals());
            put(out, "total", b.total());
            put(out, "paid", b.paid());
            put(out, "pending", b.pending());
            put(out, "failed", b.failed());
            put(out, "abandoned", b.abandoned());
            put(out, "focus", switch (report) {
                case FAILED -> b.failed();
                case PENDING -> b.pending();
                case ABANDONED -> b.abandoned();
                default -> b.paid();
            });
            out.put("totalPayments", b.total().count);
        } catch (Exception e) {
            log.error("[payment-report] summary failed for institute {}", filter.getInstituteId(), e);
            out.put("summaryError", "Payment numbers could not be loaded");
        }
    }

    private static void put(Map<String, Object> out, String prefix, Tally t) {
        out.put(prefix + "Count", t.count);
        out.put(prefix + "Amount", amounts(t.byCurrency));
    }

    // ── Instalments due ─────────────────────────────────────────────────────

    /** The Due / Upcoming / Outstanding cards, as of now, plus the list of learners who are overdue. */
    private void addDue(Map<String, Object> out, String instituteId, ZoneId zone) {
        BillingSummaryRequestDTO request = BillingSummaryRequestDTO.builder().instituteId(instituteId).build();
        try {
            BillingSummaryResponseDTO b = paymentLogService.getBillingSummary(request);
            String cur = b.getCurrency() == null || b.getCurrency().isBlank() ? "UNSPECIFIED" : b.getCurrency();
            out.put("dueAmount", money(cur, nz(b.getDue())));
            out.put("dueLearners", nz(b.getLearnersOwing()));
            out.put("upcomingAmount", money(cur, nz(b.getUpcoming())));
            out.put("upcomingLearners", nz(b.getLearnersUpcoming()));
            out.put("upcomingDays", b.getUpcomingDays() == null ? 0 : b.getUpcomingDays());
            out.put("outstandingAmount", money(cur, nz(b.getOutstanding())));
            out.put("outstandingLearners", nz(b.getLearnersOutstanding()));
            out.put("nextDueDate", b.getNextDueDate() == null ? "" : String.valueOf(b.getNextDueDate()));
            out.put("focusCount", nz(b.getLearnersOwing()));
            out.put("focusAmount", money(cur, nz(b.getDue())));
        } catch (Exception e) {
            log.error("[payment-report] billing summary failed for institute {}", instituteId, e);
            out.put("summaryError", "Instalment numbers could not be loaded");
            return;
        }

        File tmp = null;
        try {
            List<OutstandingLearnerDTO> rows = new ArrayList<>();
            boolean partial = false;
            for (int page = 0; page < CSV_MAX_PAGES; page++) {
                Page<OutstandingLearnerDTO> p = paymentLogService.getOutstandingLearners(request, page, CSV_PAGE_SIZE);
                rows.addAll(p.getContent());
                if (page + 1 >= p.getTotalPages()) break;
                if (page + 1 == CSV_MAX_PAGES) partial = true;
            }
            out.put("paymentsCsvRows", rows.size());
            out.put("paymentsCsvPartial", partial);
            if (rows.isEmpty()) return;
            tmp = File.createTempFile("due-learners-", ".csv");
            Files.writeString(tmp.toPath(), toDueCsv(rows), StandardCharsets.UTF_8);
            out.put("paymentsCsvUrl", uploadAndLink(tmp, "instalments-due-" + LocalDate.now(zone) + ".csv", "text/csv"));
        } catch (Exception e) {
            log.error("[payment-report] due learners CSV failed for institute {}", instituteId, e);
            out.put("paymentsNote", "The list of learners with dues could not be prepared");
        } finally {
            deleteQuietly(tmp);
        }
    }

    static String toDueCsv(List<OutstandingLearnerDTO> rows) {
        StringBuilder sb = new StringBuilder().append('\uFEFF');
        sb.append("Learner,Email,Mobile Number,Course / Membership,Payment Type,Plan Status,"
                + "Billed,Paid,Overdue,Upcoming,Next Due Date,Currency\n");
        for (OutstandingLearnerDTO r : rows) {
            appendRow(sb,
                    nz(r.getFullName()), nz(r.getEmail()), nz(r.getMobileNumber()), nz(r.getCourseName()),
                    nz(r.getPaymentType()), nz(r.getPlanStatus()),
                    num(r.getBilled()), num(r.getPaid()), num(r.getDue()), num(r.getUpcoming()),
                    r.getNextDueDate() == null ? "" : r.getNextDueDate().toString(), nz(r.getCurrency()));
        }
        return sb.toString();
    }

    // ── Course format and HSN/SAC ───────────────────────────────────────────

    private Institute findInstitute(String instituteId) {
        try {
            return instituteRepository.findById(instituteId).orElse(null);
        } catch (Exception e) {
            log.warn("[payment-report] institute {} unavailable: {}", instituteId, e.getMessage());
            return null;
        }
    }

    /** INVOICE_SETTING.country.hsnSacCode, the code the institute's invoices print; blank when unset. */
    private String hsnSacCodeOf(Institute institute) {
        if (institute == null) return "";
        try {
            Object data = instituteSettingService.getSettingData(institute, "INVOICE_SETTING");
            if (data instanceof Map<?, ?> settings && settings.get("country") instanceof Map<?, ?> country) {
                return nz(str(country.get("hsnSacCode")));
            }
        } catch (Exception e) {
            log.warn("[payment-report] HSN/SAC code unavailable for institute {}: {}", institute.getId(), e.getMessage());
        }
        return "";
    }

    /**
     * Course format label per enroll invite in the rows, resolved the way the invoice resolves it
     * (CourseFormatResolver), once per invite. Empty when the institute has not opted in.
     */
    private Map<String, String> courseFormatsFor(Institute institute, List<PaymentLogWithUserPlanDTO> rows) {
        Map<String, String> byInvite = new HashMap<>();
        String siteTag = courseFormatResolver.siteTagOf(institute);
        if (siteTag == null) return byInvite;
        for (PaymentLogWithUserPlanDTO r : rows) {
            for (String id : enrollInviteIdsOf(r)) {
                byInvite.computeIfAbsent(id,
                        inviteId -> courseFormatResolver.labelForEnrollInvite(institute, siteTag, inviteId));
            }
        }
        return byInvite;
    }

    // ── Invoices ZIP ────────────────────────────────────────────────────────

    private void addInvoiceZip(Map<String, Object> out, String instituteId, Window window) {
        InvoiceBulkExportService.ExportPlan plan;
        try {
            plan = invoiceBulkExportService.plan(instituteId, window.startUtc(), window.endUtc());
        } catch (VacademyException e) {
            // "No invoices in this period" is a normal period, "too many" is a real limit: say which.
            out.put("invoiceNote", e.getMessage());
            return;
        } catch (Exception e) {
            log.error("[payment-report] invoice plan failed for institute {}", instituteId, e);
            out.put("invoiceNote", "Invoices could not be loaded");
            return;
        }
        out.put("invoiceCount", plan.included().size());

        File tmp = null;
        try {
            tmp = File.createTempFile("report-invoices-", ".zip");
            try (OutputStream os = Files.newOutputStream(tmp.toPath())) {
                invoiceBulkExportService.writeZip(plan, os);
            }
            String name = "invoices-" + window.fileRange() + ".zip";
            out.put("invoiceZipUrl", uploadAndLink(tmp, name, "application/zip"));
        } catch (Exception e) {
            log.error("[payment-report] invoice ZIP failed for institute {}", instituteId, e);
            out.put("invoiceNote", "The invoices ZIP could not be prepared");
        } finally {
            deleteQuietly(tmp);
        }
    }

    // ── Payments CSV ────────────────────────────────────────────────────────

    private void addPaymentsCsv(Map<String, Object> out, PaymentLogFilterRequestDTO filter,
                                String instituteId, Window window, boolean withTime) {
        File tmp = null;
        try {
            List<PaymentLogWithUserPlanDTO> rows = new ArrayList<>();
            boolean partial = false;
            for (int page = 0; page < CSV_MAX_PAGES; page++) {
                Page<PaymentLogWithUserPlanDTO> p = paymentLogService.getPaymentLogsForInstitute(filter, page, CSV_PAGE_SIZE);
                rows.addAll(p.getContent());
                if (page + 1 >= p.getTotalPages()) break;
                if (page + 1 == CSV_MAX_PAGES) partial = true;
            }
            Map<String, String> invoiceNumbers = invoiceNumbersFor(instituteId, rows);
            // A free course (amount 0) gets no invoice, so it is not a sale to list. A 0 row that
            // does have an invoice stays, so the list always matches the Invoices ZIP.
            rows.removeIf(r -> isUninvoicedZero(r, invoiceNumbers));
            out.put("paymentsCsvRows", rows.size());
            out.put("paymentsCsvPartial", partial);
            if (rows.isEmpty()) return;

            Institute institute = findInstitute(instituteId);
            CsvColumns columns = new CsvColumns(withTime, hsnSacCodeOf(institute), courseFormatsFor(institute, rows));
            tmp = File.createTempFile("report-payments-", ".csv");
            Files.writeString(tmp.toPath(),
                    toCsv(rows, window.zone(), invoiceNumbers, columns), StandardCharsets.UTF_8);
            String name = "payments-" + window.fileRange() + ".csv";
            out.put("paymentsCsvUrl", uploadAndLink(tmp, name, "text/csv"));
        } catch (Exception e) {
            log.error("[payment-report] payments CSV failed for institute {}", instituteId, e);
            out.put("paymentsNote", "The payments CSV could not be prepared");
        } finally {
            deleteQuietly(tmp);
        }
    }

    /**
     * Invoice number per payment log id, from the same lookup the Manage Payments Invoice column
     * uses, so a mailed number is the number on screen. Rows that are themselves an invoice carry
     * theirs inline and are skipped. Best-effort: if the lookup fails the CSV still goes out, with
     * the Invoice Number column blank, rather than failing the whole report.
     */
    private Map<String, String> invoiceNumbersFor(String instituteId, List<PaymentLogWithUserPlanDTO> rows) {
        Map<String, String> byLog = new HashMap<>();
        try {
            List<String> ids = rows.stream()
                    .filter(r -> r.getInvoice() == null && r.getPaymentLog() != null && r.getPaymentLog().getId() != null)
                    .map(r -> r.getPaymentLog().getId())
                    .distinct()
                    .toList();
            for (int from = 0; from < ids.size(); from += INVOICE_LOOKUP_BATCH) {
                List<String> slice = ids.subList(from, Math.min(from + INVOICE_LOOKUP_BATCH, ids.size()));
                for (PaymentLogInvoiceDTO inv : invoiceService.getInvoicesForPaymentLogs(instituteId, slice)) {
                    if (inv.getPaymentLogId() != null && str(inv.getInvoiceNumber()) != null) {
                        byLog.put(inv.getPaymentLogId(), inv.getInvoiceNumber());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[payment-report] invoice numbers unavailable for institute {}: {}", instituteId, e.getMessage());
        }
        return byLog;
    }

    /**
     * What the payments CSV needs beyond the rows. {@code withTime} false prints the day only;
     * {@code hsnSacCode} is the institute's invoice HSN/SAC code (blank when it has none);
     * {@code formatByInvite} maps an enroll invite id to its course format label (empty unless the
     * institute set INVOICE_SETTING.courseFormatSiteTag).
     */
    record CsvColumns(boolean withTime, String hsnSacCode, Map<String, String> formatByInvite) {
        static final CsvColumns DEFAULT = new CsvColumns(true, "", Map.of());
    }

    static String toCsv(List<PaymentLogWithUserPlanDTO> rows, ZoneId zone) {
        return toCsv(rows, zone, Map.of(), CsvColumns.DEFAULT);
    }

    static String toCsv(List<PaymentLogWithUserPlanDTO> rows, ZoneId zone, Map<String, String> invoiceNumbers) {
        return toCsv(rows, zone, invoiceNumbers, CsvColumns.DEFAULT);
    }

    /**
     * The payments list as a sales register: one row per payment with its course format, invoice
     * number and HSN/SAC code. {@code invoiceNumbers} maps payment log id to its invoice number; a
     * row that is itself an invoice uses its own.
     */
    static String toCsv(List<PaymentLogWithUserPlanDTO> rows, ZoneId zone, Map<String, String> invoiceNumbers,
                        CsvColumns columns) {
        StringBuilder sb = new StringBuilder().append('\uFEFF'); // BOM so Excel reads UTF-8 names correctly
        sb.append(columns.withTime() ? "Date & Time" : "Date")
                .append(",User Name,Email,Mobile Number,Amount,Currency,Payment Status,"
                        + "Course Format,Invoice Number,HSN/SAC,Course / Membership,Transaction ID\n");
        for (PaymentLogWithUserPlanDTO r : rows) {
            PaymentLogDTO log = r.getPaymentLog();
            String status = r.getCurrentPaymentStatus() != null ? r.getCurrentPaymentStatus()
                    : log == null ? "" : nz(log.getPaymentStatus());
            String course = r.getUserPlan() != null && r.getUserPlan().getEnrollInvite() != null
                    ? nz(r.getUserPlan().getEnrollInvite().getName()) : "";
            String invoiceNumber = invoiceNumberOf(r, invoiceNumbers);
            Date when = log == null ? null : log.getCreatedAt() != null ? log.getCreatedAt() : log.getDate();
            appendRow(sb,
                    columns.withTime() ? stamp(when, zone) : day(when, zone),
                    r.getUser() == null ? "" : nz(r.getUser().getFullName()),
                    r.getUser() == null ? "" : nz(r.getUser().getEmail()),
                    r.getUser() == null ? "" : nz(r.getUser().getMobileNumber()),
                    log == null || log.getPaymentAmount() == null ? "" : String.valueOf(log.getPaymentAmount()),
                    log == null ? "" : nz(log.getCurrency()),
                    status,
                    courseFormatOf(r, columns.formatByInvite()),
                    invoiceNumber,
                    nz(columns.hsnSacCode()),
                    course,
                    log == null ? "" : nz(log.getTransactionId()));
        }
        return sb.toString();
    }

    private static void appendRow(StringBuilder sb, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(cell(cells[i]));
        }
        sb.append('\n');
    }

    /** RFC 4180 quoting, plus a leading quote on formula starters so a name cannot run in Excel. */
    static String cell(String v) {
        String s = v == null ? "" : v;
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !isNumber(s)) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }

    private static boolean isNumber(String s) {
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String stamp(Date d, ZoneId zone) {
        return d == null ? "" : STAMP.format(d.toInstant().atZone(zone));
    }

    private static String day(Date d, ZoneId zone) {
        return d == null ? "" : DATE_ONLY.format(d.toInstant().atZone(zone));
    }

    /** A payment of exactly 0 (a free course). A row with no amount is not one. */
    static boolean isZeroAmount(PaymentLogWithUserPlanDTO r) {
        PaymentLogDTO log = r == null ? null : r.getPaymentLog();
        return log != null && log.getPaymentAmount() != null && log.getPaymentAmount() == 0d;
    }

    /** The row's invoice number: its own when the row is an invoice, else the looked-up one; blank when none. */
    static String invoiceNumberOf(PaymentLogWithUserPlanDTO r, Map<String, String> invoiceNumbers) {
        if (r.getInvoice() != null) return nz(r.getInvoice().getInvoiceNumber());
        PaymentLogDTO log = r.getPaymentLog();
        return log == null || log.getId() == null || invoiceNumbers == null ? "" : nz(invoiceNumbers.get(log.getId()));
    }

    /** A 0 payment with no invoice: a free course, left out of the payments list. */
    static boolean isUninvoicedZero(PaymentLogWithUserPlanDTO r, Map<String, String> invoiceNumbers) {
        return isZeroAmount(r) && invoiceNumberOf(r, invoiceNumbers).isEmpty();
    }

    /** The enroll invites a row paid for: each course of a grouped payment, else its own plan's. */
    static Set<String> enrollInviteIdsOf(PaymentLogWithUserPlanDTO r) {
        Set<String> ids = new LinkedHashSet<>();
        List<PaymentLogWithUserPlanDTO> lines = r.getGroupLines() != null && !r.getGroupLines().isEmpty()
                ? r.getGroupLines() : List.of(r);
        for (PaymentLogWithUserPlanDTO line : lines) {
            UserPlanDTO plan = line == null ? null : line.getUserPlan();
            if (plan == null) continue;
            String id = plan.getEnrollInvite() != null && str(plan.getEnrollInvite().getId()) != null
                    ? plan.getEnrollInvite().getId() : str(plan.getEnrollInviteId());
            if (id != null) ids.add(id);
        }
        return ids;
    }

    /** "E-books" or "E-books, Live sessions" for a row; blank when no course has a format. */
    static String courseFormatOf(PaymentLogWithUserPlanDTO r, Map<String, String> formatByInvite) {
        if (formatByInvite == null || formatByInvite.isEmpty()) return "";
        Set<String> labels = new LinkedHashSet<>();
        for (String id : enrollInviteIdsOf(r)) {
            String label = str(formatByInvite.get(id));
            if (label == null) continue;
            for (String part : label.split(",")) {
                if (str(part) != null) labels.add(part.trim());
            }
        }
        return String.join(", ", labels);
    }

    // ── Mail block ──────────────────────────────────────────────────────────

    /**
     * Ready-to-paste mail block: one button-style link per file that exists, the expiry note, or a
     * plain "nothing this period" line. Built here so a template needs no conditional logic and a
     * blank link can never appear as a dead button.
     */
    static String downloadsHtml(Map<String, Object> out) {
        boolean due = "DUE".equals(str(out.get("reportKey")));
        String style = "display:inline-block;padding:10px 16px;margin:4px 0;background:#2563eb;"
                + "color:#ffffff;text-decoration:none;border-radius:6px;font-size:14px";
        StringBuilder sb = new StringBuilder();
        String zip = str(out.get("invoiceZipUrl"));
        String csv = str(out.get("paymentsCsvUrl"));
        if (zip != null) {
            sb.append("<p style=\"margin:8px 0\"><a href=\"").append(escAttr(zip)).append("\" style=\"")
                    .append(style).append("\">Download invoices (ZIP) &ndash; ")
                    .append(out.get("invoiceCount")).append(" invoices</a></p>");
        }
        if (csv != null) {
            sb.append("<p style=\"margin:8px 0\"><a href=\"").append(escAttr(csv)).append("\" style=\"")
                    .append(style).append("\">")
                    .append(due ? "Download learners with dues (CSV) &ndash; " : "Download payments (CSV) &ndash; ")
                    .append(out.get("paymentsCsvRows")).append(due ? " learners" : " payments").append("</a></p>");
        }
        if (sb.length() == 0) {
            return due
                    ? "<p style=\"color:#444\">Nobody has an instalment overdue right now.</p>"
                    : "<p style=\"color:#444\">No invoices or payments were recorded in this period.</p>";
        }
        sb.append("<p style=\"color:#888;font-size:12px\">These links are private and expire in ")
                .append(out.get("linkValidDays")).append(" days.</p>");
        return sb.toString();
    }

    private static String escAttr(String v) {
        return v.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ── Upload ──────────────────────────────────────────────────────────────

    /** Private upload + signed link; blank when the upload or signing fails. */
    private String uploadAndLink(File file, String fileName, String contentType) throws IOException {
        FileDetailsDTO details = mediaService.uploadPrivateFileV2(new TempFileMultipart(file, fileName, contentType));
        if (details == null || details.getId() == null) {
            return "";
        }
        List<Map<String, String>> urls = mediaService.getMultipleFileDownloadUrls(List.of(details.getId()), LINK_EXPIRY_DAYS);
        for (Map<String, String> m : urls) {
            String u = m.get(details.getId());
            if (u != null && !u.isBlank()) return u;
        }
        return "";
    }

    private static void deleteQuietly(File f) {
        if (f == null) return;
        try {
            Files.deleteIfExists(f.toPath());
        } catch (IOException ignored) {
            // temp dir is swept by the OS; never fail a run over it
        }
    }

    /** A MultipartFile over a temp file, so a large ZIP streams to media_service instead of sitting on the heap. */
    private static final class TempFileMultipart implements MultipartFile {
        private final File file;
        private final String name;
        private final String contentType;

        TempFileMultipart(File file, String name, String contentType) {
            this.file = file;
            this.name = name;
            this.contentType = contentType;
        }

        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return name; }
        @Override public String getContentType() { return contentType; }
        @Override public boolean isEmpty() { return file.length() == 0; }
        @Override public long getSize() { return file.length(); }
        @Override public byte[] getBytes() throws IOException { return Files.readAllBytes(file.toPath()); }
        @Override public InputStream getInputStream() throws IOException { return Files.newInputStream(file.toPath()); }
        @Override public Resource getResource() { return new FileSystemResource(file); }
        @Override public void transferTo(File dest) throws IOException { Files.copy(file.toPath(), dest.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
    }

    // ── Small helpers ───────────────────────────────────────────────────────

    /** One total per currency, never added across currencies. */
    static String amounts(Map<String, Double> byCurrency) {
        if (byCurrency.isEmpty()) return "0";
        List<String> parts = new ArrayList<>();
        byCurrency.forEach((cur, amt) -> parts.add(money(cur, amt)));
        return String.join(" + ", parts);
    }

    static String money(String currency, double amount) {
        String n = String.format("%,.2f", amount);
        if (n.endsWith(".00")) n = n.substring(0, n.length() - 3);
        return switch (currency) {
            case "INR" -> "₹" + n;
            case "USD" -> "$" + n;
            case "EUR" -> "€" + n;
            case "GBP" -> "£" + n;
            case "UNSPECIFIED" -> n;
            default -> n + " " + currency;
        };
    }

    private static ZoneId zoneOf(String id) {
        try {
            return ZoneId.of(id == null ? DEFAULT_ZONE : id);
        } catch (DateTimeException e) {
            return ZoneId.of(DEFAULT_ZONE);
        }
    }

    private static LocalDate parseDate(Object o) {
        String s = str(o);
        if (s == null) return null;
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (DateTimeException e) {
            throw new VacademyException("Dates must look like 2026-11-01, got: " + s);
        }
    }

    private static boolean flag(Object o, boolean dflt) {
        if (o == null) return dflt;
        if (o instanceof Boolean b) return b;
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? dflt : Boolean.parseBoolean(s);
    }

    private static String str(Object o) {
        if (o == null) return null;
        String s = String.valueOf(o).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static double nz(Double d) {
        return d == null ? 0d : d;
    }

    private static long nz(Long l) {
        return l == null ? 0L : l;
    }

    private static String num(Double d) {
        return d == null ? "" : String.valueOf(d);
    }
}
