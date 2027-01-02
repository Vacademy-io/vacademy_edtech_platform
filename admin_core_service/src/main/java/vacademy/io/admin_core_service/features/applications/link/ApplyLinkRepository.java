package vacademy.io.admin_core_service.features.applications.link;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ApplyLinkRepository extends JpaRepository<ApplyLink, String> {

    Optional<ApplyLink> findByCode(String code);

    /** Held while applying, so a double tap starts one application. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM ApplyLink l WHERE l.code = :code")
    Optional<ApplyLink> lockByCode(@Param("code") String code);

    @Query("SELECT l.code FROM ApplyLink l WHERE l.responseId = :responseId AND l.intakeId = :intakeId")
    Optional<String> findCode(@Param("responseId") String responseId, @Param("intakeId") String intakeId);

    /** Two senders asking at once get the same link. */
    @Modifying
    @Query(value = """
            INSERT INTO admission_apply_link (id, institute_id, intake_id, response_id, code)
            VALUES (CAST(gen_random_uuid() AS varchar), :instituteId, :intakeId, :responseId, :code)
            ON CONFLICT (response_id, intake_id) DO NOTHING
            """, nativeQuery = true)
    void insertIfMissing(@Param("instituteId") String instituteId, @Param("intakeId") String intakeId,
                         @Param("responseId") String responseId, @Param("code") String code);

    @Modifying
    @Query("UPDATE ApplyLink l SET l.firstOpenedAt = CURRENT_TIMESTAMP WHERE l.id = :id AND l.firstOpenedAt IS NULL")
    void markOpened(@Param("id") String id);
}
