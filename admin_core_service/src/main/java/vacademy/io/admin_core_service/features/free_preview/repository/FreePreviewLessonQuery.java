package vacademy.io.admin_core_service.features.free_preview.repository;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;

/** Reads lessons with what a preview needs of them. Only lessons a learner can see are returned. */
@Repository
public class FreePreviewLessonQuery {

    /**
     * A lesson of a course. {@code content} is the published video address or file id, PDF file
     * id, or document body; an unpublished edit (UNSYNC) is never returned.
     */
    public record Lesson(String slideId, String title, String sourceType, String documentType,
                         String chapterId, String chapterName, Integer slideOrder,
                         String content, Long durationMillis, Integer totalPages) {
    }

    public record Course(String packageId, String name, String imageFileId) {
    }

    public record Locked(String title, String sourceType, String documentType) {
    }

    private static final String VISIBLE_LESSONS = """
              FROM package_session ps
              JOIN chapter_package_session_mapping cpsm
                ON cpsm.package_session_id = ps.id AND cpsm.status = 'ACTIVE'
              JOIN chapter c ON c.id = cpsm.chapter_id AND c.status = 'ACTIVE'
              JOIN chapter_to_slides cs ON cs.chapter_id = c.id AND cs.status IN ('PUBLISHED', 'UNSYNC')
              JOIN slide s ON s.id = cs.slide_id AND s.status IN ('PUBLISHED', 'UNSYNC')
              LEFT JOIN video v ON s.source_type = 'VIDEO' AND v.id = s.source_id
              LEFT JOIN document_slide d ON s.source_type = 'DOCUMENT' AND d.id = s.source_id
              LEFT JOIN audio_slide a ON s.source_type = 'AUDIO' AND a.id = s.source_id
              LEFT JOIN scorm_slide sc ON s.source_type = 'SCORM' AND sc.id = s.source_id
             WHERE ps.package_id = :packageId
               AND ps.status IN ('ACTIVE', 'HIDDEN')
            """;

    private static final RowMapper<Lesson> LESSON = (rs, i) -> new Lesson(
            rs.getString("slide_id"), rs.getString("title"), rs.getString("source_type"),
            rs.getString("document_type"), rs.getString("chapter_id"), rs.getString("chapter_name"),
            (Integer) rs.getObject("slide_order"), rs.getString("content"),
            rs.getObject("duration") == null ? null : rs.getLong("duration"),
            (Integer) rs.getObject("total_pages"));

    private final NamedParameterJdbcTemplate jdbc;

    public FreePreviewLessonQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The given lessons, in course order. Ids that are not visible lessons of the course are left out. */
    public List<Lesson> lessons(String packageId, Collection<String> slideIds, boolean withContent) {
        if (slideIds.isEmpty()) return List.of();
        // A document body can be large, so lists ask for everything but the content.
        String content = withContent
                ? """
                  CASE s.source_type
                       WHEN 'VIDEO'
                       THEN COALESCE(NULLIF(v.published_url, ''), CASE WHEN s.status = 'PUBLISHED' THEN v.url END)
                       WHEN 'AUDIO'
                       THEN COALESCE(NULLIF(a.external_url, ''), NULLIF(a.published_audio_file_id, ''),
                                     CASE WHEN s.status = 'PUBLISHED' THEN NULLIF(a.audio_file_id, '') END)
                       WHEN 'SCORM'
                       THEN COALESCE(NULLIF(sc.launch_url, ''), CASE WHEN sc.launch_path LIKE 'http%' THEN sc.launch_path END)
                       ELSE d.published_data END"""
                : "CAST(NULL AS text)";
        String sql = """
                SELECT * FROM (
                    SELECT DISTINCT ON (s.id)
                           s.id AS slide_id, s.title, s.source_type, d.type AS document_type,
                           c.id AS chapter_id, c.chapter_name, cpsm.chapter_order, cs.slide_order,
                """ + content + """
                 AS content,
                           COALESCE(v.published_video_length, v.video_length, a.published_audio_length_in_millis, a.audio_length_in_millis) AS duration,
                           COALESCE(d.published_document_total_pages, d.total_pages) AS total_pages
                """ + VISIBLE_LESSONS + """
                       AND s.id IN (:slideIds)
                     ORDER BY s.id, cpsm.chapter_order NULLS LAST, cs.slide_order NULLS LAST
                ) l ORDER BY l.chapter_order NULLS LAST, l.chapter_id, l.slide_order NULLS LAST
                """;
        return jdbc.query(sql, new MapSqlParameterSource("packageId", packageId).addValue("slideIds", slideIds), LESSON);
    }

    /** A lesson as the admin picks it: where it sits, and nothing of its content. */
    public record Choice(String slideId, String title, String sourceType, String documentType,
                         String chapterId, String chapterName, String moduleName, String subjectName,
                         Long durationMillis, Integer totalPages) {
    }

    /** Every visible lesson of one batch of the course, in the order learners see them. */
    public List<Choice> choices(String packageId, String packageSessionId) {
        String sql = """
                SELECT * FROM (
                    SELECT DISTINCT ON (s.id)
                           s.id, s.title, s.source_type, d.type AS document_type, c.id AS chapter_id, c.chapter_name,
                           m.module_name, sub.subject_name, ss.subject_order, smm.module_order, cpsm.chapter_order, cs.slide_order,
                           COALESCE(v.published_video_length, v.video_length, a.published_audio_length_in_millis, a.audio_length_in_millis) AS duration,
                           COALESCE(d.published_document_total_pages, d.total_pages) AS total_pages
                      FROM package_session ps
                      JOIN chapter_package_session_mapping cpsm
                        ON cpsm.package_session_id = ps.id AND cpsm.status = 'ACTIVE'
                      JOIN chapter c ON c.id = cpsm.chapter_id AND c.status = 'ACTIVE'
                      JOIN chapter_to_slides cs ON cs.chapter_id = c.id AND cs.status IN ('PUBLISHED', 'UNSYNC')
                      JOIN slide s ON s.id = cs.slide_id AND s.status IN ('PUBLISHED', 'UNSYNC')
                      JOIN module_chapter_mapping mcm ON mcm.chapter_id = c.id
                      JOIN modules m ON m.id = mcm.module_id AND m.status = 'ACTIVE'
                      JOIN subject_module_mapping smm ON smm.module_id = m.id
                      JOIN subject_session ss ON ss.subject_id = smm.subject_id AND ss.session_id = ps.id
                      JOIN subject sub ON sub.id = ss.subject_id AND sub.status = 'ACTIVE'
                      LEFT JOIN video v ON s.source_type = 'VIDEO' AND v.id = s.source_id
                      LEFT JOIN document_slide d ON s.source_type = 'DOCUMENT' AND d.id = s.source_id
                      LEFT JOIN audio_slide a ON s.source_type = 'AUDIO' AND a.id = s.source_id
                     WHERE ps.package_id = :packageId AND ps.id = :packageSessionId
                     ORDER BY s.id, ss.subject_order NULLS LAST, smm.module_order NULLS LAST,
                              cpsm.chapter_order NULLS LAST, cs.slide_order NULLS LAST
                ) l ORDER BY l.subject_order NULLS LAST, l.subject_name, l.module_order NULLS LAST, l.module_name,
                             l.chapter_order NULLS LAST, l.chapter_id, l.slide_order NULLS LAST
                """;
        return jdbc.query(sql, new MapSqlParameterSource("packageId", packageId).addValue("packageSessionId", packageSessionId),
                (rs, i) -> new Choice(rs.getString("id"), rs.getString("title"), rs.getString("source_type"),
                        rs.getString("document_type"), rs.getString("chapter_id"), rs.getString("chapter_name"),
                        rs.getString("module_name"), rs.getString("subject_name"),
                        rs.getObject("duration") == null ? null : rs.getLong("duration"),
                        (Integer) rs.getObject("total_pages")));
    }

    /** The lessons that follow this one in its chapter and are not free: what enrolling opens next. */
    public List<Locked> lockedAfter(String packageId, Lesson lesson, int limit) {
        if (lesson.slideOrder() == null) return List.of();
        String sql = """
                SELECT title, source_type, document_type FROM (
                    SELECT DISTINCT ON (s.id) s.id, s.title, s.source_type, d.type AS document_type, cs.slide_order
                """ + VISIBLE_LESSONS + """
                       AND c.id = :chapterId AND cs.slide_order > :slideOrder
                       AND NOT EXISTS (SELECT 1 FROM course_free_preview fp
                                        WHERE fp.package_id = :packageId AND fp.slide_id = s.id)
                     ORDER BY s.id, cs.slide_order
                ) n ORDER BY slide_order LIMIT :limit
                """;
        return jdbc.query(sql, new MapSqlParameterSource("packageId", packageId)
                        .addValue("chapterId", lesson.chapterId())
                        .addValue("slideOrder", lesson.slideOrder())
                        .addValue("limit", limit),
                (rs, i) -> new Locked(rs.getString(1), rs.getString(2), rs.getString(3)));
    }

    /** True when the course is live and on the public catalogue of some institute. */
    public boolean isPublic(String packageId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM package p
                 WHERE p.id = :packageId AND p.status = 'ACTIVE' AND p.is_course_published_to_catalaouge = true
                """, new MapSqlParameterSource("packageId", packageId), Integer.class);
        return n != null && n > 0;
    }

    /** The institute's public courses that have a free lesson. */
    public List<Course> coursesWithPreviews(String instituteId, int limit) {
        return jdbc.query("""
                SELECT p.id, p.package_name, COALESCE(NULLIF(p.course_preview_image_media_id, ''), p.thumbnail_file_id) AS image
                  FROM package p
                 WHERE p.status = 'ACTIVE' AND p.is_course_published_to_catalaouge = true
                   AND EXISTS (SELECT 1 FROM course_free_preview fp
                                WHERE fp.package_id = p.id AND fp.institute_id = :instituteId)
                 ORDER BY p.created_at DESC LIMIT :limit
                """, new MapSqlParameterSource("instituteId", instituteId).addValue("limit", limit),
                (rs, i) -> new Course(rs.getString(1), rs.getString(2), rs.getString(3)));
    }

    /** {page visitors, preview visitors, leads, leads that enrolled} since the given time. */
    public long[] funnel(String instituteId, String packageId, Timestamp since) {
        MapSqlParameterSource p = new MapSqlParameterSource("instituteId", instituteId)
                .addValue("packageId", packageId).addValue("since", since);
        return jdbc.queryForObject("""
                SELECT
                  (SELECT COUNT(DISTINCT e.visitor_hash) FROM catalogue_page_event e
                    WHERE e.institute_id = :instituteId AND e.created_at >= :since
                      AND e.event_type = 'COURSE_VIEW' AND e.entity_id = :packageId),
                  (SELECT COUNT(DISTINCT e.visitor_hash) FROM catalogue_page_event e
                    WHERE e.institute_id = :instituteId AND e.created_at >= :since
                      AND e.event_type = 'PREVIEW' AND e.entity_id = :packageId),
                  (SELECT COUNT(*) FROM audience_response ar JOIN audience a ON a.id = ar.audience_id
                    WHERE a.institute_id = :instituteId AND ar.source_type = 'FREE_PREVIEW'
                      AND ar.source_id = :packageId AND ar.created_at >= :since),
                  (SELECT COUNT(DISTINCT ar.user_id) FROM audience_response ar JOIN audience a ON a.id = ar.audience_id
                    WHERE a.institute_id = :instituteId AND ar.source_type = 'FREE_PREVIEW'
                      AND ar.source_id = :packageId AND ar.created_at >= :since
                      AND EXISTS (SELECT 1 FROM student_session_institute_group_mapping m
                                    JOIN package_session ps ON ps.id = m.package_session_id
                                   WHERE m.user_id = ar.user_id AND ps.package_id = :packageId AND m.status = 'ACTIVE'))
                """, p, (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)});
    }
}
