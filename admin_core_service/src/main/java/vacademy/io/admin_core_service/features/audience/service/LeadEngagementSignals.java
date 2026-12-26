package vacademy.io.admin_core_service.features.audience.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * P12: what the lead did, for the engagement factor of the lead score. Until 2026-12-26 that factor
 * counted every timeline event of the lead, our own included: the engine's messages, a counsellor's
 * notes and status changes, even the score updates. A lead we messaged a lot looked hot.
 *
 * <p>Counted now, only things the person did:
 * <ul>
 *   <li>came back: enquired again, filled a form again, a duplicate merged in (RE_ENQUIRY, REATTEMPT,
 *       DUPLICATE_MERGED);</li>
 *   <li>paid (PAYMENT_RECEIVED);</li>
 *   <li>wrote to the institute on WhatsApp or email (engagement REPLY rows of their lead row);</li>
 *   <li>talked on an AI call for a minute or more (ai_call_result on their phone).</li>
 * </ul>
 * CALLBACK_REQUESTED is left out: the callback watch also writes it when the callback did not connect,
 * and the call where they asked is already counted (a minute or more).
 */
@Component
public class LeadEngagementSignals {

    /** Timeline actions that only the lead can cause. */
    public static final Set<String> LEAD_ACTIONS = Set.of(
            "RE_ENQUIRY", "REATTEMPT", "DUPLICATE_MERGED", "PAYMENT_RECEIVED");

    /** An AI call this long or longer is a conversation, not a pick-up and hang-up. */
    static final int TALK_SECONDS = 60;

    @PersistenceContext
    private EntityManager em;

    /** How many things the lead did. Never fails the score: an unreadable source counts as nothing. */
    public long count(String instituteId, String audienceResponseId, String enquiryId, String userId,
                      String parentMobile) {
        long n = 0;
        n += scalar("""
                SELECT count(*) FROM timeline_event
                 WHERE type = 'AUDIENCE_RESPONSE' AND type_id = :rid AND action_type IN (:acts)
                """, q -> q.setParameter("rid", audienceResponseId).setParameter("acts", LEAD_ACTIONS));
        if (enquiryId != null && !enquiryId.isBlank()) {
            n += scalar("""
                    SELECT count(*) FROM timeline_event
                     WHERE type = 'ENQUIRY' AND type_id = :eid AND action_type IN (:acts)
                    """, q -> q.setParameter("eid", enquiryId).setParameter("acts", LEAD_ACTIONS));
        }
        if (userId != null && !userId.isBlank()) {
            // Events kept on the person (other entity types); the lead row ones are counted above.
            n += scalar("""
                    SELECT count(*) FROM timeline_event
                     WHERE student_user_id = :uid AND action_type IN (:acts)
                       AND type NOT IN ('AUDIENCE_RESPONSE', 'ENQUIRY')
                    """, q -> q.setParameter("uid", userId).setParameter("acts", LEAD_ACTIONS));
        }
        if (instituteId != null) {
            // On idx_em_subject_lead (institute_id, audience_response_id).
            n += scalar("""
                    SELECT count(*) FROM engagement_action a
                      JOIN engagement_member m ON m.id = a.member_id
                     WHERE m.institute_id = :inst AND m.audience_response_id = :rid AND a.kind = 'REPLY'
                    """, q -> q.setParameter("inst", instituteId).setParameter("rid", audienceResponseId));
        }
        List<String> phones = phoneForms(parentMobile);
        if (instituteId != null && !phones.isEmpty()) {
            n += scalar("""
                    SELECT count(*) FROM ai_call_result
                     WHERE phone_number IN (:phones) AND institute_id = :inst AND duration_seconds >= :secs
                    """, q -> q.setParameter("phones", phones).setParameter("inst", instituteId)
                    .setParameter("secs", TALK_SECONDS));
        }
        return n;
    }

    /** The ways ai_call_result stores a number (on idx_acr_phone): 10 digits, with 91, +91 or a 0. */
    static List<String> phoneForms(String mobile) {
        String digits = mobile == null ? "" : mobile.replaceAll("[^0-9]", "");
        if (digits.length() < 10) return List.of();
        String p10 = digits.substring(digits.length() - 10);
        List<String> out = new ArrayList<>(List.of(p10, "91" + p10, "+91" + p10, "0" + p10));
        if (!out.contains(digits)) out.add(digits);
        String plus = "+" + digits;
        if (!out.contains(plus)) out.add(plus);
        return out;
    }

    private long scalar(String sql, java.util.function.UnaryOperator<jakarta.persistence.Query> bind) {
        try {
            Object v = bind.apply(em.createNativeQuery(sql)).getSingleResult();
            return v instanceof Number num ? num.longValue() : 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
