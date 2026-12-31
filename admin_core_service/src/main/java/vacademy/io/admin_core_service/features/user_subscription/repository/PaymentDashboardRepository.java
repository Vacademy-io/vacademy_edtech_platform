package vacademy.io.admin_core_service.features.user_subscription.repository;

import vacademy.io.admin_core_service.features.commerce.common.CommercePlans;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardAgeingProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardBatchBalanceProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardBreakdownProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardFigureProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardNewPayersProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardPackageSessionProjection;
import vacademy.io.admin_core_service.features.user_subscription.dto.DashboardSeriesProjection;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Read-only aggregates behind the Payment Dashboard. Nothing here writes, and nothing here is
 * shared with the Manage Payments queries: those stay exactly as they are in
 * {@link UserPlanRepository}.
 *
 * <p>{@link #PAID_ROWS_CTE} is the billing summary's {@code paid} CTE (UserPlanRepository
 * getBillingSummary) with the SUM taken apart into rows: the same PAID filter, the same window on
 * {@code payment_log.created_at}, the same institute scoping (plan's invite, an invoice of the
 * institute when no course filter is on, or a fee payment taken at the office for the institute's
 * fee bills), the same one-invoice-per-payment LATERAL. An office fee payment has no plan of its
 * own, so it is placed on the invite of the largest bill it paid. So any total
 * of its rows equals the Collected card for the same window and course filter.
 *
 * <p>Each row also carries what the dashboard slices by:
 * <ul>
 *   <li>{@code method}: the payment_log vendor (RAZORPAY, STRIPE, MANUAL, OFFLINE, …).</li>
 *   <li>{@code source_kind}: SUB_ORG (a sub-org plan), LIVE_SESSION (a live-session payment
 *       option or live-session invoice), MANUAL (recorded by an admin — MANUAL/OFFLINE vendor or
 *       an admin invoice), otherwise ONLINE (the learner paid at a checkout).</li>
 *   <li>{@code payer_id}: the plan's learner, else the log's, else the invoice's.</li>
 * </ul>
 *
 * <p>Batch attribution: a plan belongs to the package sessions its enroll invite is ACTIVE for.
 * An invite covering several sessions (a bundle) splits its money evenly between them, so the
 * batch rows still add up to the total; money with no session (institute-level options, invoices)
 * lands on a null batch — "Unassigned".
 *
 * <p>As in UserPlanRepository, the SQL text carries no comments (an apostrophe or colon inside a
 * native-query comment has broken production before), and every expression that uses a named
 * parameter is grouped by position (GROUP BY 1), because Spring binds each occurrence of a named
 * parameter as its own placeholder and Postgres would not see two copies as the same expression.
 */
public interface PaymentDashboardRepository extends JpaRepository<UserPlan, String> {

        /** The columns of one paid row. */
        String PAID_ROW_COLUMNS = """
                  SELECT pl.id AS log_id,
                         """ + PaymentGroupSql.GROUP_KEY_PL + """
                           AS pay_key,
                         pl.payment_amount AS amount,
                         """ + PaymentLogRepository.PAID_AT + """
                           AS paid_at,
                         UPPER(COALESCE(NULLIF(TRIM(pl.vendor), ''), 'OTHER')) AS method,
                         COALESCE(up.user_id, pl.user_id, inv.user_id) AS payer_id,
                         COALESCE(up.enroll_invite_id,
                           CASE WHEN pl.user_plan_id IS NULL THEN (
                             SELECT fup.enroll_invite_id
                               FROM student_fee_allocation_ledger fal
                               JOIN student_fee_payment fab ON fab.id = fal.student_fee_payment_id
                               JOIN user_plan fup ON fup.id = fab.user_plan_id
                              WHERE fal.payment_log_id = pl.id
                                AND fab.institute_id = :instituteId
                              ORDER BY fal.amount_allocated DESC, fal.id
                              LIMIT 1) END) AS enroll_invite_id,
                         CASE WHEN up.source = 'SUB_ORG' THEN 'SUB_ORG'
                              WHEN po.source = 'LIVE_SESSION' OR inv.source = 'LIVE_SESSION' THEN 'LIVE_SESSION'
                              WHEN UPPER(COALESCE(pl.vendor, '')) IN ('MANUAL', 'OFFLINE')
                                   OR inv.source = 'ADMIN_MANUAL' THEN 'MANUAL'
                              ELSE 'ONLINE' END AS source_kind,
                         pl.sub_org_id AS centre_id
                """;

        /** Everything after FROM payment_log pl, up to the checkout-parent rule. */
        String PAID_ROW_JOINS = """
                    LEFT JOIN user_plan up ON up.id = pl.user_plan_id
                    LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                    LEFT JOIN payment_option po ON po.id = up.payment_option_id
                    LEFT JOIN LATERAL (
                      SELECT i2.institute_id, i2.user_id, i2.source
                        FROM invoice_payment_log_mapping m
                        JOIN invoice i2 ON i2.id = m.invoice_id
                       WHERE m.payment_log_id = pl.id
                       ORDER BY CASE WHEN i2.institute_id = :instituteId THEN 0 ELSE 1 END,
                                i2.created_at, i2.id
                       LIMIT 1
                    ) inv ON true
                   WHERE pl.payment_status = 'PAID'
                     AND (:noCentreFilter = true OR """ + vacademy.io.admin_core_service.features.centre.service.CentreResolver.PAYMENT_CENTRE_EXPR + """
                          IN (:centreIds)
                          OR (:centreIncludesNone = true AND """ + vacademy.io.admin_core_service.features.centre.service.CentreResolver.PAYMENT_CENTRE_EXPR + """
                          IS NULL))
                """;

        /** The rest of the conditions: no shop orders, inside the window, this institute only. */
        String PAID_ROW_SCOPE = """
                     AND""" + CommercePlans.NOT_COMMERCE_LOG_PL + """
                     AND """ + PaymentLogRepository.PAID_AT + """
                       >= :startDate
                     AND """ + PaymentLogRepository.PAID_AT + """
                       <= :endDate
                     AND ((ei.institute_id = :instituteId
                           AND (:noPackageSessions = true OR EXISTS (
                                 SELECT 1
                                   FROM package_session_learner_invitation_to_payment_option psli
                                  WHERE psli.enroll_invite_id = ei.id
                                    AND psli.status = 'ACTIVE'
                                    AND psli.package_session_id IN (:packageSessionIds))))
                       OR (:noPackageSessions = true AND inv.institute_id = :instituteId)
                       OR""" + PaymentLogRepository.FEE_OFFICE_LOG_IN_SESSIONS_PL + """
                       )
                """;

        String PAID_ROWS_CTE = " WITH paid_rows AS (" + PAID_ROW_COLUMNS + " FROM payment_log pl " + PAID_ROW_JOINS
                        + " AND" + PaymentGroupSql.NOT_ORDER_PARENT_PL + PAID_ROW_SCOPE + ") ";

        /**
         * The same rows as {@link #PAID_ROWS_CTE}, reached from the institute instead of from the
         * whole payment_log: a counted row always belongs to the institute through its plan's
         * invite or through an invoice, so only those logs are read. {@code paid_all} also keeps
         * the checkout parents, flagged, because the billing summary's Collected counts them.
         */
        String INSTITUTE_PAID_ROWS_CTE = """
                WITH institute_logs AS MATERIALIZED (
                  SELECT l.id
                    FROM enroll_invite lei
                    JOIN user_plan lup ON lup.enroll_invite_id = lei.id
                    JOIN payment_log l ON l.user_plan_id = lup.id
                   WHERE lei.institute_id = :instituteId
                     AND l.payment_status = 'PAID'
                  UNION
                  SELECT lm.payment_log_id
                    FROM invoice li
                    JOIN invoice_payment_log_mapping lm ON lm.invoice_id = li.id
                   WHERE li.institute_id = :instituteId
                  UNION
                  SELECT fl.payment_log_id
                    FROM student_fee_payment fb
                    JOIN student_fee_allocation_ledger fl ON fl.student_fee_payment_id = fb.id
                   WHERE fb.institute_id = :instituteId
                ), paid_all AS MATERIALIZED (
                """ + PAID_ROW_COLUMNS + "," + PaymentGroupSql.IS_ORDER_PARENT_PL + " AS order_parent"
                        + " FROM institute_logs il JOIN payment_log pl ON pl.id = il.id "
                        + PAID_ROW_JOINS + PAID_ROW_SCOPE + """
                ), paid_rows AS (
                  SELECT * FROM paid_all WHERE NOT order_parent
                )
                """;

        /**
         * Even split of an invite between the package sessions it is ACTIVE for. Under a course or
         * batch filter only the selected sessions share it, so a bundle never puts part of a
         * filtered figure on a batch outside the filter, and the batch rows still add up to it.
         */
        String SESSION_WEIGHTS_CTE = """
                , session_weights AS (
                  SELECT d.enroll_invite_id,
                         d.package_session_id,
                         1.0 / COUNT(*) OVER (PARTITION BY d.enroll_invite_id) AS w
                    FROM (SELECT DISTINCT psli.enroll_invite_id, psli.package_session_id
                            FROM package_session_learner_invitation_to_payment_option psli
                            JOIN enroll_invite wei ON wei.id = psli.enroll_invite_id
                           WHERE psli.status = 'ACTIVE'
                             AND wei.institute_id = :instituteId
                             AND (:noPackageSessions = true
                                  OR psli.package_session_id IN (:packageSessionIds))) d
                )
                """;

        /** What each live obligation has overdue and still to come, for the per-batch balances. */
        String LIVE_ROWS_CTE = """
                , live_rows AS (
                  SELECT o.user_plan_id, o.user_id, o.is_plan, o.overdue,
                         GREATEST(o.outstanding - o.overdue, 0)
                           + CASE WHEN o.kind = 'SUBSCRIPTION' THEN o.upcoming ELSE 0 END AS to_come
                    FROM obligations o
                   WHERE o.is_live
                )
                """;

        /** Every overdue amount with how many days late it is, for the ageing buckets. */
        String OVERDUE_ROWS_CTE = """
                , overdue_rows AS (
                  SELECT l.user_id,
                         CURRENT_DATE - sfp.due_date AS days_late,
                         GREATEST(sfp.amount_expected - COALESCE(sfp.amount_paid, 0), 0) AS amount
                    FROM obligations l
                    JOIN student_fee_payment sfp ON sfp.user_plan_id = l.user_plan_id
                   WHERE l.is_live
                     AND l.kind = 'CPO'
                     AND sfp.institute_id = :instituteId
                     AND sfp.status NOT IN ('DELETED', 'CANCELLED', 'DROPPED', 'WAIVED')
                     AND COALESCE(sfp.amount_paid, 0) < sfp.amount_expected
                     AND sfp.due_date < CURRENT_DATE
                  UNION ALL
                  SELECT l.user_id, CURRENT_DATE - CAST(sub.end_date AS date), l.overdue
                    FROM obligations l
                    JOIN user_plan sub ON sub.id = l.user_plan_id
                   WHERE l.is_live
                     AND l.kind = 'SUBSCRIPTION'
                     AND l.overdue > 0
                  UNION ALL
                  SELECT l.user_id, CURRENT_DATE - l.next_due_date, l.overdue
                    FROM obligations l
                   WHERE l.is_live
                     AND l.kind = 'INVOICE'
                     AND l.overdue > 0
                )
                """;

        /**
         * Collected in the window, sliced four ways: TOTAL (one row), SOURCE, METHOD and BATCH
         * (package session, null = unassigned; bundle money split evenly).
         */
        @Query(value = PAID_ROWS_CTE + SESSION_WEIGHTS_CTE + """
                SELECT 'TOTAL' AS dimension, CAST(NULL AS varchar) AS bucketKey,
                       COALESCE(SUM(amount), 0) AS amount, COUNT(DISTINCT pay_key) AS payments,
                       COUNT(DISTINCT payer_id) AS payers
                  FROM paid_rows
                UNION ALL
                SELECT 'SOURCE', source_kind, SUM(amount), COUNT(DISTINCT pay_key), COUNT(DISTINCT payer_id)
                  FROM paid_rows GROUP BY source_kind
                UNION ALL
                SELECT 'METHOD', method, SUM(amount), COUNT(DISTINCT pay_key), COUNT(DISTINCT payer_id)
                  FROM paid_rows GROUP BY method
                UNION ALL
                SELECT 'BATCH', sw.package_session_id, SUM(r.amount * COALESCE(sw.w, 1)), COUNT(DISTINCT r.pay_key),
                       COUNT(DISTINCT r.payer_id)
                  FROM paid_rows r
                  LEFT JOIN session_weights sw ON sw.enroll_invite_id = r.enroll_invite_id
                 GROUP BY sw.package_session_id
                UNION ALL
                SELECT 'CENTRE', centre_id, SUM(amount), COUNT(DISTINCT pay_key), COUNT(DISTINCT payer_id)
                  FROM paid_rows GROUP BY centre_id
                """, nativeQuery = true)
        List<DashboardBreakdownProjection> collectedBreakdown(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone);

        /** Without a centre filter: the call every screen made before the filter existed. */
        default List<DashboardBreakdownProjection> collectedBreakdown(String instituteId, LocalDateTime startDate, LocalDateTime endDate, boolean noPackageSessions, List<String> packageSessionIds) {
                return collectedBreakdown(instituteId, startDate, endDate, noPackageSessions, packageSessionIds, true, List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_MATCH), false);
        }

        /** Collected per calendar month (yyyy-MM) in the admin's time zone. */
        @Query(value = PAID_ROWS_CTE + """
                SELECT TO_CHAR(paid_at AT TIME ZONE 'UTC' AT TIME ZONE :timeZone, 'YYYY-MM') AS bucket,
                       SUM(amount) AS amount, COUNT(DISTINCT pay_key) AS payments, COUNT(DISTINCT payer_id) AS payers
                  FROM paid_rows
                 GROUP BY 1
                 ORDER BY 1
                """, nativeQuery = true)
        List<DashboardSeriesProjection> collectedByMonth(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("timeZone") String timeZone);

        /** Without a centre filter: the call every screen made before the filter existed. */
        default List<DashboardSeriesProjection> collectedByMonth(String instituteId, LocalDateTime startDate, LocalDateTime endDate, boolean noPackageSessions, List<String> packageSessionIds, String timeZone) {
                return collectedByMonth(instituteId, startDate, endDate, noPackageSessions, packageSessionIds, true, List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_MATCH), false, timeZone);
        }

        /** Collected per calendar day (yyyy-MM-dd) in the admin's time zone. */
        @Query(value = PAID_ROWS_CTE + """
                SELECT TO_CHAR(paid_at AT TIME ZONE 'UTC' AT TIME ZONE :timeZone, 'YYYY-MM-DD') AS bucket,
                       SUM(amount) AS amount, COUNT(DISTINCT pay_key) AS payments, COUNT(DISTINCT payer_id) AS payers
                  FROM paid_rows
                 GROUP BY 1
                 ORDER BY 1
                """, nativeQuery = true)
        List<DashboardSeriesProjection> collectedByDay(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("timeZone") String timeZone);

        /** Without a centre filter: the call every screen made before the filter existed. */
        default List<DashboardSeriesProjection> collectedByDay(String instituteId, LocalDateTime startDate, LocalDateTime endDate, boolean noPackageSessions, List<String> packageSessionIds, String timeZone) {
                return collectedByDay(instituteId, startDate, endDate, noPackageSessions, packageSessionIds, true, List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_MATCH), false, timeZone);
        }

        /**
         * Learners whose FIRST payment (over [startDate, endDate], normally all time) falls in the
         * current and in the comparison window.
         */
        @Query(value = PAID_ROWS_CTE + """
                , firsts AS (
                  SELECT payer_id, MIN(paid_at) AS first_at
                    FROM paid_rows
                   WHERE payer_id IS NOT NULL
                   GROUP BY payer_id
                )
                SELECT COUNT(*) FILTER (WHERE first_at >= :currentFrom AND first_at <= :currentTo) AS currentCount,
                       COUNT(*) FILTER (WHERE first_at >= :previousFrom AND first_at <= :previousTo) AS previousCount
                  FROM firsts
                """, nativeQuery = true)
        DashboardNewPayersProjection countNewPayers(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("currentFrom") LocalDateTime currentFrom,
                        @Param("currentTo") LocalDateTime currentTo,
                        @Param("previousFrom") LocalDateTime previousFrom,
                        @Param("previousTo") LocalDateTime previousTo);

        /** Without a centre filter: the call every screen made before the filter existed. */
        default DashboardNewPayersProjection countNewPayers(String instituteId, LocalDateTime startDate, LocalDateTime endDate, boolean noPackageSessions, List<String> packageSessionIds, LocalDateTime currentFrom, LocalDateTime currentTo, LocalDateTime previousFrom, LocalDateTime previousTo) {
                return countNewPayers(instituteId, startDate, endDate, noPackageSessions, packageSessionIds, true, List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_MATCH), false, currentFrom, currentTo, previousFrom, previousTo);
        }

        /** Learners by the month (yyyy-MM, admin's time zone) of their first payment. */
        @Query(value = PAID_ROWS_CTE + """
                , firsts AS (
                  SELECT payer_id, MIN(paid_at) AS first_at
                    FROM paid_rows
                   WHERE payer_id IS NOT NULL
                   GROUP BY payer_id
                )
                SELECT TO_CHAR(first_at AT TIME ZONE 'UTC' AT TIME ZONE :timeZone, 'YYYY-MM') AS bucket,
                       0 AS amount, 0 AS payments, COUNT(*) AS payers
                  FROM firsts
                 WHERE first_at >= :fromDate
                 GROUP BY 1
                 ORDER BY 1
                """, nativeQuery = true)
        List<DashboardSeriesProjection> newPayersByMonth(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("timeZone") String timeZone,
                        @Param("fromDate") LocalDateTime fromDate);

        /** Without a centre filter: the call every screen made before the filter existed. */
        default List<DashboardSeriesProjection> newPayersByMonth(String instituteId, LocalDateTime startDate, LocalDateTime endDate, boolean noPackageSessions, List<String> packageSessionIds, String timeZone, LocalDateTime fromDate) {
                return newPayersByMonth(instituteId, startDate, endDate, noPackageSessions, packageSessionIds, true, List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_MATCH), false, timeZone, fromDate);
        }

        /**
         * Overdue and still-to-come per package session (null = unassigned), over the same live
         * obligations as the billing summary ({@link UserPlanRepository#DUE_OBLIGATION_CTES}).
         * Still to come is what upcomingAll counts: unpaid not-yet-due instalments and invoices,
         * plus subscription renewals within the horizon. So the rows add up to Due and upcomingAll.
         */
        @Query(value = UserPlanRepository.DUE_OBLIGATION_CTES + LIVE_ROWS_CTE + SESSION_WEIGHTS_CTE + """
                SELECT sw.package_session_id AS packageSessionId,
                       COALESCE(SUM(r.overdue * COALESCE(sw.w, 1)), 0) AS overdue,
                       COALESCE(SUM(r.to_come * COALESCE(sw.w, 1)), 0) AS stillToCome,
                       COUNT(DISTINCT r.user_id) FILTER (WHERE r.overdue > 0 OR r.to_come > 0) AS learners
                  FROM live_rows r
                  LEFT JOIN user_plan lup ON r.is_plan AND lup.id = r.user_plan_id
                  LEFT JOIN session_weights sw ON sw.enroll_invite_id = lup.enroll_invite_id
                 GROUP BY sw.package_session_id
                """, nativeQuery = true)
        List<DashboardBatchBalanceProjection> balancesByBatch(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("upcomingDays") int upcomingDays);

        /** Without a centre filter: the call every screen made before the filter existed. */
        default List<DashboardBatchBalanceProjection> balancesByBatch(String instituteId, LocalDateTime startDate, LocalDateTime endDate, boolean noPackageSessions, List<String> packageSessionIds, int upcomingDays) {
                return balancesByBatch(instituteId, startDate, endDate, noPackageSessions, packageSessionIds, true, List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_MATCH), false, upcomingDays);
        }

        /**
         * The Due figure split by how late it is: each overdue instalment by its own due date, a
         * lapsed renewal by its period end, an unpaid invoice by its due date (UNDATED when it has
         * none). Same live obligations as the Due card, so the buckets add up to it.
         */
        @Query(value = UserPlanRepository.DUE_OBLIGATION_CTES + OVERDUE_ROWS_CTE + """
                SELECT CASE WHEN days_late IS NULL THEN 'UNDATED'
                            WHEN days_late <= 30 THEN 'D0_30'
                            WHEN days_late <= 60 THEN 'D31_60'
                            WHEN days_late <= 90 THEN 'D61_90'
                            ELSE 'D90_PLUS' END AS bucket,
                       SUM(amount) AS amount,
                       COUNT(DISTINCT user_id) AS learners,
                       MAX(days_late) AS oldestDays
                  FROM overdue_rows
                 WHERE amount > 0
                 GROUP BY 1
                """, nativeQuery = true)
        List<DashboardAgeingProjection> overdueAgeing(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("upcomingDays") int upcomingDays);

        /** Without a centre filter: the call every screen made before the filter existed. */
        default List<DashboardAgeingProjection> overdueAgeing(String instituteId, LocalDateTime startDate, LocalDateTime endDate, boolean noPackageSessions, List<String> packageSessionIds, int upcomingDays) {
                return overdueAgeing(instituteId, startDate, endDate, noPackageSessions, packageSessionIds, true, List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_MATCH), false, upcomingDays);
        }

        /**
         * Every figure the dashboard draws about money that came in, in one statement, so the paid
         * rows are collected once instead of once per figure. Each figure follows the rule of the
         * single-figure query it stands in for:
         * <ul>
         *   <li>PERIOD, PREVIOUS, ALL_TIME: {@link #collectedBreakdown} for that window, limited to
         *       the dimensions the dashboard reads. BATCH rows carry the amount only: an invite can
         *       cover dozens of batches, and counting payers across that join is the slowest part of
         *       the old query for numbers no screen shows.</li>
         *   <li>NEW_PAYERS: {@link #countNewPayers}; payments = current, payers = previous.</li>
         *   <li>MONTH, DAY: {@link #collectedByMonth}, {@link #collectedByDay}.</li>
         *   <li>NEW_MONTH: {@link #newPayersByMonth}.</li>
         *   <li>COLLECTED: {@code collected} of the billing summary, all time.</li>
         * </ul>
         * startDate and endDate only bound the rows read; they must cover every window.
         */
        @Query(value = INSTITUTE_PAID_ROWS_CTE + SESSION_WEIGHTS_CTE + """
                , windowed AS (
                  SELECT 'PERIOD' AS figure, r.* FROM paid_rows r
                   WHERE r.paid_at >= :periodFrom AND r.paid_at <= :periodTo
                  UNION ALL
                  SELECT 'PREVIOUS', r.* FROM paid_rows r
                   WHERE r.paid_at >= :previousFrom AND r.paid_at <= :previousTo
                  UNION ALL
                  SELECT 'ALL_TIME', r.* FROM paid_rows r
                   WHERE r.paid_at <= :asOf
                ), firsts AS (
                  SELECT payer_id, MIN(paid_at) AS first_at
                    FROM paid_rows
                   WHERE payer_id IS NOT NULL
                   GROUP BY payer_id
                ), figures AS (
                  SELECT figure, 'TOTAL' AS dimension, CAST(NULL AS varchar) AS bucketKey, SUM(amount) AS amount,
                         COUNT(DISTINCT pay_key) AS payments, COUNT(DISTINCT payer_id) AS payers
                    FROM windowed WHERE figure IN ('PERIOD', 'PREVIOUS') GROUP BY figure
                  UNION ALL
                  SELECT figure, 'SOURCE', source_kind, SUM(amount), COUNT(DISTINCT pay_key), COUNT(DISTINCT payer_id)
                    FROM windowed WHERE figure = 'PERIOD' GROUP BY figure, source_kind
                  UNION ALL
                  SELECT figure, 'METHOD', method, SUM(amount), COUNT(DISTINCT pay_key), COUNT(DISTINCT payer_id)
                    FROM windowed WHERE figure = 'PERIOD' GROUP BY figure, method
                  UNION ALL
                  SELECT figure, 'CENTRE', centre_id, SUM(amount), COUNT(DISTINCT pay_key), COUNT(DISTINCT payer_id)
                    FROM windowed WHERE figure = 'PERIOD' GROUP BY figure, centre_id
                  UNION ALL
                  SELECT w.figure, 'BATCH', sw.package_session_id, SUM(w.amount * COALESCE(sw.w, 1)), NULL, NULL
                    FROM (SELECT figure, enroll_invite_id, SUM(amount) AS amount
                            FROM windowed WHERE figure IN ('PERIOD', 'ALL_TIME')
                           GROUP BY figure, enroll_invite_id) w
                    LEFT JOIN session_weights sw ON sw.enroll_invite_id = w.enroll_invite_id
                   GROUP BY w.figure, sw.package_session_id
                  UNION ALL
                  SELECT 'MONTH', NULL, b.bucket, SUM(b.amount), COUNT(DISTINCT b.pay_key), COUNT(DISTINCT b.payer_id)
                    FROM (SELECT TO_CHAR(paid_at AT TIME ZONE 'UTC' AT TIME ZONE :timeZone, 'YYYY-MM') AS bucket,
                                 amount, pay_key, payer_id
                            FROM paid_rows WHERE paid_at >= :monthsFrom AND paid_at <= :periodTo) b
                   GROUP BY b.bucket
                  UNION ALL
                  SELECT 'DAY', NULL, b.bucket, SUM(b.amount), COUNT(DISTINCT b.pay_key), COUNT(DISTINCT b.payer_id)
                    FROM (SELECT TO_CHAR(paid_at AT TIME ZONE 'UTC' AT TIME ZONE :timeZone, 'YYYY-MM-DD') AS bucket,
                                 amount, pay_key, payer_id
                            FROM paid_rows WHERE paid_at >= :daysFrom AND paid_at <= :periodTo) b
                   GROUP BY b.bucket
                  UNION ALL
                  SELECT 'NEW_MONTH', NULL, b.bucket, 0, 0, COUNT(*)
                    FROM (SELECT TO_CHAR(first_at AT TIME ZONE 'UTC' AT TIME ZONE :timeZone, 'YYYY-MM') AS bucket
                            FROM firsts WHERE first_at >= :monthsFrom AND first_at <= :periodTo) b
                   GROUP BY b.bucket
                  UNION ALL
                  SELECT 'NEW_PAYERS', NULL, NULL, 0,
                         COUNT(*) FILTER (WHERE first_at >= :periodFrom AND first_at <= :periodTo),
                         COUNT(*) FILTER (WHERE first_at >= :previousFrom AND first_at <= :previousTo)
                    FROM firsts WHERE first_at <= :asOf
                  UNION ALL
                  SELECT 'COLLECTED', NULL, NULL, COALESCE(SUM(amount), 0), 0, 0
                    FROM paid_all WHERE paid_at <= :asOf
                )
                SELECT figure, dimension, bucketKey, amount, CAST(NULL AS double precision) AS secondAmount,
                       payments, payers, CAST(NULL AS integer) AS days
                  FROM figures
                 ORDER BY figure, dimension, bucketKey
                """, nativeQuery = true)
        List<DashboardFigureProjection> collectionFigures(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("timeZone") String timeZone,
                        @Param("asOf") LocalDateTime asOf,
                        @Param("periodFrom") LocalDateTime periodFrom,
                        @Param("periodTo") LocalDateTime periodTo,
                        @Param("previousFrom") LocalDateTime previousFrom,
                        @Param("previousTo") LocalDateTime previousTo,
                        @Param("monthsFrom") LocalDateTime monthsFrom,
                        @Param("daysFrom") LocalDateTime daysFrom);

        /**
         * Every figure the dashboard draws about money still owed, in one statement, so the live
         * obligations are worked out once. Rows by figure:
         * <ul>
         *   <li>DUE, UPCOMING, UPCOMING_ALL, OUTSTANDING: amount and payers (learners), as on the
         *       billing summary. CURRENCY: the code in bucketKey.</li>
         *   <li>BATCH: {@link #balancesByBatch}; amount = overdue, secondAmount = still to come.</li>
         *   <li>AGEING: {@link #overdueAgeing}; days = oldest.</li>
         *   <li>FORECAST: {@link UserPlanRepository#getUpcomingByMonth}; bucketKey = yyyy-MM, null
         *       and last for undated dues.</li>
         * </ul>
         */
        @Query(value = UserPlanRepository.DUE_OBLIGATION_CTES + LIVE_ROWS_CTE + SESSION_WEIGHTS_CTE
                        + OVERDUE_ROWS_CTE + UserPlanRepository.UPCOMING_DUES_CTES + """
                , live AS (
                  SELECT * FROM obligations WHERE is_live
                ), totals AS (
                  SELECT COALESCE(SUM(overdue), 0) AS due,
                         COUNT(DISTINCT user_id) FILTER (WHERE overdue > 0) AS due_learners,
                         COALESCE(SUM(upcoming), 0) AS upcoming,
                         COUNT(DISTINCT user_id) FILTER (WHERE upcoming > 0) AS upcoming_learners,
                         COALESCE(SUM(GREATEST(outstanding - overdue, 0)
                                      + CASE WHEN kind = 'SUBSCRIPTION' THEN upcoming ELSE 0 END), 0) AS upcoming_all,
                         COUNT(DISTINCT user_id) FILTER (WHERE outstanding - overdue > 0
                                      OR (kind = 'SUBSCRIPTION' AND upcoming > 0)) AS upcoming_all_learners,
                         COALESCE(SUM(outstanding), 0) AS outstanding,
                         COUNT(DISTINCT user_id) FILTER (WHERE outstanding > 0) AS outstanding_learners
                    FROM live
                ), figures AS (
                  SELECT 'DUE' AS figure, CAST(NULL AS varchar) AS bucketKey, due AS amount,
                         CAST(NULL AS double precision) AS secondAmount, due_learners AS payers,
                         CAST(NULL AS integer) AS days
                    FROM totals
                  UNION ALL
                  SELECT 'UPCOMING', NULL, upcoming, NULL, upcoming_learners, NULL FROM totals
                  UNION ALL
                  SELECT 'UPCOMING_ALL', NULL, upcoming_all, NULL, upcoming_all_learners, NULL FROM totals
                  UNION ALL
                  SELECT 'OUTSTANDING', NULL, outstanding, NULL, outstanding_learners, NULL FROM totals
                  UNION ALL
                  SELECT 'CURRENCY', c.currency, NULL, NULL, NULL, NULL
                    FROM (SELECT currency FROM live WHERE currency IS NOT NULL
                           GROUP BY currency ORDER BY COUNT(*) DESC LIMIT 1) c
                  UNION ALL
                  SELECT 'BATCH', sw.package_session_id,
                         COALESCE(SUM(r.overdue * COALESCE(sw.w, 1)), 0),
                         COALESCE(SUM(r.to_come * COALESCE(sw.w, 1)), 0),
                         COUNT(DISTINCT r.user_id) FILTER (WHERE r.overdue > 0 OR r.to_come > 0), NULL
                    FROM live_rows r
                    LEFT JOIN user_plan lup ON r.is_plan AND lup.id = r.user_plan_id
                    LEFT JOIN session_weights sw ON sw.enroll_invite_id = lup.enroll_invite_id
                   GROUP BY sw.package_session_id
                  UNION ALL
                  SELECT 'AGEING', CASE WHEN days_late IS NULL THEN 'UNDATED'
                                        WHEN days_late <= 30 THEN 'D0_30'
                                        WHEN days_late <= 60 THEN 'D31_60'
                                        WHEN days_late <= 90 THEN 'D61_90'
                                        ELSE 'D90_PLUS' END,
                         SUM(amount), NULL, COUNT(DISTINCT user_id), MAX(days_late)
                    FROM overdue_rows
                   WHERE amount > 0
                   GROUP BY 2
                  UNION ALL
                  SELECT 'FORECAST', TO_CHAR(CAST(d.due_on AS timestamp), 'YYYY-MM'),
                         SUM(d.amount), NULL, COUNT(DISTINCT d.user_id), NULL
                    FROM upcoming_dues d
                   WHERE d.amount > 0
                   GROUP BY 2
                )
                SELECT figure, CAST(NULL AS varchar) AS dimension, bucketKey, amount, secondAmount,
                       CAST(NULL AS bigint) AS payments, payers, days
                  FROM figures
                 ORDER BY figure, bucketKey NULLS LAST
                """, nativeQuery = true)
        List<DashboardFigureProjection> balanceFigures(
                        @Param("instituteId") String instituteId,
                        @Param("startDate") LocalDateTime startDate,
                        @Param("endDate") LocalDateTime endDate,
                        @Param("noPackageSessions") boolean noPackageSessions,
                        @Param("packageSessionIds") List<String> packageSessionIds,
                        @Param("noCentreFilter") boolean noCentreFilter,
                        @Param("centreIds") List<String> centreIds,
                        @Param("centreIncludesNone") boolean centreIncludesNone,
                        @Param("upcomingDays") int upcomingDays);

        /** Display names for the package sessions (batches) on the dashboard. */
        @Query(value = """
                SELECT ps.id AS packageSessionId,
                       ps.package_id AS packageId,
                       p.package_name AS packageName,
                       l.level_name AS levelName,
                       s.session_name AS sessionName
                  FROM package_session ps
                  LEFT JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                 WHERE ps.id IN (:ids)
                """, nativeQuery = true)
        List<DashboardPackageSessionProjection> packageSessionNames(@Param("ids") List<String> ids);
}
