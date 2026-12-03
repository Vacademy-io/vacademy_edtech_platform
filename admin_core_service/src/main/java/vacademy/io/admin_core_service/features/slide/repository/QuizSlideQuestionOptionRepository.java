package vacademy.io.admin_core_service.features.slide.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlideQuestionOption;

import java.util.List;

@Repository
public interface QuizSlideQuestionOptionRepository extends JpaRepository<QuizSlideQuestionOption, String> {

    /** In the order learners see them, which is what a positional answer key means. No second sort key. */
    @Query("SELECT o FROM QuizSlideQuestionOption o WHERE o.quizSlideQuestion.id = :quizSlideQuestionId "
            + "ORDER BY o.optionOrder ASC")
    List<QuizSlideQuestionOption> findByQuizSlideQuestionId(@Param("quizSlideQuestionId") String quizSlideQuestionId);
}
