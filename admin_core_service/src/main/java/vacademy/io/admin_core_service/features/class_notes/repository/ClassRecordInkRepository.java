package vacademy.io.admin_core_service.features.class_notes.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecordInk;

import java.util.List;

public interface ClassRecordInkRepository extends JpaRepository<ClassRecordInk, String> {

    List<ClassRecordInk> findByRecordIdOrderByPageKeyAsc(String recordId);

    /** One row per record and deck slide; saving again replaces the strokes. */
    @Modifying
    @Query(value = """
            INSERT INTO class_record_ink (id, record_id, page_key, strokes_json, updated_by, updated_at)
             VALUES (:id, :recordId, :pageKey, :strokesJson, :updatedBy, now())
             ON CONFLICT (record_id, page_key) DO UPDATE
             SET strokes_json = EXCLUDED.strokes_json,
             updated_by = EXCLUDED.updated_by,
             updated_at = now()
            """, nativeQuery = true)
    void upsert(@Param("id") String id,
            @Param("recordId") String recordId,
            @Param("pageKey") int pageKey,
            @Param("strokesJson") String strokesJson,
            @Param("updatedBy") String updatedBy);
}
