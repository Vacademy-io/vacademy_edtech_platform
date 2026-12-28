package vacademy.io.admin_core_service.features.engagement.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * B5 reads (and the one write) for coordinating with the rest of the CRM: AI calls placed to a
 * lead, follow-ups due today, and the per-lead "do not automate" flag. Batch queries, one per
 * cohort, keyed by lead row.
 */
@Repository
public class EngagementCoordinationDao {

    @PersistenceContext
    private EntityManager em;

    /**
     * Outbound AI-agent calls per lead row since :since, from whichever system placed them. S10: only calls
     * that reached the person or truly went unanswered count. A dial the provider rejected or we cancelled
     * (FAILED, CANCELLED), or a call that broke on our side (RED with a fault of ours, the rule of
     * AiCallOutcomeProcessor.isUntrustworthyCall), says nothing about the
     * lead and must not use up their weekly calls.
     */
    public Map<String, Long> aiCallCounts(String instituteId, Collection<String> leadRowIds, Instant since) {
        Map<String, Long> out = new HashMap<>();
        if (leadRowIds == null || leadRowIds.isEmpty()) return out;
        List<?> rows = em.createNativeQuery("""
                SELECT l.response_id, count(*)
                FROM telephony_call_log l
                WHERE l.institute_id = :instituteId
                  AND l.response_id IN (:ids)
                  AND l.provider_type IN (:aiProviders)
                  AND UPPER(COALESCE(l.direction, '')) <> 'INBOUND'
                  AND UPPER(COALESCE(l.status, '')) NOT IN ('FAILED', 'CANCELLED')
                  AND NOT EXISTS (SELECT 1 FROM ai_call_result r
                                   WHERE r.call_log_id = l.id AND r.diag_health = 'RED'
                                     AND UPPER(COALESCE(r.diag_faults, '')) ~ '(BOT_SILENT|TTS_WEDGE|HANDBACK_LOOP|REPLY_LOOP|CALLER_IGNORED)')
                  AND COALESCE(l.start_time, l.created_at) >= :since
                GROUP BY l.response_id
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("ids", leadRowIds)
                .setParameter("aiProviders", EngagementCrmReadDao.AI_CALL_PROVIDERS)
                .setParameter("since", since)
                .getResultList();
        for (Object row : rows) {
            Object[] r = (Object[]) row;
            out.put((String) r[0], ((Number) r[1]).longValue());
        }
        return out;
    }

    /** Lead rows with an open follow-up due in [from, to): the counsellor has it in hand today (F-1). */
    public Set<String> leadsWithFollowupDue(String instituteId, Collection<String> leadRowIds, Instant from, Instant to) {
        Set<String> out = new HashSet<>();
        if (leadRowIds == null || leadRowIds.isEmpty()) return out;
        List<?> rows = em.createNativeQuery("""
                SELECT DISTINCT f.audience_response_id
                FROM lead_followup f
                WHERE f.institute_id = :instituteId
                  AND f.audience_response_id IN (:ids)
                  AND NOT (COALESCE(f.is_closed, false) OR f.status = 'COMPLETED')
                  AND f.schedule_time >= :fromTime AND f.schedule_time < :toTime
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("ids", leadRowIds)
                .setParameter("fromTime", from)
                .setParameter("toTime", to)
                .getResultList();
        for (Object r : rows) out.add(r.toString());
        return out;
    }

    /** Lead rows a counsellor marked "do not automate". */
    public Set<String> doNotAutomate(String instituteId, Collection<String> leadRowIds) {
        Set<String> out = new HashSet<>();
        if (leadRowIds == null || leadRowIds.isEmpty()) return out;
        List<?> rows = em.createNativeQuery("""
                SELECT audience_response_id FROM engagement_lead_flag
                WHERE institute_id = :instituteId AND audience_response_id IN (:ids) AND do_not_automate
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("ids", leadRowIds)
                .getResultList();
        for (Object r : rows) out.add(r.toString());
        return out;
    }

    /** Open (not closed, not completed) follow-ups on a lead row: F-4, never a second one. */
    public long openFollowups(String instituteId, String leadRowId) {
        Object n = em.createNativeQuery("""
                SELECT count(*) FROM lead_followup f
                WHERE f.institute_id = :instituteId AND f.audience_response_id = :leadRowId
                  AND NOT (COALESCE(f.is_closed, false) OR f.status = 'COMPLETED')
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("leadRowId", leadRowId)
                .getSingleResult();
        return n instanceof Number num ? num.longValue() : 0;
    }

    /**
     * A call to this lead ended as wrong number or do-not-disturb (C-2, C-3): no more AI calls.
     * The disposition is what the counsellor recorded on the call log, or what the AI agent reported
     * for its own call. The agent's outcome lives on ai_call_result and never reaches
     * disposition_key, so reading only the call log let the engine call again a number the agent
     * itself had heard was wrong. A call broken on our side (health RED) is not believed, as in
     * AiCallOutcomeProcessor: it must not close a lead for good.
     */
    public boolean doNotCall(String instituteId, String leadRowId) {
        return doNotCall(instituteId, leadRowId, null);
    }

    /**
     * As {@link #doNotCall(String, String)}, but a wrong number blocks only the number that was wrong
     * (P3, 2026-12-24): a Lead Agent lead whose desk line was wrong moves on to the owner's mobile
     * (EngagementContactRotation), which must not be blocked by the old number's outcome.
     * Do-not-disturb still blocks the lead whatever number it has. A null phone checks the whole lead.
     */
    public boolean doNotCall(String instituteId, String leadRowId, String phone) {
        String phone10 = last10(phone);
        Object n = em.createNativeQuery("""
                SELECT count(*) FROM telephony_call_log l
                LEFT JOIN ai_call_result r ON r.call_log_id = l.id
                WHERE l.institute_id = :instituteId AND l.response_id = :leadRowId
                  AND (l.disposition_key = 'DND'
                       OR (r.diag_health IS DISTINCT FROM 'RED'
                           AND UPPER(REGEXP_REPLACE(COALESCE(r.disposition, ''), '[^A-Za-z]', '', 'g'))
                               IN ('DND', 'DONOTCALL', 'DONOTDISTURB'))
                       OR ((l.disposition_key = 'WRONG_NUMBER'
                            OR (r.diag_health IS DISTINCT FROM 'RED'
                                AND UPPER(REGEXP_REPLACE(COALESCE(r.disposition, ''), '[^A-Za-z]', '', 'g'))
                                    = 'WRONGNUMBER'))
                           AND (CAST(:phone10 AS text) = ''
                                OR RIGHT(REGEXP_REPLACE(COALESCE(l.to_number, ''), '[^0-9]', '', 'g'), 10)
                                   = CAST(:phone10 AS text))))
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("leadRowId", leadRowId)
                .setParameter("phone10", phone10 == null ? "" : phone10)
                .getSingleResult();
        return n instanceof Number num && num.longValue() > 0;
    }

    private static String last10(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("[^0-9]", "");
        if (d.isEmpty()) return null;
        return d.length() <= 10 ? d : d.substring(d.length() - 10);
    }

    /**
     * What a recorded phone menu says ("press one for sales", "हिंदी के लिए दो दबाएं", "invalid option").
     * Measured on 2026-11-11 over two weeks of engine calls: 85 transcripts matched and all 85 were menus.
     * Voicemail is deliberately not here: a person's phone that went to voicemail is worth another try.
     */
    static final String PHONE_MENU_PATTERN =
            "(press (one|two|three|four|1|2|3|4|zero|0|star|hash)|दबा|dabaiye|dabayein|dabaen"
                    + "|invalid option|not selected any option)";

    /**
     * The lead's most recent AI call with a transcript reached a recorded key-press menu, not a person.
     * An AI agent cannot get past a switchboard, so calling the same number again only repeats it (and
     * the menu's own words were being counted as the caller talking). A later call that a person
     * answers clears this, because only the latest call is read.
     */
    public boolean reachedPhoneMenu(String instituteId, String leadRowId) {
        List<?> rows = em.createNativeQuery("""
                SELECT r.transcript ~* :pattern
                FROM ai_call_result r
                JOIN telephony_call_log l ON l.id = r.call_log_id
                WHERE l.institute_id = :instituteId AND l.response_id = :leadRowId
                  AND r.transcript IS NOT NULL AND r.transcript <> ''
                ORDER BY r.created_at DESC
                LIMIT 1
                """)
                .setParameter("pattern", PHONE_MENU_PATTERN)
                .setParameter("instituteId", instituteId)
                .setParameter("leadRowId", leadRowId)
                .getResultList();
        return !rows.isEmpty() && Boolean.TRUE.equals(rows.get(0));
    }

    /**
     * The lead's counsellor: on the lead profile, else the one linked to the lead's enquiry (the
     * CRM dashboard's rule). Null when nobody owns the lead.
     */
    public String leadOwnerUserId(String instituteId, String leadRowId) {
        List<?> rows = em.createNativeQuery("""
                SELECT COALESCE(ulp.assigned_counselor_id, lu.user_id)
                FROM audience_response ar
                JOIN audience a ON a.id = ar.audience_id AND a.institute_id = :instituteId
                LEFT JOIN user_lead_profile ulp ON ulp.user_id = ar.user_id AND ulp.institute_id = :instituteId
                LEFT JOIN LATERAL (
                    SELECT lu.user_id FROM linked_users lu
                    WHERE lu.source = 'ENQUIRY' AND lu.source_id = ar.enquiry_id
                    ORDER BY lu.created_at DESC
                    LIMIT 1
                ) lu ON true
                WHERE ar.id = :leadRowId
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("leadRowId", leadRowId)
                .getResultList();
        return rows.isEmpty() || rows.get(0) == null ? null : rows.get(0).toString();
    }

    /** True when the lead row belongs to a list of this institute (the flag endpoint's scope check). */
    public boolean leadInInstitute(String instituteId, String leadRowId) {
        Object n = em.createNativeQuery("""
                SELECT count(*) FROM audience_response ar
                JOIN audience a ON a.id = ar.audience_id
                WHERE ar.id = :leadRowId AND a.institute_id = :instituteId
                """)
                .setParameter("leadRowId", leadRowId)
                .setParameter("instituteId", instituteId)
                .getSingleResult();
        return n instanceof Number num && num.longValue() > 0;
    }

    @Transactional
    public void setDoNotAutomate(String instituteId, String leadRowId, boolean value, String setBy, Instant now) {
        em.createNativeQuery("""
                INSERT INTO engagement_lead_flag (institute_id, audience_response_id, do_not_automate, set_by, set_at)
                VALUES (:instituteId, :leadRowId, :value, CAST(:setBy AS varchar), :now)
                ON CONFLICT (institute_id, audience_response_id)
                DO UPDATE SET do_not_automate = EXCLUDED.do_not_automate, set_by = EXCLUDED.set_by,
                              set_at = EXCLUDED.set_at
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("leadRowId", leadRowId)
                .setParameter("value", value)
                .setParameter("setBy", setBy)
                .setParameter("now", now)
                .executeUpdate();
    }
}
