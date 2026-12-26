package vacademy.io.admin_core_service.features.class_notes.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecord;

import java.util.List;
import java.util.Optional;

public interface ClassRecordRepository extends JpaRepository<ClassRecord, String> {

    Optional<ClassRecord> findByPackageSessionIdAndSlideId(String packageSessionId, String slideId);

    List<ClassRecord> findByPackageSessionIdIn(java.util.Collection<String> packageSessionIds);

    @Query(value = """
            SELECT r.* FROM class_record r
             WHERE r.institute_id = :instituteId
             AND r.package_session_id = :packageSessionId
             ORDER BY r.last_taught_at DESC NULLS LAST, r.created_at DESC
            """, nativeQuery = true)
    List<ClassRecord> findForBatchNewestTaughtFirst(@Param("instituteId") String instituteId,
            @Param("packageSessionId") String packageSessionId);

    /**
     * Creates the record for a batch and lecture unless one exists. Two teachers pressing
     * Teach at the same moment both end up on the one row; the caller reads it back.
     */
    @Modifying
    @Query(value = """
            INSERT INTO class_record (id, institute_id, package_session_id, slide_id, chapter_id, sub_org_id,
             position_index, position_slide, total_slides, max_slide_reached, shared_with_learners,
             created_at, updated_at)
             VALUES (:id, :instituteId, :packageSessionId, :slideId, CAST(:chapterId AS varchar),
             CAST(:subOrgId AS varchar), 0, 0, CAST(:totalSlides AS integer), 0, :shared, now(), now())
             ON CONFLICT (package_session_id, slide_id) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("id") String id,
            @Param("instituteId") String instituteId,
            @Param("packageSessionId") String packageSessionId,
            @Param("slideId") String slideId,
            @Param("chapterId") String chapterId,
            @Param("subOrgId") String subOrgId,
            @Param("totalSlides") Integer totalSlides,
            @Param("shared") boolean shared);
}
