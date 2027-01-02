package vacademy.io.admin_core_service.features.catalogue_blog.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogDestination;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/**
 * External websites of an institute blog. The sync bookkeeping (pending_since,
 * last_synced_at, last result) is written only through the targeted updates
 * below, never through save, so an admin editing a destination and the sync
 * job rebuilding it cannot overwrite each other. The updates are JPQL, not
 * native: they bind values that may be null (error, HTTP status), and a null
 * bound into native SQL reaches Postgres untyped and fails.
 */
@Repository
public interface CatalogueBlogDestinationRepository extends JpaRepository<CatalogueBlogDestination, String> {

    List<CatalogueBlogDestination> findByInstituteIdOrderByCreatedAtAsc(String instituteId);

    Optional<CatalogueBlogDestination> findByIdAndInstituteId(String id, String instituteId);

    long countByInstituteId(String instituteId);

    /**
     * A post of the institute went live, changed or came down. Keeps the first
     * pending time so a run of edits rebuilds the site once, a minute after the
     * first of them.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE CatalogueBlogDestination d
               SET d.pendingSince = COALESCE(d.pendingSince, :now)
             WHERE d.instituteId = :instituteId
               AND d.status = 'ACTIVE'
               AND d.hookUrl IS NOT NULL
            """)
    int markPending(@Param("instituteId") String instituteId, @Param("now") Timestamp now);

    /** One website of the institute, for a post written for that website only. */
    @Modifying
    @Transactional
    @Query("""
            UPDATE CatalogueBlogDestination d
               SET d.pendingSince = COALESCE(d.pendingSince, :now)
             WHERE d.id = :id
               AND d.instituteId = :instituteId
               AND d.status = 'ACTIVE'
               AND d.hookUrl IS NOT NULL
            """)
    int markPendingOne(@Param("id") String id, @Param("instituteId") String instituteId, @Param("now") Timestamp now);

    /**
     * Destinations to rebuild now: a change waiting since before the cutoff,
     * or a scheduled post whose publish time has passed since the last rebuild.
     */
    @Query(value = """
            SELECT d.*
              FROM catalogue_blog_destination d
             WHERE d.status = 'ACTIVE'
               AND d.hook_url IS NOT NULL
               AND (d.pending_since <= :cutoff
                    OR (d.pending_since IS NULL
                        AND EXISTS (SELECT 1
                                      FROM catalogue_blog_post p
                                     WHERE p.institute_id = d.institute_id
                                       AND p.status = 'PUBLISHED'
                                       AND p.published_at > COALESCE(d.last_synced_at, d.created_at)
                                       AND p.published_at <= :now)))
             ORDER BY d.pending_since NULLS LAST
             LIMIT 200
            """, nativeQuery = true)
    List<CatalogueBlogDestination> findDue(@Param("cutoff") Timestamp cutoff, @Param("now") Timestamp now);

    /**
     * Taken just before the hook is called. A change marked after this point
     * stamps pending_since again and gets its own rebuild.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE CatalogueBlogDestination d
               SET d.pendingSince = NULL,
                   d.lastSyncedAt = :now
             WHERE d.id = :id
            """)
    int startSync(@Param("id") String id, @Param("now") Timestamp now);

    /**
     * ok resets the failure count. retry queues the next attempt for the
     * following job run, keeping an earlier pending time if a post changed
     * meanwhile.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE CatalogueBlogDestination d
               SET d.lastTriggeredAt = :now,
                   d.lastResult = :result,
                   d.lastHttpStatus = :httpStatus,
                   d.lastError = :error,
                   d.consecutiveFailures = CASE WHEN :ok = true THEN 0 ELSE d.consecutiveFailures + 1 END,
                   d.pendingSince = CASE WHEN :retry = true THEN COALESCE(d.pendingSince, :now) ELSE d.pendingSince END
             WHERE d.id = :id
            """)
    int recordResult(@Param("id") String id,
                     @Param("now") Timestamp now,
                     @Param("result") String result,
                     @Param("ok") boolean ok,
                     @Param("httpStatus") Integer httpStatus,
                     @Param("error") String error,
                     @Param("retry") boolean retry);
}
