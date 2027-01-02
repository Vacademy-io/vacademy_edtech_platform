package vacademy.io.admin_core_service.features.class_notes.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecord;

import java.util.Collection;
import java.util.List;

/**
 * Read-only lookups for the teacher's "Continue teaching" card. Three queries, each for a whole
 * set of rows, so the card costs the same whether it shows one lecture or eight.
 */
@org.springframework.stereotype.Repository
public interface ClassContinueRepository extends Repository<ClassRecord, String> {

    /** A class record the caller has taught, with its batch's course, level and session. */
    interface TaughtRecord {
        String getRecordId();

        String getBatchId();

        String getSlideId();

        String getRecordChapterId();

        Integer getPositionIndex();

        Integer getPositionSlide();

        Integer getTotalSlides();

        Integer getMaxSlideReached();

        Boolean getSharedWithLearners();

        Object getLastTaughtAt();

        String getCourseId();

        String getCourseName();

        String getLevelId();

        String getLevelName();

        String getSessionId();

        String getSessionName();
    }

    /** Where a record's lecture sits in its own batch: chapter, and the module and subject that lead to it. */
    interface RecordPlacement {
        String getRecordId();

        String getChapterId();

        String getChapterName();

        String getModuleId();

        String getModuleName();

        String getSubjectId();

        String getSubjectName();

        String getSlideTitle();

        String getSlideType();

        String getDocumentType();
    }

    /** One slide of a module as a batch sees it. Rows arrive in the order the slide list shows them. */
    interface ModuleSlide {
        String getBatchId();

        String getModuleId();

        String getChapterId();

        String getChapterName();

        String getSlideId();

        String getSlideTitle();

        String getSlideType();

        String getDocumentType();

        String getSlideStatus();
    }

    /**
     * The records of the institute that have a sitting by this teacher, the one they taught most
     * recently first. Batches that are no longer active are left out.
     */
    @Query(value = """
            SELECT r.id AS recordId, r.package_session_id AS batchId, r.slide_id AS slideId,
                   r.chapter_id AS recordChapterId, r.position_index AS positionIndex,
                   r.position_slide AS positionSlide, r.total_slides AS totalSlides,
                   r.max_slide_reached AS maxSlideReached, r.shared_with_learners AS sharedWithLearners,
                   COALESCE(r.last_taught_at, mine.last_at) AS lastTaughtAt,
                   p.id AS courseId, p.package_name AS courseName,
                   l.id AS levelId, l.level_name AS levelName,
                   se.id AS sessionId, se.session_name AS sessionName
            FROM class_record r
            JOIN (
                SELECT st.record_id, MAX(COALESCE(st.ended_at, st.started_at)) AS last_at
                FROM class_record_sitting st
                WHERE st.teacher_user_id = :userId
                GROUP BY st.record_id
            ) mine ON mine.record_id = r.id
            JOIN package_session ps ON ps.id = r.package_session_id AND ps.status = 'ACTIVE'
            JOIN package p ON p.id = ps.package_id
            LEFT JOIN level l ON l.id = ps.level_id
            LEFT JOIN session se ON se.id = ps.session_id
            WHERE r.institute_id = :instituteId
              AND EXISTS (
                  SELECT 1 FROM package_institute pi
                  WHERE pi.package_id = p.id AND pi.institute_id = :instituteId
              )
            ORDER BY mine.last_at DESC, r.id
            LIMIT :cap
            """, nativeQuery = true)
    List<TaughtRecord> findTaughtBy(@Param("userId") String userId,
            @Param("instituteId") String instituteId,
            @Param("cap") int cap);

    /**
     * The lecture of each record as its own batch reaches it now: the slide still in a chapter,
     * that chapter still linked to the batch, and a module and subject of that batch above it.
     * A record whose lecture was removed from the batch has no row. When more than one path
     * exists the first row per record is the one to use: the chapter the record was created
     * under, then the batch's first subject and module.
     */
    @Query(value = """
            SELECT r.id AS recordId, c.id AS chapterId, c.chapter_name AS chapterName,
                   m.id AS moduleId, m.module_name AS moduleName,
                   sub.id AS subjectId, sub.subject_name AS subjectName,
                   s.title AS slideTitle, s.source_type AS slideType, ds.type AS documentType
            FROM class_record r
            JOIN slide s ON s.id = r.slide_id AND s.status <> 'DELETED'
            JOIN chapter_to_slides cts ON cts.slide_id = s.id AND cts.status <> 'DELETED'
            JOIN chapter c ON c.id = cts.chapter_id AND c.status <> 'DELETED'
            JOIN chapter_package_session_mapping cpsm ON cpsm.chapter_id = c.id
                 AND cpsm.package_session_id = r.package_session_id AND cpsm.status <> 'DELETED'
            JOIN module_chapter_mapping mcm ON mcm.chapter_id = c.id
            JOIN modules m ON m.id = mcm.module_id AND m.status <> 'DELETED'
            JOIN subject_module_mapping smm ON smm.module_id = m.id
            JOIN subject sub ON sub.id = smm.subject_id AND sub.status <> 'DELETED'
            JOIN subject_session ss ON ss.subject_id = sub.id AND ss.session_id = r.package_session_id
            LEFT JOIN document_slide ds ON s.source_type = 'DOCUMENT' AND ds.id = s.source_id
            WHERE r.id IN (:recordIds)
            ORDER BY r.id,
                     CASE WHEN c.id = r.chapter_id THEN 0 ELSE 1 END,
                     ss.subject_order ASC NULLS LAST, smm.module_order ASC NULLS LAST,
                     sub.id, m.id, c.id
            """, nativeQuery = true)
    List<RecordPlacement> findPlacements(@Param("recordIds") Collection<String> recordIds);

    /**
     * The slides of the given modules that the given batches can see, limited to documents Teach
     * can open plus the named current lectures, in display order: chapters as the batch orders
     * them (chapter_order, unset last, then oldest first), and inside a chapter the slide list
     * order (unset slide_order first, then slide_order, then newest first), which is
     * SlideService.renderOrderComparator. The module and batch lists are crossed, so the caller
     * keeps only the pairs it asked about.
     */
    @Query(value = """
            SELECT cpsm.package_session_id AS batchId, mcm.module_id AS moduleId,
                   c.id AS chapterId, c.chapter_name AS chapterName,
                   s.id AS slideId, s.title AS slideTitle, s.source_type AS slideType,
                   ds.type AS documentType, s.status AS slideStatus
            FROM chapter_package_session_mapping cpsm
            JOIN chapter c ON c.id = cpsm.chapter_id AND c.status <> 'DELETED'
            JOIN module_chapter_mapping mcm ON mcm.chapter_id = c.id AND mcm.module_id IN (:moduleIds)
            JOIN chapter_to_slides cts ON cts.chapter_id = c.id AND cts.status <> 'DELETED'
            JOIN slide s ON s.id = cts.slide_id AND s.status <> 'DELETED'
            LEFT JOIN document_slide ds ON s.source_type = 'DOCUMENT' AND ds.id = s.source_id
            WHERE cpsm.package_session_id IN (:batchIds)
              AND cpsm.status <> 'DELETED'
              AND (s.id IN (:currentSlideIds) OR ds.type IN (:teachableTypes))
            ORDER BY cpsm.package_session_id, mcm.module_id,
                     cpsm.chapter_order ASC NULLS LAST, c.created_at ASC, c.id,
                     cts.slide_order IS NOT NULL, cts.slide_order, s.created_at DESC, s.id
            """, nativeQuery = true)
    List<ModuleSlide> findModuleSlides(@Param("batchIds") Collection<String> batchIds,
            @Param("moduleIds") Collection<String> moduleIds,
            @Param("currentSlideIds") Collection<String> currentSlideIds,
            @Param("teachableTypes") Collection<String> teachableTypes);
}
