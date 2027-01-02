package vacademy.io.admin_core_service.features.content_scope.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;

import java.util.Collection;
import java.util.List;

/**
 * Read-only lookups for {@code ContentScopeGuard}: which batches a chapter is linked to, which
 * chapters hold a slide, and which institute owns a batch / subject / module / course. The
 * institute is always resolved here from the rows, never taken from a request parameter.
 */
@org.springframework.stereotype.Repository
public interface ContentScopeRepository extends Repository<Chapter, String> {

    /** One row of chapter_package_session_mapping with the institute that owns the batch. */
    interface ChapterLink {
        String getChapterId();

        String getBatchId();

        String getStatus();

        String getInstituteId();
    }

    /** One live link of a chapter, with the course it belongs to (status and creator). */
    interface ChapterCourse {
        String getChapterId();

        String getCourseId();

        String getCourseStatus();

        String getCreatedByUserId();

        String getInstituteId();
    }

    /** A batch and the institute that owns it. */
    interface BatchInstitute {
        String getBatchId();

        String getInstituteId();
    }

    /** One row of chapter_to_slides. */
    interface SlidePlacement {
        String getSlideId();

        String getChapterId();

        String getStatus();
    }

    /**
     * The chapters' live links. The filter matches the partial indexes on this table (they leave
     * DELETED rows out), so this is an index lookup.
     */
    @Query(value = """
            SELECT cpsm.chapter_id AS chapterId, cpsm.package_session_id AS batchId,
                   cpsm.status AS status, pi.institute_id AS instituteId
            FROM chapter_package_session_mapping cpsm
            JOIN package_session ps ON ps.id = cpsm.package_session_id
            JOIN package_institute pi ON pi.package_id = ps.package_id
            WHERE cpsm.chapter_id IN (:chapterIds)
              AND cpsm.status <> 'DELETED'
            """, nativeQuery = true)
    List<ChapterLink> findLiveChapterLinks(@Param("chapterIds") Collection<String> chapterIds);

    /**
     * The course (status, creator, institute) behind each live link of the chapters. Same live-link
     * filter as {@link #findLiveChapterLinks}, so it is the same index lookup plus a primary-key
     * join to the course.
     */
    @Query(value = """
            SELECT cpsm.chapter_id AS chapterId, p.id AS courseId, p.status AS courseStatus,
                   p.created_by_user_id AS createdByUserId, pi.institute_id AS instituteId
            FROM chapter_package_session_mapping cpsm
            JOIN package_session ps ON ps.id = cpsm.package_session_id
            JOIN package p ON p.id = ps.package_id
            JOIN package_institute pi ON pi.package_id = p.id
            WHERE cpsm.chapter_id IN (:chapterIds)
              AND cpsm.status <> 'DELETED'
            """, nativeQuery = true)
    List<ChapterCourse> findLiveChapterCourses(@Param("chapterIds") Collection<String> chapterIds);

    /** The chapters' deleted links: asked only for a chapter that has no live link left. */
    @Query(value = """
            SELECT cpsm.chapter_id AS chapterId, cpsm.package_session_id AS batchId,
                   cpsm.status AS status, pi.institute_id AS instituteId
            FROM chapter_package_session_mapping cpsm
            JOIN package_session ps ON ps.id = cpsm.package_session_id
            JOIN package_institute pi ON pi.package_id = ps.package_id
            WHERE cpsm.chapter_id IN (:chapterIds)
              AND (cpsm.status IS NULL OR cpsm.status = 'DELETED')
            """, nativeQuery = true)
    List<ChapterLink> findDeletedChapterLinks(@Param("chapterIds") Collection<String> chapterIds);

    @Query(value = """
            SELECT ps.id AS batchId, pi.institute_id AS instituteId
            FROM package_session ps
            JOIN package_institute pi ON pi.package_id = ps.package_id
            WHERE ps.id IN (:batchIds)
            """, nativeQuery = true)
    List<BatchInstitute> findBatchInstitutes(@Param("batchIds") Collection<String> batchIds);

    /** The chapters the slides sit in now (index lookup: the partial index leaves DELETED rows out). */
    @Query(value = """
            SELECT cts.slide_id AS slideId, cts.chapter_id AS chapterId, cts.status AS status
            FROM chapter_to_slides cts
            WHERE cts.slide_id IN (:slideIds)
              AND cts.status <> 'DELETED'
            """, nativeQuery = true)
    List<SlidePlacement> findLiveSlidePlacements(@Param("slideIds") Collection<String> slideIds);

    /**
     * The chapters the slides were deleted from: asked only for a slide with no live placement.
     * Starts from the slide row, so an id that is not a slide yet (a new slide) costs one
     * primary-key miss and never reads chapter_to_slides.
     */
    @Query(value = """
            SELECT cts.slide_id AS slideId, cts.chapter_id AS chapterId, cts.status AS status
            FROM slide s
            JOIN chapter_to_slides cts ON cts.slide_id = s.id
            WHERE s.id IN (:slideIds)
              AND (cts.status IS NULL OR cts.status = 'DELETED')
            """, nativeQuery = true)
    List<SlidePlacement> findDeletedSlidePlacements(@Param("slideIds") Collection<String> slideIds);

    /**
     * Chapters holding a live slide whose content row is one of {@code sourceIds}. The content row
     * (document_slide, video_slide, ...) is named by the client on every slide save, separately
     * from the slide id, so it is resolved to its chapters as well.
     */
    @Query(value = """
            SELECT DISTINCT cts.chapter_id
            FROM slide s
            JOIN chapter_to_slides cts ON cts.slide_id = s.id
            WHERE s.source_id IN (:sourceIds)
              AND s.status <> 'DELETED'
              AND cts.status <> 'DELETED'
            """, nativeQuery = true)
    List<String> findChapterIdsBySourceIds(@Param("sourceIds") Collection<String> sourceIds);

    /** Of {@code instituteIds}, those that use any of the subjects. */
    @Query(value = """
            SELECT DISTINCT pi.institute_id
            FROM subject_session ss
            JOIN package_session ps ON ps.id = ss.session_id
            JOIN package_institute pi ON pi.package_id = ps.package_id
            WHERE ss.subject_id IN (:subjectIds)
              AND pi.institute_id IN (:instituteIds)
            """, nativeQuery = true)
    List<String> findInstituteIdsBySubjectIds(@Param("subjectIds") Collection<String> subjectIds,
            @Param("instituteIds") Collection<String> instituteIds);

    /** Of {@code instituteIds}, those that use any of the modules. */
    @Query(value = """
            SELECT DISTINCT pi.institute_id
            FROM subject_module_mapping smm
            JOIN subject_session ss ON ss.subject_id = smm.subject_id
            JOIN package_session ps ON ps.id = ss.session_id
            JOIN package_institute pi ON pi.package_id = ps.package_id
            WHERE smm.module_id IN (:moduleIds)
              AND pi.institute_id IN (:instituteIds)
            """, nativeQuery = true)
    List<String> findInstituteIdsByModuleIds(@Param("moduleIds") Collection<String> moduleIds,
            @Param("instituteIds") Collection<String> instituteIds);

    /**
     * Institutes in which the user holds an active faculty mapping on a batch: the only ones where
     * they can be branch-scoped, so every check starts here (one lookup on the user_id index, empty
     * for most admins). It also bounds the subject / module lookups above, since a shared row (the
     * DEFAULT subject) belongs to every institute.
     */
    @Query(value = """
            SELECT DISTINCT pi.institute_id
            FROM faculty_subject_package_session_mapping f
            JOIN package_session ps ON ps.id IN (f.access_id, f.package_session_id)
            JOIN package_institute pi ON pi.package_id = ps.package_id
            WHERE f.user_id = :userId
              AND f.status = 'ACTIVE'
            """, nativeQuery = true)
    List<String> findInstituteIdsWithFacultyMappings(@Param("userId") String userId);

    @Query(value = """
            SELECT DISTINCT pi.institute_id
            FROM package_institute pi
            WHERE pi.package_id IN (:courseIds)
            """, nativeQuery = true)
    List<String> findInstituteIdsByCourseIds(@Param("courseIds") Collection<String> courseIds);
}
