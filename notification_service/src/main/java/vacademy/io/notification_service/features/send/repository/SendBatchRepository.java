package vacademy.io.notification_service.features.send.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.notification_service.features.send.entity.SendBatch;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface SendBatchRepository extends JpaRepository<SendBatch, String> {

    @Query("SELECT b FROM SendBatch b WHERE b.status = 'QUEUED' ORDER BY b.createdAt ASC")
    List<SendBatch> findQueuedBatches();

    /** QUEUED to PROCESSING, for exactly one caller. */
    @Modifying
    @Transactional
    @Query("UPDATE SendBatch b SET b.status = 'PROCESSING', b.updatedAt = :now WHERE b.id = :id AND b.status = 'QUEUED'")
    int claimBatch(@Param("id") String id, @Param("now") LocalDateTime now);

    /** Column-level update: saving the entity would rewrite the whole recipient payload per chunk. */
    @Modifying
    @Transactional
    @Query("UPDATE SendBatch b SET b.sentCount = :sent, b.failedCount = :failed, b.updatedAt = :now WHERE b.id = :id")
    int updateProgress(@Param("id") String id, @Param("sent") int sent, @Param("failed") int failed,
                       @Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query("UPDATE SendBatch b SET b.status = :status, b.sentCount = :sent, b.failedCount = :failed, "
            + "b.errorMessage = :error, b.resultsPayload = :results, b.completedAt = :now, b.updatedAt = :now "
            + "WHERE b.id = :id")
    int finishBatch(@Param("id") String id, @Param("status") String status, @Param("sent") int sent,
                    @Param("failed") int failed, @Param("error") String error,
                    @Param("results") String results, @Param("now") LocalDateTime now);

    /** Rows of [id, instituteId, source, sourceId]. The createdAfter bound keeps long-dead batches from being revived. */
    @Query("SELECT b.id, b.instituteId, b.source, b.sourceId FROM SendBatch b WHERE b.channel = 'EMAIL' AND b.source IN :sources "
            + "AND b.status IN ('QUEUED', 'PROCESSING') AND b.updatedAt < :staleBefore AND b.createdAt > :createdAfter")
    List<Object[]> findStaleEmailBatches(@Param("sources") java.util.Collection<String> sources,
                                         @Param("staleBefore") LocalDateTime staleBefore,
                                         @Param("createdAfter") LocalDateTime createdAfter);

    @Modifying
    @Transactional
    @Query("UPDATE SendBatch b SET b.status = 'QUEUED', b.updatedAt = :now WHERE b.id = :id "
            + "AND b.status IN ('QUEUED', 'PROCESSING') AND b.updatedAt < :staleBefore")
    int requeueStaleBatch(@Param("id") String id, @Param("staleBefore") LocalDateTime staleBefore,
                          @Param("now") LocalDateTime now);

    /** A blast paused at the daily bulk limit, with its progress so it resumes from there. */
    @Modifying
    @Transactional
    @Query("UPDATE SendBatch b SET b.status = 'WAITING', b.sentCount = :sent, b.failedCount = :failed, "
            + "b.updatedAt = :now WHERE b.id = :id")
    int pauseBatch(@Param("id") String id, @Param("sent") int sent, @Param("failed") int failed,
                   @Param("now") LocalDateTime now);

    /** Rows of [id, instituteId, source, sourceId] of paused email batches, oldest first. */
    @Query("SELECT b.id, b.instituteId, b.source, b.sourceId FROM SendBatch b WHERE b.channel = 'EMAIL' "
            + "AND b.status = 'WAITING' AND b.createdAt > :createdAfter ORDER BY b.createdAt ASC")
    List<Object[]> findWaitingEmailBatches(@Param("createdAfter") LocalDateTime createdAfter);

    /** WAITING to QUEUED, for exactly one caller. */
    @Modifying
    @Transactional
    @Query("UPDATE SendBatch b SET b.status = 'QUEUED', b.updatedAt = :now WHERE b.id = :id AND b.status = 'WAITING'")
    int resumeWaitingBatch(@Param("id") String id, @Param("now") LocalDateTime now);

    List<SendBatch> findByInstituteIdOrderByCreatedAtDesc(String instituteId);

    boolean existsByInstituteIdAndSourceId(String instituteId, String sourceId);

    /** A batch without its payloads: what progress and time-left need. */
    interface ProgressRow {
        String getId();
        String getInstituteId();
        String getSource();
        String getSourceId();
        String getStatus();
        int getTotalRecipients();
        int getSentCount();
        int getFailedCount();
        String getErrorMessage();
        LocalDateTime getCreatedAt();
        LocalDateTime getCompletedAt();
    }

    String PROGRESS_COLUMNS = "SELECT b.id AS id, b.instituteId AS instituteId, b.source AS source, "
            + "b.sourceId AS sourceId, b.status AS status, b.totalRecipients AS totalRecipients, "
            + "b.sentCount AS sentCount, b.failedCount AS failedCount, b.errorMessage AS errorMessage, "
            + "b.createdAt AS createdAt, b.completedAt AS completedAt FROM SendBatch b ";

    /** Unfinished email batches of these sources across every institute (a handful at a time). */
    @Query(PROGRESS_COLUMNS + "WHERE b.channel = 'EMAIL' AND b.source IN :sources AND b.status IN :statuses "
            + "AND b.createdAt > :since")
    List<ProgressRow> findUnfinishedEmailBatches(@Param("sources") java.util.Collection<String> sources,
                                                 @Param("statuses") java.util.Collection<String> statuses,
                                                 @Param("since") LocalDateTime since);

    /** One institute's email batches of these sources: unfinished, or finished after finishedAfter. */
    @Query(PROGRESS_COLUMNS + "WHERE b.instituteId = :instituteId AND b.channel = 'EMAIL' AND b.source IN :sources "
            + "AND b.createdAt > :since AND (b.status IN :statuses OR b.completedAt > :finishedAfter)")
    List<ProgressRow> findRecentEmailBatches(@Param("instituteId") String instituteId,
                                             @Param("sources") java.util.Collection<String> sources,
                                             @Param("statuses") java.util.Collection<String> statuses,
                                             @Param("since") LocalDateTime since,
                                             @Param("finishedAfter") LocalDateTime finishedAfter);

    /** The parts of one send: batches carrying this source id, or the batch itself when it had none. */
    @Query(PROGRESS_COLUMNS + "WHERE b.instituteId = :instituteId AND (b.sourceId = :sendId OR b.id = :sendId)")
    List<ProgressRow> findSendParts(@Param("instituteId") String instituteId, @Param("sendId") String sendId);

    long countByInstituteIdAndStatusIn(String instituteId, List<String> statuses);

    @Query("SELECT COUNT(b) FROM SendBatch b WHERE b.instituteId = :instituteId AND b.status = :status AND b.createdAt >= :since")
    long countByInstituteIdAndStatusSince(@Param("instituteId") String instituteId,
                                          @Param("status") String status,
                                          @Param("since") LocalDateTime since);
}
