package vacademy.io.admin_core_service.features.fee_control.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.fee_control.entity.FeePeriodLock;

import java.util.List;

@Repository
public interface FeePeriodLockRepository extends JpaRepository<FeePeriodLock, String> {

    /** Every lock the institute ever set, newest first. */
    List<FeePeriodLock> findTop100ByInstituteIdOrderByCreatedAtDesc(String instituteId);

    /** The locks in force, the one that reaches furthest first. */
    List<FeePeriodLock> findByInstituteIdAndReleasedAtIsNullOrderByLockedThroughDesc(String instituteId);
}
