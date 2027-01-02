package vacademy.io.admin_core_service.features.billing_profile.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.billing_profile.entity.BillingProfile;

import java.util.List;
import java.util.Optional;

@Repository
public interface BillingProfileRepository extends JpaRepository<BillingProfile, String> {

    List<BillingProfile> findByInstituteIdAndStatusNotOrderByCreatedAtAsc(String instituteId, String status);

    Optional<BillingProfile> findByIdAndInstituteId(String id, String instituteId);

    /** The institute's active default profile, if it has one. */
    @Query("SELECT p FROM BillingProfile p WHERE p.instituteId = :instituteId "
            + "AND p.defaultProfile = true AND p.status = 'ACTIVE'")
    Optional<BillingProfile> findActiveDefault(@Param("instituteId") String instituteId);

    /** The active profile assigned to a centre of this institute, if any. */
    @Query("SELECT p FROM BillingProfile p, BillingProfileCentre c "
            + "WHERE c.subOrgId = :subOrgId AND c.instituteId = :instituteId "
            + "AND p.id = c.billingProfileId AND p.instituteId = :instituteId AND p.status = 'ACTIVE'")
    Optional<BillingProfile> findActiveForCentre(@Param("instituteId") String instituteId,
                                                 @Param("subOrgId") String subOrgId);

    @Query("SELECT COUNT(p) FROM BillingProfile p WHERE p.instituteId = :instituteId AND p.status = 'ACTIVE'")
    long countActive(@Param("instituteId") String instituteId);

    @Query("SELECT COUNT(p) FROM BillingProfile p WHERE p.instituteId = :instituteId "
            + "AND p.status <> 'DELETED' AND LOWER(p.numberPrefix) = LOWER(:prefix) AND p.id <> :exceptId")
    long countOthersWithPrefix(@Param("instituteId") String instituteId, @Param("prefix") String prefix,
                               @Param("exceptId") String exceptId);

    boolean existsByInstituteIdAndSeriesKey(String instituteId, String seriesKey);
}
