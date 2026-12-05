package vacademy.io.admin_core_service.features.centre.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.centre.dto.CentreBackfillRequestDTO;
import vacademy.io.admin_core_service.features.centre.dto.CentreBackfillResultDTO;
import vacademy.io.admin_core_service.features.centre.dto.CentreBackfillResultDTO.Counts;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Fills the centre on fee bills, payments and invoices that were written before the column
 * existed (or by a path that does not stamp it).
 *
 * <p>Safe to run on a busy database and to run again:
 * <ul>
 *   <li>only rows whose centre is empty are read, and a write repeats that condition, so a
 *       centre that is already there is never changed and a second run changes nothing;</li>
 *   <li>each table is walked once in primary-key order, a small batch at a time, each batch in
 *       its own short transaction, with a pause between batches;</li>
 *   <li>a call stops at its batch limit and returns cursors to continue from.</li>
 * </ul>
 *
 * <p>The centre of a row is derived exactly as it would be stamped today
 * ({@link CentreStampService}): a bill from its plan; a payment from the bills it was allocated
 * to, else its plan, else the invoice it paid; an invoice from its payments, else the bills on
 * its lines, else (an invoice raised by hand) the learner's one centre. A dry run derives the
 * same way and counts what it would write, so its numbers match the real run.
 *
 * <p>Only institutes that have a centre are visited: nothing can be derived anywhere else.
 */
@Slf4j
@Service
public class CentreBackfillService {

    public static final String DONE = "DONE";

    private static final String BILL_BATCH = """
            SELECT b.id, b.user_plan_id, cpo.institute_id
              FROM student_fee_payment b
              JOIN complex_payment_option cpo ON cpo.id = b.cpo_id
             WHERE b.id > :after
               AND b.sub_org_id IS NULL
               AND cpo.institute_id IN (:institutes)
             ORDER BY b.id
             LIMIT :batch
            """;

    /**
     * A payment belongs to an institute through its plan's invite, else its bills, else its
     * invoice. The two fallbacks are LATERAL ... LIMIT 1 on purpose: that keeps them index
     * probes per row of the primary-key walk (as OR-ed EXISTS they were hashed, which read the
     * whole allocation ledger and invoice mapping on every batch).
     */
    private static final String PAYMENT_BATCH = """
            SELECT pl.id, pl.user_plan_id, COALESCE(ei.institute_id, al.institute_id, il.institute_id)
              FROM payment_log pl
              LEFT JOIN user_plan up ON up.id = pl.user_plan_id
              LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
              LEFT JOIN LATERAL (SELECT lc.institute_id
                                   FROM student_fee_allocation_ledger l
                                   JOIN student_fee_payment lb ON lb.id = l.student_fee_payment_id
                                   JOIN complex_payment_option lc ON lc.id = lb.cpo_id
                                  WHERE l.payment_log_id = pl.id
                                  LIMIT 1) al ON ei.institute_id IS NULL
              LEFT JOIN LATERAL (SELECT pi.institute_id
                                   FROM invoice_payment_log_mapping pm
                                   JOIN invoice pi ON pi.id = pm.invoice_id
                                  WHERE pm.payment_log_id = pl.id
                                  LIMIT 1) il ON ei.institute_id IS NULL AND al.institute_id IS NULL
             WHERE pl.id > :after
               AND pl.sub_org_id IS NULL
               AND COALESCE(ei.institute_id, al.institute_id, il.institute_id) IN (:institutes)
             ORDER BY pl.id
             LIMIT :batch
            """;

    private static final String INVOICE_BATCH = """
            SELECT i.id, i.user_id, i.institute_id, i.source
              FROM invoice i
             WHERE i.id > :after
               AND i.sub_org_id IS NULL
               AND i.document_type IS NULL
               AND i.institute_id IN (:institutes)
             ORDER BY i.id
             LIMIT :batch
            """;

    private final CentreResolver centreResolver;
    private final TransactionTemplate writeTransaction;
    private final TransactionTemplate readTransaction;

    @PersistenceContext
    private EntityManager entityManager;

    public CentreBackfillService(CentreResolver centreResolver, PlatformTransactionManager transactionManager) {
        this.centreResolver = centreResolver;
        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
    }

    public CentreBackfillResultDTO run(CentreBackfillRequestDTO request) {
        CentreBackfillRequestDTO req = request == null ? new CentreBackfillRequestDTO() : request;
        boolean dryRun = !Boolean.FALSE.equals(req.getDryRun());
        int batchSize = clamp(req.getBatchSize(), 1, 1000, 200);
        int pauseMs = clamp(req.getPauseMs(), 0, 5000, 200);
        int maxBatches = clamp(req.getMaxBatches(), 1, 2000, 300);

        CentreBackfillResultDTO result = new CentreBackfillResultDTO();
        result.setDryRun(dryRun);
        result.setBillCursor(req.getBillCursor());
        result.setPaymentCursor(req.getPaymentCursor());
        result.setInvoiceCursor(req.getInvoiceCursor());

        List<String> institutes = institutesWithCentres(req.getInstituteId());
        if (institutes.isEmpty()) {
            result.setBillCursor(DONE);
            result.setPaymentCursor(DONE);
            result.setInvoiceCursor(DONE);
            result.setDone(true);
            return result;
        }
        TransactionTemplate tx = dryRun ? readTransaction : writeTransaction;
        Budget budget = new Budget(maxBatches, pauseMs);

        // Bills first: payments and invoices are derived from them.
        result.setBillCursor(walk(tx, budget, result.getBillCursor(), cursor ->
                billBatch(institutes, cursor, batchSize, dryRun, result)));
        if (DONE.equals(result.getBillCursor())) {
            result.setPaymentCursor(walk(tx, budget, result.getPaymentCursor(), cursor ->
                    paymentBatch(institutes, cursor, batchSize, dryRun, result)));
        }
        if (DONE.equals(result.getPaymentCursor())) {
            result.setInvoiceCursor(walk(tx, budget, result.getInvoiceCursor(), cursor ->
                    invoiceBatch(institutes, cursor, batchSize, dryRun, result)));
        }
        result.setBatches(budget.used);
        result.setDone(DONE.equals(result.getBillCursor()) && DONE.equals(result.getPaymentCursor())
                && DONE.equals(result.getInvoiceCursor()));
        log.info("centre.backfill dryRun={} institutes={} batches={} done={} bills={} payments={} invoices={}",
                dryRun, institutes.size(), budget.used, result.isDone(), result.getBills(), result.getPayments(),
                result.getInvoices());
        return result;
    }

    // ------------------------------------------------------------------ the walk

    private static final class Budget {
        final int max;
        final int pauseMs;
        int used;

        Budget(int max, int pauseMs) {
            this.max = max;
            this.pauseMs = pauseMs;
        }
    }

    /** Runs batches from {@code cursor} until the table is finished or the budget is spent. */
    private String walk(TransactionTemplate tx, Budget budget, String cursor,
            java.util.function.Function<String, String> batch) {
        if (DONE.equals(cursor)) {
            return DONE;
        }
        String at = cursor == null ? "" : cursor;
        while (budget.used < budget.max) {
            final String from = at;
            String next = tx.execute(status -> batch.apply(from));
            budget.used++;
            if (next == null) {
                return DONE;
            }
            at = next;
            pause(budget.pauseMs);
        }
        return at;
    }

    private static void pause(int ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ bills

    /** @return the last id read, or null when the table is finished */
    private String billBatch(List<String> institutes, String after, int batchSize, boolean dryRun,
            CentreBackfillResultDTO result) {
        List<Object[]> rows = page(BILL_BATCH, institutes, after, batchSize);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, String> planCentres = centreResolver.centresOfPlans(column(rows, 1));
        Map<String, List<String>> idsByCentre = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String centre = planCentres.get(str(row[1]));
            count(result, str(row[2]), centre != null, result.getBills(), (i, c) -> i.getBills());
            if (centre != null) {
                idsByCentre.computeIfAbsent(centre, k -> new ArrayList<>()).add(str(row[0]));
            }
        }
        write(dryRun, "student_fee_payment", idsByCentre);
        return rows.size() < batchSize ? null : str(rows.get(rows.size() - 1)[0]);
    }

    // ------------------------------------------------------------------ payments

    private String paymentBatch(List<String> institutes, String after, int batchSize, boolean dryRun,
            CentreBackfillResultDTO result) {
        List<Object[]> rows = page(PAYMENT_BATCH, institutes, after, batchSize);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, String> planOf = new HashMap<>();
        for (Object[] row : rows) {
            planOf.put(str(row[0]), str(row[1]));
        }
        Map<String, String> derived = derivePaymentCentres(planOf, true);
        Map<String, List<String>> idsByCentre = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String id = str(row[0]);
            String centre = derived.get(id);
            count(result, str(row[2]), centre != null, result.getPayments(), (i, c) -> i.getPayments());
            if (centre != null) {
                idsByCentre.computeIfAbsent(centre, k -> new ArrayList<>()).add(id);
            }
        }
        write(dryRun, "payment_log", idsByCentre);
        return rows.size() < batchSize ? null : str(rows.get(rows.size() - 1)[0]);
    }

    /**
     * The centre each of these centre-less payments would take. A payment allocated to bills
     * takes the centre those bills share and nothing else; one with no allocation takes its
     * plan's centre; failing that, with {@code viaInvoice}, the centre of the invoice it paid.
     */
    private Map<String, String> derivePaymentCentres(Map<String, String> planOfPayment, boolean viaInvoice) {
        Set<String> ids = planOfPayment.keySet();
        Map<String, String> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        // Bills each payment was allocated to, with the centre each bill has or would get.
        List<Object[]> allocations = list("""
                SELECT l.payment_log_id, b.sub_org_id, b.user_plan_id
                  FROM student_fee_allocation_ledger l
                  JOIN student_fee_payment b ON b.id = l.student_fee_payment_id
                 WHERE l.payment_log_id IN (:ids)
                """, "ids", ids);
        Set<String> plans = new HashSet<>();
        for (String plan : planOfPayment.values()) {
            if (plan != null) {
                plans.add(plan);
            }
        }
        for (Object[] a : allocations) {
            if (a[1] == null && a[2] != null) {
                plans.add(str(a[2]));
            }
        }
        Map<String, String> planCentres = centreResolver.centresOfPlans(plans);
        Map<String, List<String>> billCentres = new HashMap<>();
        for (Object[] a : allocations) {
            String centre = a[1] != null ? str(a[1]) : planCentres.get(str(a[2]));
            billCentres.computeIfAbsent(str(a[0]), k -> new ArrayList<>()).add(centre);
        }
        List<String> unresolved = new ArrayList<>();
        for (String id : ids) {
            String centre;
            if (billCentres.containsKey(id)) {
                centre = CentreResolver.singleCentre(billCentres.get(id));
            } else {
                centre = planCentres.get(planOfPayment.get(id));
                if (centre == null) {
                    unresolved.add(id);
                }
            }
            if (centre != null) {
                out.put(id, centre);
            }
        }
        if (viaInvoice && !unresolved.isEmpty()) {
            List<Object[]> invoices = list("""
                    SELECT m.payment_log_id, i.id, i.sub_org_id, i.user_id, i.institute_id, i.source
                      FROM invoice_payment_log_mapping m
                      JOIN invoice i ON i.id = m.invoice_id
                     WHERE m.payment_log_id IN (:ids)
                       AND i.document_type IS NULL
                    """, "ids", unresolved);
            Map<String, Object[]> pending = new LinkedHashMap<>();
            for (Object[] row : invoices) {
                if (row[2] == null) {
                    pending.put(str(row[1]), new Object[] {row[1], row[3], row[4], row[5]});
                }
            }
            Map<String, String> fromOwnData = deriveInvoiceCentresWithoutPayments(pending.values());
            Map<String, List<String>> centresOfPayment = new HashMap<>();
            for (Object[] row : invoices) {
                String centre = row[2] != null ? str(row[2]) : fromOwnData.get(str(row[1]));
                centresOfPayment.computeIfAbsent(str(row[0]), k -> new ArrayList<>()).add(centre);
            }
            centresOfPayment.forEach((id, centres) -> {
                String centre = CentreResolver.singleCentre(centres);
                if (centre != null) {
                    out.put(id, centre);
                }
            });
        }
        return out;
    }

    // ------------------------------------------------------------------ invoices

    private String invoiceBatch(List<String> institutes, String after, int batchSize, boolean dryRun,
            CentreBackfillResultDTO result) {
        List<Object[]> rows = page(INVOICE_BATCH, institutes, after, batchSize);
        if (rows.isEmpty()) {
            return null;
        }
        List<String> ids = column(rows, 0);
        // 1. The payments behind each invoice, with the centre each has or would get.
        List<Object[]> mapped = list("""
                SELECT m.invoice_id, pl.id, pl.sub_org_id, pl.user_plan_id
                  FROM invoice_payment_log_mapping m
                  JOIN payment_log pl ON pl.id = m.payment_log_id
                 WHERE m.invoice_id IN (:ids)
                """, "ids", ids);
        Map<String, String> planOfEmptyPayment = new HashMap<>();
        for (Object[] row : mapped) {
            if (row[2] == null) {
                planOfEmptyPayment.put(str(row[1]), str(row[3]));
            }
        }
        Map<String, String> wouldGet = derivePaymentCentres(planOfEmptyPayment, false);
        Map<String, List<String>> paymentCentres = new HashMap<>();
        for (Object[] row : mapped) {
            String centre = row[2] != null ? str(row[2]) : wouldGet.get(str(row[1]));
            paymentCentres.computeIfAbsent(str(row[0]), k -> new ArrayList<>()).add(centre);
        }
        Map<String, String> derived = new HashMap<>();
        List<Object[]> rest = new ArrayList<>();
        for (Object[] row : rows) {
            String id = str(row[0]);
            String centre = CentreResolver.singleCentre(paymentCentres.get(id));
            if (centre != null) {
                derived.put(id, centre);
            } else {
                rest.add(row);
            }
        }
        // 2. and 3. Bills on the invoice's lines, else the learner's one centre.
        derived.putAll(deriveInvoiceCentresWithoutPayments(rest));

        Map<String, List<String>> idsByCentre = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String id = str(row[0]);
            String centre = derived.get(id);
            count(result, str(row[2]), centre != null, result.getInvoices(), (i, c) -> i.getInvoices());
            if (centre != null) {
                idsByCentre.computeIfAbsent(centre, k -> new ArrayList<>()).add(id);
            }
        }
        write(dryRun, "invoice", idsByCentre);
        return rows.size() < batchSize ? null : str(rows.get(rows.size() - 1)[0]);
    }

    /**
     * For invoice rows of [id, user_id, institute_id, source]: the centre shared by the bills
     * on its lines; for an invoice raised by hand or for a live class, with no such bills, the
     * learner's one centre.
     */
    private Map<String, String> deriveInvoiceCentresWithoutPayments(Collection<Object[]> invoices) {
        Map<String, String> out = new HashMap<>();
        if (invoices.isEmpty()) {
            return out;
        }
        List<String> ids = new ArrayList<>();
        for (Object[] row : invoices) {
            ids.add(str(row[0]));
        }
        List<Object[]> lines = list("""
                SELECT li.invoice_id, b.sub_org_id, b.user_plan_id
                  FROM invoice_line_item li
                  JOIN student_fee_payment b ON b.id = li.source_id
                 WHERE li.invoice_id IN (:ids)
                """, "ids", ids);
        Set<String> plans = new HashSet<>();
        for (Object[] line : lines) {
            if (line[1] == null && line[2] != null) {
                plans.add(str(line[2]));
            }
        }
        Map<String, String> planCentres = centreResolver.centresOfPlans(plans);
        Map<String, List<String>> billCentres = new HashMap<>();
        for (Object[] line : lines) {
            String centre = line[1] != null ? str(line[1]) : planCentres.get(str(line[2]));
            billCentres.computeIfAbsent(str(line[0]), k -> new ArrayList<>()).add(centre);
        }
        for (Object[] row : invoices) {
            String id = str(row[0]);
            String centre;
            if (billCentres.containsKey(id)) {
                centre = CentreResolver.singleCentre(billCentres.get(id));
            } else if ("ADMIN_MANUAL".equals(str(row[3])) || "LIVE_SESSION".equals(str(row[3]))) {
                centre = centreResolver.centreOfLearner(str(row[1]), str(row[2]));
            } else {
                centre = null;
            }
            if (centre != null) {
                out.put(id, centre);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ plumbing

    private List<String> institutesWithCentres(String instituteId) {
        Query query = entityManager.createNativeQuery(StringUtils.hasText(instituteId)
                ? "SELECT DISTINCT s.institute_id FROM institute_suborg s WHERE s.institute_id = :id"
                : "SELECT DISTINCT s.institute_id FROM institute_suborg s WHERE s.institute_id IS NOT NULL");
        if (StringUtils.hasText(instituteId)) {
            query.setParameter("id", instituteId);
        }
        List<String> out = new ArrayList<>();
        for (Object row : query.getResultList()) {
            if (row != null) {
                out.add(row.toString());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> page(String sql, List<String> institutes, String after, int batchSize) {
        return entityManager.createNativeQuery(sql)
                .setParameter("institutes", institutes)
                .setParameter("after", after == null ? "" : after)
                .setParameter("batch", batchSize)
                .getResultList();
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> list(String sql, String name, Collection<String> ids) {
        return entityManager.createNativeQuery(sql).setParameter(name, ids).getResultList();
    }

    /** Writes each centre onto its rows, repeating "still empty" so a set centre is never changed. */
    private void write(boolean dryRun, String table, Map<String, List<String>> idsByCentre) {
        if (dryRun) {
            return;
        }
        idsByCentre.forEach((centre, ids) -> entityManager.createNativeQuery(
                        "UPDATE " + table + " SET sub_org_id = :centre WHERE id IN (:ids) AND sub_org_id IS NULL")
                .setParameter("centre", centre)
                .setParameter("ids", ids)
                .executeUpdate());
    }

    private static void count(CentreBackfillResultDTO result, String instituteId, boolean set, Counts total,
            BiFunction<CentreBackfillResultDTO.InstituteCounts, Void, Counts> pick) {
        total.add(set);
        pick.apply(result.institute(instituteId), null).add(set);
    }

    private static List<String> column(List<Object[]> rows, int index) {
        List<String> out = new ArrayList<>();
        for (Object[] row : rows) {
            if (row[index] != null) {
                out.add(row[index].toString());
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static int clamp(Integer value, int min, int max, int fallback) {
        if (value == null) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }
}
