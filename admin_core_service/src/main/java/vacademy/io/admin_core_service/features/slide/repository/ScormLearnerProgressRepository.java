package vacademy.io.admin_core_service.features.slide.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.slide.entity.ScormLearnerProgress;

import java.util.List;
import java.util.Optional;

@Repository
public interface ScormLearnerProgressRepository extends JpaRepository<ScormLearnerProgress, String> {
    Optional<ScormLearnerProgress> findByUserIdAndSlideIdAndAttemptNumber(String userId, String slideId,
            Integer attemptNumber);

    Optional<ScormLearnerProgress> findTopByUserIdAndSlideIdOrderByAttemptNumberDesc(String userId, String slideId);

    List<ScormLearnerProgress> findByUserIdAndSlideIdOrderByAttemptNumberDesc(String userId, String slideId);

    List<ScormLearnerProgress> findBySlideId(String slideId);

    /** updated_at is not written by the entity, so commits stamp it here with the database clock. */
    @Modifying
    @Query(value = "UPDATE scorm_learner_progress SET updated_at = CURRENT_TIMESTAMP WHERE id = :id", nativeQuery = true)
    int touchUpdatedAt(@Param("id") String id);

    /** A new attempt opened by "Replace file" keeps the learner's last-active time: they have not done anything yet. */
    @Modifying
    @Query(value = "UPDATE scorm_learner_progress SET updated_at = :lastActive WHERE id = :id", nativeQuery = true)
    int setUpdatedAt(@Param("id") String id, @Param("lastActive") java.sql.Timestamp lastActive);
}
