package vacademy.io.assessment_service.features.question_core.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.assessment_service.features.question_core.entity.Option;

import java.util.List;

public interface OptionRepository extends JpaRepository<Option, String> {

    List<Option> findByQuestionId(String questionId);

    /**
     * Option ids in the order they were written, for rows with no option_order: they share one
     * created_on and have random ids, so the table's physical order is what is left of it.
     */
    @Query(value = "select id from option where question_id = :questionId order by option_order nulls last, ctid",
            nativeQuery = true)
    List<String> findIdsInWrittenOrder(@Param("questionId") String questionId);
}
