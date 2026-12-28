package vacademy.io.admin_core_service.features.engagement.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * E6: a person who writes "call me on 98765 43210" or "mail me at x@y.com" gave us a contact. It is saved
 * on their lead: into the lead's phone or email when that is empty, and always as a timeline entry, so the
 * counsellor sees the number they asked to be called on even when the lead already had another one. A
 * number on file is never overwritten: the person may have written someone else's.
 */
@Service
@Slf4j
public class EngagementLeadContactCapture {

    /**
     * A mobile written as one: ten digits in a row (with +91, 0091 or 0 in front, or not), or +91 followed by
     * the number in groups. Groups without +91 count only after a word such as "number" or "call" (see
     * CUED_PHONE): "budget 60000-90000" is two amounts, not a phone.
     */
    static final Pattern PHONE = Pattern.compile(
            "(?<![0-9+])(?:(?:\\+|00)91[\\s-]?|0)?([6-9][0-9]{9})(?![0-9])"
            + "|(?<![0-9])(?:\\+|00)91[\\s-]?([6-9][0-9](?:[\\s-]?[0-9]){8})(?![0-9])");

    /** A mobile in groups right after a cue word: "my number 98765 43210", "call me on 98765-43210". */
    static final Pattern CUED_PHONE = Pattern.compile(
            "(?i)(?:number|\\bno\\b\\.?|mobile|phone|call|whatsapp|contact|cell|reach|नंबर)\\D{0,15}?"
            + "(?<![0-9])(?:0)?([6-9][0-9](?:[\\s-]?[0-9]){8})(?![0-9])");

    /** An international number written with + (not +91): "+44 7700 900123". */
    static final Pattern INTERNATIONAL = Pattern.compile("(?<![0-9])(\\+(?!91)[1-9][0-9](?:[\\s-]?[0-9]){7,12})(?![0-9])");

    static final Pattern EMAIL = Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");

    @PersistenceContext
    private EntityManager em;

    @Autowired(required = false)
    private TimelineEventService timelineEventService;

    /** The save commits on its own, so a timeline failure cannot undo it; optional for plain tests. */
    @Autowired(required = false)
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    /** The contacts in a message, normalised: a phone as digits (10 for India, with + otherwise), an email lowercased. */
    public record Found(String phone, String email) {
        public boolean isEmpty() { return phone == null && email == null; }
    }

    static Found find(String text) {
        if (text == null || text.isBlank()) return new Found(null, null);
        String phone = null;
        Matcher p = PHONE.matcher(text);
        Matcher cued = CUED_PHONE.matcher(text);
        Matcher intl = INTERNATIONAL.matcher(text);
        if (p.find()) {
            phone = (p.group(1) != null ? p.group(1) : p.group(2)).replaceAll("[^0-9]", "");
        } else if (cued.find()) {
            phone = cued.group(1).replaceAll("[^0-9]", "");
        } else if (intl.find()) {
            phone = "+" + intl.group(1).replaceAll("[^0-9]", "");
        }
        Matcher e = EMAIL.matcher(text);
        String email = e.find() ? e.group().toLowerCase(Locale.ROOT) : null;
        return new Found(phone, email);
    }

    /**
     * Save what the message gives us on the lead row. Returns what was found (empty when nothing).
     */
    public Found capture(String instituteId, String audienceResponseId, String userId, String text, String channel) {
        Found found = find(text);
        if (found.isEmpty() || audienceResponseId == null) return found;
        Integer saved = transactionManager == null ? fill(audienceResponseId, found)
                : new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                        .execute(status -> fill(audienceResponseId, found));
        int filled = saved != null ? saved : 0;
        if (timelineEventService != null) {
            try {
                String what = found.phone() != null && found.email() != null ? found.phone() + " and " + found.email()
                        : found.phone() != null ? found.phone() : found.email();
                timelineEventService.logEvent("AUDIENCE_RESPONSE", audienceResponseId, "CONTACT_SHARED",
                        "ENGAGEMENT_ENGINE", "engagement-engine", "Engagement Engine",
                        "Shared a contact in a " + channel.toLowerCase(Locale.ROOT) + " reply",
                        "They wrote " + what + (filled > 0 ? "; saved on the lead." : "; the lead keeps its own."),
                        Map.of("phone", found.phone() != null ? found.phone() : "",
                                "email", found.email() != null ? found.email() : "", "channel", channel),
                        userId);
            } catch (Exception e) {
                log.warn("Contact-shared timeline entry not written for lead {}: {}", audienceResponseId, e.getMessage());
            }
        }
        return found;
    }

    /** Fill the lead's empty phone and email with what they wrote; the number of rows changed. */
    private int fill(String audienceResponseId, Found found) {
        return em.createNativeQuery("""
                UPDATE audience_response
                   SET parent_mobile = CASE WHEN COALESCE(TRIM(parent_mobile), '') = '' AND CAST(:phone AS text) IS NOT NULL
                                            THEN CAST(:phone AS text) ELSE parent_mobile END,
                       parent_email = CASE WHEN COALESCE(TRIM(parent_email), '') = '' AND CAST(:email AS text) IS NOT NULL
                                           THEN CAST(:email AS text) ELSE parent_email END
                 WHERE id = :id
                   AND ((COALESCE(TRIM(parent_mobile), '') = '' AND CAST(:phone AS text) IS NOT NULL)
                     OR (COALESCE(TRIM(parent_email), '') = '' AND CAST(:email AS text) IS NOT NULL))
                """)
                .setParameter("phone", found.phone())
                .setParameter("email", found.email())
                .setParameter("id", audienceResponseId)
                .executeUpdate();
    }
}
