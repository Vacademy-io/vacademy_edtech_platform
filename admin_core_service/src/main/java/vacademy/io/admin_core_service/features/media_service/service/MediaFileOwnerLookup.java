package vacademy.io.admin_core_service.features.media_service.service;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who a stored file belongs to, for the media service's per-person check on file links:
 * <ul>
 *   <li>{@code ownerUserIds}: learners whose assignment submission or checked copy it is;</li>
 *   <li>{@code ownerInstituteIds}: institutes those learners are enrolled in;</li>
 *   <li>{@code sessionInstituteIds}: institutes of the live classes whose recording it is;</li>
 *   <li>{@code courseInstituteIds}: institutes of the courses that show it as a video or a PDF.</li>
 * </ul>
 * Empty lists mean the file is not referenced in any of those places.
 */
@Service
public class MediaFileOwnerLookup {

    private static final String SQL = """
            with tracked as (
              select al.user_id from assignment_slide_tracked t
              join activity_log al on al.id = t.activity_id
              where t.checked_file_id = :f
                 or (',' || replace(coalesce(t.comma_separated_file_ids, ''), ' ', '') || ',') like '%,' || :f || ',%'
            ), sched as (
              select ls.institute_id from session_schedules s
              join live_session ls on ls.id = s.session_id
              where s.provider_recordings_json like '%' || :f || '%'
            ), vid as (
              select pi.institute_id from video v
              join slide sl on sl.source_id = v.id
              join chapter_to_slides cts on cts.slide_id = sl.id
              join chapter_package_session_mapping cpsm on cpsm.chapter_id = cts.chapter_id
              join package_session ps on ps.id = cpsm.package_session_id
              join package_institute pi on pi.package_id = ps.package_id
              where v.url = :f or v.published_url = :f
            ), doc as (
              select pi.institute_id from document_slide d
              join slide sl on sl.source_id = d.id
              join chapter_to_slides cts on cts.slide_id = sl.id
              join chapter_package_session_mapping cpsm on cpsm.chapter_id = cts.chapter_id
              join package_session ps on ps.id = cpsm.package_session_id
              join package_institute pi on pi.package_id = ps.package_id
              where d.type = 'PDF' and (d.data = :f or d.published_data = :f)
            )
            select 'ownerUserIds' as kind, user_id as id from tracked
            union all
            select 'ownerInstituteIds', m.institute_id from student_session_institute_group_mapping m
              where m.user_id in (select user_id from tracked)
            union all select 'sessionInstituteIds', institute_id from sched
            union all select 'courseInstituteIds', institute_id from vid
            union all select 'courseInstituteIds', institute_id from doc
            """;

    /** Enrolled in, or on the staff of, a batch whose lessons use the file (a partner's people included). */
    private static final String MEMBER_SQL = """
            with content as (
              select v.id from video v where v.url = :f or v.published_url = :f
              union
              select d.id from document_slide d where d.type = 'PDF' and (d.data = :f or d.published_data = :f)
            ), batch as (
              select distinct cpsm.package_session_id as id from content
              join slide sl on sl.source_id = content.id
              join chapter_to_slides cts on cts.slide_id = sl.id
              join chapter_package_session_mapping cpsm on cpsm.chapter_id = cts.chapter_id
            )
            select exists (select 1 from student_session_institute_group_mapping m
                           where m.user_id = :u and m.status = 'ACTIVE' and m.package_session_id in (select id from batch))
                or exists (select 1 from faculty_subject_package_session_mapping m
                           where m.user_id = :u and m.status = 'ACTIVE' and m.package_session_id in (select id from batch))
            """;

    private static final List<String> KINDS =
            List.of("ownerUserIds", "ownerInstituteIds", "sessionInstituteIds", "courseInstituteIds");

    private final NamedParameterJdbcTemplate jdbc;

    public MediaFileOwnerLookup(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Set<String>> lookup(String fileId) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        KINDS.forEach(k -> out.put(k, new LinkedHashSet<>()));
        if (fileId == null || !fileId.matches("[0-9a-fA-F-]{36}")) {
            return out;
        }
        jdbc.query(SQL, new MapSqlParameterSource("f", fileId), rs -> {
            String id = rs.getString("id");
            if (id != null && !id.isBlank()) {
                out.get(rs.getString("kind")).add(id);
            }
        });
        return out;
    }

    public boolean isCourseMember(String fileId, String userId) {
        if (fileId == null || !fileId.matches("[0-9a-fA-F-]{36}") || userId == null || userId.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject(MEMBER_SQL,
                new MapSqlParameterSource("f", fileId).addValue("u", userId.trim()), Boolean.class));
    }
}
