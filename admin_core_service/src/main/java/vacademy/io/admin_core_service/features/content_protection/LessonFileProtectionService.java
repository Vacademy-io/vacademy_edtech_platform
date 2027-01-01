package vacademy.io.admin_core_service.features.content_protection;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Finds the uploaded videos and PDFs that lessons use and asks the media service to put them behind
 * signed, expiring links. Slides are saved from many places (editor, bulk upload, copy, live class,
 * content library), so this looks at the saved slides instead of hooking each of them.
 *
 * <p>{@code lesson-files.protect.institutes}: comma-separated institute ids, {@code *} for all, empty
 * for off. A file that is also a course's public intro is left open: signed-out visitors watch it.
 */
@Slf4j
@Service
public class LessonFileProtectionService {

    static final int CALL_SIZE = 10;
    static final int MAX_ATTEMPTS = 5;

    private static final String CANDIDATES = """
            with used as (
              select v.url as f, v.id as content_id from video v where v.source_type = 'FILE_ID'
              union select v.published_url, v.id from video v where v.source_type = 'FILE_ID'
              union select d.data, d.id from document_slide d where d.type = 'PDF'
              union select d.published_data, d.id from document_slide d where d.type = 'PDF'
            )
            select distinct u.f from used u
            where u.f ~ '^[0-9a-fA-F-]{36}$'
              and not exists (select 1 from lesson_file_protection p where p.file_id = u.f
                    and (p.status not in ('failed', 'missing') or p.attempts >= :maxAttempts
                         or p.updated_at > now() - interval '10 minutes'))
              and not exists (select 1 from package pk where pk.course_media_id = u.f)
              and (:all or exists (
                    select 1 from slide s
                    join chapter_to_slides c on c.slide_id = s.id
                    join chapter_package_session_mapping m on m.chapter_id = c.chapter_id
                    join package_session ps on ps.id = m.package_session_id
                    join package_institute pi on pi.package_id = ps.package_id
                    where s.source_id = u.content_id and pi.institute_id in (:institutes)))
            limit :max
            """;

    private static final String REMEMBER = """
            insert into lesson_file_protection (file_id, status) values (:f, :status)
            on conflict (file_id) do update set status = excluded.status,
                attempts = lesson_file_protection.attempts + 1, updated_at = now()
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final MediaService mediaService;
    private final List<String> institutes;

    public LessonFileProtectionService(NamedParameterJdbcTemplate jdbc, MediaService mediaService,
                                       @Value("${lesson-files.protect.institutes:}") String institutes) {
        this.jdbc = jdbc;
        this.mediaService = mediaService;
        this.institutes = Arrays.stream((institutes == null ? "" : institutes).split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** One round. Returns how many files ended in each state. */
    public Map<String, Integer> sweep(int max) {
        Map<String, Integer> counts = new TreeMap<>();
        if (institutes.isEmpty()) {
            return counts;
        }
        List<String> files = jdbc.queryForList(CANDIDATES, new MapSqlParameterSource("institutes", institutes)
                .addValue("all", institutes.contains("*"))
                .addValue("maxAttempts", MAX_ATTEMPTS)
                .addValue("max", max), String.class);
        for (int i = 0; i < files.size(); i += CALL_SIZE) {
            List<String> part = files.subList(i, Math.min(i + CALL_SIZE, files.size()));
            Map<String, String> answer = mediaService.protectLessonFiles(part);
            if (answer.isEmpty()) {
                break; // media service unreachable: nothing is remembered, the next round tries again
            }
            for (String file : part) {
                String status = answer.getOrDefault(file, "failed");
                jdbc.update(REMEMBER, new MapSqlParameterSource("f", file).addValue("status", status));
                counts.merge(status, 1, Integer::sum);
            }
        }
        return counts;
    }
}
