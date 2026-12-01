package vacademy.io.admin_core_service.features.user_subscription.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeeAllocationLedger;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeeAllocationLedgerRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeePaymentRepository;
import vacademy.io.admin_core_service.features.invoice.entity.InvoicePaymentLogMapping;
import vacademy.io.admin_core_service.features.invoice.repository.InvoicePaymentLogMappingRepository;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.user_account.service.UserAccountLedgerService;
import vacademy.io.admin_core_service.features.user_account.repository.UserAccountLedgerRepository;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentRowsDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentVoidResultDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Voids a payment an admin recorded by mistake — the "delete payment" institutes ask for.
 *
 * <p>Voiding does not delete the row: the payment has already fanned out into installment
 * allocations, the learner's account ledger, invoices and reports, and a bare row delete would
 * leave every one of those wrong (and is blocked by the allocation ledger's FK anyway). Voiding
 * undoes each effect and keeps the row for the audit trail. (Institutes that switch it on can
 * then remove the row too — see {@link PaymentDeletionService}, which voids first.)
 * <ol>
 *   <li>installments get back the amount this payment had allocated to them;</li>
 *   <li>invoices: a bill the payment settled is reopened, an invoice generated from the payment
 *       is voided (see {@link InvoiceService#unwindInvoicesForVoidedPayment});</li>
 *   <li>the ledger gets a CREDIT_REVERSAL, taking the money back out of "total paid";</li>
 *   <li>the payment log becomes payment_status VOIDED. Every revenue, Collected and cash-in query
 *       counts only {@code payment_status = 'PAID'}, so it drops out of all of them.</li>
 * </ol>
 *
 * <p>Only payments an admin typed in (vendor MANUAL / OFFLINE) can be voided. Money taken by a
 * gateway really moved; that is a refund, done in the gateway. The learner's enrolment status is
 * deliberately left alone — revoking access is a separate decision.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentVoidService {

    public static final String VOIDED = "VOIDED";

    /** A payment whose instrument was returned unpaid, and the label of its former allocations. */
    public static final String BOUNCED = "BOUNCED";
    public static final String BOUNCE_REVERSAL = "BOUNCE_REVERSAL";

    /** How a payment is being taken back: recorded by mistake, or returned unpaid. */
    private enum Unwind {
        VOID(VOIDED, VOIDED, "Voided", "Payment voided"),
        BOUNCE(BOUNCED, BOUNCE_REVERSAL, "Returned", "Payment returned unpaid");

        private final String paymentStatus;
        private final String allocationLabel;
        private final String stampWord;
        private final String ledgerRemark;

        Unwind(String paymentStatus, String allocationLabel, String stampWord, String ledgerRemark) {
            this.paymentStatus = paymentStatus;
            this.allocationLabel = allocationLabel;
            this.stampWord = stampWord;
            this.ledgerRemark = ledgerRemark;
        }
    }

    /** Vendors whose payments were entered by an admin rather than captured by a gateway. */
    private static final Set<String> VOIDABLE_VENDORS = Set.of("MANUAL", "OFFLINE");

    private static final ObjectMapper JSON = new ObjectMapper();

    private final PaymentLogRepository paymentLogRepository;
    private final StudentFeeAllocationLedgerRepository allocationRepository;
    private final StudentFeePaymentRepository studentFeePaymentRepository;
    private final InvoicePaymentLogMappingRepository invoicePaymentLogMappingRepository;
    private final InvoiceService invoiceService;
    private final UserAccountLedgerService userAccountLedgerService;
    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final UserAccountLedgerRepository userAccountLedgerRepository;

    /**
     * Voids a payment. A payment stored per course (an admission package payment, a multi-course
     * checkout: payment_log.payment_group_id) is one payment with one receipt, so voiding any of its
     * rows voids every paid row of it, in this one transaction: voiding one course's share alone
     * would void the shared receipt while the other shares stayed paid against it. The result adds
     * up what was undone across the rows.
     */
    @Transactional
    public PaymentVoidResultDTO voidPayment(String paymentLogId, String instituteId,
                                            String reason, String voidedBy) {
        if (!StringUtils.hasText(instituteId)) {
            throw new VacademyException("instituteId is required");
        }
        assertNotSubOrgAdmin(voidedBy);

        PaymentLog paymentLog = paymentLogRepository.findById(paymentLogId)
                .orElseThrow(() -> new VacademyException("Payment not found: " + paymentLogId));

        List<PaymentLog> rows = rowsToVoid(paymentLog);
        // Check every row before touching any, so a refusal leaves the whole payment as it was.
        for (PaymentLog row : rows) {
            assertVoidable(row);
            assertBelongsToInstitute(row, instituteId);
            requireDateOpen(row, instituteId);
        }
        PaymentVoidResultDTO total = null;
        for (PaymentLog row : rows) {
            PaymentVoidResultDTO one = voidOne(row, instituteId, reason, voidedBy);
            if (total == null) {
                total = one;
                total.setPaymentLogId(paymentLogId);
                continue;
            }
            total.setAmount(sum(total.getAmount(), one.getAmount()));
            total.setInstallmentsReopened(total.getInstallmentsReopened() + one.getInstallmentsReopened());
            total.setInvoicesUpdated(total.getInvoicesUpdated() + one.getInvoicesUpdated());
            total.setCreditReversed(nz(total.getCreditReversed()).add(nz(one.getCreditReversed())));
        }
        if (total != null) {
            total.setPaymentsVoided(rows.size());
        }
        return total;
    }

    /**
     * Voids this one payment_log row and no other, whatever payment it is part of. For a caller
     * that decides itself which rows go: removing one course's payment history must not touch the
     * share of a course the learner keeps.
     */
    @Transactional
    public PaymentVoidResultDTO voidSingleRow(String paymentLogId, String instituteId,
                                              String reason, String voidedBy) {
        if (!StringUtils.hasText(instituteId)) {
            throw new VacademyException("instituteId is required");
        }
        assertNotSubOrgAdmin(voidedBy);
        PaymentLog paymentLog = paymentLogRepository.findById(paymentLogId)
                .orElseThrow(() -> new VacademyException("Payment not found: " + paymentLogId));
        assertVoidable(paymentLog);
        assertBelongsToInstitute(paymentLog, instituteId);
        requireDateOpen(paymentLog, instituteId);
        PaymentVoidResultDTO result = voidOne(paymentLog, instituteId, reason, voidedBy);
        result.setPaymentsVoided(1);
        return result;
    }

    /**
     * {@code paymentLog} and, when it is one course's row of a payment stored per course, the
     * payment's other course rows that are still PAID. Rows already voided (or never paid) are left
     * as they are. The requested row comes first, so it is the one checked and reported on first.
     *
     * <p>A checkout's planless parent row is not one of them: it posted no ledger credit and paid no
     * installment, so there is nothing of it to undo, and with no plan its institute cannot be
     * resolved. It stays as it is and reports skip it because its voided children hold its money
     * (PaymentGroupSql).
     */
    public List<PaymentLog> rowsToVoid(PaymentLog paymentLog) {
        List<PaymentLog> rows = new java.util.ArrayList<>();
        rows.add(paymentLog);
        if (StringUtils.hasText(paymentLog.getPaymentGroupId())) {
            for (PaymentLog sibling : paymentLogRepository.findByPaymentGroupIdOrderByCreatedAtAsc(
                    paymentLog.getPaymentGroupId())) {
                if (sibling.getId().equals(paymentLog.getId())) continue;
                if (sibling.getUserPlan() == null) continue;
                if (!"PAID".equalsIgnoreCase(sibling.getPaymentStatus())) continue;
                rows.add(sibling);
            }
        }
        return rows;
    }

    /**
     * What a void or a delete of this payment would take with it, so the confirmation can say so
     * before the admin agrees. Asked of the server because the screens cannot always know: a learner
     * ledger line or a filtered Manage Payments row shows only one course's share.
     */
    public PaymentRowsDTO describeRows(String paymentLogId, String instituteId) {
        PaymentLog paymentLog = paymentLogRepository.findById(paymentLogId)
                .orElseThrow(() -> new VacademyException("Payment not found: " + paymentLogId));
        assertBelongsToInstitute(paymentLog, instituteId);
        List<PaymentLog> voiding = rowsToVoid(paymentLog);
        List<PaymentLog> deleting = new java.util.ArrayList<>();
        deleting.add(paymentLog);
        if (StringUtils.hasText(paymentLog.getPaymentGroupId())) {
            for (PaymentLog sibling : paymentLogRepository.findByPaymentGroupIdOrderByCreatedAtAsc(
                    paymentLog.getPaymentGroupId())) {
                if (isDeletedWith(paymentLog, sibling)) deleting.add(sibling);
            }
        }
        return PaymentRowsDTO.builder()
                .voidRows(voiding.size())
                .voidAmount(total(voiding))
                .deleteRows(deleting.size())
                .deleteAmount(total(deleting))
                .currency(paymentLog.getCurrency())
                .build();
    }

    /**
     * Whether {@code sibling} goes when {@code paymentLog}'s payment is deleted: its other course
     * rows that were paid or voided. Pending and failed attempts never counted as this payment,
     * and a checkout's planless parent stays (see {@link #rowsToVoid}).
     */
    public static boolean isDeletedWith(PaymentLog paymentLog, PaymentLog sibling) {
        if (sibling.getId().equals(paymentLog.getId()) || sibling.getUserPlan() == null) return false;
        String status = sibling.getPaymentStatus() != null ? sibling.getPaymentStatus().toUpperCase() : "";
        return "PAID".equals(status) || VOIDED.equals(status);
    }

    private static Double total(List<PaymentLog> rows) {
        Double sum = null;
        for (PaymentLog row : rows) {
            sum = sum(sum, row.getPaymentAmount());
        }
        return sum;
    }

    /**
     * Commerce (WP-04). COD and counter payments of a shop order are recorded as MANUAL or
     * OFFLINE, which is exactly what this service voids. Voiding one would unwind a GST
     * document and leave the order, its tenders and its stock untouched, so it is refused; a
     * shop payment is reversed in Commerce (cancel, return, refund). Field-injected and
     * null-safe so tests that build this service by hand are unaffected.
     */
    @org.springframework.beans.factory.annotation.Autowired
    private vacademy.io.admin_core_service.features.commerce.document.service.CommerceDocumentGuard commerceDocumentGuard;

    /** Field-injected and null in tests that build this service by hand; every use checks. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.fee_control.service.FeeControlGuard feeControlGuard;

    /**
     * The institute's date rules for changing a recorded payment: nothing in a locked period or
     * on a day its centre has closed is voided. Shared with the permanent delete.
     */
    public void requireDateOpen(PaymentLog paymentLog, String instituteId) {
        if (feeControlGuard != null) {
            feeControlGuard.requirePaymentChangeAllowed(instituteId, paymentLog);
        }
        requireNoRefundOnRecord(paymentLog);
    }

    /** Field-injected and null in tests that build this service by hand; every use checks. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.fee_control.repository.FeeRefundRepository feeRefundRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.fee_control.service.FeeReceiptLinks feeReceiptLinks;

    /**
     * A payment with a refund or a return on record (requested, approved or completed) is not
     * voided or deleted: part of it has gone back to the learner, or is about to.
     */
    public void requireNoRefundOnRecord(PaymentLog paymentLog) {
        if (feeRefundRepository != null && paymentLog != null && paymentLog.getId() != null
                && feeRefundRepository.existsLiveForPayment(paymentLog.getId())) {
            throw new vacademy.io.admin_core_service.features.fee_control.service.FeeControlRefusal(
                    vacademy.io.admin_core_service.features.fee_control.service.FeeControlRefusal.REFUND_ON_RECORD,
                    "This payment has a refund or a return on record, so it cannot be voided or deleted.");
        }
    }

    /**
     * Records that a hand-recorded payment was returned unpaid (a cheque that did not clear).
     * Everything a void undoes is undone, completely: the installments are due again, invoices
     * tied to the payment are unwound, the receipt issued for it is marked, what it left
     * unallocated is cleared and its ledger credit, where one was booked, is reversed. The row
     * stays, as payment_status BOUNCED with its allocations relabelled BOUNCE_REVERSAL, so it
     * drops out of every collected figure and stays in the payment history.
     *
     * <p>A payment stored per course is one payment: every paid row of it goes together. Who
     * may do this is the caller's decision; the date rules are checked here.
     */
    @Transactional
    public PaymentVoidResultDTO bouncePayment(String paymentLogId, String instituteId, String reason, String markedBy) {
        if (!StringUtils.hasText(instituteId)) {
            throw new VacademyException("instituteId is required");
        }
        PaymentLog paymentLog = paymentLogRepository.findById(paymentLogId)
                .orElseThrow(() -> new VacademyException("Payment not found: " + paymentLogId));
        List<PaymentLog> rows = rowsToVoid(paymentLog);
        for (PaymentLog row : rows) {
            assertVoidable(row);
            assertBelongsToInstitute(row, instituteId);
            requireDateOpen(row, instituteId);
        }
        PaymentVoidResultDTO total = null;
        for (PaymentLog row : rows) {
            PaymentVoidResultDTO one = unwind(row, instituteId, reason, markedBy, Unwind.BOUNCE, true);
            if (total == null) {
                total = one;
                total.setPaymentLogId(paymentLogId);
                continue;
            }
            total.setAmount(sum(total.getAmount(), one.getAmount()));
            total.setInstallmentsReopened(total.getInstallmentsReopened() + one.getInstallmentsReopened());
            total.setInvoicesUpdated(total.getInvoicesUpdated() + one.getInvoicesUpdated());
            total.setCreditReversed(nz(total.getCreditReversed()).add(nz(one.getCreditReversed())));
        }
        if (total != null) {
            total.setPaymentsVoided(rows.size());
        }
        return total;
    }

    /** Refuses a shop order's payment, which is reversed in Commerce. For callers outside this class. */
    public void refuseShopPayment(PaymentLog paymentLog, String action) {
        if (commerceDocumentGuard != null) {
            commerceDocumentGuard.refuseCommerceLog(paymentLog, action);
        }
    }

    private void assertVoidable(PaymentLog paymentLog) {
        if (commerceDocumentGuard != null) {
            commerceDocumentGuard.refuseCommerceLog(paymentLog, "void this payment");
        }
        String vendor = paymentLog.getVendor() != null ? paymentLog.getVendor().trim().toUpperCase() : "";
        if (!VOIDABLE_VENDORS.contains(vendor)) {
            throw new VacademyException("Only offline or manually recorded payments can be voided. "
                    + "An online payment has to be refunded through the payment gateway.");
        }
        if (VOIDED.equalsIgnoreCase(paymentLog.getPaymentStatus())) {
            throw new VacademyException("This payment has already been voided");
        }
        if (BOUNCED.equalsIgnoreCase(paymentLog.getPaymentStatus())) {
            throw new VacademyException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "This payment has already been marked as returned");
        }
        if (!"PAID".equalsIgnoreCase(paymentLog.getPaymentStatus())) {
            throw new VacademyException("Only a paid payment can be voided (status: "
                    + paymentLog.getPaymentStatus() + ")");
        }
    }

    private static Double sum(Double a, Double b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + b;
    }

    /** Voids one payment_log row: everything {@link #voidPayment} describes, for that row alone. */
    private PaymentVoidResultDTO voidOne(PaymentLog paymentLog, String instituteId,
                                         String reason, String voidedBy) {
        boolean complete = feeControlGuard != null && feeControlGuard.settingsOf(instituteId).fullVoidUnwind();
        return unwind(paymentLog, instituteId, reason, voidedBy, Unwind.VOID, complete);
    }

    /**
     * Takes one payment_log row back. {@code complete} adds the two steps the plain void leaves
     * out: the receipt the instalment routes issued for the payment is marked, and what the
     * payment left unallocated is cleared.
     */
    private PaymentVoidResultDTO unwind(PaymentLog paymentLog, String instituteId, String reason, String voidedBy,
                                        Unwind how, boolean complete) {
        String paymentLogId = paymentLog.getId();

        assertVoidable(paymentLog);

        List<StudentFeeAllocationLedger> allocations = allocationRepository.findByPaymentLogId(paymentLogId);
        assertBelongsToInstitute(paymentLog, instituteId);

        String stamp = how.stampWord + " " + LocalDateTime.now().withNano(0)
                + (StringUtils.hasText(voidedBy) ? " by " + voidedBy : "")
                + (StringUtils.hasText(reason) ? ": " + reason.trim() : "");

        // 1. Give the installments back what this payment had paid on them.
        int installmentsReopened = 0;
        java.util.Set<String> billIds = new java.util.LinkedHashSet<>();
        BigDecimal allocatedTotal = BigDecimal.ZERO;
        for (StudentFeeAllocationLedger allocation : allocations) {
            if (VOIDED.equals(allocation.getAllocationType())
                    || BOUNCE_REVERSAL.equals(allocation.getAllocationType())) continue;
            BigDecimal allocated = nz(allocation.getAmountAllocated());
            billIds.add(allocation.getStudentFeePaymentId());
            allocatedTotal = allocatedTotal.add(allocated);
            if (allocated.signum() != 0) {
                StudentFeePayment bill = studentFeePaymentRepository
                        .findById(allocation.getStudentFeePaymentId()).orElse(null);
                if (bill != null) {
                    BigDecimal paid = nz(bill.getAmountPaid()).subtract(allocated).max(BigDecimal.ZERO);
                    bill.setAmountPaid(paid);
                    bill.setStatus(statusAfterUnallocation(bill.getStatus(), paid, nz(bill.getAmountExpected())));
                    studentFeePaymentRepository.save(bill);
                    installmentsReopened++;
                }
            }
            // Kept, relabelled: the allocation history still shows where the money had gone.
            allocation.setAllocationType(how.allocationLabel);
            allocation.setRemarks(allocation.getRemarks() != null
                    ? allocation.getRemarks() + " | " + stamp
                    : stamp);
            allocationRepository.save(allocation);
        }

        // 2. Invoices tied to the payment.
        int invoicesUpdated = invoiceService.unwindInvoicesForVoidedPayment(paymentLogId, reason, voidedBy);
        if (complete && feeReceiptLinks != null) {
            invoicesUpdated += feeReceiptLinks.markReceiptsOf(paymentLog, billIds, allocatedTotal, reason, voidedBy);
        }

        // 3. Ledger: out of "total paid".
        BigDecimal creditReversed = userAccountLedgerService.reverseCreditsForVoidedPayment(
                paymentLogId, how.ledgerRemark + (StringUtils.hasText(reason) ? ": " + reason.trim() : ""));

        // 4. The payment itself.
        String previousStatus = paymentLog.getStatus();
        paymentLog.setPaymentStatus(how.paymentStatus);
        paymentLog.setStatus(how.paymentStatus);
        if (complete) {
            paymentLog.setUnallocatedAmount(null);
        }
        paymentLog.setPaymentSpecificData(withVoidAudit(
                paymentLog.getPaymentSpecificData(), previousStatus, reason, voidedBy));
        paymentLogRepository.save(paymentLog);

        log.info("[PaymentVoid] paymentLog={} amount={} institute={} voidedBy={} installments={} invoices={} "
                        + "creditReversed={} reason={}",
                paymentLogId, paymentLog.getPaymentAmount(), instituteId, voidedBy,
                installmentsReopened, invoicesUpdated, creditReversed, reason);

        return PaymentVoidResultDTO.builder()
                .paymentLogId(paymentLogId)
                .amount(paymentLog.getPaymentAmount())
                .currency(paymentLog.getCurrency())
                .installmentsReopened(installmentsReopened)
                .invoicesUpdated(invoicesUpdated)
                .creditReversed(creditReversed)
                .build();
    }

    /** Refuses a payment that belongs to another institute. Shared with the permanent delete. */
    public void assertBelongsToInstitute(PaymentLog paymentLog, String instituteId) {
        List<StudentFeeAllocationLedger> allocations = allocationRepository.findByPaymentLogId(paymentLog.getId());
        List<InvoicePaymentLogMapping> invoiceMappings =
                invoicePaymentLogMappingRepository.findAllByPaymentLogId(paymentLog.getId());
        if (!StringUtils.hasText(instituteId)
                || !instituteId.equals(resolveInstituteId(paymentLog, allocations, invoiceMappings))) {
            throw new VacademyException("Payment does not belong to this institute");
        }
    }

    /**
     * The institute a payment belongs to. payment_log has no institute_id: a plan payment is
     * scoped by its enrol invite, an admin-invoice payment (no plan) by the invoice it settled,
     * and a fee-schedule payment by the installments it paid.
     */
    private String resolveInstituteId(PaymentLog paymentLog,
                                      List<StudentFeeAllocationLedger> allocations,
                                      List<InvoicePaymentLogMapping> invoiceMappings) {
        UserPlan plan = paymentLog.getUserPlan();
        if (plan != null && plan.getEnrollInvite() != null
                && StringUtils.hasText(plan.getEnrollInvite().getInstituteId())) {
            return plan.getEnrollInvite().getInstituteId();
        }
        for (InvoicePaymentLogMapping mapping : invoiceMappings) {
            if (mapping.getInvoice() != null && StringUtils.hasText(mapping.getInvoice().getInstituteId())) {
                return mapping.getInvoice().getInstituteId();
            }
        }
        for (StudentFeeAllocationLedger allocation : allocations) {
            StudentFeePayment bill = studentFeePaymentRepository
                    .findById(allocation.getStudentFeePaymentId()).orElse(null);
            if (bill != null && StringUtils.hasText(bill.getInstituteId())) {
                return bill.getInstituteId();
            }
        }
        // Last resort — the ledger credit booked for it. A voided admin-invoice payment has no
        // plan, no allocations and (after the void reopened the bill) no invoice link left, but
        // its credit row still names the institute.
        return userAccountLedgerRepository.findByReferenceIdAndEventType(paymentLog.getId(), "CREDIT_PAYMENT")
                .stream()
                .map(vacademy.io.admin_core_service.features.user_account.entity.UserAccountLedger::getInstituteId)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);
    }

    /** Same rules as CpoDiscountService.recomputeStatus: WAIVED and OVERDUE are owned elsewhere. */
    private static String statusAfterUnallocation(String current, BigDecimal paid, BigDecimal expected) {
        if ("WAIVED".equals(current) || "OVERDUE".equals(current)) return current;
        if (expected.signum() == 0) return "PAID";
        if (paid.signum() == 0) return "PENDING";
        if (paid.compareTo(expected) >= 0) return "PAID";
        return "PARTIAL_PAID";
    }

    @SuppressWarnings("unchecked")
    private static String withVoidAudit(String existingJson, String previousStatus,
                                        String reason, String voidedBy) {
        Map<String, Object> data = new HashMap<>();
        try {
            if (StringUtils.hasText(existingJson)) {
                data.putAll(JSON.readValue(existingJson, Map.class));
            }
        } catch (Exception e) {
            // Not JSON we understand — keep it verbatim rather than lose it.
            data.put("original_payment_specific_data", existingJson);
        }
        data.put("voided_at", LocalDateTime.now().toString());
        data.put("voided_by", StringUtils.hasText(voidedBy) ? voidedBy : "system");
        data.put("status_before_void", previousStatus);
        if (StringUtils.hasText(reason)) {
            data.put("void_reason", reason.trim());
        }
        try {
            return JSON.writeValueAsString(data);
        } catch (Exception e) {
            return existingJson;
        }
    }

    /**
     * Sub-org admins cannot void collections — mirrors CpoSideViewService#assertNotSubOrgAdmin,
     * which blocks them from recording or editing CPO payments for the same reason: what a
     * sub-org has collected is part of its finance agreement with the parent institute.
     */
    public void assertNotSubOrgAdmin(String userId) {
        if (!StringUtils.hasText(userId)) return;
        try {
            List<String> subOrgLinks = facultyMappingRepository
                    .findDistinctSubOrgIdsByUserAndLinkage(userId, List.of("ACTIVE"));
            if (subOrgLinks != null && !subOrgLinks.isEmpty()) {
                log.warn("Blocked payment void by sub-org admin userId={} (subOrgs={})", userId, subOrgLinks);
                throw new VacademyException("Only the parent institute admin can void a payment.");
            }
        } catch (VacademyException ve) {
            throw ve;
        } catch (Exception e) {
            log.warn("Could not verify sub-org-admin status for userId={} ({}); allowing the void.",
                    userId, e.getMessage());
        }
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
