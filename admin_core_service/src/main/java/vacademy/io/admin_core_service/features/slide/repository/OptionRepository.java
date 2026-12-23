package vacademy.io.admin_core_service.features.slide.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.slide.entity.Option;

import java.util.Collection;
import java.util.List;

public interface OptionRepository extends JpaRepository<Option, String> {

    /** Of these ids, those of stored options that are not options of this question slide. */
    @Query("SELECT o.id FROM Option o WHERE o.id IN :ids "
            + "AND (o.questionSlide.id IS NULL OR o.questionSlide.id <> :questionSlideId)")
    List<String> findIdsNotOfQuestionSlide(@Param("ids") Collection<String> ids,
                                           @Param("questionSlideId") String questionSlideId);
}
