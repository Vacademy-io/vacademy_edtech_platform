package vacademy.io.admin_core_service.features.slide.repository;


import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlide;

import java.util.Collection;
import java.util.List;

@Repository
public interface AssignmentSlideRepository extends JpaRepository<AssignmentSlide, String> {

    /** Of these ids, those of stored questions that are not questions of this assignment slide. */
    @Query("SELECT q.id FROM AssignmentSlideQuestion q WHERE q.id IN :ids "
            + "AND (q.assignmentSlide.id IS NULL OR q.assignmentSlide.id <> :assignmentSlideId)")
    List<String> findQuestionIdsNotOfSlide(@Param("ids") Collection<String> ids,
                                           @Param("assignmentSlideId") String assignmentSlideId);

    /** Of these ids, those of stored options that are not options of a question of this assignment slide. */
    @Query("SELECT o.id FROM AssignmentSlideQuestionOption o LEFT JOIN o.assignmentSlideQuestion q WHERE o.id IN :ids "
            + "AND (q.assignmentSlide.id IS NULL OR q.assignmentSlide.id <> :assignmentSlideId)")
    List<String> findOptionIdsNotOfSlide(@Param("ids") Collection<String> ids,
                                         @Param("assignmentSlideId") String assignmentSlideId);

    /**
     * Of these ids, those of stored texts that neither this assignment slide, nor one of its questions,
     * nor one of their options points to.
     */
    @Query("SELECT t.id FROM RichTextData t WHERE t.id IN :ids "
            + "AND NOT EXISTS (SELECT 1 FROM AssignmentSlide s WHERE s.id = :assignmentSlideId "
            + "AND (s.parentRichText.id = t.id OR s.textData.id = t.id)) "
            + "AND NOT EXISTS (SELECT 1 FROM AssignmentSlideQuestion q WHERE q.assignmentSlide.id = :assignmentSlideId "
            + "AND q.textData.id = t.id) "
            + "AND NOT EXISTS (SELECT 1 FROM AssignmentSlideQuestionOption o "
            + "WHERE o.assignmentSlideQuestion.assignmentSlide.id = :assignmentSlideId AND o.text.id = t.id)")
    List<String> findTextIdsNotOfSlide(@Param("ids") Collection<String> ids,
                                       @Param("assignmentSlideId") String assignmentSlideId);

    /**
     * Sets the teacher's AI check criteria alone. The column is left out of the entity's own
     * updates, so a slide save made at the same time cannot put back the old criteria.
     */
    @Modifying
    @Query(value = "UPDATE assignment_slide SET ai_criteria_json = :json WHERE id = :id", nativeQuery = true)
    int updateAiCriteriaJson(@Param("id") String id, @Param("json") String json);
}
