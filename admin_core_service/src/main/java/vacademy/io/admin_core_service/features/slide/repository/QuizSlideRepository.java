package vacademy.io.admin_core_service.features.slide.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlide;

import java.util.Collection;
import java.util.List;

@Repository
public interface QuizSlideRepository extends JpaRepository<QuizSlide, String> {

    /** Of these ids, those of stored questions that are not questions of this quiz slide. */
    @Query("SELECT q.id FROM QuizSlideQuestion q WHERE q.id IN :ids "
            + "AND (q.quizSlide.id IS NULL OR q.quizSlide.id <> :quizSlideId)")
    List<String> findQuestionIdsNotOfSlide(@Param("ids") Collection<String> ids,
                                           @Param("quizSlideId") String quizSlideId);

    /** Of these ids, those of stored options that are not options of a question of this quiz slide. */
    @Query("SELECT o.id FROM QuizSlideQuestionOption o LEFT JOIN o.quizSlideQuestion q WHERE o.id IN :ids "
            + "AND (q.quizSlide.id IS NULL OR q.quizSlide.id <> :quizSlideId)")
    List<String> findOptionIdsNotOfSlide(@Param("ids") Collection<String> ids,
                                         @Param("quizSlideId") String quizSlideId);
}
