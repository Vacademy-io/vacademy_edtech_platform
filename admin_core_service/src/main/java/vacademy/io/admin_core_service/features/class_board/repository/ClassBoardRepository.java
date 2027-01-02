package vacademy.io.admin_core_service.features.class_board.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.class_board.entity.ClassBoard;

import java.util.List;
import java.util.Optional;

public interface ClassBoardRepository extends JpaRepository<ClassBoard, String> {

    Optional<ClassBoard> findByIdAndStatus(String id, String status);

    List<ClassBoard> findByInstituteIdAndPackageSessionIdAndStatusOrderByUpdatedAtDescCreatedAtDesc(
            String instituteId, String packageSessionId, String status);

    List<ClassBoard> findByPackageSessionIdAndStatusAndSharedWithLearnersTrueOrderByUpdatedAtDescCreatedAtDesc(
            String packageSessionId, String status);

    /** Timestamps come from the database clock, as in every other write here, so ordering is consistent. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            INSERT INTO class_board (id, institute_id, package_session_id, sub_org_id, name, status,
             shared_with_learners, version, created_by, updated_by, created_at, updated_at)
             VALUES (:id, :instituteId, :packageSessionId, CAST(:subOrgId AS varchar), :name, 'ACTIVE',
             :shared, 0, :userId, :userId, now(), now())
            """, nativeQuery = true)
    int insertBoard(@Param("id") String id,
            @Param("instituteId") String instituteId,
            @Param("packageSessionId") String packageSessionId,
            @Param("subOrgId") String subOrgId,
            @Param("name") String name,
            @Param("shared") boolean shared,
            @Param("userId") String userId);

    /**
     * The optimistic check and the bump in one statement: one row when the board is still at
     * {@code baseVersion}, none otherwise. The row stays locked until the transaction ends, so of
     * two saves from the same version the second waits, re-reads the version and matches nothing.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE class_board
             SET version = version + 1,
             updated_by = :userId,
             updated_at = now()
             WHERE id = :id
             AND version = :baseVersion
             AND status = 'ACTIVE'
            """, nativeQuery = true)
    int bumpVersionIfAt(@Param("id") String id,
            @Param("baseVersion") int baseVersion,
            @Param("userId") String userId);

    @Query(value = "SELECT b.version FROM class_board b WHERE b.id = :id AND b.status = 'ACTIVE'", nativeQuery = true)
    Optional<Integer> findActiveVersion(@Param("id") String id);

    /** A null name or flag leaves that column as it is. The version is not touched. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE class_board
             SET name = COALESCE(CAST(:name AS varchar), name),
             shared_with_learners = COALESCE(CAST(:shared AS boolean), shared_with_learners),
             updated_by = :userId,
             updated_at = now()
             WHERE id = :id
             AND status = 'ACTIVE'
            """, nativeQuery = true)
    int updateDetails(@Param("id") String id,
            @Param("name") String name,
            @Param("shared") Boolean shared,
            @Param("userId") String userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE class_board
             SET status = 'DELETED',
             updated_by = :userId,
             updated_at = now()
             WHERE id = :id
             AND status = 'ACTIVE'
            """, nativeQuery = true)
    int softDelete(@Param("id") String id, @Param("userId") String userId);
}
