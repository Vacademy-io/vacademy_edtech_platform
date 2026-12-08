package vacademy.io.admin_core_service.features.learner_review.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.learner_review.entity.LearnerReviewCard;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface LearnerReviewCardRepository extends JpaRepository<LearnerReviewCard, String> {

    Optional<LearnerReviewCard> findByUserIdAndSlideIdAndSourceKey(String userId, String slideId, String sourceKey);

    long countByUserId(String userId);

    @Query("""
            SELECT c FROM LearnerReviewCard c
            WHERE c.userId = :userId
              AND c.instituteId = :instituteId
              AND c.nextReviewAt <= :now
              AND (:courseId = '' OR c.courseId = :courseId)
            ORDER BY c.nextReviewAt ASC
            """)
    List<LearnerReviewCard> findDue(
            @Param("userId") String userId,
            @Param("instituteId") String instituteId,
            @Param("courseId") String courseId,
            @Param("now") Instant now,
            Pageable pageable);

    @Query("""
            SELECT COUNT(c) FROM LearnerReviewCard c
            WHERE c.userId = :userId
              AND c.instituteId = :instituteId
              AND c.nextReviewAt <= :now
              AND (:courseId = '' OR c.courseId = :courseId)
            """)
    long countDue(
            @Param("userId") String userId,
            @Param("instituteId") String instituteId,
            @Param("courseId") String courseId,
            @Param("now") Instant now);

    List<LearnerReviewCard> findTop5000ByUserIdAndCourseId(String userId, String courseId);
}
