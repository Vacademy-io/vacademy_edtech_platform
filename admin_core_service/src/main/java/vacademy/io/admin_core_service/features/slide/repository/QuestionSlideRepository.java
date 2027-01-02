package vacademy.io.admin_core_service.features.slide.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.slide.entity.QuestionSlide;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface QuestionSlideRepository extends JpaRepository<QuestionSlide, String> {

        @Query("SELECT qs FROM QuestionSlide qs " +
                        "LEFT JOIN FETCH qs.textData " +
                        "LEFT JOIN FETCH qs.parentRichText " +
                        "LEFT JOIN FETCH qs.explanationTextData " +
                        "LEFT JOIN FETCH qs.options " +
                        "WHERE qs.id = :id")
        Optional<QuestionSlide> findByIdWithText(@Param("id") String id);

        /**
         * Of these ids, those of stored texts that neither this question slide nor one of its options
         * points to.
         */
        @Query("SELECT t.id FROM RichTextData t WHERE t.id IN :ids "
                        + "AND NOT EXISTS (SELECT 1 FROM QuestionSlide s WHERE s.id = :questionSlideId "
                        + "AND (s.parentRichText.id = t.id OR s.textData.id = t.id OR s.explanationTextData.id = t.id)) "
                        + "AND NOT EXISTS (SELECT 1 FROM Option o WHERE o.questionSlide.id = :questionSlideId "
                        + "AND (o.text.id = t.id OR o.explanationTextData.id = t.id))")
        List<String> findTextIdsNotOfSlide(@Param("ids") Collection<String> ids,
                                           @Param("questionSlideId") String questionSlideId);
}
