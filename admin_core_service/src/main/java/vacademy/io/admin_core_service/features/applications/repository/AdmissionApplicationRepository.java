package vacademy.io.admin_core_service.features.applications.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AdmissionApplicationRepository extends JpaRepository<AdmissionApplication, String> {

    Optional<AdmissionApplication> findByOnboardingInstanceId(String onboardingInstanceId);

    /** Held while a decision or an answer is written, so the two cannot cross. In id order, so no deadlock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM AdmissionApplication a WHERE a.id IN :ids ORDER BY a.id")
    List<AdmissionApplication> lockAll(@Param("ids") Collection<String> ids);

    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext('application-number:' || :instituteId))", nativeQuery = true)
    Integer lockNumbers(@Param("instituteId") String instituteId);

    @Query("SELECT COALESCE(MAX(a.number), 0) FROM AdmissionApplication a WHERE a.instituteId = :instituteId")
    long lastNumber(@Param("instituteId") String instituteId);
}
