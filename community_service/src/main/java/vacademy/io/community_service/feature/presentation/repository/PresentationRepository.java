package vacademy.io.community_service.feature.presentation.repository;


import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.community_service.feature.presentation.entity.Presentation;

import java.util.List;

public interface PresentationRepository extends JpaRepository<Presentation, String> {

    List<Presentation> findAllByInstituteIdAndStatusIn(String instituteId, List<String> status);

    /**
     * The institute of a deck, read by the primary key and without the slides: no entry for a deck
     * that is not stored, one null entry for a deck without an institute.
     */
    @Query("SELECT p.instituteId FROM Presentation p WHERE p.id = :presentationId")
    List<String> findInstituteOfDeck(@Param("presentationId") String presentationId);
}
