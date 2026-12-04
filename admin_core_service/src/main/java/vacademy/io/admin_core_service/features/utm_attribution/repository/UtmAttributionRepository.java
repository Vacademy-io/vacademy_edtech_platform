package vacademy.io.admin_core_service.features.utm_attribution.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.utm_attribution.entity.UtmAttribution;

import java.sql.Timestamp;
import java.util.List;

@Repository
public interface UtmAttributionRepository extends JpaRepository<UtmAttribution, String> {

    /**
     * Latest UTM row per lead for a page of leads, so the leads table can show where a
     * lead was tagged from without a query per row. One statement, three branches,
     * each keeping only the most recent row per key (DISTINCT ON):
     *
     * <ol>
     *   <li>match_kind 1 - rows already claimed by one of the page user ids;</li>
     *   <li>match_kind 2 - rows with NO user_id, keyed by lowercased email;</li>
     *   <li>match_kind 3 - rows with NO user_id, keyed by the last 10 digits of the mobile.</li>
     * </ol>
     *
     * The contact branches exist for the same reason as in {@link #findForLearner}: the
     * audience form, live session and catalogue capture surfaces never learn a user id
     * at submit time, so keying on user_id alone left the leads table UTM columns empty
     * for exactly those leads. Same rules as there, too: contact matching applies ONLY
     * to unclaimed rows (siblings share one parent mobile), and LOWER() is applied to
     * the column only - callers pass already-lowercased emails.
     *
     * Mobiles are compared on their last 10 digits only: the capture form stores what the
     * visitor typed (plus 91 then the number) while auth often keeps 91 then the number, or
     * the bare 10 digits, so an exact comparison missed the very lead it was meant to find.
     *
     * Every list must be non-empty (an empty IN list is invalid SQL). Callers with no
     * emails or mobiles pass a sentinel that can never match - see
     * UtmAttributionService.latestForLeads. The caller decides which row wins per lead.
     *
     * Columns - match_kind, match_key, utm_source, utm_campaign, utm_content, created_at.
     */
    @Query(value = """
                (SELECT DISTINCT ON (u.user_id)
                        1 AS match_kind, u.user_id AS match_key,
                        u.utm_source, u.utm_campaign, u.utm_content, u.created_at
                   FROM utm_attribution u
                  WHERE u.institute_id = :instituteId
                    AND u.user_id IN (:userIds)
                  ORDER BY u.user_id, u.created_at DESC NULLS LAST)
                UNION ALL
                (SELECT DISTINCT ON (LOWER(u.email))
                        2 AS match_kind, LOWER(u.email) AS match_key,
                        u.utm_source, u.utm_campaign, u.utm_content, u.created_at
                   FROM utm_attribution u
                  WHERE u.institute_id = :instituteId
                    AND u.user_id IS NULL
                    AND LOWER(u.email) IN (:emails)
                  ORDER BY LOWER(u.email), u.created_at DESC NULLS LAST)
                UNION ALL
                (SELECT DISTINCT ON (RIGHT(regexp_replace(u.mobile_number, '[^0-9]', '', 'g'), 10))
                        3 AS match_kind,
                        RIGHT(regexp_replace(u.mobile_number, '[^0-9]', '', 'g'), 10) AS match_key,
                        u.utm_source, u.utm_campaign, u.utm_content, u.created_at
                   FROM utm_attribution u
                  WHERE u.institute_id = :instituteId
                    AND u.user_id IS NULL
                    AND u.mobile_number IS NOT NULL
                    AND RIGHT(regexp_replace(u.mobile_number, '[^0-9]', '', 'g'), 10) IN (:mobiles)
                  ORDER BY RIGHT(regexp_replace(u.mobile_number, '[^0-9]', '', 'g'), 10), u.created_at DESC NULLS LAST)
            """, nativeQuery = true)
    List<Object[]> findLatestForLeads(@Param("instituteId") String instituteId,
                                      @Param("userIds") java.util.Collection<String> userIds,
                                      @Param("emails") java.util.Collection<String> emails,
                                      @Param("mobiles") java.util.Collection<String> mobiles);


    /**
     * Every touch for one person, oldest first.
     *
     * Matches on user_id OR the contact details, because three of the six
     * capture surfaces (audience form, live session, catalogue) never learn an
     * auth user id at submit time — they only have the email/mobile the visitor
     * typed. Keying the read on user_id alone made those rows unreachable
     * forever, which meant the learner side-view was permanently empty for
     * exactly the lead-generation surfaces the feature exists to measure.
     *
     * The contact fallback deliberately applies ONLY to rows that have no
     * user_id yet. A row already claimed by a user belongs to that user, and
     * matching it by shared contact details would hand one learner another's
     * history — families routinely register siblings on ONE parent mobile, so
     * that is the normal case here, not an edge case.
     *
     * NOTE ON LOWER(): the function is applied to the COLUMN only, never to the
     * bound parameter. Hibernate cannot infer a type for a null parameter that
     * sits inside a function call, binds it as untyped, and PostgreSQL then
     * resolves lower(untyped-null) to lower(bytea) — which does not exist, so
     * the whole statement fails. Callers pass an already-lowercased email.
     */
    @Query("""
            SELECT u FROM UtmAttribution u
            WHERE u.instituteId = :instituteId
              AND ((:userId IS NOT NULL AND u.userId = :userId)
                   OR (u.userId IS NULL AND :email IS NOT NULL AND LOWER(u.email) = :email)
                   OR (u.userId IS NULL AND :mobileNumber IS NOT NULL
                       AND u.mobileNumber = :mobileNumber))
            ORDER BY u.createdAt ASC
            """)
    List<UtmAttribution> findForLearner(@Param("instituteId") String instituteId,
                                        @Param("userId") String userId,
                                        @Param("email") String email,
                                        @Param("mobileNumber") String mobileNumber);

    /**
     * Guard against the same submission being recorded twice — a double-clicked
     * form, or a retry after a network blip. Keyed on the campaign tuple rather
     * than on time alone, so a genuine second touch from a DIFFERENT campaign is
     * still recorded.
     *
     * The identity disjunction covers all three shapes a caller can have:
     * a user id, an email, or (phone-identity institutes) a mobile number only.
     * Omitting the mobile branch made the whole predicate false for phone-only
     * leads, so they were never de-duplicated at all.
     */
    @Query("""
            SELECT COUNT(u) FROM UtmAttribution u
            WHERE u.instituteId = :instituteId
              AND u.sourceType = :sourceType
              AND u.createdAt > :since
              AND ((:userId IS NOT NULL AND u.userId = :userId)
                   OR (:userId IS NULL AND :email IS NOT NULL AND LOWER(u.email) = :email)
                   OR (:userId IS NULL AND :email IS NULL AND :mobileNumber IS NOT NULL
                       AND u.mobileNumber = :mobileNumber))
              AND (:sourceId IS NULL OR u.sourceId = :sourceId)
              AND (:utmCampaign IS NULL OR u.utmCampaign = :utmCampaign)
              AND (:utmSource IS NULL OR u.utmSource = :utmSource)
            """)
    long countRecentDuplicates(@Param("instituteId") String instituteId,
                               @Param("userId") String userId,
                               @Param("email") String email,
                               @Param("mobileNumber") String mobileNumber,
                               @Param("sourceType") String sourceType,
                               @Param("sourceId") String sourceId,
                               @Param("utmCampaign") String utmCampaign,
                               @Param("utmSource") String utmSource,
                               @Param("since") Timestamp since);

    /** Campaign roll-up for the reporting endpoint. */
    @Query("""
            SELECT u.utmSource, u.utmMedium, u.utmCampaign, u.sourceType, COUNT(u)
            FROM UtmAttribution u
            WHERE u.instituteId = :instituteId
              AND u.createdAt >= :from
              AND u.createdAt < :to
            GROUP BY u.utmSource, u.utmMedium, u.utmCampaign, u.sourceType
            ORDER BY COUNT(u) DESC
            """)
    List<Object[]> summarise(@Param("instituteId") String instituteId,
                             @Param("from") Timestamp from,
                             @Param("to") Timestamp to);
}
