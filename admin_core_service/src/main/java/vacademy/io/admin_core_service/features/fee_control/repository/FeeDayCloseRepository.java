package vacademy.io.admin_core_service.features.fee_control.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.fee_control.entity.FeeDayClose;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface FeeDayCloseRepository extends JpaRepository<FeeDayClose, String> {

    Optional<FeeDayClose> findByIdAndInstituteId(String id, String instituteId);

    /** The close in force for one centre and day ({@code subOrgId} '' = the institute itself). */
    @Query("SELECT c FROM FeeDayClose c WHERE c.instituteId = :instituteId AND c.businessDate = :day "
            + "AND c.status = 'CLOSED' AND COALESCE(c.subOrgId, '') = :subOrgId")
    Optional<FeeDayClose> findClosed(@Param("instituteId") String instituteId,
                                     @Param("subOrgId") String subOrgId,
                                     @Param("day") LocalDate day);

    /** Centres whose day is closed, '' for the institute itself. One index lookup. */
    @Query("SELECT COALESCE(c.subOrgId, '') FROM FeeDayClose c WHERE c.instituteId = :instituteId "
            + "AND c.businessDate = :day AND c.status = 'CLOSED'")
    List<String> findClosedCentres(@Param("instituteId") String instituteId, @Param("day") LocalDate day);

    /** Closes (in force and reopened) of the institute in a date range, newest day first. */
    @Query("SELECT c FROM FeeDayClose c WHERE c.instituteId = :instituteId "
            + "AND c.businessDate >= :from AND c.businessDate <= :to "
            + "ORDER BY c.businessDate DESC, c.closedAt DESC")
    List<FeeDayClose> findInRange(@Param("instituteId") String instituteId,
                                  @Param("from") LocalDate from, @Param("to") LocalDate to);
}
