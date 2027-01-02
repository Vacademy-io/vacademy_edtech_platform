package vacademy.io.admin_core_service.features.engagement.report;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads for the Action Center (Stage 7). Every query is scoped to one institute: engagement rows by
 * the institute's engine ids (the engine_id, created_at index), bookings and leads by institute_id.
 */
@Repository
public class EngagementActionCenterDao {

    /** The reply classes that mean interest (EngagementReplyBrain.INTEREST_LABELS), as SQL. */
    static final String INTEREST_SQL =
            "('interested', 'wants_pricing', 'wants_details', 'wants_call', 'wants_demo', 'shared_contact')";

    @PersistenceContext
    private EntityManager em;

    private static Timestamp ts(Instant i) {
        return Timestamp.from(i);
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    /** Counts for the headline over [from, to): keys as named in each SELECT. */
    public Map<String, Long> counts(String instituteId, Collection<String> engines, Instant from, Instant to, Instant now) {
        Map<String, Long> out = new LinkedHashMap<>();
        if (!engines.isEmpty()) {
            Object[] h = (Object[]) em.createNativeQuery("""
                    SELECT count(*),
                           count(*) FILTER (WHERE COALESCE(a.variables_json ->> 'contactedAt', '') = ''
                                              AND COALESCE(a.variables_json ->> 'closed', '') = ''
                                              AND a.created_at < :late),
                           count(*) FILTER (WHERE a.variables_json ->> 'channel' = 'AI_CALL'),
                           count(*) FILTER (WHERE a.variables_json ->> 'channel' = 'WHATSAPP'),
                           count(*) FILTER (WHERE a.variables_json ->> 'channel' = 'EMAIL')
                    FROM engagement_action a
                    WHERE a.engine_id IN (:engines) AND a.created_at >= :from AND a.created_at < :to
                      AND a.kind = 'NO_OP' AND a.variables_json ->> '_handover' = '1'
                    """)
                    .setParameter("engines", engines).setParameter("from", ts(from)).setParameter("to", ts(to))
                    .setParameter("late", ts(now.minusSeconds(2 * 3600)))
                    .getSingleResult();
            out.put("interested", num(h[0]));
            out.put("interestedNotContacted", num(h[1]));
            out.put("interested.AI_CALL", num(h[2]));
            out.put("interested.WHATSAPP", num(h[3]));
            out.put("interested.EMAIL", num(h[4]));

            Object[] r = (Object[]) em.createNativeQuery("""
                    SELECT count(*) FILTER (WHERE a.channel = 'WHATSAPP'),
                           count(*) FILTER (WHERE a.channel = 'EMAIL'),
                           count(*) FILTER (WHERE a.channel = 'WHATSAPP' AND a.variables_json ->> '_label' IN %1$s),
                           count(*) FILTER (WHERE a.channel = 'EMAIL' AND a.variables_json ->> '_label' IN %1$s),
                           count(*) FILTER (WHERE a.variables_json ->> '_label' IN %1$s AND a.status = 'SENT'),
                           count(*) FILTER (WHERE a.variables_json ->> '_label' IN %1$s AND a.status = 'DONE'),
                           count(*) FILTER (WHERE a.variables_json ->> '_label' IN %1$s AND a.status IN ('OPEN', 'ACKED'))
                    FROM engagement_action a
                    WHERE a.engine_id IN (:engines) AND a.created_at >= :from AND a.created_at < :to
                      AND a.kind = 'REPLY'
                      AND COALESCE(a.variables_json ->> '_label', '') <> 'automated'
                      AND a.variables_json ->> '_holding' IS NULL
                    """.formatted(INTEREST_SQL))
                    .setParameter("engines", engines).setParameter("from", ts(from)).setParameter("to", ts(to))
                    .getSingleResult();
            out.put("replies.WHATSAPP", num(r[0]));
            out.put("replies.EMAIL", num(r[1]));
            out.put("positive.WHATSAPP", num(r[2]));
            out.put("positive.EMAIL", num(r[3]));
            out.put("positiveAnsweredByAi", num(r[4]));
            out.put("positiveHandled", num(r[5]));
            out.put("positiveWaiting", num(r[6]));

            Object c = em.createNativeQuery("""
                    SELECT count(DISTINCT q.call_log_id)
                    FROM engagement_action a
                    JOIN ai_call_queue q ON q.source_ref = a.id AND q.source = 'ENGAGEMENT_ENGINE'
                    JOIN ai_call_result r ON r.call_log_id = q.call_log_id
                    WHERE a.engine_id IN (:engines) AND a.created_at >= :dataFrom
                      AND r.created_at >= :from AND r.created_at < :to
                      AND COALESCE(r.caller_word_count, 0) >= 5
                    """)
                    .setParameter("engines", engines).setParameter("from", ts(from)).setParameter("to", ts(to))
                    .setParameter("dataFrom", ts(from.minusSeconds(14L * 86400)))
                    .getSingleResult();
            out.put("replies.AI_CALL", num(c));
        }

        Object[] d = (Object[]) em.createNativeQuery("""
                SELECT count(*) FILTER (WHERE b.created_at >= :from AND b.created_at < :to
                                          AND b.reschedule_of_instance_id IS NULL),
                       count(*) FILTER (WHERE b.scheduled_start_utc >= :from AND b.scheduled_start_utc < :to
                                          AND b.status = 'COMPLETED'),
                       count(*) FILTER (WHERE b.scheduled_start_utc >= :from AND b.scheduled_start_utc < :to
                                          AND b.status = 'NO_SHOW'),
                       count(*) FILTER (WHERE b.scheduled_start_utc >= :from AND b.scheduled_start_utc < :to
                                          AND b.status = 'CANCELLED')
                FROM booking_instance b
                WHERE b.institute_id = :instituteId AND b.audience_response_id IS NOT NULL
                  AND (b.created_at >= :from OR b.scheduled_start_utc >= :from)
                """)
                .setParameter("instituteId", instituteId).setParameter("from", ts(from)).setParameter("to", ts(to))
                .getSingleResult();
        out.put("demosBooked", num(d[0]));
        out.put("demosHeld", num(d[1]));
        out.put("demosNoShow", num(d[2]));
        out.put("demosCancelled", num(d[3]));

        @SuppressWarnings("unchecked")
        List<Object[]> results = em.createNativeQuery("""
                SELECT t.metadata_json ->> 'result', count(*)
                FROM timeline_event t
                JOIN audience_response ar ON ar.id = t.type_id
                JOIN audience au ON au.id = ar.audience_id
                WHERE t.action_type = 'MEETING' AND t.created_at >= :from AND t.created_at < :to
                  AND t.type = 'AUDIENCE_RESPONSE' AND au.institute_id = :instituteId
                  AND t.metadata_json ->> 'via' = 'DEMO_OUTCOME'
                  AND t.metadata_json ->> 'result' IS NOT NULL
                GROUP BY 1
                """)
                .setParameter("instituteId", instituteId).setParameter("from", ts(from)).setParameter("to", ts(to))
                .getResultList();
        for (Object[] row : results) out.put("result." + row[0], num(row[1]));

        Object won = em.createNativeQuery("""
                SELECT count(*) FROM user_lead_profile p
                WHERE p.institute_id = :instituteId AND p.conversion_status = 'CONVERTED'
                  AND p.converted_at >= :from AND p.converted_at < :to
                """)
                .setParameter("instituteId", instituteId).setParameter("from", ts(from)).setParameter("to", ts(to))
                .getSingleResult();
        out.put("won", num(won));
        return out;
    }

    /** Demos whose time passed in the last 30 days with no result recorded: [booking id, start]. */
    @SuppressWarnings("unchecked")
    public List<Object[]> demosWithoutResult(String instituteId, Instant now) {
        return em.createNativeQuery("""
                SELECT b.id, b.audience_response_id, b.invitee_user_id,
                       COALESCE(NULLIF(ar.parent_name, ''), b.invitee_name, 'A lead'), b.host_user_id, b.scheduled_start_utc
                FROM booking_instance b
                LEFT JOIN audience_response ar ON ar.id = b.audience_response_id
                WHERE b.institute_id = :instituteId AND b.audience_response_id IS NOT NULL
                  AND b.status IN ('CONFIRMED', 'PENDING')
                  AND b.scheduled_end_utc <= :now AND b.scheduled_start_utc >= :since
                  AND NOT EXISTS (SELECT 1 FROM timeline_event t
                                   WHERE t.type = 'AUDIENCE_RESPONSE' AND t.type_id = b.audience_response_id
                                     AND t.action_type = 'MEETING'
                                     AND t.metadata_json ->> 'booking_instance_id' = b.id)
                ORDER BY b.scheduled_start_utc
                LIMIT 100
                """)
                .setParameter("instituteId", instituteId).setParameter("now", ts(now))
                .setParameter("since", ts(now.minusSeconds(30L * 86400)))
                .getResultList();
    }

    /** Held demos of the last 60 days whose lead has no open follow-up and no later meeting. */
    @SuppressWarnings("unchecked")
    public List<Object[]> heldWithoutNextStep(String instituteId, Instant now) {
        return em.createNativeQuery("""
                SELECT DISTINCT ON (b.audience_response_id) b.id, b.audience_response_id, b.invitee_user_id,
                       COALESCE(NULLIF(ar.parent_name, ''), b.invitee_name, 'A lead'), b.host_user_id, b.scheduled_start_utc
                FROM booking_instance b
                JOIN audience_response ar ON ar.id = b.audience_response_id
                LEFT JOIN lead_status ls ON ls.id = ar.lead_status_id
                WHERE b.institute_id = :instituteId AND b.status = 'COMPLETED'
                  AND b.scheduled_start_utc >= :since
                  AND ar.audience_status = 'ACTIVE'
                  AND COALESCE(ls.group_key, '') NOT IN ('CONVERTED', 'LOST', 'NOT_INTERESTED')
                  AND NOT EXISTS (SELECT 1 FROM lead_followup f
                                   WHERE f.audience_response_id = b.audience_response_id AND f.is_closed = false)
                  AND NOT EXISTS (SELECT 1 FROM booking_instance later
                                   WHERE later.audience_response_id = b.audience_response_id
                                     AND later.status IN ('CONFIRMED', 'PENDING')
                                     AND later.scheduled_start_utc > b.scheduled_start_utc)
                  AND NOT EXISTS (SELECT 1 FROM timeline_event t
                                   WHERE t.type = 'AUDIENCE_RESPONSE' AND t.type_id = b.audience_response_id
                                     AND t.action_type = 'MEETING'
                                     AND t.metadata_json ->> 'booking_instance_id' = b.id
                                     AND t.metadata_json ->> 'result' = 'NOT_INTERESTED')
                ORDER BY b.audience_response_id, b.scheduled_start_utc DESC
                LIMIT 100
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("since", ts(now.minusSeconds(60L * 86400)))
                .getResultList();
    }

    /**
     * Hand-overs of the last 7 days nobody has contacted within two hours:
     * [action id, engine id, lead row id, counsellor id, channel, handed at].
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> interestedNotContacted(Collection<String> engines, Instant now) {
        if (engines.isEmpty()) return List.of();
        return em.createNativeQuery("""
                SELECT a.id, a.engine_id, a.variables_json ->> 'leadRowId', a.variables_json ->> 'counsellorId',
                       a.variables_json ->> 'channel', a.created_at
                FROM engagement_action a
                WHERE a.engine_id IN (:engines) AND a.created_at >= :since AND a.created_at < :late
                  AND a.kind = 'NO_OP' AND a.variables_json ->> '_handover' = '1'
                  AND COALESCE(a.variables_json ->> 'contactedAt', '') = ''
                  AND COALESCE(a.variables_json ->> 'closed', '') = ''
                ORDER BY a.created_at
                LIMIT 100
                """)
                .setParameter("engines", engines)
                .setParameter("since", ts(now.minusSeconds(7L * 86400)))
                .setParameter("late", ts(now.minusSeconds(2 * 3600)))
                .getResultList();
    }

    /**
     * Replies still waiting for a person, oldest first, of the last 14 days:
     * [action id, engine id, member id, channel, label, created at, rationale].
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> openReplies(Collection<String> engines, Instant now) {
        if (engines.isEmpty()) return List.of();
        return em.createNativeQuery("""
                SELECT a.id, a.engine_id, a.member_id, a.channel, a.variables_json ->> '_label', a.created_at,
                       a.rationale
                FROM engagement_action a
                WHERE a.engine_id IN (:engines) AND a.created_at >= :since
                  AND a.kind = 'REPLY' AND a.status IN ('OPEN', 'ACKED')
                  AND COALESCE(a.variables_json ->> '_info', '') = ''
                  AND a.variables_json ->> '_holding' IS NULL
                ORDER BY a.created_at
                LIMIT 500
                """)
                .setParameter("engines", engines)
                .setParameter("since", ts(now.minusSeconds(14L * 86400)))
                .getResultList();
    }

    /**
     * H5: interested replies, still waiting for a person, that arrived in [from, to): the ones that
     * reach two hours unanswered during this run. Same columns as {@link #openReplies}.
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> interestedRepliesArrived(Collection<String> engines, Instant from, Instant to) {
        if (engines.isEmpty()) return List.of();
        return em.createNativeQuery("""
                SELECT a.id, a.engine_id, a.member_id, a.channel, a.variables_json ->> '_label', a.created_at,
                       a.rationale
                FROM engagement_action a
                WHERE a.engine_id IN (:engines) AND a.created_at >= :from AND a.created_at < :to
                  AND a.kind = 'REPLY' AND a.status IN ('OPEN', 'ACKED')
                  AND a.variables_json ->> '_label' IN %s
                """.formatted(INTEREST_SQL))
                .setParameter("engines", engines).setParameter("from", ts(from)).setParameter("to", ts(to))
                .getResultList();
    }

    /** Positive replies in the period: [action id, member id, channel, label, status, created at]. */
    @SuppressWarnings("unchecked")
    public List<Object[]> positiveReplies(Collection<String> engines, Instant from, Instant to) {
        if (engines.isEmpty()) return List.of();
        return em.createNativeQuery("""
                SELECT a.id, a.member_id, a.channel, a.variables_json ->> '_label', a.status, a.created_at
                FROM engagement_action a
                WHERE a.engine_id IN (:engines) AND a.created_at >= :from AND a.created_at < :to
                  AND a.kind = 'REPLY' AND a.variables_json ->> '_label' IN %s
                ORDER BY a.created_at DESC
                LIMIT 200
                """.formatted(INTEREST_SQL))
                .setParameter("engines", engines).setParameter("from", ts(from)).setParameter("to", ts(to))
                .getResultList();
    }

    /** The lead behind each member: member id to [lead row id, user id, name, counsellor name]. */
    public Map<String, Object[]> leadsOfMembers(Collection<String> memberIds) {
        Map<String, Object[]> out = new LinkedHashMap<>();
        if (memberIds.isEmpty()) return out;
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT m.id, m.audience_response_id, m.user_id, NULLIF(ar.parent_name, ''), ulp.assigned_counselor_name
                FROM engagement_member m
                LEFT JOIN audience_response ar ON ar.id = m.audience_response_id
                LEFT JOIN user_lead_profile ulp ON ulp.user_id = m.user_id AND ulp.institute_id = m.institute_id
                WHERE m.id IN (:ids)
                """)
                .setParameter("ids", memberIds)
                .getResultList();
        for (Object[] r : rows) out.put((String) r[0], new Object[] {r[1], r[2], r[3], r[4]});
        return out;
    }

    /** Lead rows to [user id, name, counsellor name]. */
    public Map<String, Object[]> leadRows(Collection<String> leadRowIds) {
        Map<String, Object[]> out = new LinkedHashMap<>();
        if (leadRowIds.isEmpty()) return out;
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT ar.id, ar.user_id, NULLIF(ar.parent_name, ''), ulp.assigned_counselor_name
                FROM audience_response ar
                JOIN audience au ON au.id = ar.audience_id
                LEFT JOIN user_lead_profile ulp ON ulp.user_id = ar.user_id AND ulp.institute_id = au.institute_id
                WHERE ar.id IN (:ids)
                """)
                .setParameter("ids", leadRowIds)
                .getResultList();
        for (Object[] r : rows) out.put((String) r[0], new Object[] {r[1], r[2], r[3]});
        return out;
    }

    /**
     * Connected AI calls the engines placed in the period, the newest 3000 at most, newest first:
     * [seconds, caller words, diag health, diag faults, disposition, hangup source, summary,
     * recording url, customer name, created at, interest level].
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> engineCalls(Collection<String> engines, Instant from, Instant to) {
        if (engines.isEmpty()) return List.of();
        return em.createNativeQuery("""
                SELECT c.duration_seconds, c.caller_word_count, c.diag_health, c.diag_faults, c.disposition,
                       c.hangup_source, c.ai_summary, c.recording_url, c.customer_name, c.created_at, c.interest_level
                FROM (
                    SELECT DISTINCT ON (r.call_log_id) r.*
                    FROM engagement_action a
                    JOIN ai_call_queue q ON q.source_ref = a.id AND q.source = 'ENGAGEMENT_ENGINE'
                    JOIN ai_call_result r ON r.call_log_id = q.call_log_id
                    WHERE a.engine_id IN (:engines) AND a.created_at >= :dataFrom
                      AND r.created_at >= :from AND r.created_at < :to
                      AND COALESCE(r.duration_seconds, 0) > 0
                    ORDER BY r.call_log_id, r.created_at DESC
                ) c
                ORDER BY c.created_at DESC
                LIMIT 3000
                """)
                .setParameter("engines", engines).setParameter("from", ts(from)).setParameter("to", ts(to))
                .setParameter("dataFrom", ts(from.minusSeconds(14L * 86400)))
                .getResultList();
    }

    /**
     * Per live engine of the institute, what shows it is moving: [engine id, name, status, killed,
     * members due for over an hour, last decision, oldest overdue automatic send, its count,
     * WhatsApp sends in the last day, WhatsApp failures in the last day].
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> enginePulse(String instituteId, Instant now) {
        return em.createNativeQuery("""
                SELECT e.id, e.name, e.status, e.auto_send_killed,
                       (SELECT count(*) FROM engagement_member m
                         WHERE m.engine_id = e.id AND m.status = 'ACTIVE' AND m.next_action_at <= :dueBefore),
                       (SELECT max(m.last_decided_at) FROM engagement_member m WHERE m.engine_id = e.id),
                       (SELECT min(a.scheduled_for) FROM engagement_action a
                         WHERE a.engine_id = e.id AND a.created_at >= :recent
                           AND a.kind = 'SEND' AND a.status = 'OPEN' AND a.scheduled_for <= :overdue),
                       (SELECT count(*) FROM engagement_action a
                         WHERE a.engine_id = e.id AND a.created_at >= :recent
                           AND a.kind = 'SEND' AND a.status = 'OPEN' AND a.scheduled_for <= :overdue),
                       (SELECT count(*) FROM engagement_action a
                         WHERE a.engine_id = e.id AND a.created_at >= :dayAgo AND a.channel = 'WHATSAPP'
                           AND a.status IN ('SENT', 'FAILED')),
                       (SELECT count(*) FROM engagement_action a
                         WHERE a.engine_id = e.id AND a.created_at >= :dayAgo AND a.channel = 'WHATSAPP'
                           AND a.status = 'FAILED')
                FROM engagement_engine e
                WHERE e.institute_id = :instituteId AND e.status = 'ACTIVE'
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("dueBefore", ts(now.minusSeconds(3600)))
                .setParameter("recent", ts(now.minusSeconds(7L * 86400)))
                .setParameter("overdue", ts(now.minusSeconds(6 * 3600)))
                .setParameter("dayAgo", ts(now.minusSeconds(86400)))
                .getResultList();
    }

    /** The oldest engine AI call waiting to be dialled for over two hours: [oldest due, count, last error]. */
    public Object[] stuckCalls(String instituteId, Instant now) {
        return (Object[]) em.createNativeQuery("""
                SELECT min(COALESCE(q.not_before, q.created_at)), count(*), max(q.last_error)
                FROM ai_call_queue q
                WHERE q.institute_id = :instituteId AND q.status = 'QUEUED'
                  AND q.source = 'ENGAGEMENT_ENGINE'
                  AND q.created_at >= :recent
                  AND COALESCE(q.not_before, q.created_at) <= :late
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("recent", ts(now.minusSeconds(7L * 86400)))
                .setParameter("late", ts(now.minusSeconds(2 * 3600)))
                .getSingleResult();
    }

    /**
     * Labelled replies of the period, by class, and how many of them got a holding answer (a person
     * answers later, usually because there was no document to answer with). The holding answer is its
     * own REPLY row with no label, sent to the same member within minutes of the reply.
     */
    @SuppressWarnings("unchecked")
    public Map<String, long[]> asksAndHolding(Collection<String> engines, Instant from, Instant to) {
        Map<String, long[]> out = new LinkedHashMap<>();
        if (engines.isEmpty()) return out;
        List<Object[]> rows = em.createNativeQuery("""
                SELECT a.variables_json ->> '_label', count(*),
                       count(*) FILTER (WHERE EXISTS (
                           SELECT 1 FROM engagement_action h
                            WHERE h.member_id = a.member_id AND h.kind = 'REPLY'
                              AND h.created_at >= a.created_at - CAST('5 minutes' AS interval)
                              AND h.created_at < a.created_at + CAST('30 minutes' AS interval)
                              AND h.variables_json ->> '_holding' IS NOT NULL))
                FROM engagement_action a
                WHERE a.engine_id IN (:engines) AND a.created_at >= :from AND a.created_at < :to
                  AND a.kind = 'REPLY' AND a.variables_json ->> '_label' IS NOT NULL
                GROUP BY 1
                """)
                .setParameter("engines", engines).setParameter("from", ts(from)).setParameter("to", ts(to))
                .getResultList();
        for (Object[] r : rows) out.put((String) r[0], new long[] {num(r[1]), num(r[2])});
        return out;
    }

    /** Live engine ids of the institute (anything not archived or a draft). */
    @SuppressWarnings("unchecked")
    public List<String> engineIds(String instituteId) {
        return em.createNativeQuery("""
                SELECT e.id FROM engagement_engine e
                WHERE e.institute_id = :instituteId AND e.status NOT IN ('ARCHIVED', 'DRAFT')
                """)
                .setParameter("instituteId", instituteId)
                .getResultList();
    }
}
