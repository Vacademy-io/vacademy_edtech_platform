package vacademy.io.admin_core_service.features.workflow.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceBulkExportService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogFilterRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogSummaryResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogWithUserPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.common.exceptions.VacademyException;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Backs the {@code fetch_monthly_payment_export} workflow query: one month of an institute's
 * payments, as the numbers an admin wants in a monthly mail plus the same two exports Manage
 * Payments offers — the Invoices ZIP and the payments CSV.
 *
 * <p>Both files are uploaded to the PRIVATE bucket and handed back as time-limited download
 * links, never attached or made public: the ZIP and the CSV name learners, and a month of invoice
 * PDFs is far too large for a mail attachment.
 *
 * <p>The ZIP is the very archive the "Invoices (ZIP)" button produces
 * ({@link InvoiceBulkExportService}); it is written to a temp file, not held in memory.
 * Everything here is best-effort per part: a failed upload leaves that link blank and the numbers
 * still arrive, rather than failing the whole run and sending nothing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonthlyPaymentExportService {

    /** Presigned links cannot outlive 7 days on S3. */
    static final int LINK_EXPIRY_DAYS = 7;

    private static final String DEFAULT_ZONE = "Asia/Kolkata";
    private static final int CSV_PAGE_SIZE = 500;
    /** Same ceiling as the browser export (20 x 500); beyond this the CSV says it is partial. */
    private static final int CSV_MAX_PAGES = 20;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final PaymentLogService paymentLogService;
    private final InvoiceBulkExportService invoiceBulkExportService;
    private final MediaService mediaService;

    /** A reporting window in the institute's zone: {@code [startDate, endDateExclusive)}. */
    record Window(LocalDate startDate, LocalDate endDateExclusive, ZoneId zone, String label) {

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
     * PREVIOUS_MONTH (default): the whole calendar month before {@code today}. LAST_30_DAYS: the 30
     * days ending yesterday. An explicit {@code from}/{@code to} (both inclusive) wins over both.
     */
    static Window resolveWindow(String period, LocalDate from, LocalDate to, LocalDate today, ZoneId zone) {
        if (from != null && to != null) {
            if (to.isBefore(from)) {
                throw new VacademyException("endDate must not be before startDate");
            }
            return new Window(from, to.plusDays(1), zone, from + " to " + to);
        }
        String p = period == null ? "PREVIOUS_MONTH" : period.trim().toUpperCase();
        if ("LAST_30_DAYS".equals(p)) {
            return new Window(today.minusDays(30), today, zone, "the last 30 days");
        }
        LocalDate first = today.withDayOfMonth(1).minusMonths(1);
        String label = first.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
                + " " + first.getYear();
        return new Window(first, first.plusMonths(1), zone, label);
    }

    public Map<String, Object> build(Map<String, Object> params) {
        String instituteId = str(params.get("instituteId"));
        if (instituteId == null) {
            return Map.of("error", "instituteId is required");
        }
        ZoneId zone = zoneOf(str(params.get("timezone")));
        Window window = resolveWindow(
                str(params.get("period")),
                parseDate(params.get("startDate")),
                parseDate(params.get("endDate")),
                LocalDate.now(zone), zone);
        boolean wantZip = flag(params.get("includeInvoiceZip"), true);
        boolean wantCsv = flag(params.get("includePaymentsCsv"), true);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("periodLabel", window.label());
        out.put("periodStart", window.startDate().toString());
        out.put("periodEnd", window.endDateExclusive().minusDays(1).toString());
        out.put("linkValidDays", LINK_EXPIRY_DAYS);

        PaymentLogFilterRequestDTO filter = PaymentLogFilterRequestDTO.builder()
                .instituteId(instituteId)
                .startDateInUtc(window.startUtc())
                .endDateInUtc(window.endUtc())
                .groupPayments(true)
                .build();

        addSummary(out, filter);

        out.put("invoiceCount", 0);
        out.put("invoiceZipUrl", "");
        if (wantZip) {
            addInvoiceZip(out, instituteId, window);
        }
        out.put("hasInvoiceZip", str(out.get("invoiceZipUrl")) != null);

        out.put("paymentsCsvUrl", "");
        out.put("paymentsCsvRows", 0);
        out.put("paymentsCsvPartial", false);
        if (wantCsv) {
            addPaymentsCsv(out, filter, instituteId, window);
        }
        out.put("hasPaymentsCsv", str(out.get("paymentsCsvUrl")) != null);
        out.put("downloadsHtml", downloadsHtml(out));
        return out;
    }

    /**
     * Ready-to-paste mail block: one button-style link per file that exists, the expiry note, or a
     * plain "nothing this period" line. Built here so a template needs no conditional logic and a
     * blank link can never appear as a dead button.
     */
    static String downloadsHtml(Map<String, Object> out) {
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
                    .append(style).append("\">Download payments (CSV) &ndash; ")
                    .append(out.get("paymentsCsvRows")).append(" payments</a></p>");
        }
        if (sb.length() == 0) {
            return "<p style=\"color:#444\">No invoices or payments were recorded in this period.</p>";
        }
        sb.append("<p style=\"color:#888;font-size:12px\">These links are private and expire in ")
                .append(out.get("linkValidDays")).append(" days.</p>");
        return sb.toString();
    }

    private static String escAttr(String v) {
        return v.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ── Numbers ─────────────────────────────────────────────────────────────

    private void addSummary(Map<String, Object> out, PaymentLogFilterRequestDTO filter) {
        long paidCount = 0, pendingCount = 0, failedCount = 0;
        Map<String, Double> paid = new LinkedHashMap<>();
        Map<String, Double> pending = new LinkedHashMap<>();
        Map<String, Double> failed = new LinkedHashMap<>();
        long total = 0;
        try {
            PaymentLogSummaryResponseDTO summary = paymentLogService.getPaymentLogSummary(filter);
            total = summary.getTotalCount();
            if (summary.getStatusTotals() != null) {
                for (PaymentLogSummaryResponseDTO.StatusTotal t : summary.getStatusTotals()) {
                    String cur = t.getCurrency() == null || t.getCurrency().isBlank() ? "UNSPECIFIED" : t.getCurrency();
                    switch (t.getStatus() == null ? "" : t.getStatus()) {
                        case "PAID" -> {
                            paidCount += t.getCount();
                            paid.merge(cur, t.getAmount(), Double::sum);
                        }
                        case "PAYMENT_PENDING" -> {
                            pendingCount += t.getCount();
                            pending.merge(cur, t.getAmount(), Double::sum);
                        }
                        case "FAILED" -> {
                            failedCount += t.getCount();
                            failed.merge(cur, t.getAmount(), Double::sum);
                        }
                        default -> { /* abandoned / cancelled / retried: in the total only */ }
                    }
                }
            }
        } catch (Exception e) {
            log.error("[monthly-payment-export] summary failed for institute {}", filter.getInstituteId(), e);
            out.put("summaryError", "Payment numbers could not be loaded");
        }
        out.put("totalPayments", total);
        out.put("paidCount", paidCount);
        out.put("paidAmount", amounts(paid));
        out.put("pendingCount", pendingCount);
        out.put("pendingAmount", amounts(pending));
        out.put("failedCount", failedCount);
        out.put("failedAmount", amounts(failed));
    }

    // ── Invoices ZIP ────────────────────────────────────────────────────────

    private void addInvoiceZip(Map<String, Object> out, String instituteId, Window window) {
        InvoiceBulkExportService.ExportPlan plan;
        try {
            plan = invoiceBulkExportService.plan(instituteId, window.startUtc(), window.endUtc());
        } catch (VacademyException e) {
            // "No invoices in this period" is a normal month, "too many" is a real limit: say which.
            out.put("invoiceNote", e.getMessage());
            return;
        } catch (Exception e) {
            log.error("[monthly-payment-export] invoice plan failed for institute {}", instituteId, e);
            out.put("invoiceNote", "Invoices could not be loaded");
            return;
        }
        out.put("invoiceCount", plan.included().size());

        File tmp = null;
        try {
            tmp = File.createTempFile("monthly-invoices-", ".zip");
            try (OutputStream os = Files.newOutputStream(tmp.toPath())) {
                invoiceBulkExportService.writeZip(plan, os);
            }
            String name = "invoices-" + window.startDate() + "_to_" + window.endDateExclusive().minusDays(1) + ".zip";
            out.put("invoiceZipUrl", uploadAndLink(tmp, name, "application/zip"));
        } catch (Exception e) {
            log.error("[monthly-payment-export] invoice ZIP failed for institute {}", instituteId, e);
            out.put("invoiceNote", "The invoices ZIP could not be prepared");
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp.toPath());
                } catch (IOException ignored) {
                    // temp dir is swept by the OS; never fail a run over it
                }
            }
        }
    }

    // ── Payments CSV ────────────────────────────────────────────────────────

    private void addPaymentsCsv(Map<String, Object> out, PaymentLogFilterRequestDTO filter,
                                String instituteId, Window window) {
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
            out.put("paymentsCsvRows", rows.size());
            out.put("paymentsCsvPartial", partial);
            if (rows.isEmpty()) return;

            tmp = File.createTempFile("monthly-payments-", ".csv");
            Files.writeString(tmp.toPath(), toCsv(rows, window.zone()), StandardCharsets.UTF_8);
            String name = "payments-" + window.startDate() + "_to_" + window.endDateExclusive().minusDays(1) + ".csv";
            out.put("paymentsCsvUrl", uploadAndLink(tmp, name, "text/csv"));
        } catch (Exception e) {
            log.error("[monthly-payment-export] payments CSV failed for institute {}", instituteId, e);
            out.put("paymentsNote", "The payments CSV could not be prepared");
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp.toPath());
                } catch (IOException ignored) {
                    // see above
                }
            }
        }
    }

    /** Subset of the Manage Payments CSV columns that need no front-end-only lookups. */
    static String toCsv(List<PaymentLogWithUserPlanDTO> rows, ZoneId zone) {
        StringBuilder sb = new StringBuilder('﻿'); // BOM so Excel reads UTF-8 names correctly
        sb.append("Date & Time,User Name,Email,Mobile Number,Amount,Currency,Payment Status,"
                + "Payment Method,Payment Reference,Course / Membership,Transaction ID\n");
        for (PaymentLogWithUserPlanDTO r : rows) {
            PaymentLogDTO log = r.getPaymentLog();
            String status = r.getCurrentPaymentStatus() != null ? r.getCurrentPaymentStatus()
                    : log == null ? "" : nz(log.getPaymentStatus());
            String course = r.getUserPlan() != null && r.getUserPlan().getEnrollInvite() != null
                    ? nz(r.getUserPlan().getEnrollInvite().getName()) : "";
            appendRow(sb,
                    log == null ? "" : stamp(log.getCreatedAt() != null ? log.getCreatedAt() : log.getDate(), zone),
                    r.getUser() == null ? "" : nz(r.getUser().getFullName()),
                    r.getUser() == null ? "" : nz(r.getUser().getEmail()),
                    r.getUser() == null ? "" : nz(r.getUser().getMobileNumber()),
                    log == null || log.getPaymentAmount() == null ? "" : String.valueOf(log.getPaymentAmount()),
                    log == null ? "" : nz(log.getCurrency()),
                    status,
                    log == null ? "" : nz(log.getVendor()),
                    log == null ? "" : nz(log.getPaymentReference()),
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
}
