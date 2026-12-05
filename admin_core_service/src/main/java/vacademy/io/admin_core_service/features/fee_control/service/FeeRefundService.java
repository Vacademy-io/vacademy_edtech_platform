package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights;
import vacademy.io.admin_core_service.features.fee_control.dto.BounceRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.FeeRefundDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.ModeTotalDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PaymentStandingDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PendingApprovalsDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PendingConcessionDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundBillDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundCompleteDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundSummaryDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundTotalDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundablePaymentDTO;
import vacademy.io.admin_core_service.features.fee_control.entity.FeeRefund;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeDayQuery;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeRefundRepository;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeeAllocationLedger;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeeAllocationLedgerRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeePaymentRepository;
import vacademy.io.admin_core_service.features.one_off_due.service.OneOffDueService;
import vacademy.io.admin_core_service.features.user_account.service.UserAccountLedgerService;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentVoidResultDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentDateDefaults;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentVoidService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Refunds of recorded fee payments and returned payments, for an institute that has turned
 * {@code FEE_CONTROL_SETTING.refunds} on.
 *
 * <p>A refund is requested by staff who may record payments for the learner, approved or
 * rejected by someone who decides ({@link FeeApprovals}; never the requester), and completed
 * once the money has gone back. Only completion changes anything: the chosen bills become due
 * again by the refunded amount, the allocation ledger gets a REFUND row per bill, the learner's
 * account ledger takes the amount back out of "paid" where the payment had been credited, and
 * the payment itself stays PAID. Refunds can be partial and repeated up to the payment's
 * amount. A refund of a gateway payment is a record only: the money is returned outside.
 *
 * <p>A returned payment (a cheque that did not clear) needs no approval: the payment is taken
 * back completely ({@link PaymentVoidService#bouncePayment}) and kept as BOUNCED, with an
 * optional charge raised on the learner.
 *
 * <p>Both pass the institute's date rules ({@link FeeControlGuard}): a refund by its refund
 * date, a return by the day of the payment.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeeRefundService {

    private static final List<String> OPEN = List.of(FeeRefund.REQUESTED, FeeRefund.APPROVED);
    private static final List<String> DONE = List.of(FeeRefund.COMPLETED);
    private static final List<String> ALL_STATUSES =
            List.of(FeeRefund.REQUESTED, FeeRefund.APPROVED, FeeRefund.REJECTED, FeeRefund.COMPLETED);
    private static final List<String> ALL_KINDS = List.of(FeeRefund.KIND_REFUND, FeeRefund.KIND_BOUNCE);
    private static final String REFUND_ROW = "REFUND";
    private static final int LIST_LIMIT = 500;
    private static final int MAX_RANGE_DAYS = 366;
    private static final int MAX_STANDING_IDS = 200;

    private final FeeRefundRepository refundRepository;
    private final PaymentLogRepository paymentLogRepository;
    private final StudentFeeAllocationLedgerRepository allocationRepository;
    private final StudentFeePaymentRepository billRepository;
    private final PaymentVoidService paymentVoidService;
    private final UserAccountLedgerService userAccountLedgerService;
    private final OneOffDueService oneOffDueService;
    private final FeeControlGuard feeControlGuard;
    private final FeeApprovals feeApprovals;
    private final CentreScopeGuard centreScopeGuard;
    private final CollectionRights collectionRights;
    private final FeeControlAccess access;
    private final FeeDayQuery dayQuery;
    private final FeeReceiptLinks receiptLinks;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    // ------------------------------------------------------------------ reads

    /** What a payment holds for a refund. */
    @Transactional(readOnly = true)
    public RefundablePaymentDTO describe(CustomUserDetails user, String instituteId, String paymentLogId) {
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        PaymentLog payment = paymentOf(instituteId, paymentLogId);
        requireMaySee(user, instituteId, payment);
        Standing standing = standing(payment);
        List<FeeRefundDTO> refunds = new ArrayList<>();
        for (FeeRefund refund : refundRepository.findByPaymentLogIdOrderByCreatedAtAsc(payment.getId())) {
            refunds.add(toDto(refund));
        }
        List<RefundBillDTO> bills = new ArrayList<>();
        for (RefundMath.OnBill bill : standing.onBills()) {
            bills.add(RefundBillDTO.builder().studentFeePaymentId(bill.billId()).amount(bill.allocated())
                    .dueDate(bill.dueDate()).build());
        }
        BigDecimal reserved = refundRepository.sumRefunds(payment.getId(), OPEN);
        boolean paid = "PAID".equalsIgnoreCase(payment.getPaymentStatus());
        return RefundablePaymentDTO.builder()
                .paymentLogId(payment.getId())
                .userId(payment.getUserId())
                .subOrgId(payment.getSubOrgId())
                .paymentAmount(amountOf(payment))
                .currency(payment.getCurrency())
                .paymentStatus(payment.getPaymentStatus())
                .refundedAmount(RefundMath.money(standing.completed()))
                .pendingAmount(RefundMath.money(reserved))
                .refundableBalance(paid ? RefundMath.refundable(amountOf(payment), standing.completed(), reserved)
                        : BigDecimal.ZERO.setScale(2))
                .notOnBills(standing.offBillsLeft())
                .bills(bills)
                .refunds(refunds)
                .build();
    }

    /**
     * Where each of these payments stands, for a list that shows many at once. {@code ids} are
     * payment ids or ids of the fee receipts issued for them; an id that names no payment of
     * this institute, or one the caller may not see, is left out of the answer.
     */
    @Transactional(readOnly = true)
    public List<PaymentStandingDTO> standing(CustomUserDetails user, String instituteId, List<String> ids) {
        if (!StringUtils.hasText(instituteId)) {
            throw refused("institute_id is required");
        }
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        if (ids != null && ids.size() > MAX_STANDING_IDS) {
            throw refused("Ask about at most " + MAX_STANDING_IDS + " payments at a time.");
        }
        FeeControlAccess.RefundView view = access.refundView(user, instituteId);
        List<PaymentStandingDTO> out = new ArrayList<>();
        Set<String> asked = new LinkedHashSet<>(ids == null ? List.<String>of() : ids);
        for (String id : asked) {
            if (!StringUtils.hasText(id)) {
                continue;
            }
            PaymentLog payment;
            try {
                payment = paymentOf(instituteId, id);
            } catch (ForbiddenException | VacademyException notOurs) {
                continue;
            }
            PaymentStandingDTO standing = standingOf(user, instituteId, id, payment, view);
            if (standing != null) {
                out.add(standing);
            }
        }
        return out;
    }

    /**
     * A learner's paid and returned payments in this institute, newest first, with where each
     * stands: the payments recorded on the plan and the ones recorded against instalments
     * alike. Payments the caller may not see are left out.
     */
    @Transactional(readOnly = true)
    public List<PaymentStandingDTO> standingOfLearner(CustomUserDetails user, String instituteId, String learnerUserId) {
        if (!StringUtils.hasText(instituteId) || !StringUtils.hasText(learnerUserId)) {
            throw refused("instituteId and userId are required");
        }
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        FeeControlAccess.RefundView view = access.refundView(user, instituteId);
        @SuppressWarnings("unchecked")
        List<Object> rows = entityManager.createNativeQuery("""
                        SELECT pl.id FROM payment_log pl
                         WHERE pl.user_id = :userId
                           AND pl.payment_status IN ('PAID', 'BOUNCED')
                         ORDER BY pl.created_at DESC, pl.id DESC
                         LIMIT :limit
                        """)
                .setParameter("userId", learnerUserId)
                .setParameter("limit", MAX_STANDING_IDS)
                .getResultList();
        List<PaymentStandingDTO> out = new ArrayList<>();
        for (Object row : rows) {
            PaymentLog payment;
            try {
                payment = paymentOf(instituteId, row.toString());
            } catch (ForbiddenException | VacademyException notOurs) {
                continue; // a payment of another institute the learner also studies at
            }
            PaymentStandingDTO standing = standingOf(user, instituteId, payment.getId(), payment, view);
            if (standing != null) {
                out.add(standing);
            }
        }
        return out;
    }

    private PaymentStandingDTO standingOf(CustomUserDetails user, String instituteId, String askedId,
            PaymentLog payment, FeeControlAccess.RefundView view) {
        // An admin handles every payment of the institute; anyone else is asked per payment.
        boolean handles = access.isAdmin(user, instituteId) || mayHandle(user, instituteId, payment);
        if (!handles && !access.covers(view, payment.getSubOrgId(), payment.getUserId())) {
            return null;
        }
        BigDecimal amount = amountOf(payment);
        BigDecimal completed = refundRepository.sumRefunds(payment.getId(), DONE);
        BigDecimal reserved = refundRepository.sumRefunds(payment.getId(), OPEN);
        boolean paid = "PAID".equalsIgnoreCase(payment.getPaymentStatus());
        boolean returned = PaymentVoidService.BOUNCED.equalsIgnoreCase(payment.getPaymentStatus());
        boolean handRecorded = PaymentDateDefaults.isHandRecorded(payment.getVendor());
        boolean onRecord = refundRepository.existsLiveForPayment(payment.getId());
        BigDecimal balance = paid ? RefundMath.refundable(amount, completed, reserved) : BigDecimal.ZERO.setScale(2);
        return PaymentStandingDTO.builder()
                .id(askedId)
                .paymentLogId(payment.getId())
                .userId(payment.getUserId())
                .subOrgId(payment.getSubOrgId())
                .paymentAmount(amount)
                .currency(payment.getCurrency())
                .paymentStatus(payment.getPaymentStatus())
                .vendor(payment.getVendor())
                .handRecorded(handRecorded)
                .paymentMode(payment.getPaymentMode())
                .paymentReference(payment.getPaymentReference())
                .paymentDate(BusinessDates.dayOf(payment.getDate()))
                .recordedAt(payment.getCreatedAt())
                .refundedAmount(RefundMath.money(completed))
                .pendingAmount(RefundMath.money(reserved))
                .netAmount(returned ? BigDecimal.ZERO.setScale(2)
                        : RefundMath.money(amount.subtract(completed).max(BigDecimal.ZERO)))
                .refundableBalance(balance)
                .refundState(RefundMath.stateOf(returned, amount, completed, reserved))
                .refundOnRecord(onRecord)
                .inAccountHistory(hasAccountHistoryLine(payment.getId()))
                .completedRefundIds(completedRefundIds(payment.getId()))
                .canRequestRefund(paid && handles && balance.signum() > 0)
                .canMarkReturned(paid && handles && handRecorded && !onRecord)
                .build();
    }

    private List<String> completedRefundIds(String paymentLogId) {
        List<String> ids = new ArrayList<>();
        for (FeeRefund refund : refundRepository.findByPaymentLogIdOrderByCreatedAtAsc(paymentLogId)) {
            if (FeeRefund.KIND_REFUND.equals(refund.getKind()) && FeeRefund.COMPLETED.equals(refund.getStatus())) {
                ids.add(refund.getId());
            }
        }
        return ids;
    }

    /** Whether the payment was booked to the learner's account ledger as a credit of its own. */
    private boolean hasAccountHistoryLine(String paymentLogId) {
        Object found = entityManager.createNativeQuery("""
                        SELECT COUNT(*) FROM user_account_ledger l
                         WHERE l.reference_id = :id AND l.event_type = 'CREDIT_PAYMENT'
                        """)
                .setParameter("id", paymentLogId)
                .getSingleResult();
        return decimal(found).signum() > 0;
    }

    /**
     * Refunds and returns of the institute, newest first, for those who may read them
     * ({@link FeeControlAccess#refundView}): the admin, someone who decides, and a centre's
     * collecting staff, each within the centres they reach.
     */
    @Transactional(readOnly = true)
    public List<FeeRefundDTO> list(CustomUserDetails user, String instituteId, String status, String kind,
            List<String> subOrgIds) {
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        FeeControlAccess.RefundView view = access.requireRefundView(user, instituteId);
        CentreFilter centres = CentreFilter.of(subOrgIds);
        Map<String, Boolean> seen = new HashMap<>();
        List<FeeRefundDTO> out = new ArrayList<>();
        for (FeeRefund refund : refundRepository.findOfInstitute(instituteId, oneOf(status, ALL_STATUSES, "status"),
                oneOf(kind, ALL_KINDS, "kind"), PageRequest.of(0, LIST_LIMIT))) {
            if (!centres.isOff() && !centres.matches(refund.getSubOrgId())) {
                continue;
            }
            // One answer per centre, or per learner for a record filed under no centre.
            String key = refund.getSubOrgId() != null ? "c:" + refund.getSubOrgId() : "u:" + refund.getUserId();
            if (seen.computeIfAbsent(key, k -> access.covers(view, refund.getSubOrgId(), refund.getUserId()))) {
                out.add(toDto(refund));
            }
        }
        return out;
    }

    /**
     * Collected, refunded and net for a date range, for the centres the caller may read
     * ({@link FeeControlAccess#refundView}) narrowed to the ones asked for.
     *
     * <p>Collected is exactly what day close counts: the hand-recorded payments of
     * {@link FeeDayQuery} that are PAID, by the day they count on ({@link BusinessDates}) in the
     * institute's time zone, added up by {@link DayCloseMath}. Payments returned unpaid are
     * left out of it and reported on their own; voided ones are in neither. Refunded is the
     * completed refunds by the day the money went back. Net is collected less the refunds of
     * those same payments: a refund of a payment that is not hand-recorded (an online one) is in
     * {@code refunded} and named in {@code refundedOutsideCollected}, and is not taken off.
     */
    @Transactional(readOnly = true)
    public RefundSummaryDTO summary(CustomUserDetails user, String instituteId, List<String> subOrgIds,
            LocalDate from, LocalDate to) {
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        FeeControlAccess.RefundView view = access.requireRefundView(user, instituteId);
        ZoneId zone = feeControlGuard.zoneOf(instituteId);
        LocalDate today = LocalDate.now(zone);
        LocalDate last = to != null ? to : today;
        LocalDate first = from != null ? from : last.minusDays(29);
        if (first.isAfter(last)) {
            throw refused("The range starts after it ends.");
        }
        if (first.plusDays(MAX_RANGE_DAYS).isBefore(last)) {
            throw refused("Choose a range of at most " + MAX_RANGE_DAYS + " days.");
        }
        Set<String> scope = summaryScope(view, instituteId, subOrgIds);

        // Refunded, by the day the money went back.
        List<FeeRefund> refunds = new ArrayList<>();
        for (FeeRefund refund : refundRepository.findCompletedRefunds(instituteId, first, last)) {
            if (scope.contains(centreKey(refund.getSubOrgId()))) {
                refunds.add(refund);
            }
        }
        Set<String> notCollectedHere = paymentsNotHandRecorded(refunds);
        Map<String, RefundTotalDTO> rows = new TreeMap<>();
        Map<String, RefundTotalDTO> byCentre = new TreeMap<>();
        Map<String, BigDecimal> outsideByCentre = new HashMap<>();
        BigDecimal refunded = BigDecimal.ZERO;
        BigDecimal outside = BigDecimal.ZERO;
        for (FeeRefund refund : refunds) {
            String centre = centreKey(refund.getSubOrgId());
            String mode = DayCloseMath.modeOf(refund.getRefundMode());
            add(rows, refund.getRefundDate() + "|" + centre + "|" + mode, refund, refund.getRefundDate(), mode);
            add(byCentre, centre, refund, null, null);
            refunded = refunded.add(refund.getAmount());
            if (notCollectedHere.contains(refund.getPaymentLogId())) {
                outside = outside.add(refund.getAmount());
                outsideByCentre.merge(centre, refund.getAmount(), BigDecimal::add);
            }
        }

        // Collected and returned, from the rows day close reads.
        List<DayCloseMath.Payment> paid = new ArrayList<>();
        Map<String, List<DayCloseMath.Payment>> paidByCentre = new HashMap<>();
        Map<String, BigDecimal> returnedByCentre = new HashMap<>();
        Set<String> returnedPayments = new HashSet<>();
        BigDecimal returned = BigDecimal.ZERO;
        if (!scope.isEmpty()) {
            for (FeeDayQuery.Row row : dayQuery.payments(instituteId, scope, first, last, zone)) {
                String centre = centreKey(row.subOrgId());
                if ("PAID".equalsIgnoreCase(row.status())) {
                    DayCloseMath.Payment payment = new DayCloseMath.Payment(row.paymentLogId(), row.paymentGroupId(),
                            row.amount(), row.mode(), row.currency());
                    paid.add(payment);
                    paidByCentre.computeIfAbsent(centre, c -> new ArrayList<>()).add(payment);
                } else if (PaymentVoidService.BOUNCED.equalsIgnoreCase(row.status())) {
                    BigDecimal amount = row.amount() == null ? BigDecimal.ZERO : row.amount();
                    returned = returned.add(amount);
                    returnedByCentre.merge(centre, amount, BigDecimal::add);
                    returnedPayments.add(StringUtils.hasText(row.paymentGroupId()) ? row.paymentGroupId() : row.paymentLogId());
                }
            }
        }
        DayCloseMath.Expected collected = DayCloseMath.expected(paid);
        List<ModeTotalDTO> modes = new ArrayList<>();
        for (DayCloseMath.ModeTotal total : collected.totals()) {
            modes.add(new ModeTotalDTO(total.mode(), total.amount(), total.count()));
        }

        Set<String> centresWithFigures = new java.util.TreeSet<>(byCentre.keySet());
        centresWithFigures.addAll(paidByCentre.keySet());
        centresWithFigures.addAll(returnedByCentre.keySet());
        List<RefundTotalDTO> centreRows = new ArrayList<>();
        for (String centre : centresWithFigures) {
            RefundTotalDTO row = byCentre.get(centre);
            if (row == null) {
                row = RefundTotalDTO.builder().subOrgId(centre.isEmpty() ? null : centre)
                        .refunded(BigDecimal.ZERO.setScale(2)).build();
            }
            DayCloseMath.Expected ofCentre = DayCloseMath.expected(paidByCentre.getOrDefault(centre, List.of()));
            row.setCollected(ofCentre.totalAmount());
            row.setCollectedCount(ofCentre.paymentCount());
            row.setReturned(RefundMath.money(returnedByCentre.getOrDefault(centre, BigDecimal.ZERO)));
            row.setNet(RefundMath.money(ofCentre.totalAmount().subtract(row.getRefunded())
                    .add(outsideByCentre.getOrDefault(centre, BigDecimal.ZERO))));
            centreRows.add(row);
        }
        return RefundSummaryDTO.builder()
                .instituteId(instituteId)
                .from(first)
                .to(last)
                .timeZone(zone.getId())
                .collected(collected.totalAmount())
                .collectedCount(collected.paymentCount())
                .collectedModes(modes)
                .refunded(RefundMath.money(refunded))
                .count(refunds.size())
                .refundedCount(refunds.size())
                .refundedOutsideCollected(RefundMath.money(outside))
                .net(RefundMath.money(collected.totalAmount().subtract(refunded).add(outside)))
                .returned(RefundMath.money(returned))
                .returnedCount(returnedPayments.size())
                .byCentre(centreRows)
                .rows(new ArrayList<>(rows.values()))
                .build();
    }

    /**
     * The centres a summary covers, as keys ({@link FeeDayQuery#INSTITUTE_ITSELF} for the
     * institute itself): what the caller may read, narrowed to what was asked for. Nothing
     * asked for means everything the caller may read.
     */
    private Set<String> summaryScope(FeeControlAccess.RefundView view, String instituteId, List<String> requested) {
        Set<String> reach = new LinkedHashSet<>();
        if (view.all()) {
            reach.add(FeeDayQuery.INSTITUTE_ITSELF);
            reach.addAll(access.centresOf(instituteId).keySet());
        } else {
            reach.addAll(view.centres());
        }
        CentreFilter asked = CentreFilter.of(requested);
        if (asked.isOff()) {
            return reach;
        }
        Set<String> scope = new LinkedHashSet<>();
        for (String centre : reach) {
            if (asked.matches(centre.isEmpty() ? null : centre)) {
                scope.add(centre);
            }
        }
        return scope;
    }

    private static String centreKey(String subOrgId) {
        return StringUtils.hasText(subOrgId) ? subOrgId : FeeDayQuery.INSTITUTE_ITSELF;
    }

    /** Of these refunds' payments, the ones day close does not count: not recorded by hand. */
    private Set<String> paymentsNotHandRecorded(List<FeeRefund> refunds) {
        Set<String> ids = new HashSet<>();
        for (FeeRefund refund : refunds) {
            ids.add(refund.getPaymentLogId());
        }
        Set<String> out = new HashSet<>();
        if (ids.isEmpty()) {
            return out;
        }
        @SuppressWarnings("unchecked")
        List<Object> rows = entityManager.createNativeQuery("""
                        SELECT pl.id FROM payment_log pl
                         WHERE pl.id IN (:ids)
                           AND (pl.vendor IS NULL OR UPPER(pl.vendor) NOT IN ('MANUAL', 'OFFLINE'))
                        """)
                .setParameter("ids", ids)
                .getResultList();
        for (Object row : rows) {
            if (row != null) {
                out.add(row.toString());
            }
        }
        return out;
    }

    private static void add(Map<String, RefundTotalDTO> into, String key, FeeRefund refund, LocalDate day, String mode) {
        RefundTotalDTO row = into.computeIfAbsent(key, k -> RefundTotalDTO.builder().refundDate(day)
                .subOrgId(refund.getSubOrgId()).refundMode(mode).refunded(BigDecimal.ZERO.setScale(2)).build());
        row.setRefunded(RefundMath.money(row.getRefunded().add(refund.getAmount())));
        row.setCount(row.getCount() + 1);
    }

    /**
     * Cash refunded on one day for one centre ({@code subOrgId} null = the institute itself):
     * what left the cash drawer that day. Zero when the institute does not use refunds.
     */
    @Transactional(readOnly = true)
    public BigDecimal cashRefundedOn(String instituteId, String subOrgId, LocalDate day) {
        if (!feeControlGuard.settingsOf(instituteId).refunds()) {
            return BigDecimal.ZERO;
        }
        BigDecimal cash = BigDecimal.ZERO;
        for (FeeRefund refund : refundRepository.findCompletedRefunds(instituteId, day, day)) {
            boolean sameCentre = StringUtils.hasText(subOrgId) ? subOrgId.equals(refund.getSubOrgId())
                    : !StringUtils.hasText(refund.getSubOrgId());
            if (sameCentre && DayCloseMath.CASH.equals(DayCloseMath.modeOf(refund.getRefundMode()))) {
                cash = cash.add(refund.getAmount());
            }
        }
        return cash;
    }

    /**
     * For the collection reports: money refunded with a refund date in the range, for the
     * centres the report is filtered to. Null when the institute does not use refunds or
     * nothing was refunded, so a report can leave the figure out. No access check: the report
     * has made its own.
     */
    @Transactional(readOnly = true)
    public BigDecimal refundedBetween(String instituteId, CentreFilter centres, LocalDate from, LocalDate to) {
        if (!StringUtils.hasText(instituteId) || !feeControlGuard.settingsOf(instituteId).refunds()) {
            return null;
        }
        BigDecimal total = BigDecimal.ZERO;
        for (FeeRefund refund : refundRepository.findCompletedRefunds(instituteId,
                from != null ? from : LocalDate.of(1900, 1, 1), to != null ? to : LocalDate.of(9999, 12, 31))) {
            if (centres == null || centres.isOff() || centres.matches(refund.getSubOrgId())) {
                total = total.add(refund.getAmount());
            }
        }
        return total.signum() > 0 ? RefundMath.money(total) : null;
    }

    /** What waits for this caller's decision: concession requests and refund requests. Approvers only. */
    @Transactional(readOnly = true)
    public PendingApprovalsDTO pending(CustomUserDetails user, String instituteId, List<String> subOrgIds) {
        requireStaffOf(user, instituteId);
        if (!feeApprovals.mayDecide(user, instituteId)) {
            throw new ForbiddenException("Access denied: you do not decide requests for this institute");
        }
        CentreFilter centres = CentreFilter.of(centreScopeGuard.scopedSubOrgIds(user, instituteId, subOrgIds));
        Set<String> own = centreScopeGuard.callerCentres(user, instituteId);

        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT b.id, b.user_id,
                               (SELECT s.full_name FROM student s WHERE s.user_id = b.user_id LIMIT 1),
                               b.sub_org_id, b.user_plan_id, h.amount, b.amount_expected, h.reason,
                               h.actor_user_id, h.created_at
                          FROM student_fee_adjustment_history h
                          JOIN student_fee_payment b ON b.current_adjustment_history_id = h.id
                         WHERE h.institute_id = :instituteId
                           AND h.resulting_status = 'PENDING_FOR_APPROVAL'
                         ORDER BY h.created_at, h.id
                         LIMIT 500
                        """)
                .setParameter("instituteId", instituteId)
                .getResultList();
        List<PendingConcessionDTO> concessions = new ArrayList<>();
        for (Object[] r : rows) {
            String centre = str(r[3]);
            if (!centres.isOff() && !centres.matches(centre)) {
                continue;
            }
            if (own != null && !centreScopeGuard.recordWithin(own, centre, str(r[1]))) {
                continue;
            }
            concessions.add(PendingConcessionDTO.builder()
                    .studentFeePaymentId(str(r[0]))
                    .userId(str(r[1]))
                    .learnerName(str(r[2]))
                    .subOrgId(centre)
                    .userPlanId(str(r[4]))
                    .amount(decimal(r[5]))
                    .amountExpected(decimal(r[6]))
                    .reason(str(r[7]))
                    .requestedBy(str(r[8]))
                    .requestedAt(dateTime(r[9]))
                    .canDecide(!user.getUserId().equals(str(r[8])))
                    .build());
        }
        List<FeeRefundDTO> refunds = new ArrayList<>();
        if (feeControlGuard.settingsOf(instituteId).refunds()) {
            for (FeeRefund refund : refundRepository.findOfInstitute(instituteId, List.of(FeeRefund.REQUESTED),
                    List.of(FeeRefund.KIND_REFUND), PageRequest.of(0, LIST_LIMIT))) {
                if (!centres.isOff() && !centres.matches(refund.getSubOrgId())) {
                    continue;
                }
                if (own != null && !centreScopeGuard.recordWithin(own, refund.getSubOrgId(), refund.getUserId())) {
                    continue;
                }
                refunds.add(toDto(refund));
            }
        }
        return PendingApprovalsDTO.builder().instituteId(instituteId).concessions(concessions).refunds(refunds).build();
    }

    // ------------------------------------------------------------------ refund: request, decide, complete

    @Transactional
    public FeeRefundDTO request(CustomUserDetails user, RefundRequestDTO request) {
        if (request == null || !StringUtils.hasText(request.getInstituteId())) {
            throw refused("institute_id is required");
        }
        String instituteId = request.getInstituteId();
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        PaymentLog payment = paymentOf(instituteId, request.getPaymentLogId());
        requireMayHandle(user, instituteId, payment);
        String reason = requireReason(request.getReason());
        lock(payment);
        requireRefundable(payment);

        BigDecimal amount = request.getAmount();
        Standing standing = standing(payment);
        String refusal = RefundMath.amountRefusal(amount,
                RefundMath.refundable(amountOf(payment), standing.completed(),
                        refundRepository.sumRefunds(payment.getId(), OPEN)));
        if (refusal != null) {
            throw refused(FeeControlRefusal.AMOUNT_NOT_REFUNDABLE, refusal);
        }
        Map<String, BigDecimal> chosen = chosen(request.getReopenBills());
        split(amount, chosen, standing); // refused now, not at completion, when the choice does not add up

        FeeRefund refund = new FeeRefund();
        refund.setInstituteId(instituteId);
        refund.setSubOrgId(payment.getSubOrgId());
        refund.setUserId(payment.getUserId());
        refund.setPaymentLogId(payment.getId());
        refund.setKind(FeeRefund.KIND_REFUND);
        refund.setAmount(RefundMath.money(amount));
        refund.setCurrency(payment.getCurrency());
        refund.setStatus(FeeRefund.REQUESTED);
        refund.setReason(reason);
        refund.setReopenJson(chosen.isEmpty() ? null : json(chosen));
        refund.setRequestedBy(user.getUserId());
        return toDto(refundRepository.save(refund));
    }

    @Transactional
    public FeeRefundDTO decide(CustomUserDetails user, String refundId, boolean approve, String note) {
        FeeRefund refund = refundRepository.findForUpdate(refundId).orElseThrow(() -> refused(FeeControlRefusal.NOT_FOUND, "Refund not found"));
        String instituteId = refund.getInstituteId();
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        feeApprovals.requireMayDecideFor(user, instituteId, refund.getSubOrgId(), refund.getUserId());
        if (!FeeRefund.KIND_REFUND.equals(refund.getKind()) || !FeeRefund.REQUESTED.equals(refund.getStatus())) {
            throw refused(FeeControlRefusal.WRONG_STATUS,
                    "This refund is not waiting for a decision (status: " + refund.getStatus() + ").");
        }
        FeeApprovals.requireNotOwnRequest(user, refund.getRequestedBy());
        refund.setStatus(approve ? FeeRefund.APPROVED : FeeRefund.REJECTED);
        refund.setDecidedBy(user.getUserId());
        refund.setDecidedAt(LocalDateTime.now());
        refund.setDecisionNote(trim(note, 2000));
        return toDto(refundRepository.save(refund));
    }

    /**
     * Takes back a request that is still waiting for a decision, by the person who raised it
     * or the institute's admin. The amount it held on the payment is free again. Stored as
     * REJECTED with a decision note that starts with {@link FeeRefund#WITHDRAWN_NOTE}, which
     * {@link FeeRefundDTO#isWithdrawn()} reads back; who decides a request is unchanged.
     */
    @Transactional
    public FeeRefundDTO withdraw(CustomUserDetails user, String refundId, String reason) {
        FeeRefund refund = refundRepository.findForUpdate(refundId)
                .orElseThrow(() -> refused(FeeControlRefusal.NOT_FOUND, "Refund not found"));
        String instituteId = refund.getInstituteId();
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        boolean ownRequest = StringUtils.hasText(refund.getRequestedBy())
                && refund.getRequestedBy().equals(user.getUserId());
        if (!ownRequest && !access.isAdmin(user, instituteId)) {
            throw new ForbiddenException(
                    "Access denied: only the person who raised this request or an institute admin can withdraw it");
        }
        if (!FeeRefund.KIND_REFUND.equals(refund.getKind()) || !FeeRefund.REQUESTED.equals(refund.getStatus())) {
            throw refused(FeeControlRefusal.WRONG_STATUS,
                    "Only a request that is still waiting for a decision can be withdrawn (status: "
                            + refund.getStatus() + ").");
        }
        String why = trim(reason, 1900);
        refund.setStatus(FeeRefund.REJECTED);
        refund.setDecidedBy(user.getUserId());
        refund.setDecidedAt(LocalDateTime.now());
        refund.setDecisionNote(StringUtils.hasText(why) ? FeeRefund.WITHDRAWN_NOTE + ": " + why : FeeRefund.WITHDRAWN_NOTE);
        log.info("[FeeRefund] withdrawn refund={} paymentLog={} institute={} by={}", refund.getId(),
                refund.getPaymentLogId(), instituteId, user.getUserId());
        return toDto(refundRepository.save(refund));
    }

    @Transactional
    public FeeRefundDTO complete(CustomUserDetails user, String refundId, RefundCompleteDTO how) {
        FeeRefund refund = refundRepository.findForUpdate(refundId).orElseThrow(() -> refused(FeeControlRefusal.NOT_FOUND, "Refund not found"));
        String instituteId = refund.getInstituteId();
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        PaymentLog payment = paymentOf(instituteId, refund.getPaymentLogId());
        requireMayHandle(user, instituteId, payment);
        if (!FeeRefund.KIND_REFUND.equals(refund.getKind()) || !FeeRefund.APPROVED.equals(refund.getStatus())) {
            throw refused(FeeControlRefusal.WRONG_STATUS, FeeRefund.REQUESTED.equals(refund.getStatus())
                    ? "This refund has not been approved yet."
                    : "This refund cannot be completed (status: " + refund.getStatus() + ").");
        }
        String mode = how == null ? null : trim(how.getRefundMode(), 50);
        if (!StringUtils.hasText(mode)) {
            throw refused("Say how the refund was paid (refund_mode).");
        }
        lock(payment);
        requireRefundable(payment);

        LocalDate refundDate = how.getRefundDate() != null ? how.getRefundDate()
                : LocalDate.now(feeControlGuard.zoneOf(instituteId));
        LocalDate paidOn = BusinessDates.dayOf(payment.getDate());
        if (paidOn != null && refundDate.isBefore(paidOn)) {
            throw refused("The refund cannot be dated before the payment.");
        }
        // The same date rules as money coming in: period lock, date limits, a closed day.
        feeControlGuard.requirePaymentDateAllowed(instituteId, payment.getSubOrgId(), java.sql.Date.valueOf(refundDate));

        Standing standing = standing(payment);
        String refusal = RefundMath.amountRefusal(refund.getAmount(),
                RefundMath.refundable(amountOf(payment), standing.completed(), BigDecimal.ZERO));
        if (refusal != null) {
            throw refused(FeeControlRefusal.AMOUNT_NOT_REFUNDABLE, refusal);
        }
        RefundMath.Split split = split(refund.getAmount(), chosen(refund.getReopenJson()), standing);

        // 1. The bills become due again, with a REFUND row beside the payment's allocation.
        String stamp = "Refund " + refund.getId() + (StringUtils.hasText(refund.getReason()) ? ": " + refund.getReason() : "");
        for (Map.Entry<String, BigDecimal> entry : split.fromBills().entrySet()) {
            StudentFeePayment bill = billRepository.findById(entry.getKey())
                    .orElseThrow(() -> refused("A bill of this payment was not found."));
            BigDecimal paid = nz(bill.getAmountPaid()).subtract(entry.getValue()).max(BigDecimal.ZERO);
            bill.setAmountPaid(paid);
            bill.setStatus(RefundMath.statusAfter(bill.getStatus(), paid, nz(bill.getAmountExpected())));
            billRepository.save(bill);

            StudentFeeAllocationLedger row = new StudentFeeAllocationLedger();
            row.setUserId(bill.getUserId());
            row.setPaymentLogId(payment.getId());
            row.setStudentFeePaymentId(bill.getId());
            row.setAmountAllocated(entry.getValue().negate());
            row.setAllocationType(REFUND_ROW);
            row.setRemarks(trim(stamp, 250));
            allocationRepository.save(row);
        }
        // 2. What the payment had left over on no bill.
        if (split.offBills().signum() > 0 && payment.getUnallocatedAmount() != null) {
            BigDecimal left = BigDecimal.valueOf(payment.getUnallocatedAmount()).subtract(split.offBills());
            payment.setUnallocatedAmount(left.signum() > 0 ? left.doubleValue() : null);
            paymentLogRepository.save(payment);
        }
        // 3. The learner's account: out of "paid", where the payment had been credited.
        userAccountLedgerService.reverseCreditForRefund(payment.getId(), refund.getId(), refund.getAmount(),
                creditReversedByRefunds(payment.getId()), "Refund of payment");

        refund.setStatus(FeeRefund.COMPLETED);
        refund.setRefundMode(mode.toUpperCase(java.util.Locale.ROOT));
        refund.setRefundReference(trim(how.getRefundReference(), 255));
        refund.setRefundDate(refundDate);
        refund.setCompletedBy(user.getUserId());
        refund.setCompletedAt(LocalDateTime.now());
        if (refund.getReopenJson() == null && !split.fromBills().isEmpty()) {
            refund.setReopenJson(json(split.fromBills()));
        }
        log.info("[FeeRefund] completed refund={} paymentLog={} amount={} institute={} bills={} by={}",
                refund.getId(), payment.getId(), refund.getAmount(), instituteId, split.fromBills().size(),
                user.getUserId());
        return toDto(refundRepository.save(refund));
    }

    // ------------------------------------------------------------------ returned payment

    @Transactional
    public FeeRefundDTO bounce(CustomUserDetails user, BounceRequestDTO request) {
        if (request == null || !StringUtils.hasText(request.getInstituteId())) {
            throw refused("institute_id is required");
        }
        String instituteId = request.getInstituteId();
        requireStaffOf(user, instituteId);
        requireEnabled(instituteId);
        PaymentLog payment = paymentOf(instituteId, request.getPaymentLogId());
        requireMayHandle(user, instituteId, payment);
        String reason = requireReason(request.getReason());
        if (request.getChargeAmount() != null && request.getChargeAmount().signum() <= 0) {
            throw refused("The charge must be above zero, or left out.");
        }
        if (!PaymentDateDefaults.isHandRecorded(payment.getVendor())) {
            throw refused(FeeControlRefusal.PAYMENT_NOT_ELIGIBLE, "Only a payment recorded by hand can be marked as returned.");
        }
        lock(payment);
        if (!"PAID".equalsIgnoreCase(payment.getPaymentStatus())) {
            throw refused(FeeControlRefusal.PAYMENT_NOT_ELIGIBLE,
                    "Only a paid payment can be marked as returned (status: " + payment.getPaymentStatus() + ").");
        }
        if (refundRepository.existsLiveForPayment(payment.getId())) {
            throw refused(FeeControlRefusal.REFUND_ON_RECORD,
                    "This payment has a refund on record, so it cannot be marked as returned.");
        }
        PaymentVoidResultDTO undone;
        try {
            undone = paymentVoidService.bouncePayment(payment.getId(), instituteId, reason, user.getUserId());
        } catch (VacademyException e) {
            throw e.getStatus() == HttpStatus.BAD_REQUEST ? e : refused(e.getMessage());
        }
        BigDecimal amount = undone == null || undone.getAmount() == null
                ? amountOf(payment) : BigDecimal.valueOf(undone.getAmount());
        if (amount.signum() <= 0) {
            throw refused("This payment has no amount to return.");
        }
        LocalDate today = LocalDate.now(feeControlGuard.zoneOf(instituteId));
        FeeRefund row = new FeeRefund();
        row.setInstituteId(instituteId);
        row.setSubOrgId(payment.getSubOrgId());
        row.setUserId(payment.getUserId());
        row.setPaymentLogId(payment.getId());
        row.setKind(FeeRefund.KIND_BOUNCE);
        row.setAmount(RefundMath.money(amount));
        row.setCurrency(payment.getCurrency());
        row.setStatus(FeeRefund.COMPLETED);
        row.setReason(reason);
        row.setRefundDate(today);
        row.setRequestedBy(user.getUserId());
        row.setCompletedBy(user.getUserId());
        row.setCompletedAt(LocalDateTime.now());
        row = refundRepository.save(row);

        if (request.getChargeAmount() != null) {
            String title = StringUtils.hasText(request.getChargeTitle())
                    ? request.getChargeTitle().trim() : "Returned payment charge";
            try {
                row.setBounceChargeDueId(oneOffDueService.create(instituteId, payment.getUserId(), null,
                        request.getChargeAmount(), today, title, trim(reason, 500), "PAYMENT_RETURN", row.getId(), user));
            } catch (VacademyException e) {
                // The whole return is rolled back with it: nothing is half done.
                throw refused("The charge could not be raised, so the payment was not marked as returned. "
                        + e.getMessage());
            }
            row = refundRepository.save(row);
        }
        log.info("[FeeRefund] payment returned paymentLog={} amount={} institute={} charge={} by={}",
                payment.getId(), amount, instituteId, row.getBounceChargeDueId(), user.getUserId());
        return toDto(row);
    }

    // ------------------------------------------------------------------ access

    /** A staff principal who is a member of the institute; the root flag is not read. */
    private void requireStaffOf(CustomUserDetails user, String instituteId) {
        access.requireStaffOf(user, instituteId);
    }

    /**
     * Reading what a payment holds: whoever may record payments for its learner
     * ({@link #requireMayHandle}), or whoever may read the refunds of its centre.
     */
    private void requireMaySee(CustomUserDetails user, String instituteId, PaymentLog payment) {
        if (!maySee(user, instituteId, payment, access.refundView(user, instituteId))) {
            throw new ForbiddenException("Access denied: you cannot see refunds of this payment");
        }
    }

    private boolean maySee(CustomUserDetails user, String instituteId, PaymentLog payment,
            FeeControlAccess.RefundView view) {
        return view.all() || mayHandle(user, instituteId, payment)
                || access.covers(view, payment.getSubOrgId(), payment.getUserId());
    }

    /** {@link #requireMayHandle} as a question. */
    private boolean mayHandle(CustomUserDetails user, String instituteId, PaymentLog payment) {
        try {
            requireMayHandle(user, instituteId, payment);
            return true;
        } catch (ForbiddenException | VacademyException refused) {
            return false;
        }
    }

    private void requireEnabled(String instituteId) {
        if (!feeControlGuard.settingsOf(instituteId).refunds()) {
            throw refused(FeeControlRefusal.NOT_ENABLED, "Refunds are not enabled for this institute.");
        }
    }

    /**
     * The caller may record payments for this payment's learner: within their own centres
     * ({@link CentreScopeGuard}), and, for a centre's staff, where the institute lets centres
     * collect ({@link CollectionRights}).
     */
    private void requireMayHandle(CustomUserDetails user, String instituteId, PaymentLog payment) {
        centreScopeGuard.requirePayment(user, instituteId, payment.getId());
        CollectionRights.Target target = payment.getUserPlan() != null
                ? CollectionRights.Target.plan(payment.getUserPlan().getId())
                : CollectionRights.Target.learner(instituteId, payment.getUserId());
        CollectionRights.Decision decision = collectionRights.decide(user.getUserId(),
                CollectionRights.Action.RECORD_PAYMENT, target, null);
        if (!decision.allowed()) {
            throw new ForbiddenException(decision.outcome() == CollectionRights.Outcome.OTHER_CENTRE
                    ? "Access denied: this record belongs to another centre"
                    : "Access denied: you cannot record payments for this learner");
        }
    }

    private PaymentLog paymentOf(String instituteId, String paymentLogId) {
        if (!StringUtils.hasText(paymentLogId)) {
            throw refused("payment_log_id is required");
        }
        PaymentLog payment = paymentLogRepository.findById(paymentLogId).orElse(null);
        if (payment == null) {
            // Not a payment's own id: the id of the fee receipt issued for it, which is how a
            // payment recorded against instalments is listed where the payment itself is not.
            String ofReceipt = receiptLinks.paymentIdOfReceipt(instituteId, paymentLogId);
            payment = ofReceipt == null ? null : paymentLogRepository.findById(ofReceipt).orElse(null);
        }
        if (payment == null) {
            throw refused(FeeControlRefusal.NOT_FOUND, "Payment not found");
        }
        try {
            paymentVoidService.assertBelongsToInstitute(payment, instituteId);
        } catch (VacademyException e) {
            throw new ForbiddenException("Access denied: this payment does not belong to the institute");
        }
        return payment;
    }

    private void requireRefundable(PaymentLog payment) {
        try {
            paymentVoidService.refuseShopPayment(payment, "refund this payment here");
        } catch (VacademyException e) {
            throw refused(FeeControlRefusal.PAYMENT_NOT_ELIGIBLE, e.getMessage());
        }
        if (!"PAID".equalsIgnoreCase(payment.getPaymentStatus())) {
            throw refused(FeeControlRefusal.PAYMENT_NOT_ELIGIBLE,
                    "Only a paid payment can be refunded (status: " + payment.getPaymentStatus() + ").");
        }
    }

    /** Holds the payment's row for the rest of the transaction, so two refunds cannot both fit. */
    private void lock(PaymentLog payment) {
        entityManager.createNativeQuery("SELECT pl.id FROM payment_log pl WHERE pl.id = :id FOR UPDATE")
                .setParameter("id", payment.getId())
                .getResultList();
        entityManager.refresh(payment);
    }

    // ------------------------------------------------------------------ what a payment holds

    private record Standing(List<RefundMath.OnBill> onBills, BigDecimal completed, BigDecimal offBillsLeft) {
    }

    private Standing standing(PaymentLog payment) {
        Map<String, BigDecimal> perBill = new LinkedHashMap<>();
        BigDecimal refundedFromBills = BigDecimal.ZERO;
        for (StudentFeeAllocationLedger row : allocationRepository.findByPaymentLogId(payment.getId())) {
            String type = row.getAllocationType();
            if (PaymentVoidService.VOIDED.equals(type) || PaymentVoidService.BOUNCE_REVERSAL.equals(type)) {
                continue;
            }
            perBill.merge(row.getStudentFeePaymentId(), nz(row.getAmountAllocated()), BigDecimal::add);
            if (REFUND_ROW.equals(type)) {
                refundedFromBills = refundedFromBills.add(nz(row.getAmountAllocated()).negate());
            }
        }
        List<RefundMath.OnBill> onBills = new ArrayList<>();
        BigDecimal onBillsNow = BigDecimal.ZERO;
        Map<String, StudentFeePayment> bills = new LinkedHashMap<>();
        for (StudentFeePayment bill : billRepository.findAllById(perBill.keySet())) {
            bills.put(bill.getId(), bill);
        }
        for (Map.Entry<String, BigDecimal> entry : perBill.entrySet()) {
            if (entry.getValue().signum() <= 0) {
                continue;
            }
            StudentFeePayment bill = bills.get(entry.getKey());
            // Never more than the bill still shows as paid.
            BigDecimal standing = bill == null ? BigDecimal.ZERO : entry.getValue().min(nz(bill.getAmountPaid()));
            if (standing.signum() <= 0) {
                continue;
            }
            onBills.add(new RefundMath.OnBill(entry.getKey(), RefundMath.money(standing),
                    BusinessDates.dayOf(bill.getDueDate())));
            onBillsNow = onBillsNow.add(entry.getValue());
        }
        BigDecimal completed = refundRepository.sumRefunds(payment.getId(), DONE);
        return new Standing(onBills, completed,
                RefundMath.offBillsLeft(amountOf(payment), onBillsNow, refundedFromBills, completed));
    }

    private RefundMath.Split split(BigDecimal amount, Map<String, BigDecimal> chosen, Standing standing) {
        try {
            return chosen.isEmpty()
                    ? RefundMath.defaultSplit(amount, standing.offBillsLeft(), standing.onBills())
                    : RefundMath.chosenSplit(amount, chosen, standing.offBillsLeft(), standing.onBills());
        } catch (IllegalArgumentException e) {
            throw refused(e.getMessage());
        }
    }

    /** What this payment's earlier refunds already took back out of the learner's account ledger. */
    private BigDecimal creditReversedByRefunds(String paymentLogId) {
        Object sum = entityManager.createNativeQuery("""
                        SELECT COALESCE(SUM(l.amount), 0)
                          FROM user_account_ledger l
                         WHERE l.event_type = 'CREDIT_REVERSAL'
                           AND l.reference_id IN (SELECT r.id FROM fee_refund r WHERE r.payment_log_id = :paymentLogId)
                        """)
                .setParameter("paymentLogId", paymentLogId)
                .getSingleResult();
        return decimal(sum);
    }

    // ------------------------------------------------------------------ mapping

    private static Map<String, BigDecimal> chosen(List<RefundBillDTO> bills) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (bills != null) {
            for (RefundBillDTO bill : bills) {
                if (bill == null || !StringUtils.hasText(bill.getStudentFeePaymentId())) {
                    throw refused("Each bill to reopen needs its id.");
                }
                if (bill.getAmount() == null || bill.getAmount().signum() <= 0) {
                    throw refused("Each bill to reopen needs an amount above zero.");
                }
                out.merge(bill.getStudentFeePaymentId(), bill.getAmount(), BigDecimal::add);
            }
        }
        return out;
    }

    private Map<String, BigDecimal> chosen(String reopenJson) {
        if (!StringUtils.hasText(reopenJson)) {
            return new LinkedHashMap<>();
        }
        try {
            return chosen(objectMapper.readValue(reopenJson, new TypeReference<List<RefundBillDTO>>() { }));
        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            throw refused("The bills chosen for this refund could not be read.");
        }
    }

    private String json(Map<String, BigDecimal> bills) {
        List<RefundBillDTO> rows = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> entry : bills.entrySet()) {
            rows.add(RefundBillDTO.builder().studentFeePaymentId(entry.getKey()).amount(entry.getValue()).build());
        }
        try {
            return objectMapper.writeValueAsString(rows);
        } catch (Exception e) {
            throw refused("The bills chosen for this refund could not be saved.");
        }
    }

    private FeeRefundDTO toDto(FeeRefund refund) {
        List<RefundBillDTO> bills = null;
        if (StringUtils.hasText(refund.getReopenJson())) {
            try {
                bills = objectMapper.readValue(refund.getReopenJson(), new TypeReference<List<RefundBillDTO>>() { });
            } catch (Exception e) {
                bills = null;
            }
        }
        return FeeRefundDTO.builder()
                .id(refund.getId())
                .instituteId(refund.getInstituteId())
                .subOrgId(refund.getSubOrgId())
                .userId(refund.getUserId())
                .paymentLogId(refund.getPaymentLogId())
                .kind(refund.getKind())
                .amount(refund.getAmount())
                .currency(refund.getCurrency())
                .status(refund.getStatus())
                .reason(refund.getReason())
                .reopenBills(bills)
                .refundMode(refund.getRefundMode())
                .refundReference(refund.getRefundReference())
                .refundDate(refund.getRefundDate())
                .bounceChargeDueId(refund.getBounceChargeDueId())
                .requestedBy(refund.getRequestedBy())
                .decidedBy(refund.getDecidedBy())
                .decidedAt(refund.getDecidedAt())
                .decisionNote(refund.getDecisionNote())
                .withdrawn(refund.isWithdrawn())
                .completedBy(refund.getCompletedBy())
                .completedAt(refund.getCompletedAt())
                .createdAt(refund.getCreatedAt())
                .build();
    }

    private static Collection<String> oneOf(String value, List<String> all, String what) {
        if (!StringUtils.hasText(value)) {
            return all;
        }
        String wanted = value.trim().toUpperCase(java.util.Locale.ROOT);
        if (!all.contains(wanted)) {
            throw refused("Unknown " + what + ": " + value);
        }
        return List.of(wanted);
    }

    private static String requireReason(String reason) {
        if (!StringUtils.hasText(reason)) {
            throw refused("A reason is required.");
        }
        return trim(reason, 2000);
    }

    private static BigDecimal amountOf(PaymentLog payment) {
        return payment.getPaymentAmount() == null ? BigDecimal.ZERO
                : RefundMath.money(BigDecimal.valueOf(payment.getPaymentAmount()));
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        return value instanceof BigDecimal d ? d : new BigDecimal(value.toString());
    }

    private static LocalDateTime dateTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime d) {
            return d;
        }
        if (value instanceof java.sql.Timestamp t) {
            return t.toLocalDateTime();
        }
        // A column stored with a time zone: the same UTC wall clock the other columns hold.
        if (value instanceof java.time.Instant i) {
            return LocalDateTime.ofInstant(i, java.time.ZoneOffset.UTC);
        }
        if (value instanceof java.time.OffsetDateTime o) {
            return o.withOffsetSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime();
        }
        return null;
    }

    private static VacademyException refused(String message) {
        return refused(FeeControlRefusal.INVALID_REQUEST, message);
    }

    private static VacademyException refused(String code, String message) {
        return new FeeControlRefusal(code, message);
    }
}
