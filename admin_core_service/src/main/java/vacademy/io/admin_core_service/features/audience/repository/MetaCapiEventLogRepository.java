package vacademy.io.admin_core_service.features.audience.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiEventLog;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;

/**
 * Meta Conversions API send log, plus the two queries that find what still has to be
 * sent. Both candidate queries return rows of the same shape, read by
 * MetaCapiSenderService.toCandidate:
 * 0 response id, 1 platform lead id, 2 parent email, 3 parent mobile, 4 ad form id,
 * 5 history id (null for the initial stage), 6 event name, 7 event time, 8 attempts so far.
 * The status query adds 9, the status key actually reached (the leaf), so a sub-status the
 * admin excluded can be left out while its stage is still sent.
 */
@Repository
public interface MetaCapiEventLogRepository extends JpaRepository<MetaCapiEventLog, String> {

    /**
     * Status changes still to send. One row per lead and status key, at the first time
     * the lead reached it inside the window. The event name is the stage of that status
     * (lead_status.group_key), so the sub-statuses of one stage share one Meta event and
     * one log row: the sender keeps the earliest row per lead and stage. Leads are found
     * by the Meta form they came from (ad_form_id), so a lead routed to another list still
     * counts for its form.
     * A stage is skipped once its log row is SENT or SKIPPED. FAILED rows come back for
     * a retry, together with their attempt count.
     */
    @Query(nativeQuery = true, value =
        "SELECT c.response_id, c.platform_lead_id, c.parent_email, c.parent_mobile, c.ad_form_id, " +
        "       c.history_id, c.event_name, c.event_time, COALESCE(l.attempts, 0), c.status_key " +
        "FROM ( " +
        "    SELECT DISTINCT ON (ar.id, ls.status_key) " +
        "           ar.id AS response_id, ar.platform_lead_id, ar.parent_email, ar.parent_mobile, " +
        "           ar.ad_form_id, h.id AS history_id, COALESCE(ls.group_key, ls.status_key) AS event_name, " +
        "           ls.status_key, h.changed_at AS event_time " +
        "    FROM audience_response ar " +
        "    JOIN lead_status_history h ON h.audience_response_id = ar.id " +
        "    JOIN lead_status ls ON ls.id = h.to_status_id " +
        "    WHERE ar.source_type = 'META_LEAD_ADS' " +
        "      AND ar.ad_form_id IN (:formIds) " +
        "      AND ar.audience_status = 'ACTIVE' " +
        "      AND ar.created_at > now() - make_interval(days => :leadLookbackDays) " +
        "      AND h.changed_at > now() - make_interval(hours => :eventWindowHours) " +
        "      AND h.changed_at >= ar.created_at " +
        "    ORDER BY ar.id, ls.status_key, h.changed_at " +
        ") c " +
        "LEFT JOIN meta_capi_event_log l " +
        "       ON l.audience_response_id = c.response_id AND l.event_name = c.event_name " +
        "WHERE COALESCE(l.status, 'FAILED') = 'FAILED' " +
        "ORDER BY c.event_time " +
        "LIMIT :limit")
    List<Object[]> findPendingStatusEvents(@Param("formIds") Collection<String> formIds,
                                           @Param("leadLookbackDays") int leadLookbackDays,
                                           @Param("eventWindowHours") int eventWindowHours,
                                           @Param("limit") int limit);

    /**
     * New leads whose initial (raw lead) stage is still to send. The event time is the
     * lead creation time, so only leads created inside the window qualify.
     */
    @Query(nativeQuery = true, value =
        "SELECT ar.id, ar.platform_lead_id, ar.parent_email, ar.parent_mobile, ar.ad_form_id, " +
        "       CAST(NULL AS VARCHAR), CAST(:eventName AS VARCHAR), ar.created_at, COALESCE(l.attempts, 0) " +
        "FROM audience_response ar " +
        "LEFT JOIN meta_capi_event_log l " +
        "       ON l.audience_response_id = ar.id AND l.event_name = :eventName " +
        "WHERE ar.source_type = 'META_LEAD_ADS' " +
        "  AND ar.ad_form_id IN (:formIds) " +
        "  AND ar.audience_status = 'ACTIVE' " +
        "  AND ar.created_at > now() - make_interval(hours => :eventWindowHours) " +
        "  AND COALESCE(l.status, 'FAILED') = 'FAILED' " +
        "ORDER BY ar.created_at " +
        "LIMIT :limit")
    List<Object[]> findPendingInitialEvents(@Param("formIds") Collection<String> formIds,
                                            @Param("eventName") String eventName,
                                            @Param("eventWindowHours") int eventWindowHours,
                                            @Param("limit") int limit);

    /**
     * Insert or update the log row of one (lead, stage). A row already SENT is never
     * changed, so a late retry cannot overwrite a success.
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value =
        "INSERT INTO meta_capi_event_log (id, institute_id, connector_id, audience_response_id, " +
        "    lead_status_history_id, event_name, event_time, match_key, status, attempts, last_error, " +
        "    fbtrace_id, sent_at, created_at, updated_at) " +
        "VALUES (:id, :instituteId, :connectorId, :responseId, CAST(:historyId AS VARCHAR), :eventName, " +
        "    :eventTime, :matchKey, :status, :attemptsAdded, CAST(:lastError AS TEXT), " +
        "    CAST(:fbtraceId AS VARCHAR), CASE WHEN :status = 'SENT' THEN now() END, now(), now()) " +
        "ON CONFLICT (audience_response_id, event_name) DO UPDATE SET " +
        "    status = EXCLUDED.status, " +
        "    attempts = meta_capi_event_log.attempts + EXCLUDED.attempts, " +
        "    last_error = EXCLUDED.last_error, " +
        "    fbtrace_id = COALESCE(EXCLUDED.fbtrace_id, meta_capi_event_log.fbtrace_id), " +
        "    match_key = EXCLUDED.match_key, " +
        "    event_time = EXCLUDED.event_time, " +
        "    lead_status_history_id = EXCLUDED.lead_status_history_id, " +
        "    sent_at = EXCLUDED.sent_at, " +
        "    updated_at = now() " +
        "WHERE meta_capi_event_log.status <> 'SENT'")
    int upsert(@Param("id") String id,
               @Param("instituteId") String instituteId,
               @Param("connectorId") String connectorId,
               @Param("responseId") String responseId,
               @Param("historyId") String historyId,
               @Param("eventName") String eventName,
               @Param("eventTime") Timestamp eventTime,
               @Param("matchKey") String matchKey,
               @Param("status") String status,
               @Param("attemptsAdded") int attemptsAdded,
               @Param("lastError") String lastError,
               @Param("fbtraceId") String fbtraceId);

    /**
     * FAILED rows whose event is now older than the Meta window can never be accepted.
     * Close them as SKIPPED so the log tells the truth.
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value =
        "UPDATE meta_capi_event_log SET status = 'SKIPPED', updated_at = now(), " +
        "    last_error = COALESCE(last_error, '') || ' | Not sent: older than the Meta 7-day window' " +
        "WHERE status = 'FAILED' AND event_time < now() - make_interval(hours => :eventWindowHours)")
    int skipExpiredFailures(@Param("eventWindowHours") int eventWindowHours);

    /**
     * The lead an admin test send uses: the newest lead of the given forms from the last
     * 90 days, preferring one that has a Meta lead id. Same row shape as the candidate queries.
     */
    @Query(nativeQuery = true, value =
        "SELECT ar.id, ar.platform_lead_id, ar.parent_email, ar.parent_mobile, ar.ad_form_id, " +
        "       CAST(NULL AS VARCHAR), CAST(:eventName AS VARCHAR), ar.created_at, 0 " +
        "FROM audience_response ar " +
        "WHERE ar.source_type = 'META_LEAD_ADS' " +
        "  AND ar.ad_form_id IN (:formIds) " +
        "  AND ar.audience_status = 'ACTIVE' " +
        "  AND ar.created_at > now() - INTERVAL '90 days' " +
        "ORDER BY (ar.platform_lead_id IS NULL), ar.created_at DESC " +
        "LIMIT 1")
    List<Object[]> findLatestLeadForTest(@Param("formIds") Collection<String> formIds,
                                         @Param("eventName") String eventName);

    /** Latest rows of an institute, for the settings dialog. */
    List<MetaCapiEventLog> findTop50ByInstituteIdOrderByUpdatedAtDesc(String instituteId);

    /** Row count per status over the last 7 days of an institute, for the settings dialog. */
    @Query(nativeQuery = true, value =
        "SELECT status, COUNT(*) FROM meta_capi_event_log " +
        "WHERE institute_id = :instituteId AND updated_at > now() - INTERVAL '7 days' " +
        "GROUP BY status")
    List<Object[]> countByStatusLast7Days(@Param("instituteId") String instituteId);
}
