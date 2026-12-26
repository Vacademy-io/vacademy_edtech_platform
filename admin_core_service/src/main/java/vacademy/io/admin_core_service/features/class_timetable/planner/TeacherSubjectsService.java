package vacademy.io.admin_core_service.features.class_timetable.planner;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.TeacherSubjects;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What each teacher of an institute teaches, read from two places: the subject of classes they are an instructor
 * of, and the subjects of their course assignments (few institutes fill those in). Read only.
 */
@Service
@RequiredArgsConstructor
public class TeacherSubjectsService {

    /** A teacher with more than this many subjects is listed with the most used ones only. */
    static final int MAX_PER_TEACHER = 20;

    private final NamedParameterJdbcTemplate jdbc;

    public List<TeacherSubjects> of(String instituteId) {
        Map<String, List<String>> byTeacher = new LinkedHashMap<>();
        jdbc.query("""
                        SELECT user_id, subject, SUM(n) AS n FROM (
                            SELECT i.user_id, TRIM(ls.subject) AS subject, COUNT(*) AS n
                            FROM live_session ls
                            JOIN live_session_instructors i ON i.session_id = ls.id AND i.status = 'ACTIVE'
                            WHERE ls.institute_id = :i AND ls.status <> 'DELETED'
                              AND COALESCE(TRIM(ls.subject), '') <> ''
                            GROUP BY 1, 2
                            UNION ALL
                            SELECT m.user_id, TRIM(s.subject_name), COUNT(*)
                            FROM faculty_subject_package_session_mapping m
                            JOIN subject s ON s.id = m.subject_id
                            JOIN package_session ps ON ps.id = m.package_session_id
                            JOIN package_institute pi ON pi.package_id = ps.package_id
                            WHERE pi.institute_id = :i AND m.status <> 'DELETED'
                              AND COALESCE(s.status, '') <> 'DELETED'
                              AND COALESCE(TRIM(s.subject_name), '') <> ''
                            GROUP BY 1, 2
                        ) x
                        GROUP BY user_id, subject
                        ORDER BY user_id, n DESC, subject""",
                new MapSqlParameterSource("i", instituteId),
                rs -> {
                    List<String> subjects = byTeacher.computeIfAbsent(rs.getString("user_id"), k -> new ArrayList<>());
                    String subject = rs.getString("subject");
                    if (subjects.size() < MAX_PER_TEACHER
                            && subjects.stream().noneMatch(x -> x.equalsIgnoreCase(subject))) {
                        subjects.add(subject);
                    }
                });
        return byTeacher.entrySet().stream().map(e -> new TeacherSubjects(e.getKey(), e.getValue())).toList();
    }
}
