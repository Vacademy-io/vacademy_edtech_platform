package vacademy.io.admin_core_service.features.learner_tracking.cbe;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.learner_tracking.entity.ActivityLog;

import java.util.Optional;

/**
 * The learner's unsent answer on a Spreadsheet &amp; Written Response question slide
 * (table cbe_slide_draft, one row per learner and slide). Native SQL only.
 *
 * <p>Keep apostrophes out of the SQL text below, including comments, and use cast() rather
 * than the double-colon form: Spring Data parses these strings when the service boots.
 */
public interface CbeSlideDraftRepository extends Repository<ActivityLog, String> {

    /**
     * Saves the draft; the latest save wins (the learner app sends one save at a time per
     * slide, so saves from one tab never overtake each other). Returns the rows written.
     */
    @Modifying
    @Query(value = """
            INSERT INTO cbe_slide_draft (user_id, slide_id, answer_json, client_saved_at, updated_at)
            VALUES (:userId, :slideId, :answerJson, :clientSavedAt, now())
            ON CONFLICT (user_id, slide_id) DO UPDATE
               SET answer_json = EXCLUDED.answer_json,
                   client_saved_at = EXCLUDED.client_saved_at,
                   updated_at = now()
            """, nativeQuery = true)
    int upsert(@Param("userId") String userId, @Param("slideId") String slideId,
            @Param("answerJson") String answerJson, @Param("clientSavedAt") long clientSavedAt);

    /**
     * The draft, only when it was saved after the learner latest submission on the slide (both
     * times are database times, so no clock can disagree).
     */
    @Query(value = """
            SELECT d.answer_json AS answerJson,
                   d.client_saved_at AS clientSavedAt
            FROM cbe_slide_draft d
            WHERE d.user_id = :userId
              AND d.slide_id = :slideId
              AND NOT EXISTS (
                    SELECT 1
                    FROM question_slide_tracked t
                    JOIN activity_log al ON al.id = t.activity_id
                    WHERE al.user_id = d.user_id
                      AND al.slide_id = d.slide_id
                      AND t.response_status IN ('EVALUATED', 'EVALUATING', 'EVALUATION_FAILED')
                      AND t.created_at >= d.updated_at)
            """, nativeQuery = true)
    Optional<DraftRow> findCurrent(@Param("userId") String userId, @Param("slideId") String slideId);

    @Modifying
    @Query(value = "DELETE FROM cbe_slide_draft WHERE user_id = :userId AND slide_id = :slideId", nativeQuery = true)
    int delete(@Param("userId") String userId, @Param("slideId") String slideId);

    interface DraftRow {
        String getAnswerJson();

        Long getClientSavedAt();
    }
}
