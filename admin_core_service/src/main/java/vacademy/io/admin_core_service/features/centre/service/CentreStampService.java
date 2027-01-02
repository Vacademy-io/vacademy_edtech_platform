package vacademy.io.admin_core_service.features.centre.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Writes the centre onto fee bills, payments and invoices. It only ever sets the centre
 * column: amounts, statuses, allocation and numbering are not read for decisions other than
 * "is this bill still unpaid" and are never written.
 *
 * <p>Rules:
 * <ul>
 *   <li>a bill takes the centre of the plan it bills ({@link CentreResolver#centreOfPlan});</li>
 *   <li>a payment allocated to bills takes the centre those bills share, and stays empty when
 *       they differ (each bill it paid still names its own centre through the allocation
 *       ledger); a payment with no allocation takes its plan's centre;</li>
 *   <li>an invoice takes the centre shared by the payments or bills it covers;</li>
 *   <li>when a learner changes centre only bills with nothing paid on them follow; payments
 *       and invoices keep the centre they were issued under.</li>
 * </ul>
 *
 * <p>No transaction of its own: every call joins the caller's, so a stamp commits or rolls
 * back with the row it describes.
 */
@Slf4j
@Service
public class CentreStampService {

    /** A bill nobody has paid anything on and that can still be paid. */
    static final String OPEN_BILL = " COALESCE(b.amount_paid, 0) = 0"
            + " AND b.status NOT IN ('PAID', 'WAIVED', 'CANCELLED', 'DELETED', 'DROPPED') ";

    private final CentreResolver centreResolver;

    @PersistenceContext
    private EntityManager entityManager;

    private final TransactionTemplate ownTransaction;

    public CentreStampService(CentreResolver centreResolver, PlatformTransactionManager transactionManager) {
        this.centreResolver = centreResolver;
        this.ownTransaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Runs an update in the caller's transaction when there is one; in a short one of its own
     * when the caller has none (an update needs one). Inside a read-only transaction nothing
     * is written: those run on the replica.
     */
    private int write(java.util.function.IntSupplier update) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                log.warn("centre.stamp skipped inside a read-only transaction");
                return 0;
            }
            return update.getAsInt();
        }
        Integer changed = ownTransaction.execute(status -> update.getAsInt());
        return changed == null ? 0 : changed;
    }

    // ------------------------------------------------------------------ bills

    /**
     * The centre new bills of this plan take. Call it before the bills are built, then
     * {@link StudentFeePayment#setSubOrgId} on each.
     */
    public String centreForNewBills(String userPlanId) {
        return centreResolver.centreOfPlan(userPlanId);
    }

    /**
     * After a learner's enrolment changed centre (a move, a bulk add, an automatic link): the
     * unpaid bills of the affected plans follow the plan's centre as it now resolves. Bills
     * with any amount paid, payments and invoices are left alone.
     *
     * @return bills changed
     */
    public int restampOpenBillsOfPlans(Collection<String> userPlanIds) {
        Set<String> ids = distinct(userPlanIds);
        if (ids.isEmpty()) {
            return 0;
        }
        int changed = write(() -> {
            Map<String, String> centres = centreResolver.centresOfPlans(ids);
            int n = 0;
            for (String planId : ids) {
                String centre = centres.get(planId);
                n += entityManager.createNativeQuery(
                                "UPDATE student_fee_payment b SET sub_org_id = NULLIF(CAST(:centre AS varchar), '')"
                                        + " WHERE b.user_plan_id = :planId AND" + OPEN_BILL
                                        + " AND b.sub_org_id IS DISTINCT FROM NULLIF(CAST(:centre AS varchar), '')")
                        .setParameter("centre", centre == null ? "" : centre)
                        .setParameter("planId", planId)
                        .executeUpdate();
            }
            return n;
        });
        if (changed > 0) {
            log.info("centre.restamp plans={} bills={}", ids.size(), changed);
        }
        return changed;
    }

    /**
     * {@link #restampOpenBillsOfPlans} for every plan of the learner that bills this batch: the
     * plans on their live enrolment rows there, and their plans whose invite sells the batch
     * (a fee plan added after the first enrolment is on no enrolment row).
     */
    public int restampOpenBillsOfEnrolment(String userId, String packageSessionId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(packageSessionId)) {
            return 0;
        }
        @SuppressWarnings("unchecked")
        List<Object> planIds = entityManager.createNativeQuery(
                        "SELECT m.user_plan_id FROM student_session_institute_group_mapping m"
                                + " WHERE m.user_id = :userId AND m.package_session_id = :packageSessionId"
                                + " AND m.status = 'ACTIVE' AND m.user_plan_id IS NOT NULL"
                                + " UNION"
                                + " SELECT up.id FROM user_plan up"
                                + " JOIN package_session_learner_invitation_to_payment_option cp"
                                + "   ON cp.enroll_invite_id = up.enroll_invite_id AND cp.status <> 'DELETED'"
                                + " WHERE up.user_id = :userId AND cp.package_session_id = :packageSessionId")
                .setParameter("userId", userId)
                .setParameter("packageSessionId", packageSessionId)
                .getResultList();
        List<String> ids = new ArrayList<>();
        for (Object id : planIds) {
            ids.add(String.valueOf(id));
        }
        return restampOpenBillsOfPlans(ids);
    }

    // ------------------------------------------------------------------ payments

    /** For a payment being created against a plan: sets the plan's centre on the new row. */
    public void stampNewPaymentLog(PaymentLog paymentLog, String userPlanId) {
        if (paymentLog == null || paymentLog.getSubOrgId() != null) {
            return;
        }
        paymentLog.setSubOrgId(centreResolver.centreOfPlan(userPlanId));
    }

    /**
     * For a saved payment whose centre is still empty: the centre shared by the bills it was
     * allocated to; when it was allocated to no bill, its plan's centre. A payment that
     * already has a centre is never changed.
     *
     * @return true when a centre was written
     */
    public boolean fillPaymentCentre(String paymentLogId) {
        if (!StringUtils.hasText(paymentLogId)) {
            return false;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT pl.sub_org_id, pl.user_plan_id,"
                                + " (SELECT COUNT(*) FROM student_fee_allocation_ledger l"
                                + "   WHERE l.payment_log_id = pl.id) AS allocations"
                                + " FROM payment_log pl WHERE pl.id = :id")
                .setParameter("id", paymentLogId)
                .getResultList();
        if (rows.isEmpty() || rows.get(0)[0] != null) {
            return false;
        }
        String planId = (String) rows.get(0)[1];
        long allocations = ((Number) rows.get(0)[2]).longValue();
        String centre;
        if (allocations > 0) {
            @SuppressWarnings("unchecked")
            List<Object> billCentres = entityManager.createNativeQuery(
                            "SELECT b.sub_org_id FROM student_fee_allocation_ledger l"
                                    + " JOIN student_fee_payment b ON b.id = l.student_fee_payment_id"
                                    + " WHERE l.payment_log_id = :id")
                    .setParameter("id", paymentLogId)
                    .getResultList();
            centre = CentreResolver.singleCentre(strings(billCentres));
        } else {
            centre = centreResolver.centreOfPlan(planId);
        }
        return writePaymentCentre(paymentLogId, centre);
    }

    /** Sets a known centre on a saved payment whose centre is still empty. */
    public boolean writePaymentCentre(String paymentLogId, String centre) {
        if (!StringUtils.hasText(paymentLogId) || !StringUtils.hasText(centre)) {
            return false;
        }
        return write(() -> entityManager.createNativeQuery(
                        "UPDATE payment_log SET sub_org_id = :centre WHERE id = :id AND sub_org_id IS NULL")
                .setParameter("centre", centre)
                .setParameter("id", paymentLogId)
                .executeUpdate()) > 0;
    }

    // ------------------------------------------------------------------ invoices

    /** For an invoice being created for these payments: the centre they share. */
    public void stampNewInvoiceFromPayments(Invoice invoice, Collection<String> paymentLogIds) {
        if (invoice == null || invoice.getSubOrgId() != null) {
            return;
        }
        invoice.setSubOrgId(centreOfPayments(paymentLogIds));
    }

    /** For a receipt being created for these bills: the centre they share. */
    public void stampNewInvoiceFromBills(Invoice invoice, Collection<String> billIds) {
        if (invoice == null || invoice.getSubOrgId() != null) {
            return;
        }
        invoice.setSubOrgId(centreOfBills(billIds));
    }

    /** For an invoice raised for a learner with no plan or bill behind it. */
    public void stampNewInvoiceFromLearner(Invoice invoice, String userId, String instituteId) {
        if (invoice == null || invoice.getSubOrgId() != null) {
            return;
        }
        invoice.setSubOrgId(centreResolver.centreOfLearner(userId, instituteId));
    }

    /** The centre shared by these bills; null when they differ or any has none. */
    public String centreOfBills(Collection<String> billIds) {
        Set<String> ids = distinct(billIds);
        if (ids.isEmpty()) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<Object> centres = entityManager.createNativeQuery(
                        "SELECT b.sub_org_id FROM student_fee_payment b WHERE b.id IN (:ids)")
                .setParameter("ids", ids)
                .getResultList();
        return CentreResolver.singleCentre(strings(centres));
    }

    /**
     * The centre shared by these payments. A payment with no centre of its own and no bill
     * allocation counts as its plan's centre.
     */
    public String centreOfPayments(Collection<String> paymentLogIds) {
        Set<String> ids = distinct(paymentLogIds);
        if (ids.isEmpty()) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT pl.sub_org_id, pl.user_plan_id,"
                                + " EXISTS (SELECT 1 FROM student_fee_allocation_ledger l"
                                + "          WHERE l.payment_log_id = pl.id) AS allocated"
                                + " FROM payment_log pl WHERE pl.id IN (:ids)")
                .setParameter("ids", ids)
                .getResultList();
        List<String> centres = new ArrayList<>();
        for (Object[] row : rows) {
            String centre = row[0] == null ? null : row[0].toString();
            if (centre == null && row[1] != null && !Boolean.TRUE.equals(row[2])) {
                centre = centreResolver.centreOfPlan(row[1].toString());
            }
            centres.add(centre);
        }
        return CentreResolver.singleCentre(centres);
    }

    private static List<String> strings(List<Object> values) {
        List<String> out = new ArrayList<>(values.size());
        for (Object value : values) {
            out.add(value == null ? null : value.toString());
        }
        return out;
    }

    private static Set<String> distinct(Collection<String> ids) {
        Set<String> out = new LinkedHashSet<>();
        if (ids != null) {
            ids.stream().filter(Objects::nonNull).filter(StringUtils::hasText).forEach(out::add);
        }
        return out;
    }
}
