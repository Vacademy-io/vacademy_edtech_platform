package vacademy.io.assessment_service.features.assessment.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import vacademy.io.assessment_service.features.assessment.entity.Section;

import java.util.Collection;
import java.util.List;

public interface SectionRepository extends CrudRepository<Section, String> {

    List<Section> findByAssessmentIdAndStatusNotIn(String assessmentId, List<String> status);

    /**
     * The sections that have one of these ids, in one statement, whichever tests they belong to. Each
     * comes with what {@code findById} loads with a section, so that nothing is read after it: its
     * description, and its test with the texts, the notification settings and the batches of that.
     */
    @Query("""
            select s from Section s
            left join fetch s.description
            left join fetch s.assessment a
            left join fetch a.about
            left join fetch a.instructions
            left join fetch a.registrationInstructions
            left join fetch a.assessmentNotificationMetadata
            left join fetch a.batchRegistrations
            where s.id in :ids
            """)
    List<Section> findAllWithTestByIdIn(@Param("ids") Collection<String> ids);
}