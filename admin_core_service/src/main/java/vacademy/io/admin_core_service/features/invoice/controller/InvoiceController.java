package vacademy.io.admin_core_service.features.invoice.controller;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.invoice.dto.AdminCreateInvoiceRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoicePaymentLinkResponseDTO;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceBulkExportService;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.invoice.service.LearnerInvoiceList;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/admin-core-service/v1/invoices")
public class InvoiceController {

    @Autowired
    private vacademy.io.admin_core_service.features.user_subscription.service.coupon.AdminDiscountPermissionService adminDiscountPermissionService;

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private InvoiceBulkExportService invoiceBulkExportService;

    @Autowired
    private vacademy.io.admin_core_service.features.invoice.service.InvoiceProductLinkService invoiceProductLinkService;

    @Autowired
    private vacademy.io.admin_core_service.features.invoice.service.ManualReminderService manualReminderService;

    @Autowired
    private vacademy.io.admin_core_service.core.security.InstituteAccessValidator instituteAccessValidator;

    @Autowired
    private vacademy.io.admin_core_service.features.user_subscription.service.PaymentDeletionService paymentDeletionService;

    // Centre scoping (CENTRE_SETTING.scopeFinanceToCentre), applied after the access checks
    // above and never instead of them. Null only in tests that build this controller by hand.
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard centreScopeGuard;

    // The payment / discount rule (CENTRE_SETTING.centreCollection), watched only on this
    // controller: evaluated, one line logged when it would refuse, nobody refused by it.
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.centre.service.CollectionRights collectionRights;

    // Who may start an invoice's payment from a signed-in session (security.invoice-pay-start.mode).
    @Autowired
    private vacademy.io.admin_core_service.features.invoice.service.InvoicePaymentStartGuard invoicePaymentStartGuard;

    // Staff of the institute a record belongs to (security.institute-guards.enforce).
    @Autowired
    private vacademy.io.admin_core_service.core.security.StaffRouteGuard staffRouteGuard;

    // The people a staff-made invoice is for are known in its institute (security.invoice-person.mode).
    @Autowired
    private vacademy.io.admin_core_service.core.security.InvoicePersonGuard invoicePersonGuard;

    private void centreInvoice(CustomUserDetails user, String instituteId, String invoiceId) {
        if (centreScopeGuard != null) {
            centreScopeGuard.requireInvoice(user, instituteId, invoiceId);
        }
    }

    private void centreBill(CustomUserDetails user, String billId) {
        if (centreScopeGuard != null) {
            centreScopeGuard.requireBill(user, null, billId);
        }
    }

    /**
     * Get invoice by ID. Cross-tenant guard: fetch first (the id alone doesn't reveal the
     * institute), then verify the caller belongs to the invoice's institute before returning
     * it — this endpoint is now also reachable from the frontend "Duplicate" action, which
     * would otherwise let any authenticated admin read another institute's invoice (line
     * items, learner, notes) by id.
     */
    @GetMapping("/{invoiceId}")
    public ResponseEntity<InvoiceDTO> getInvoice(
            @PathVariable String invoiceId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        InvoiceDTO invoice = invoiceService.getInvoiceById(invoiceId);
        instituteAccessValidator.guardStaff("invoices.getInvoice", userDetails, invoice.getInstituteId());
        if (centreScopeGuard != null) {
            centreScopeGuard.requireRecord(userDetails, invoice.getInstituteId(), invoice.getSubOrgId(), invoice.getUserId());
        }
        return ResponseEntity.ok(invoice);
    }

    /**
     * Get invoices by user ID
     */
    @GetMapping("/user/{userId}")
    public ResponseEntity<List<InvoiceDTO>> getInvoicesByUser(
            @PathVariable String userId,
            @RequestParam(required = false) String instituteId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        // Always one institute's invoices: the one named, else the one the caller works in.
        String institute = instituteId != null && !instituteId.isBlank()
                ? instituteId : instituteAccessValidator.clientInstituteId();
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(userDetails, institute);
        LearnerInvoiceList list = invoiceService.learnerInvoices(userId, institute);
        List<InvoiceDTO> invoices = list.rows();
        // Older installments carry no institute: shown only for a learner enrolled here.
        if (recordInstituteResolver != null
                && invoices.stream().anyMatch(i -> i.getInstituteId() == null || i.getInstituteId().isBlank())
                && !recordInstituteResolver.ofLearner(userId).contains(institute)) {
            invoices = invoices.stream()
                    .filter(i -> i.getInstituteId() != null && !i.getInstituteId().isBlank()).toList();
        }
        return ResponseEntity.ok(withinCallerCentres(userDetails, institute, userId, invoices, list));
    }

    @Autowired(required = false)
    private vacademy.io.admin_core_service.core.security.RecordInstituteResolver recordInstituteResolver;

    /**
     * Manually fire an {@code INSTALLMENT_DUE_REMINDER} workflow event for a single SFP
     * (installment). Mirrors the per-row context the scheduled fee-reminder job builds,
     * so any workflow already authored against that event runs unchanged.
     *
     * <p>Request: {@code POST /v1/invoices/sfp/{sfpId}/send-reminder}
     * (no body — the SFP id is enough to derive recipient/amount/dueDate).
     *
     * <p>For staff of the institute the installment belongs to
     * (security.institute-guards.enforce), within their centres.
     */
    @PostMapping("/sfp/{sfpId}/send-reminder")
    @vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable(
            entityType = "FEE_PLAN",
            action = "SEND_MESSAGE",
            entityIdExpr = "#sfpId",
            descriptionExpr = "'sent a fee reminder for installment ' + #sfpId")
    public ResponseEntity<java.util.Map<String, Object>> sendManualReminder(
            @PathVariable String sfpId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        staffRouteGuard.staffOfBill("invoices.sendManualReminder", userDetails, sfpId);
        centreBill(userDetails, sfpId);
        String triggeredBy = userDetails != null ? userDetails.getUserId() : null;
        return ResponseEntity.ok(manualReminderService.triggerReminderForSfp(sfpId, triggeredBy));
    }

    /**
     * Download invoice PDF — 302-redirects to a freshly-presigned S3 URL. If the
     * persisted Invoice row has no {@code pdf_file_id} (typical when local-dev S3
     * upload failed at create time), the service regenerates the PDF on demand,
     * persists the new file id, and returns the URL — so this endpoint is the only
     * thing the frontend needs to call regardless of whether the PDF was ever
     * successfully uploaded the first time.
     */
    /**
     * The built-in invoice PDF layout, i.e. what every institute without an INVOICE template of its
     * own prints. Settings &gt; Invoice shows it and can save it as the institute's own template so
     * it can be edited; until then it is not in the templates table and so was invisible there.
     */
    @GetMapping("/built-in-template")
    public ResponseEntity<java.util.Map<String, String>> getBuiltInInvoiceTemplate() {
        return ResponseEntity.ok(java.util.Map.of("html", invoiceService.getBuiltInInvoiceTemplateHtml()));
    }

    /**
     * security.invoice-pdf.mode (env SECURITY_INVOICE_PDF_MODE): how the PDF route, and the
     * per-learner list that carries PDF links, apply the rule of the invoice itself
     * ({@link #getInvoice}). {@code log} (default): answered as before, with
     * INVOICE_PDF_WOULD_REFUSE / INVOICE_LIST_WOULD_NARROW in the log, and
     * INVOICE_PDF_CHECK_FAILED / INVOICE_LIST_CHECK_FAILED when the rule could not be asked |
     * {@code enforce} | {@code off}. When enforced, the PDF route asks for staff of the
     * invoice's institute whatever security.institute-guards.enforce says.
     */
    @org.springframework.beans.factory.annotation.Value("${security.invoice-pdf.mode:log}")
    private String invoicePdfMode = "log";

    private static final org.slf4j.Logger pdfLog = org.slf4j.LoggerFactory.getLogger(InvoiceController.class);

    private static final java.util.regex.Pattern PLAIN_ID = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private static String plain(String id) {
        return id != null && PLAIN_ID.matcher(id).matches() ? id : "-";
    }

    /** One of log, enforce, off. Anything else means log. */
    private static String pdfMode(String configured) {
        String mode = configured == null ? "" : configured.trim().toLowerCase(java.util.Locale.ROOT);
        return "enforce".equals(mode) || "off".equals(mode) ? mode : "log";
    }

    @jakarta.annotation.PostConstruct
    void announcePdfMode() {
        String configured = invoicePdfMode == null ? "" : invoicePdfMode.trim().toLowerCase(java.util.Locale.ROOT);
        if (!configured.isEmpty() && !java.util.Set.of("log", "enforce", "off").contains(configured)) {
            pdfLog.warn("security.invoice-pdf.mode is not one of log, enforce, off: using log");
        }
        pdfLog.info("security.invoice-pdf.mode={}", pdfMode(invoicePdfMode));
    }

    /**
     * The PDF of an invoice is for the people the invoice is for ({@link #getInvoice}): staff of
     * the institute that owns it, within their centres. Answers whether the route goes on to
     * the document. An id that names no invoice is left to the route (404) in log mode and is
     * answered 404 without being resolved when the rule is enforced.
     */
    private boolean requirePdfReader(CustomUserDetails user, String invoiceId) {
        String mode = pdfMode(invoicePdfMode);
        if ("off".equals(mode)) {
            return true;
        }
        boolean enforce = "enforce".equals(mode);
        java.util.Optional<String> found;
        try {
            found = invoiceService.findPdfInvoiceInstituteId(invoiceId);
        } catch (RuntimeException e) {
            if (enforce) {
                throw e;
            }
            pdfLog.warn("INVOICE_PDF_CHECK_FAILED step=invoice error={}", e.getClass().getSimpleName());
            return true;
        }
        if (found == null || found.isEmpty()) {
            return !enforce;
        }
        String institute = found.get();
        String reason = null;
        try {
            if (!instituteAccessValidator.isStaffOfInstitute(user, institute)) {
                reason = "not_staff_of_institute";
            } else if (centreScopeGuard != null) {
                centreScopeGuard.requireInvoice(user, institute, invoiceId);
            }
        } catch (vacademy.io.common.exceptions.ForbiddenException e) {
            reason = "outside_centre";
        } catch (RuntimeException e) {
            if (enforce) {
                throw e;
            }
            pdfLog.warn("INVOICE_PDF_CHECK_FAILED step=centre error={}", e.getClass().getSimpleName());
            return true;
        }
        if (reason == null) {
            return true;
        }
        pdfLog.info("{} reason={} user={} institute={} client={} invoice={}",
                enforce ? "INVOICE_PDF_REFUSED" : "INVOICE_PDF_WOULD_REFUSE", reason,
                plain(user == null ? null : user.getUserId()), plain(institute),
                plain(instituteAccessValidator.clientInstituteId()), plain(invoiceId));
        if (enforce) {
            throw new vacademy.io.common.exceptions.ForbiddenException("Access denied: this invoice is not open to you");
        }
        return true;
    }

    /**
     * The per-learner list carries PDF links and installment figures, so for staff limited to
     * some centres it is made of the records they may open one by one: an invoice by its centre,
     * else its learner, as on {@link #getInvoice}; an installment by its bill's centre, else its
     * plan's, else its learner. The row of an invoice stays when that invoice is open to the
     * caller. An installment row adds up the installments open to the caller and keeps its
     * receipt's id, number and PDF link only when that receipt is open to them as well;
     * otherwise it is the row an installment without a receipt has. A receipt that is open to
     * the caller while none of its installments is, is listed as an invoice of its own
     * ({@link LearnerInvoiceList#openTo}). Callers who are not limited to centres get the list
     * as it is.
     *
     * <p>The log line counts rows of the list as it is: {@code rows=} those that are left out
     * or come back in another form (without their receipt, or for fewer installments),
     * {@code of=} all of them.
     */
    private List<InvoiceDTO> withinCallerCentres(CustomUserDetails user, String institute, String learnerUserId,
            List<InvoiceDTO> invoices, LearnerInvoiceList list) {
        String mode = pdfMode(invoicePdfMode);
        if ("off".equals(mode) || centreScopeGuard == null || invoices == null || invoices.isEmpty()) {
            return invoices;
        }
        boolean enforce = "enforce".equals(mode);
        try {
            java.util.Set<String> centres = centreScopeGuard.callerCentres(user, institute);
            if (centres == null) {
                return invoices;
            }
            LearnerInvoiceList.Open open = list.openTo(invoices,
                    invoiceIds -> centreScopeGuard.invoicesWithin(centres, invoiceIds),
                    billIds -> centreScopeGuard.billsWithinEach(centres, billIds));
            if (open.changed() == 0) {
                return invoices;
            }
            pdfLog.info("{} reason=outside_centre user={} institute={} learner={} rows={} of={}",
                    enforce ? "INVOICE_LIST_NARROWED" : "INVOICE_LIST_WOULD_NARROW",
                    plain(user == null ? null : user.getUserId()), plain(institute), plain(learnerUserId),
                    open.changed(), invoices.size());
            return enforce ? open.rows() : invoices;
        } catch (RuntimeException e) {
            if (enforce) {
                throw e;
            }
            pdfLog.warn("INVOICE_LIST_CHECK_FAILED error={}", e.getClass().getSimpleName());
            return invoices;
        }
    }

    @GetMapping("/{invoiceId}/download")
    public ResponseEntity<String> downloadInvoice(@PathVariable String invoiceId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        if (!requirePdfReader(userDetails, invoiceId)) {
            return ResponseEntity.notFound().build();
        }
        String url = invoiceService.resolveOrRegeneratePdfUrl(invoiceId);
        if (url == null || url.isBlank()) {
            return ResponseEntity.notFound().build();
        }
        HttpHeaders headers = new HttpHeaders();
        headers.add("Location", url);
        return new ResponseEntity<>(headers, HttpStatus.FOUND);
    }

    /**
     * {@link #downloadInvoice} for a caller that fetches the address instead of following a
     * redirect: with {@code ?as=link} the answer is 200 and {@code {"url": "..."}}, the address
     * the redirect names. The rule, the document and every other answer are the redirect's own;
     * without the parameter, or with another value, the request is answered by the redirect.
     */
    @GetMapping(value = "/{invoiceId}/download", params = "as=link")
    public ResponseEntity<java.util.Map<String, String>> invoicePdfLink(@PathVariable String invoiceId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        ResponseEntity<String> redirect = downloadInvoice(invoiceId, userDetails);
        String url = redirect.getHeaders().getFirst(HttpHeaders.LOCATION);
        if (redirect.getStatusCode().value() != HttpStatus.FOUND.value() || url == null) {
            return ResponseEntity.status(redirect.getStatusCode()).build();
        }
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(java.util.Map.of("url", url));
    }

    /**
     * Get invoices by institute ID with optional filters and pagination.
     *
     * Usage: GET /admin-core-service/v1/invoices/institute/{instituteId}?page=0&size=20&userId=...&status=...&startDate=...&endDate=...
     */
    @GetMapping("/institute/{instituteId}")
    public ResponseEntity<Page<InvoiceDTO>> getInvoicesByInstitute(
            @PathVariable String instituteId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        // Staff of the institute (security.institute-guards.enforce; when off this route keeps having no check).
        instituteAccessValidator.guard("invoices.getInvoicesByInstitute", userDetails, () -> instituteId,
                instituteAccessValidator::requireInstituteStaffOrSuperAdmin, () -> { });
        // Optional ?sub_org_ids=... centre filter (CentreFilter), then the caller's centre scope.
        List<String> subOrgIds = vacademy.io.admin_core_service.features.centre.service.CentreFilter.requestParam();
        List<String> centreIds = centreScopeGuard != null
                ? centreScopeGuard.scopedSubOrgIds(userDetails, instituteId, subOrgIds) : subOrgIds;
        // No centre asked for and none forced: the call this route has always made.
        Page<InvoiceDTO> invoices = centreIds == null || centreIds.isEmpty()
                ? invoiceService.getInvoicesByInstituteId(instituteId, userId, status, startDate, endDate, page, size)
                : invoiceService.getInvoicesByInstituteId(
                        instituteId, userId, status, startDate, endDate, page, size, centreIds);
        return ResponseEntity.ok(invoices);
    }

    /**
     * Every invoice issued in a date window as one ZIP of PDFs plus an {@code invoices.csv}
     * manifest — the "Invoices (ZIP)" export on Manage Payments. One invoice per payment;
     * see {@link vacademy.io.admin_core_service.features.invoice.service.InvoiceBulkExportService}.
     *
     * <p>Written straight to the response rather than as a {@code StreamingResponseBody}: an
     * async response would be cut off by the servlet async timeout on a large period. The plan
     * is made first, so "nothing in this period" / "too many" come back as ordinary errors.
     *
     * <p>Usage: GET /admin-core-service/v1/invoices/institute/{instituteId}/bulk-download?startDate=...&endDate=...
     */
    @GetMapping("/institute/{instituteId}/bulk-download")
    public void bulkDownloadInvoices(
            @PathVariable String instituteId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate,
            @RequestAttribute("user") CustomUserDetails userDetails,
            jakarta.servlet.http.HttpServletResponse response) {
        instituteAccessValidator.guardStaff("invoices.bulkDownloadInvoices", userDetails, instituteId);
        if (centreScopeGuard != null) {
            centreScopeGuard.refuseIfNarrowed(userDetails, instituteId,
                    "Access denied: the bulk export covers every centre of the institute");
        }
        InvoiceBulkExportService.ExportPlan plan = invoiceBulkExportService.plan(instituteId, startDate, endDate);
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition", "attachment; filename=\"invoices.zip\"");
        try {
            invoiceBulkExportService.writeZip(plan, response.getOutputStream());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("Failed to write invoice archive", e);
        }
    }

    /**
     * Bulk "which invoice covers each of these payments?" lookup, for the Invoice column on
     * the Manage Payments table.
     *
     * <p>Deliberately not folded into the payment-logs listing: the column is optional (an
     * admin can hide it), so this keeps the cost off every payments request and lets the
     * frontend ask only for the page it is showing.
     *
     * <p>Payment logs with no invoice are omitted rather than returned as nulls.
     *
     * <p>{@code POST /v1/invoices/by-payment-logs?instituteId=xxx}
     * with {@code {"payment_log_ids": ["...", "..."]}}
     */
    @PostMapping("/by-payment-logs")
    public ResponseEntity<List<vacademy.io.admin_core_service.features.invoice.dto.PaymentLogInvoiceDTO>> getInvoicesForPaymentLogs(
            @RequestParam String instituteId,
            @RequestBody vacademy.io.admin_core_service.features.invoice.dto.PaymentLogInvoiceLookupRequestDTO request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.guardStaff("invoices.getInvoicesForPaymentLogs", userDetails, instituteId);
        if (centreScopeGuard != null && request != null && request.getPaymentLogIds() != null
                && centreScopeGuard.callerCentres(userDetails, instituteId) != null) {
            for (String paymentLogId : request.getPaymentLogIds()) {
                centreScopeGuard.requirePayment(userDetails, instituteId, paymentLogId);
            }
        }
        return ResponseEntity.ok(invoiceService.getInvoicesForPaymentLogs(
                instituteId, request != null ? request.getPaymentLogIds() : null));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Admin invoice endpoints
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Admin creates invoices for one or multiple users.
     * No package session / enroll invite required.
     * Returns one entry per userId with a shareable payment link.
     *
     * POST /admin-core-service/v1/invoices/admin/create
     */
    @PostMapping("/admin/create")
    @vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable(
            entityType = "INVOICE",
            action = "CREATE",
            descriptionExpr = "'created ' + (#result?.body?.size() ?: 0) + ' invoice(s)'")
    public ResponseEntity<List<AdminInvoicePaymentLinkResponseDTO>> createAdminInvoices(
            @Valid @RequestBody AdminCreateInvoiceRequestDTO request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        // Cross-tenant guard: the caller must belong to the institute they are billing under.
        instituteAccessValidator.guardStaff("invoices.createAdminInvoices", userDetails, request.getInstituteId());
        // Only roles allowed to by Display Settings (learnerManagement.canApplyDiscounts).
        if (vacademy.io.admin_core_service.features.user_subscription.service.coupon.AdminDiscountService
                .isRequested(request.getAdminDiscount())) {
            adminDiscountPermissionService.requireCanApplyDiscounts(userDetails, request.getInstituteId());
        }
        // Before anything is stored or numbered: everyone named is known in the institute.
        invoicePersonGuard.check("create", userDetails, request.getInstituteId(), request.getUserIds());
        List<AdminInvoicePaymentLinkResponseDTO> result =
                invoiceService.createAdminInvoices(request, userDetails.getUserId());
        return ResponseEntity.ok(result);
    }

    /**
     * Non-persisting preview for the admin Create-Invoice dialog. Renders the institute's
     * invoice template with the supplied line items + overrides and returns the rendered
     * HTML plus the resolved value of every editable placeholder the template uses, so the
     * admin can review, edit the dynamic values, and see the exact invoice before creating.
     * Consumes no invoice number and writes nothing.
     *
     * POST /admin-core-service/v1/invoices/admin/preview
     */
    @PostMapping("/admin/preview")
    public ResponseEntity<vacademy.io.admin_core_service.features.invoice.dto.AdminInvoicePreviewResponseDTO> previewAdminInvoice(
            @Valid @RequestBody AdminCreateInvoiceRequestDTO request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        // Cross-tenant guard: preview resolves the institute's template + billed user's PII, so
        // the caller must belong to the requested institute (mirrors createAdminInvoices).
        instituteAccessValidator.guardStaff("invoices.previewAdminInvoice", userDetails, request.getInstituteId());
        // Before anything is answered: everyone named is known in the institute.
        invoicePersonGuard.check("preview", userDetails, request.getInstituteId(), request.getUserIds());
        return ResponseEntity.ok(invoiceService.previewAdminInvoice(request));
    }

    /**
     * Initiates gateway payment for an admin-created invoice.
     * Called when the user opens the payment link and clicks "Pay Now".
     * Returns gateway order/session details for the frontend to complete payment.
     *
     * POST /admin-core-service/v1/invoices/{invoiceId}/initiate-payment?instituteId=xxx
     */
    @PostMapping("/{invoiceId}/initiate-payment")
    public ResponseEntity<PaymentResponseDTO> initiatePaymentForAdminInvoice(
            @PathVariable String invoiceId,
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestBody(required = false) vacademy.io.common.payment.dto.PaymentInitiationRequestDTO clientData) {
        // For the person the invoice is for, their guardian, or staff of the invoice's institute.
        invoicePaymentStartGuard.check(userDetails, invoiceId);
        PaymentResponseDTO response = invoiceService.initiatePaymentForAdminInvoice(
                invoiceId, instituteId, userDetails, clientData);
        return ResponseEntity.ok(response);
    }

    /**
     * Edit an unpaid admin invoice in place — line items, currency, dates, notes, per-invoice
     * tax and editable template values — keeping the SAME invoice number and regenerating the
     * PDF. Only PENDING_PAYMENT invoices are editable (see the service for why).
     *
     * <p>{@code PUT /v1/invoices/{invoiceId}?instituteId=xxx}
     */
    @PutMapping("/{invoiceId}")
    @vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable(
            entityType = "INVOICE",
            action = "UPDATE",
            entityIdExpr = "#invoiceId",
            captureBefore = "@paymentDeletionService.invoiceAuditSnapshot(#invoiceId)",
            descriptionExpr = "'edited invoice ' + (#result?.body?.invoiceNumber ?: #invoiceId)")
    public ResponseEntity<InvoiceDTO> updateAdminInvoice(
            @PathVariable String invoiceId,
            @RequestParam String instituteId,
            @Valid @RequestBody vacademy.io.admin_core_service.features.invoice.dto.AdminUpdateInvoiceRequestDTO request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.guardStaff("invoices.updateAdminInvoice", userDetails, instituteId);
        centreInvoice(userDetails, instituteId, invoiceId);
        return ResponseEntity.ok(
                invoiceService.updateAdminInvoice(invoiceId, instituteId, request, userDetails));
    }

    /**
     * Void a PENDING_PAYMENT admin invoice created in error (wrong amount, wrong
     * learner, …). Terminal — flips status to REJECTED, disables the payment link, and
     * the invoice can never be marked paid afterward. The row + PDF are kept for
     * record-keeping. To fix the mistake, the admin re-creates via "Duplicate" on the
     * frontend, which prefills a new invoice from this one's line items.
     *
     * <p>Body: {@code {"reason": "..."}} (optional).
     *
     * <p>{@code POST /v1/invoices/{invoiceId}/reject?instituteId=xxx}
     */
    @PostMapping("/{invoiceId}/reject")
    @vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable(
            entityType = "INVOICE",
            action = "CANCEL",
            entityIdExpr = "#invoiceId",
            captureBefore = "@paymentDeletionService.invoiceAuditSnapshot(#invoiceId)",
            descriptionExpr = "'cancelled invoice ' + (#result?.body?.invoiceNumber ?: #invoiceId) + (#request?.reason != null ? ': ' + #request.reason : '')")
    public ResponseEntity<InvoiceDTO> rejectInvoice(
            @PathVariable String invoiceId,
            @RequestParam String instituteId,
            @RequestBody(required = false) vacademy.io.admin_core_service.features.invoice.dto.RejectInvoiceRequestDTO request,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.guardStaff("invoices.rejectInvoice", userDetails, instituteId);
        centreInvoice(userDetails, instituteId, invoiceId);
        String reason = request != null ? request.getReason() : null;
        return ResponseEntity.ok(invoiceService.rejectInvoice(invoiceId, instituteId, reason, userDetails));
    }

    /**
     * Permanently deletes an invoice. OFF unless the caller's role has Display Settings →
     * Learner Management → "delete payments & invoices" switched on (checked server-side). Refused
     * while a live payment is recorded against it and for live-class invoices; a bill's own
     * ledger obligation goes with it. Kept in the admin activity log (before-snapshot).
     *
     * <p>{@code DELETE /v1/invoices/{invoiceId}?instituteId=xxx}
     */
    @DeleteMapping("/{invoiceId}")
    public ResponseEntity<java.util.Map<String, Object>> deleteInvoice(
            @PathVariable String invoiceId,
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.guardStaff("invoices.deleteInvoice", userDetails, instituteId);
        centreInvoice(userDetails, instituteId, invoiceId);
        return ResponseEntity.ok(paymentDeletionService.deleteInvoice(
                invoiceId, instituteId, userDetails != null ? userDetails.getUserId() : null));
    }

    /**
     * Record an offline / manual payment against a PENDING_PAYMENT admin invoice.
     * Creates a MANUAL PaymentLog (no UserPlan), links it to the invoice, flips
     * status to PAID, and sends a best-effort confirmation email.
     *
     * <p>Body: {@code {"transaction_id": "...", "notes": "..."}} (both optional).
     */
    @PostMapping("/{invoiceId}/mark-paid-manual")
    @vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable(
            entityType = "INVOICE",
            action = "STATUS_CHANGE",
            entityIdExpr = "#invoiceId",
            captureBefore = "@paymentDeletionService.invoiceAuditSnapshot(#invoiceId)",
            descriptionExpr = "'marked invoice ' + (#result?.body?.invoiceNumber ?: #invoiceId) + ' as paid (offline payment)'")
    public ResponseEntity<InvoiceDTO> markInvoicePaidManually(
            @PathVariable String invoiceId,
            @RequestBody(required = false) vacademy.io.admin_core_service.features.invoice.dto.ManualInvoicePaymentRequestDTO request,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        // The caller must be staff of the institute the invoice was issued under
        // (security.institute-guards.enforce; when off this route keeps having no check).
        instituteAccessValidator.guard("invoices.markInvoicePaidManually", userDetails,
                () -> invoiceService.getInvoiceInstituteId(invoiceId),
                instituteAccessValidator::requireInstituteStaffOrSuperAdmin,
                () -> { });
        centreInvoice(userDetails, null, invoiceId);
        if (collectionRights != null) {
            collectionRights.watch("invoices.markInvoicePaidManually", userDetails, vacademy.io.admin_core_service.features.centre.service.CollectionRights.Action.RECORD_PAYMENT,
                    vacademy.io.admin_core_service.features.centre.service.CollectionRights.Target.invoice(invoiceId), null);
        }
        return ResponseEntity.ok(invoiceService.markInvoicePaidManually(invoiceId, request, userDetails));
    }

    /**
     * Applies, again, the product attached to a PAID admin invoice — the membership renewal or
     * course enrolment it pays for — after it failed (shown on the invoice with the reason).
     * Runs at most once: an already-applied product is returned unchanged. Waits for the outcome
     * and returns the refreshed invoice.
     *
     * <p>{@code POST /v1/invoices/{invoiceId}/product-link/apply?instituteId=xxx}
     */
    @PostMapping("/{invoiceId}/product-link/apply")
    @vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable(
            entityType = "INVOICE",
            action = "UPDATE",
            entityIdExpr = "#invoiceId",
            descriptionExpr = "'applied the product of invoice ' + (#result?.body?.invoiceNumber ?: #invoiceId)"
                    + " + ' (' + (#result?.body?.productLink?.status ?: '') + ')'")
    public ResponseEntity<InvoiceDTO> applyInvoiceProductLink(
            @PathVariable String invoiceId,
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        instituteAccessValidator.guardStaff("invoices.applyInvoiceProductLink", userDetails, instituteId);
        centreInvoice(userDetails, instituteId, invoiceId);
        invoiceProductLinkService.retry(invoiceId, instituteId);
        return ResponseEntity.ok(invoiceService.getInvoiceById(invoiceId));
    }

    /**
     * Re-send the payment-due reminder for a PENDING_PAYMENT admin invoice. Fires
     * the same in-app system alert + email the creation flow uses, but with a
     * "Reminder:" prefix so the learner can distinguish a follow-up from the
     * original bill. Both channels are best-effort; the response reports which
     * succeeded so the FE can toast precisely.
     *
     * <p>{@code POST /v1/invoices/{invoiceId}/send-reminder}
     *
     * <p>For staff of the institute the invoice was issued under, within their centres. An id
     * that names no invoice is answered as the service answers it.
     */
    @PostMapping("/{invoiceId}/send-reminder")
    @vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable(
            entityType = "INVOICE",
            action = "SEND_MESSAGE",
            entityIdExpr = "#invoiceId",
            descriptionExpr = "'sent a payment reminder for invoice ' + #invoiceId")
    public ResponseEntity<java.util.Map<String, Object>> sendInvoiceReminder(
            @PathVariable String invoiceId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        instituteAccessValidator.guardStaff("invoices.sendInvoiceReminder", userDetails,
                invoiceService.invoiceInstituteIdBeforeAWrite(invoiceId));
        centreInvoice(userDetails, null, invoiceId);
        return ResponseEntity.ok(invoiceService.sendInvoiceReminder(invoiceId, userDetails));
    }

    /**
     * Test endpoint: Manually trigger invoice generation for a payment log
     * This will group related payment logs (same vendor_id or time window) into one invoice
     * Useful for testing invoice generation without going through full payment flow
     * 
     * Usage: POST /admin-core-service/v1/invoices/test/generate/{paymentLogId}
     */
    @PostMapping("/test/generate/{paymentLogId}")
    public ResponseEntity<String> testGenerateInvoice(@PathVariable String paymentLogId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        vacademy.io.common.auth.util.SuperAdminAuthUtil.requireSuperAdmin(userDetails);
        try {
            return ResponseEntity.ok(invoiceService.testGenerateInvoice(paymentLogId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Error: " + e.getMessage());
        }
    }

    /**
     * Test endpoint: Generate invoice for MULTI-PACKAGE enrollment (v2 API)
     * This simulates the v2 API scenario where multiple payment logs have the same order ID
     * and should be grouped into a single invoice with multiple line items
     *
     * Usage: POST /admin-core-service/v1/invoices/test/generate-multi-package/{orderId}
     */
    @PostMapping("/test/generate-multi-package/{orderId}")
    public ResponseEntity<String> testGenerateInvoiceMultiPackage(@PathVariable String orderId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        vacademy.io.common.auth.util.SuperAdminAuthUtil.requireSuperAdmin(userDetails);
        try {
            return ResponseEntity.ok(invoiceService.testGenerateInvoiceForMultiPackage(orderId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Error: " + e.getMessage());
        }
    }

    /**
     * Test endpoint: Generate invoice for a SINGLE payment log only (no grouping)
     * This bypasses the grouping logic and creates an invoice for just this one payment log
     * Useful for testing single payment log scenarios
     *
     * Usage: POST /admin-core-service/v1/invoices/test/generate-single/{paymentLogId}
     */
    @PostMapping("/test/generate-single/{paymentLogId}")
    public ResponseEntity<String> testGenerateInvoiceSingle(@PathVariable String paymentLogId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails userDetails) {
        vacademy.io.common.auth.util.SuperAdminAuthUtil.requireSuperAdmin(userDetails);
        try {
            return ResponseEntity.ok(invoiceService.testGenerateInvoiceSingle(paymentLogId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Error: " + e.getMessage());
        }
    }
}

