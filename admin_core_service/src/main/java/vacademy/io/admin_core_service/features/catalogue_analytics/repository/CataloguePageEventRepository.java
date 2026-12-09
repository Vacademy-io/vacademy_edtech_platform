package vacademy.io.admin_core_service.features.catalogue_analytics.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.catalogue_analytics.entity.CataloguePageEvent;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;

/**
 * Aggregates for the site-analytics dashboard.
 *
 * Every query is native and grouped in SQL rather than in Java: these tables
 * grow one row per page view, so pulling rows back to count them in memory
 * stops working at exactly the traffic level where an institute starts caring
 * about analytics.
 */
@Repository
public interface CataloguePageEventRepository extends JpaRepository<CataloguePageEvent, String> {

    /** Views and unique visitors per day, for the trend line. */
    @Query(value = """
            SELECT DATE(created_at) AS day,
                   COUNT(*) AS views,
                   COUNT(DISTINCT visitor_hash) AS visitors
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type = 'catalogue'
               AND event_type = 'VIEW'
               AND created_at >= :from AND created_at < :to
             GROUP BY DATE(created_at)
             ORDER BY day
            """, nativeQuery = true)
    List<Object[]> dailyTotals(@Param("instituteId") String instituteId,
                               @Param("from") Timestamp from,
                               @Param("to") Timestamp to);

    /** Views and unique visitors per page. */
    @Query(value = """
            SELECT page_route,
                   COUNT(*) AS views,
                   COUNT(DISTINCT visitor_hash) AS visitors
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type = 'catalogue'
               AND event_type = 'VIEW'
               AND created_at >= :from AND created_at < :to
             GROUP BY page_route
             ORDER BY views DESC
             LIMIT 100
            """, nativeQuery = true)
    List<Object[]> byPage(@Param("instituteId") String instituteId,
                          @Param("from") Timestamp from,
                          @Param("to") Timestamp to);

    /**
     * Where traffic came from. utm_source when the visit was tagged, otherwise
     * the referring host, otherwise 'direct' — so the column always adds up to
     * total traffic instead of quietly dropping untagged visits.
     */
    @Query(value = """
            SELECT COALESCE(NULLIF(utm_source, ''), NULLIF(referrer_host, ''), 'direct') AS src,
                   COUNT(*) AS views,
                   COUNT(DISTINCT visitor_hash) AS visitors
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type = 'catalogue'
               AND event_type = 'VIEW'
               AND created_at >= :from AND created_at < :to
             GROUP BY src
             ORDER BY views DESC
             LIMIT 25
            """, nativeQuery = true)
    List<Object[]> bySource(@Param("instituteId") String instituteId,
                            @Param("from") Timestamp from,
                            @Param("to") Timestamp to);

    /** Headline totals for the range. */
    @Query(value = """
            SELECT COUNT(*) AS views,
                   COUNT(DISTINCT visitor_hash) AS visitors,
                   COUNT(DISTINCT session_id) AS sessions
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type = 'catalogue'
               AND event_type = 'VIEW'
               AND created_at >= :from AND created_at < :to
            """, nativeQuery = true)
    List<Object[]> totals(@Param("instituteId") String instituteId,
                          @Param("from") Timestamp from,
                          @Param("to") Timestamp to);

    /*
     * Public pages (invite links, product pages, audience forms, payment pages).
     * Every query lists the page types explicitly instead of excluding the
     * catalogue, so the planner can drive idx_cpe_institute_pagetype_created.
     *
     * Filter, built by PublicPagesFilter in the query service. allTypes skips
     * the type list. A type in narrowedTypes keeps only the links picked for it
     * (entityKeys, each page_type pipe entity_id). The lists are never empty:
     * an empty IN list is invalid SQL, so an unused list holds a placeholder.
     */

    /** Headline totals and the funnel for the range, in one scan. */
    @Query(value = """
            SELECT COUNT(*) FILTER (WHERE event_type = 'VIEW') AS views,
                   COUNT(DISTINCT visitor_hash) FILTER (WHERE event_type = 'VIEW') AS visitors,
                   COUNT(DISTINCT session_id) FILTER (WHERE event_type = 'VIEW') AS sessions,
                   COUNT(*) FILTER (WHERE event_type = 'FORM_START') AS form_starts,
                   COUNT(*) FILTER (WHERE event_type = 'LEAD') AS leads,
                   COUNT(*) FILTER (WHERE event_type = 'CHECKOUT') AS checkouts,
                   COUNT(*) FILTER (WHERE event_type = 'PURCHASE') AS purchases,
                   COUNT(*) FILTER (WHERE event_type = 'SIGNUP') AS signups,
                   COUNT(*) FILTER (WHERE event_type = 'PAYMENT_FAILED') AS payment_failures
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type IN ('invite', 'product_page', 'audience_form', 'invoice_payment', 'payment_result')
               AND (CAST(:allTypes AS BOOLEAN) OR page_type IN (:pageTypes))
               AND (page_type NOT IN (:narrowedTypes)
                    OR CONCAT(page_type, '|', entity_id) IN (:entityKeys))
               AND created_at >= :from AND created_at < :to
            """, nativeQuery = true)
    List<Object[]> publicTotals(@Param("instituteId") String instituteId,
                                @Param("from") Timestamp from,
                                @Param("to") Timestamp to,
                                @Param("allTypes") boolean allTypes,
                                @Param("pageTypes") Collection<String> pageTypes,
                                @Param("narrowedTypes") Collection<String> narrowedTypes,
                                @Param("entityKeys") Collection<String> entityKeys);

    /** Visitors, leads and enrolments per day in the viewer zone, for the trend chart. */
    @Query(value = """
            SELECT DATE((created_at AT TIME ZONE 'UTC') AT TIME ZONE :zone) AS day,
                   COUNT(*) FILTER (WHERE event_type = 'VIEW') AS views,
                   COUNT(DISTINCT visitor_hash) FILTER (WHERE event_type = 'VIEW') AS visitors,
                   COUNT(*) FILTER (WHERE event_type = 'LEAD') AS leads,
                   COUNT(*) FILTER (WHERE event_type IN ('PURCHASE', 'SIGNUP')) AS enrolments
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type IN ('invite', 'product_page', 'audience_form', 'invoice_payment', 'payment_result')
               AND (CAST(:allTypes AS BOOLEAN) OR page_type IN (:pageTypes))
               AND (page_type NOT IN (:narrowedTypes)
                    OR CONCAT(page_type, '|', entity_id) IN (:entityKeys))
               AND created_at >= :from AND created_at < :to
             GROUP BY 1
             ORDER BY 1
            """, nativeQuery = true)
    List<Object[]> publicDaily(@Param("instituteId") String instituteId,
                               @Param("from") Timestamp from,
                               @Param("to") Timestamp to,
                               @Param("zone") String zone,
                               @Param("allTypes") boolean allTypes,
                               @Param("pageTypes") Collection<String> pageTypes,
                               @Param("narrowedTypes") Collection<String> narrowedTypes,
                               @Param("entityKeys") Collection<String> entityKeys);

    /** The same numbers split by page family. */
    @Query(value = """
            SELECT page_type,
                   COUNT(*) FILTER (WHERE event_type = 'VIEW') AS views,
                   COUNT(DISTINCT visitor_hash) FILTER (WHERE event_type = 'VIEW') AS visitors,
                   COUNT(*) FILTER (WHERE event_type = 'LEAD') AS leads,
                   COUNT(*) FILTER (WHERE event_type IN ('PURCHASE', 'SIGNUP')) AS enrolments
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type IN ('invite', 'product_page', 'audience_form', 'invoice_payment', 'payment_result')
               AND (CAST(:allTypes AS BOOLEAN) OR page_type IN (:pageTypes))
               AND (page_type NOT IN (:narrowedTypes)
                    OR CONCAT(page_type, '|', entity_id) IN (:entityKeys))
               AND created_at >= :from AND created_at < :to
             GROUP BY page_type
             ORDER BY views DESC
            """, nativeQuery = true)
    List<Object[]> publicByPageType(@Param("instituteId") String instituteId,
                                    @Param("from") Timestamp from,
                                    @Param("to") Timestamp to,
                                    @Param("allTypes") boolean allTypes,
                                    @Param("pageTypes") Collection<String> pageTypes,
                                    @Param("narrowedTypes") Collection<String> narrowedTypes,
                                    @Param("entityKeys") Collection<String> entityKeys);

    /**
     * Best performing links and forms. Payment pages are left out: their entity
     * is an order or invoice, not something an admin shares.
     */
    @Query(value = """
            SELECT page_type,
                   entity_id,
                   MAX(entity_name) AS entity_name,
                   COUNT(*) FILTER (WHERE event_type = 'VIEW') AS views,
                   COUNT(DISTINCT visitor_hash) FILTER (WHERE event_type = 'VIEW') AS visitors,
                   COUNT(*) FILTER (WHERE event_type = 'FORM_START') AS form_starts,
                   COUNT(*) FILTER (WHERE event_type = 'LEAD') AS leads,
                   COUNT(*) FILTER (WHERE event_type IN ('PURCHASE', 'SIGNUP')) AS enrolments
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type IN ('invite', 'product_page', 'audience_form')
               AND (CAST(:allTypes AS BOOLEAN) OR page_type IN (:pageTypes))
               AND (page_type NOT IN (:narrowedTypes)
                    OR CONCAT(page_type, '|', entity_id) IN (:entityKeys))
               AND entity_id IS NOT NULL
               AND created_at >= :from AND created_at < :to
             GROUP BY page_type, entity_id
             ORDER BY views DESC
             LIMIT 20
            """, nativeQuery = true)
    List<Object[]> publicTopLinks(@Param("instituteId") String instituteId,
                                  @Param("from") Timestamp from,
                                  @Param("to") Timestamp to,
                                  @Param("allTypes") boolean allTypes,
                                  @Param("pageTypes") Collection<String> pageTypes,
                                  @Param("narrowedTypes") Collection<String> narrowedTypes,
                                  @Param("entityKeys") Collection<String> entityKeys);

    /**
     * Where public page traffic came from: utm_source, else the referring host,
     * else direct, as in bySource above.
     */
    @Query(value = """
            SELECT COALESCE(NULLIF(utm_source, ''), NULLIF(referrer_host, ''), 'direct') AS src,
                   COUNT(*) FILTER (WHERE event_type = 'VIEW') AS views,
                   COUNT(DISTINCT visitor_hash) FILTER (WHERE event_type = 'VIEW') AS visitors,
                   COUNT(*) FILTER (WHERE event_type = 'LEAD') AS leads,
                   COUNT(*) FILTER (WHERE event_type IN ('PURCHASE', 'SIGNUP')) AS enrolments
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type IN ('invite', 'product_page', 'audience_form', 'invoice_payment', 'payment_result')
               AND (CAST(:allTypes AS BOOLEAN) OR page_type IN (:pageTypes))
               AND (page_type NOT IN (:narrowedTypes)
                    OR CONCAT(page_type, '|', entity_id) IN (:entityKeys))
               AND created_at >= :from AND created_at < :to
             GROUP BY src
             ORDER BY views DESC
             LIMIT 25
            """, nativeQuery = true)
    List<Object[]> publicSources(@Param("instituteId") String instituteId,
                                 @Param("from") Timestamp from,
                                 @Param("to") Timestamp to,
                                 @Param("allTypes") boolean allTypes,
                                 @Param("pageTypes") Collection<String> pageTypes,
                                 @Param("narrowedTypes") Collection<String> narrowedTypes,
                                 @Param("entityKeys") Collection<String> entityKeys);

    /** Purchase value per currency. Amounts in different currencies are never added together. */
    @Query(value = """
            SELECT currency,
                   COALESCE(SUM(amount), 0) AS total,
                   COUNT(*) AS purchases
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type IN ('invite', 'product_page', 'audience_form', 'invoice_payment', 'payment_result')
               AND (CAST(:allTypes AS BOOLEAN) OR page_type IN (:pageTypes))
               AND (page_type NOT IN (:narrowedTypes)
                    OR CONCAT(page_type, '|', entity_id) IN (:entityKeys))
               AND event_type = 'PURCHASE'
               AND amount IS NOT NULL
               AND currency IS NOT NULL
               AND created_at >= :from AND created_at < :to
             GROUP BY currency
             ORDER BY total DESC
            """, nativeQuery = true)
    List<Object[]> publicRevenue(@Param("instituteId") String instituteId,
                                 @Param("from") Timestamp from,
                                 @Param("to") Timestamp to,
                                 @Param("allTypes") boolean allTypes,
                                 @Param("pageTypes") Collection<String> pageTypes,
                                 @Param("narrowedTypes") Collection<String> narrowedTypes,
                                 @Param("entityKeys") Collection<String> entityKeys);

    /**
     * Every invite link, product page and audience form with activity in the
     * range, for the filter picker. Never narrowed by the filter itself, so the
     * picker keeps listing the alternatives.
     */
    @Query(value = """
            SELECT page_type,
                   entity_id,
                   MAX(entity_name) AS entity_name,
                   COUNT(*) FILTER (WHERE event_type = 'VIEW') AS views
              FROM catalogue_page_event
             WHERE institute_id = :instituteId
               AND page_type IN ('invite', 'product_page', 'audience_form')
               AND entity_id IS NOT NULL
               AND created_at >= :from AND created_at < :to
             GROUP BY page_type, entity_id
             ORDER BY views DESC
             LIMIT 200
            """, nativeQuery = true)
    List<Object[]> publicEntities(@Param("instituteId") String instituteId,
                                  @Param("from") Timestamp from,
                                  @Param("to") Timestamp to);
}
