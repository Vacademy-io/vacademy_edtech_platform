package vacademy.io.admin_core_service.features.engagement.report;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads for the Held back view. Engine holds come from engagement_member (memory_json _hold, written by the
 * decision step) for the institute's engines; held and skipped calls from ai_call_queue (source
 * ENGAGEMENT_ENGINE), whose source_ref is the engine action. All scoped to one institute.
 */
@Repository
public class EngagementHeldBackDao {

    /**
     * Unreachable here, reached elsewhere: a lead this email-only engine cannot reach (no usable address) whom
     * another live engine of the same institute is working. Shown as covered, not as lost.
     */
    public static final String COVERED = "COVERED";

    /** The name of another live engine working the same person (same user), not itself unreachable. */
    private static final String COVERED_BY = """
            SELECT oe.name FROM engagement_member o
              JOIN engagement_engine oe ON oe.id = o.engine_id
             WHERE o.user_id = m.user_id AND o.id <> m.id AND o.status = 'ACTIVE'
               AND oe.status = 'ACTIVE' AND oe.institute_id = e.institute_id
               AND COALESCE(o.memory_json -> '_hold' ->> 'reason', '') <> 'NO_CHANNEL'
             ORDER BY oe.name LIMIT 1
            """;

    @PersistenceContext
    private EntityManager em;

    private static Timestamp ts(Instant i) {
        return Timestamp.from(i);
    }

    private static Instant instant(Object o) {
        if (o == null) return null;
        if (o instanceof Timestamp t) return t.toInstant();
        if (o instanceof Instant i) return i;
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        if (o instanceof java.time.LocalDateTime l) return l.atZone(java.time.ZoneOffset.UTC).toInstant();
        try {
            return Instant.parse(o.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static String contact(Object phone, Object email) {
        String p = str(phone);
        return p != null && !p.isBlank() ? p : str(email);
    }

    /** Members held by an engine now, per reason. */
    public Map<String, Long> heldCounts(Collection<String> engines, Instant now) {
        Map<String, Long> out = new LinkedHashMap<>();
        if (engines.isEmpty()) return out;
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT CASE WHEN m.memory_json -> '_hold' ->> 'reason' = 'NO_CHANNEL' AND ({COVERED_BY}) IS NOT NULL
                            THEN 'COVERED' ELSE m.memory_json -> '_hold' ->> 'reason' END, count(*)
                  FROM engagement_member m
                  JOIN engagement_engine e ON e.id = m.engine_id
                 WHERE m.engine_id IN (:engines) AND m.status = 'ACTIVE'
                   AND m.memory_json -> '_hold' IS NOT NULL AND m.next_action_at > :now
                 GROUP BY 1
                """.replace("{COVERED_BY}", COVERED_BY)).setParameter("engines", engines).setParameter("now", ts(now)).getResultList();
        for (Object[] r : rows) out.put(str(r[0]), ((Number) r[1]).longValue());
        return out;
    }

    /** Members held by an engine now, soonest next look first. */
    public List<EngagementHeldBack.Row> held(Collection<String> engines, String reason, Instant now, int limit) {
        if (engines.isEmpty()) return List.of();
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT * FROM (
                SELECT m.engine_id, e.name, m.audience_response_id, COALESCE(ar.user_id, m.user_id),
                       ar.parent_name, ar.parent_mobile, ar.parent_email,
                       m.memory_json -> '_hold' ->> 'reason' AS reason, m.memory_json -> '_hold' ->> 'detail',
                       m.next_action_at, m.memory_json -> '_hold' ->> 'at',
                       CASE WHEN m.memory_json -> '_hold' ->> 'reason' = 'NO_CHANNEL'
                            THEN ({COVERED_BY}) END AS covered_by
                  FROM engagement_member m
                  JOIN engagement_engine e ON e.id = m.engine_id
                  LEFT JOIN audience_response ar ON ar.id = m.audience_response_id
                 WHERE m.engine_id IN (:engines) AND m.status = 'ACTIVE'
                   AND m.memory_json -> '_hold' IS NOT NULL AND m.next_action_at > :now
                ) h
                 WHERE CAST(:reason AS text) IS NULL
                    OR (CASE WHEN h.covered_by IS NOT NULL THEN 'COVERED' ELSE h.reason END) = CAST(:reason AS text)
                 ORDER BY h.next_action_at
                 LIMIT :limit
                """.replace("{COVERED_BY}", COVERED_BY)).setParameter("engines", engines).setParameter("now", ts(now))
                .setParameter("reason", reason).setParameter("limit", limit).getResultList();
        List<EngagementHeldBack.Row> out = new ArrayList<>();
        for (Object[] r : rows) {
            String coveredBy = str(r[11]);
            String rowReason = coveredBy != null ? COVERED : str(r[7]);
            String detail = coveredBy != null
                    ? "This engine only sends email and has no usable address for them, but the engine \"" + coveredBy
                      + "\" is reaching them, so nothing is lost."
                    : str(r[8]);
            out.add(new EngagementHeldBack.Row("HELD", rowReason, detail, str(r[0]), str(r[1]), str(r[2]), str(r[3]),
                    str(r[4]), contact(r[5], r[6]), instant(r[9]), instant(r[10])));
        }
        return out;
    }

    /**
     * Engine AI calls the call queue holds (waiting=true: queued for later, with why) or dropped since
     * :since (waiting=false: cancelled, failed or expired). A dropped call's next look is the member's.
     */
    public List<EngagementHeldBack.Row> calls(String instituteId, Collection<String> engines, boolean waiting,
                                              Instant now, Instant since, int limit) {
        if (engines.isEmpty()) return List.of();
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT a.engine_id, e.name, q.response_id, q.user_id, COALESCE(NULLIF(ar.parent_name, ''), q.customer_name),
                       q.phone_number, ar.parent_email, COALESCE(NULLIF(q.status_reason, ''), q.last_error),
                       CASE WHEN :waiting THEN q.not_before
                            ELSE (SELECT m.next_action_at FROM engagement_member m
                                   WHERE m.engine_id = a.engine_id AND m.audience_response_id = q.response_id
                                     AND m.status = 'ACTIVE' LIMIT 1) END,
                       CASE WHEN :waiting THEN q.created_at ELSE q.updated_at END,
                       q.status
                  FROM ai_call_queue q
                  JOIN engagement_action a ON a.id = q.source_ref
                  JOIN engagement_engine e ON e.id = a.engine_id
                  LEFT JOIN audience_response ar ON ar.id = q.response_id
                 WHERE q.institute_id = :instituteId AND q.source = 'ENGAGEMENT_ENGINE'
                   AND a.engine_id IN (:engines)
                   AND ((:waiting AND q.status = 'QUEUED' AND q.not_before > :now)
                        OR (NOT :waiting AND q.status IN ('CANCELLED', 'FAILED', 'EXPIRED') AND q.updated_at >= :since))
                 ORDER BY 10 DESC
                 LIMIT :limit
                """).setParameter("instituteId", instituteId).setParameter("engines", engines)
                .setParameter("waiting", waiting).setParameter("now", ts(now)).setParameter("since", ts(since))
                .setParameter("limit", limit).getResultList();
        List<EngagementHeldBack.Row> out = new ArrayList<>();
        for (Object[] r : rows) {
            String why = str(r[7]);
            if (!waiting && (why == null || why.isBlank())) why = "The call was " + str(r[10]).toLowerCase() + ".";
            if (waiting && (why == null || why.isBlank())) why = "Waiting for its time.";
            out.add(new EngagementHeldBack.Row(waiting ? "CALL_WAITING" : "CALL_SKIPPED",
                    waiting ? "CALL_WAITING" : "CALL_SKIPPED", why, str(r[0]), str(r[1]), str(r[2]), str(r[3]),
                    str(r[4]), contact(r[5], r[6]), instant(r[8]), instant(r[9])));
        }
        return out;
    }
}
