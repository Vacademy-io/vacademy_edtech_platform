package vacademy.io.admin_core_service.features.fee_control.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.fee_control.service.BusinessDates;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The hand-recorded fee payments of an institute by the day they count on and the centre they
 * are filed under. One query, used by the day preview, the close and the list of days.
 *
 * <p>What it returns: {@code payment_log} rows recorded by hand (vendor MANUAL or OFFLINE)
 * that are PAID, VOIDED or BOUNCED (returned unpaid), whose business date ({@link BusinessDates#SQL}) lies in the range.
 * A centre's rows are those carrying its {@code sub_org_id}. The institute's own rows are the
 * ones with no centre that belong to the institute; {@code payment_log} has no institute
 * column, so a row's institute is that of its plan's invite, else of an invoice it settled,
 * else of a bill it paid, else of the ledger credit booked for it.
 *
 * <p>Both arms are bounded by {@code created_at}: a payment can be dated at most one day after
 * the day its row was written, so nothing that counts on a day was written more than a day
 * before it. A centre's rows are then found through {@code (sub_org_id, created_at)}; the
 * institute's own through {@code (user_id, created_at)} for the learners it has billed,
 * invoiced or enrolled.
 */
@Repository
public class FeeDayQuery {

    /** The institute itself (no centre) in a set of centre ids. */
    public static final String INSTITUTE_ITSELF = "";

    public record Row(String paymentLogId, String userId, String learnerName, BigDecimal amount, String currency,
                      String mode, String subMode, String reference, String recordedByUserId,
                      LocalDateTime recordedAt, LocalDate paymentDate, String status, String paymentGroupId,
                      String specificData, String subOrgId, LocalDate businessDate) {
    }

    private static final String COLUMNS = """
            SELECT pl.id, pl.user_id,
                   (SELECT s.full_name FROM student s WHERE s.user_id = pl.user_id LIMIT 1) AS learner_name,
                   pl.payment_amount, pl.currency, pl.payment_mode, pl.payment_sub_mode, pl.payment_reference,
                   pl.recorded_by_user_id, pl.created_at, pl.date, pl.payment_status, pl.payment_group_id,
                   pl.payment_specific_data, pl.sub_org_id,
            """ + BusinessDates.SQL + " AS business_date\n" + """
              FROM payment_log pl
             WHERE pl.created_at >= :writtenFrom
               AND UPPER(pl.vendor) IN ('MANUAL', 'OFFLINE')
               AND pl.payment_status IN ('PAID', 'VOIDED', 'BOUNCED')
            """ + "   AND " + BusinessDates.SQL + " BETWEEN :fromDay AND :toDay\n";

    private static final String OF_CENTRES = """
               AND pl.sub_org_id IN (:centres)
            """;

    private static final String OF_INSTITUTE_ITSELF = """
               AND pl.sub_org_id IS NULL
               AND pl.user_id IN (SELECT b.user_id FROM student_fee_payment b WHERE b.institute_id = :instituteId
                                  UNION
                                  SELECT inv.user_id FROM invoice inv WHERE inv.institute_id = :instituteId
                                  UNION
                                  SELECT up.user_id
                                    FROM enroll_invite ei
                                    JOIN user_plan up ON up.enroll_invite_id = ei.id
                                   WHERE ei.institute_id = :instituteId)
               AND COALESCE(
                     (SELECT NULLIF(ei.institute_id, '')
                        FROM user_plan up
                        JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                       WHERE up.id = pl.user_plan_id),
                     (SELECT inv.institute_id
                        FROM invoice_payment_log_mapping m
                        JOIN invoice inv ON inv.id = m.invoice_id
                       WHERE m.payment_log_id = pl.id AND NULLIF(inv.institute_id, '') IS NOT NULL
                       LIMIT 1),
                     (SELECT b.institute_id
                        FROM student_fee_allocation_ledger l
                        JOIN student_fee_payment b ON b.id = l.student_fee_payment_id
                       WHERE l.payment_log_id = pl.id AND NULLIF(b.institute_id, '') IS NOT NULL
                       LIMIT 1),
                     (SELECT u.institute_id
                        FROM user_account_ledger u
                       WHERE u.user_id = pl.user_id AND u.reference_id = pl.id
                         AND u.event_type = 'CREDIT_PAYMENT' AND NULLIF(u.institute_id, '') IS NOT NULL
                       LIMIT 1)) = :instituteId
            """;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * @param centres centre ids of this institute, and/or {@link #INSTITUTE_ITSELF}; the caller has
     *                checked that each centre belongs to the institute
     */
    public List<Row> payments(String instituteId, Collection<String> centres, LocalDate fromDay, LocalDate toDay,
            ZoneId zone) {
        Set<String> centreIds = new LinkedHashSet<>();
        boolean instituteItself = false;
        for (String centre : centres) {
            if (centre == null || centre.isBlank()) {
                instituteItself = true;
            } else {
                centreIds.add(centre);
            }
        }
        List<Row> out = new ArrayList<>();
        if (!centreIds.isEmpty()) {
            out.addAll(run(sql(false), instituteId, centreIds, fromDay, toDay, zone));
        }
        if (instituteItself) {
            out.addAll(run(sql(true), instituteId, null, fromDay, toDay, zone));
        }
        return out;
    }

    /** The statement for a set of centres, or for the institute's own rows. */
    public static String sql(boolean instituteItself) {
        return COLUMNS + (instituteItself ? OF_INSTITUTE_ITSELF : OF_CENTRES) + " ORDER BY pl.created_at, pl.id";
    }

    private List<Row> run(String sql, String instituteId, Set<String> centreIds, LocalDate fromDay, LocalDate toDay,
            ZoneId zone) {
        Query query = entityManager.createNativeQuery(sql)
                .setParameter("writtenFrom", BusinessDates.startOfDayUtc(fromDay, zone).minusDays(2))
                .setParameter("fromDay", fromDay)
                .setParameter("toDay", toDay)
                .setParameter("timeZone", zone.getId());
        if (centreIds != null) {
            query.setParameter("centres", centreIds);
        } else {
            query.setParameter("instituteId", instituteId);
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = query.getResultList();
        List<Row> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new Row(str(r[0]), str(r[1]), str(r[2]), decimal(r[3]), str(r[4]), str(r[5]), str(r[6]),
                    str(r[7]), str(r[8]), dateTime(r[9]), date(r[10]), str(r[11]), str(r[12]), str(r[13]),
                    str(r[14]), date(r[15])));
        }
        return out;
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

    private static LocalDate date(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate d) {
            return d;
        }
        if (value instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return LocalDate.parse(value.toString().substring(0, 10));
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
        return LocalDateTime.parse(value.toString().replace(' ', 'T'));
    }
}
