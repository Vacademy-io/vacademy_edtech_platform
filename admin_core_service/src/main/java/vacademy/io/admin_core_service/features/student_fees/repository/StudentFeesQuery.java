package vacademy.io.admin_core_service.features.student_fees.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Filter;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * The SQL of the Student Fees page: every current learner of an institute with what they have
 * paid, still owe, and owe already.
 *
 * <p>Who owes what is decided by {@link UserPlanRepository#DUE_OBLIGATION_CTES}, the same rule
 * behind the Due and Upcoming cards of Manage Payments, so the two pages cannot disagree. This
 * class only changes the population (everyone, not just those who owe) and the batch filter.
 *
 * <p><b>Batch.</b> The cards decide a plan's batch by the invite it was bought on, and one invite
 * can sell several batches. A list of one batch's learners must not include the others, so here
 * the learner must hold an ACTIVE enrolment in the batch, tied to the plan either directly or
 * because the plan's invite sells that batch. An invoice raised on its own has no batch and
 * counts only when no batch is asked for.
 *
 * <p><b>Who is listed.</b> Anyone with a live plan or an unpaid invoice, plus anyone with an
 * active enrolment and neither of those (status NO_PLAN), so a batch of thirty lists thirty.
 *
 * <p><b>Paid</b> is what was received on those live plans, plus invoice payments that belong to
 * no plan. A payment allocated to fee bills is already inside the bills, so it is left out of the
 * invoice side.
 *
 * <p><b>Status</b>, the first that fits: OVERDUE; DUE_SOON (something falls due inside the
 * horizon); PENDING (a balance, all of it later); UNRECORDED (a priced plan is live and no
 * payment was ever recorded on it); PAID; NO_PLAN; NOTHING_DUE (a free plan, or one the centre
 * pays for).
 *
 * <p>The SQL carries no comments, for the reason given on the obligations query.
 */
@Repository
public class StudentFeesQuery {

    static final String LEARNER_FEES = """
            , fee_rows AS MATERIALIZED (
              SELECT o.user_id, o.user_plan_id, o.is_plan, o.course_name, o.payment_type, o.currency,
                     CASE WHEN o.kind = 'SUBSCRIPTION' THEN COALESCE(pd.amt, 0) ELSE o.paid END AS paid,
                     o.overdue, o.upcoming, o.outstanding, o.pending_installments,
                     CASE WHEN o.kind = 'SUBSCRIPTION' THEN CAST(p.end_date AS date)
                          WHEN o.outstanding > 0 THEN o.next_due_date END AS due_on,
                     CASE WHEN o.kind = 'SUBSCRIPTION' THEN o.overdue + o.upcoming
                          ELSE o.next_due_amount END AS due_amount,
                     (o.activated_without_payment
                        OR (o.kind = 'SUBSCRIPTION' AND o.billed > 0 AND COALESCE(pd.amt, 0) = 0
                            AND o.overdue = 0 AND p.next_charge_at IS NULL
                            AND COALESCE(p.source, 'USER') <> 'SUB_ORG'
                            AND o.payment_type NOT IN ('Sub-Org Learner', 'Sub-Org Admin'))) AS unrecorded
                FROM obligations o
                LEFT JOIN user_plan p ON p.id = o.user_plan_id AND o.is_plan
                LEFT JOIN plan_paid pd ON pd.user_plan_id = o.user_plan_id
               WHERE o.is_live
                 AND (:noBatchFilter = true
                      OR (o.is_plan AND EXISTS (
                            SELECT 1
                              FROM student_session_institute_group_mapping bs
                             WHERE bs.user_id = o.user_id
                               AND bs.status = 'ACTIVE'
                               AND bs.package_session_id IN (:batchIds)
                               AND (bs.user_plan_id = o.user_plan_id
                                    OR EXISTS (SELECT 1
                                                 FROM package_session_learner_invitation_to_payment_option bl
                                                WHERE bl.enroll_invite_id = p.enroll_invite_id
                                                  AND bl.package_session_id = bs.package_session_id
                                                  AND bl.status <> 'DELETED')))))
            ), seat_only AS (
              SELECT DISTINCT m.user_id,
                     COALESCE(m.sub_org_id, si.sub_org_id, sp.sub_org_id) AS centre_id,
                     m.package_session_id
                FROM student_session_institute_group_mapping m
                LEFT JOIN user_plan sp ON sp.id = m.user_plan_id
                LEFT JOIN enroll_invite si ON si.id = sp.enroll_invite_id
               WHERE m.institute_id = :instituteId
                 AND m.status = 'ACTIVE'
                 AND m.user_id IS NOT NULL
                 AND m.package_session_id IS NOT NULL
                 AND (:noBatchFilter = true OR m.package_session_id IN (:batchIds))
                 AND (:noCentreFilter = true
                      OR COALESCE(m.sub_org_id, si.sub_org_id, sp.sub_org_id) IN (:centreIds)
                      OR (:centreIncludesNone = true
                          AND COALESCE(m.sub_org_id, si.sub_org_id, sp.sub_org_id) IS NULL))
                 AND NOT EXISTS (SELECT 1 FROM commerce_variant cv WHERE cv.package_session_id = m.package_session_id)
                 AND NOT EXISTS (SELECT 1 FROM fee_rows f WHERE f.user_id = m.user_id)
            ), invoice_paid AS (
              SELECT x.user_id, SUM(pl.payment_amount) AS amt
                FROM (SELECT DISTINCT i.user_id, im.payment_log_id
                        FROM invoice i
                        JOIN invoice_payment_log_mapping im ON im.invoice_id = i.id
                       WHERE i.institute_id = :instituteId
                         AND :noBatchFilter = true
                         AND (:noCentreFilter = true OR i.sub_org_id IN (:centreIds)
                              OR (:centreIncludesNone = true AND i.sub_org_id IS NULL))) x
                JOIN payment_log pl ON pl.id = x.payment_log_id
               WHERE pl.payment_status = 'PAID'
                 AND pl.user_plan_id IS NULL
                 AND NOT EXISTS (SELECT 1 FROM student_fee_allocation_ledger al WHERE al.payment_log_id = pl.id)
               GROUP BY x.user_id
            ), totals AS (
              SELECT f.user_id,
                     MAX(f.currency) AS currency,
                     SUM(f.paid) AS paid,
                     SUM(f.overdue) AS overdue,
                     SUM(f.upcoming) AS upcoming,
                     SUM(f.outstanding) AS outstanding,
                     SUM(f.pending_installments) AS pending_installments,
                     MIN(f.due_on) FILTER (WHERE f.overdue > 0) AS overdue_since,
                     MIN(f.due_on) FILTER (WHERE f.overdue + f.upcoming + f.outstanding > 0) AS next_due_on,
                     (array_agg(f.due_amount ORDER BY f.due_on NULLS LAST)
                        FILTER (WHERE f.overdue + f.upcoming + f.outstanding > 0))[1] AS next_due_amount,
                     bool_or(f.unrecorded) AS unrecorded,
                     COUNT(*) FILTER (WHERE f.is_plan) AS plan_count,
                     (array_agg(f.course_name ORDER BY f.overdue DESC, f.outstanding DESC, f.paid DESC))[1] AS course_name,
                     (array_agg(f.payment_type ORDER BY f.overdue DESC, f.outstanding DESC, f.paid DESC))[1] AS payment_type
                FROM fee_rows f
               GROUP BY f.user_id
              UNION ALL
              SELECT s.user_id, NULL, 0, 0, 0, 0, 0, NULL, NULL, NULL, false, 0, NULL, NULL
                FROM (SELECT DISTINCT user_id FROM seat_only) s
            ), learner_fees AS (
              SELECT t.user_id, t.currency, t.paid + COALESCE(ip.amt, 0) AS paid, t.overdue, t.upcoming,
                     t.outstanding, t.pending_installments, t.overdue_since, t.next_due_on, t.next_due_amount,
                     t.plan_count, t.course_name, t.payment_type,
                     CASE WHEN t.overdue > 0 THEN 'OVERDUE'
                          WHEN t.upcoming > 0 THEN 'DUE_SOON'
                          WHEN t.outstanding > 0 THEN 'PENDING'
                          WHEN t.unrecorded THEN 'UNRECORDED'
                          WHEN t.paid + COALESCE(ip.amt, 0) > 0 THEN 'PAID'
                          WHEN t.plan_count = 0 THEN 'NO_PLAN'
                          ELSE 'NOTHING_DUE' END AS fee_status
                FROM totals t
                LEFT JOIN invoice_paid ip ON ip.user_id = t.user_id
            )
            """;

    private static final String BASE = UserPlanRepository.DUE_OBLIGATION_CTES + LEARNER_FEES;

    private static final String SUMMARY = BASE + """
            SELECT l.fee_status, l.currency, COUNT(*), SUM(l.paid), SUM(l.outstanding), SUM(l.overdue), SUM(l.upcoming),
                   COALESCE(SUM(l.overdue) FILTER (WHERE l.overdue_since IS NULL
                                                      OR l.overdue_since >= CURRENT_DATE - 30), 0),
                   COALESCE(SUM(l.overdue) FILTER (WHERE l.overdue_since < CURRENT_DATE - 30
                                                     AND l.overdue_since >= CURRENT_DATE - 60), 0),
                   COALESCE(SUM(l.overdue) FILTER (WHERE l.overdue_since < CURRENT_DATE - 60
                                                     AND l.overdue_since >= CURRENT_DATE - 90), 0),
                   COALESCE(SUM(l.overdue) FILTER (WHERE l.overdue_since < CURRENT_DATE - 90), 0)
              FROM learner_fees l
             GROUP BY l.fee_status, l.currency
            """;

    private static final String NAME_OF = """
            (SELECT LOWER(MIN(sn.full_name)) FROM student sn WHERE sn.user_id = l.user_id)""";

    /** Sorts the page offers, each ending on the learner so pages never repeat or skip a row. */
    private static final Map<String, String> SORTS = Map.of(
            "PRIORITY", "l.overdue DESC, l.next_due_on NULLS LAST, l.outstanding DESC, l.user_id",
            "OLDEST_OVERDUE", "l.overdue_since NULLS LAST, l.overdue DESC, l.next_due_on NULLS LAST, l.user_id",
            "NEXT_DUE", "l.next_due_on NULLS LAST, l.overdue DESC, l.user_id",
            "PENDING", "l.outstanding DESC, l.overdue DESC, l.user_id",
            "PAID", "l.paid DESC, l.user_id",
            "NAME", NAME_OF + " NULLS LAST, l.user_id");

    private static final String LEARNERS = BASE + """
            SELECT l.user_id, l.currency, l.paid, l.outstanding, l.overdue, l.upcoming, l.pending_installments,
                   l.overdue_since, l.next_due_on, l.next_due_amount, l.plan_count, l.course_name, l.payment_type,
                   l.fee_status, COUNT(*) OVER ()
              FROM learner_fees l
             WHERE (:noStatusFilter = true OR l.fee_status IN (:statuses))
               AND (:noAgeFilter = true OR (l.overdue_since < CURRENT_DATE - CAST(:minDaysOverdue AS integer)
                                            AND l.overdue_since >= CURRENT_DATE - CAST(:maxDaysOverdue AS integer)))
               AND (:noSearchFilter = true OR EXISTS (
                     SELECT 1 FROM student sst
                      WHERE sst.user_id = l.user_id
                        AND """ + PaymentLogRepository.STUDENT_SEARCH_MATCH + """
                     ))
             ORDER BY""" + " ";

    /** A plan without a currency joins its learner's other money, so nobody is counted twice in a group. */
    private static final String GROUP_FIGURES = """
            COUNT(DISTINCT g.user_id), COUNT(DISTINCT g.user_id) FILTER (WHERE g.overdue > 0),
                   SUM(g.paid), SUM(g.outstanding), SUM(g.overdue), SUM(g.upcoming)
              FROM (SELECT x.k, x.user_id, x.paid, x.outstanding, x.overdue, x.upcoming,
                           COALESCE(x.currency, MAX(x.currency) OVER (PARTITION BY x.k, x.user_id)) AS currency
                      FROM g x) g
            """;

    private static final String BY_BATCH = BASE + """
            , g AS (
              SELECT f.user_id, f.currency, f.paid, f.outstanding, f.overdue, f.upcoming, b.batch_id AS k
                FROM fee_rows f
                LEFT JOIN LATERAL (
                  SELECT bs.package_session_id AS batch_id
                    FROM student_session_institute_group_mapping bs
                   WHERE f.is_plan
                     AND bs.user_id = f.user_id
                     AND bs.status = 'ACTIVE'
                     AND bs.institute_id = :instituteId
                     AND (:noBatchFilter = true OR bs.package_session_id IN (:batchIds))
                     AND (bs.user_plan_id = f.user_plan_id
                          OR EXISTS (SELECT 1
                                       FROM package_session_learner_invitation_to_payment_option bl
                                       JOIN user_plan bp ON bp.enroll_invite_id = bl.enroll_invite_id
                                      WHERE bp.id = f.user_plan_id
                                        AND bl.package_session_id = bs.package_session_id
                                        AND bl.status <> 'DELETED'))
                   ORDER BY CASE WHEN bs.user_plan_id = f.user_plan_id THEN 0 ELSE 1 END, bs.created_at DESC, bs.id
                   LIMIT 1) b ON true
              UNION ALL
              SELECT s.user_id, NULL, 0, 0, 0, 0, s.package_session_id FROM seat_only s
            )
            SELECT g.k, g.currency,""" + " " + GROUP_FIGURES + """
             GROUP BY g.k, g.currency
            """;

    private static final String BY_CENTRE = BASE + """
            , g AS (
              SELECT f.user_id, f.currency, f.paid, f.outstanding, f.overdue, f.upcoming,
                     CASE WHEN f.is_plan
                          THEN (SELECT""" + CentreResolver.PLAN_CENTRE_EXPR + """

                                  FROM user_plan up
                                  LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                                 WHERE up.id = f.user_plan_id)
                          ELSE (SELECT i.sub_org_id FROM invoice i WHERE i.id = f.user_plan_id) END AS k
                FROM fee_rows f
              UNION ALL
              SELECT s.user_id, NULL, 0, 0, 0, 0, s.centre_id FROM seat_only s
            )
            SELECT g.k, g.currency,""" + " " + GROUP_FIGURES + """
             GROUP BY g.k, g.currency
            """;

    /** In days; older than any fee. */
    private static final int ANY_AGE = 100_000;

    @PersistenceContext
    private EntityManager entityManager;

    public List<Object[]> summary(Filter filter, int dueSoonDays) {
        return rows(scope(entityManager.createNativeQuery(SUMMARY), filter, dueSoonDays));
    }

    public List<Object[]> learners(Filter filter, String phoneDigits, int dueSoonDays, int pageNo, int pageSize) {
        String order = SORTS.getOrDefault(filter.sort() == null ? "" : filter.sort().toUpperCase(), SORTS.get("PRIORITY"));
        Query query = scope(entityManager.createNativeQuery(LEARNERS + order), filter, dueSoonDays);
        List<String> statuses = filter.statuses() == null ? List.of() : filter.statuses();
        query.setParameter("noStatusFilter", statuses.isEmpty());
        query.setParameter("statuses", orNone(statuses));
        query.setParameter("noAgeFilter", filter.minDaysOverdue() == null && filter.maxDaysOverdue() == null);
        query.setParameter("minDaysOverdue", filter.minDaysOverdue() == null ? 0 : Math.max(0, filter.minDaysOverdue()));
        query.setParameter("maxDaysOverdue", filter.maxDaysOverdue() == null ? ANY_AGE : filter.maxDaysOverdue());
        String search = filter.search() == null ? "" : filter.search().trim();
        query.setParameter("noSearchFilter", search.isEmpty());
        query.setParameter("searchString", search);
        query.setParameter("searchPhoneDigits", phoneDigits);
        query.setFirstResult(pageNo * pageSize);
        query.setMaxResults(pageSize);
        return rows(query);
    }

    public List<Object[]> byBatch(Filter filter, int dueSoonDays) {
        return rows(scope(entityManager.createNativeQuery(BY_BATCH), filter, dueSoonDays));
    }

    public List<Object[]> byCentre(Filter filter, int dueSoonDays) {
        return rows(scope(entityManager.createNativeQuery(BY_CENTRE), filter, dueSoonDays));
    }

    // ------------------------------------------------------------------ what a page of rows shows besides money

    /** user_id, name, email, mobile, parent mobile. The newest student row of each learner. */
    public List<Object[]> contacts(Collection<String> userIds) {
        return rows(entityManager.createNativeQuery("""
                SELECT DISTINCT ON (s.user_id) s.user_id, s.full_name, s.email, s.mobile_number,
                       COALESCE(NULLIF(TRIM(s.parents_mobile_number), ''), NULLIF(TRIM(s.guardian_mobile), ''),
                                NULLIF(TRIM(s.parents_to_mother_mobile_number), ''))
                  FROM student s
                 WHERE s.user_id IN (:userIds)
                 ORDER BY s.user_id, s.created_at DESC NULLS LAST, s.id
                """).setParameter("userIds", userIds));
    }

    /** user_id, batch id, enrolment number, centre id: each active enrolment in the institute. */
    public List<Object[]> seats(Collection<String> userIds, String instituteId) {
        return rows(entityManager.createNativeQuery("""
                SELECT m.user_id, m.package_session_id, m.institute_enrollment_number,
                       COALESCE(m.sub_org_id, ei.sub_org_id, up.sub_org_id)
                  FROM student_session_institute_group_mapping m
                  LEFT JOIN user_plan up ON up.id = m.user_plan_id
                  LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                 WHERE m.user_id IN (:userIds)
                   AND m.institute_id = :instituteId
                   AND m.status = 'ACTIVE'
                   AND m.package_session_id IS NOT NULL
                 ORDER BY m.user_id, m.created_at DESC, m.id
                """).setParameter("userIds", userIds).setParameter("instituteId", instituteId));
    }

    /** user_id, centre id of every live plan that resolves to one. */
    public List<Object[]> planCentres(Collection<String> userIds, String instituteId) {
        return rows(entityManager.createNativeQuery("SELECT up.user_id," + CentreResolver.PLAN_CENTRE_EXPR + """

                  FROM user_plan up
                  JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                 WHERE up.user_id IN (:userIds)
                   AND up.status = 'ACTIVE'
                   AND ei.institute_id = :instituteId
                """).setParameter("userIds", userIds).setParameter("instituteId", instituteId));
    }

    /** user_id, date of the last payment received from them by the institute. */
    public List<Object[]> lastPayments(Collection<String> userIds, String instituteId) {
        return rows(entityManager.createNativeQuery("SELECT pl.user_id, CAST(MAX" + PaymentLogRepository.PAID_AT + """
                 AS date)
                  FROM payment_log pl
                 WHERE pl.user_id IN (:userIds)
                   AND pl.payment_status = 'PAID'
                   AND (EXISTS (SELECT 1 FROM user_plan up
                                  JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                                 WHERE up.id = pl.user_plan_id AND ei.institute_id = :instituteId)
                        OR EXISTS (SELECT 1 FROM invoice_payment_log_mapping im
                                     JOIN invoice i ON i.id = im.invoice_id
                                    WHERE im.payment_log_id = pl.id AND i.institute_id = :instituteId)
                        OR EXISTS (SELECT 1 FROM student_fee_allocation_ledger al
                                     JOIN student_fee_payment sfp ON sfp.id = al.student_fee_payment_id
                                    WHERE al.payment_log_id = pl.id AND sfp.institute_id = :instituteId))
                 GROUP BY pl.user_id
                """).setParameter("userIds", userIds).setParameter("instituteId", instituteId));
    }

    /** batch id, course, level, session, batch name. */
    public List<Object[]> batchNames(Collection<String> batchIds) {
        return rows(entityManager.createNativeQuery("""
                SELECT ps.id, pk.package_name, l.level_name, s.session_name, ps.name
                  FROM package_session ps
                  JOIN package pk ON pk.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                 WHERE ps.id IN (:ids)
                """).setParameter("ids", batchIds));
    }

    /** centre id, name: every centre linked to the institute. */
    public List<Object[]> centres(String instituteId) {
        return rows(entityManager.createNativeQuery("""
                SELECT c.suborg_id, COALESCE(NULLIF(TRIM(MAX(c.name)), ''), MAX(i.name))
                  FROM institute_suborg c
                  LEFT JOIN institutes i ON i.id = c.suborg_id
                 WHERE c.institute_id = :instituteId
                   AND c.suborg_id IS NOT NULL
                 GROUP BY c.suborg_id
                """).setParameter("instituteId", instituteId));
    }

    private static Query scope(Query query, Filter filter, int dueSoonDays) {
        CentreFilter centres = CentreFilter.of(filter.subOrgIds());
        List<String> batches = filter.packageSessionIds() == null ? List.of()
                : filter.packageSessionIds().stream().filter(StringUtils::hasText).toList();
        return query
                .setParameter("instituteId", filter.instituteId())
                .setParameter("startDate", LocalDateTime.of(1970, 1, 1, 0, 0))
                .setParameter("endDate", LocalDateTime.now().plusDays(1))
                .setParameter("upcomingDays", dueSoonDays)
                // The batch rule here is this class's own (see above), so the shared one stays off.
                .setParameter("noPackageSessions", true)
                .setParameter("packageSessionIds", orNone(List.of()))
                .setParameter("noCentreFilter", centres.isOff())
                .setParameter("centreIds", centres.idsOrNoMatch())
                .setParameter("centreIncludesNone", centres.includesNoCentre())
                .setParameter("noBatchFilter", batches.isEmpty())
                .setParameter("batchIds", orNone(batches));
    }

    /** An empty IN list is not valid SQL; this one matches nothing. */
    private static List<String> orNone(List<String> ids) {
        return ids.isEmpty() ? List.of("__none__") : ids;
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> rows(Query query) {
        return query.getResultList();
    }
}
