package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

/**
 * What a learner (or their parent) may see of syllabus tracking: the dates their batch covered
 * which portions. Never a status, a behind count or a catch-up list; those are staff only.
 */
@Service
@RequiredArgsConstructor
public class SyllabusLearnerService {

    private final NamedParameterJdbcTemplate jdbc;

    public boolean isMember(String userId, String instituteId, String packageSessionId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM student_session_institute_group_mapping
                 WHERE user_id = :u AND package_session_id = :ps AND institute_id = :inst
                   AND (status IS NULL OR UPPER(status) NOT IN ('DELETED', 'DELETED1', 'TERMINATED', 'EXPIRED'))
                """, Map.of("u", userId, "ps", packageSessionId, "inst", instituteId), Integer.class);
        return n != null && n > 0;
    }

    /**
     * The batch's covered portions grouped by date, newest first. {@code ready} is false when the batch
     * has no syllabus plan.
     */
    public Map<String, Object> covered(String instituteId, String packageSessionId) {
        List<Map<String, Object>> plan = jdbc.queryForList("""
                SELECT s.id, s.name FROM batch_plan bp JOIN syllabus s ON s.id = bp.syllabus_id
                 WHERE bp.package_session_id = :ps AND bp.status = 'ACTIVE' AND s.institute_id = :inst
                 LIMIT 1
                """, Map.of("ps", packageSessionId, "inst", instituteId));
        if (plan.isEmpty()) return Map.of("ready", false, "days", List.of());
        String syllabusId = (String) plan.get(0).get("id");
        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM syllabus_portion p JOIN syllabus_unit u ON u.id = p.unit_id
                 WHERE u.syllabus_id = :s
                """, Map.of("s", syllabusId), Integer.class);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT t.taught_on, p.text AS portion,
                       concat_ws(' › ', gp.title, pa.title, u.title) AS unit
                  FROM batch_portion_taught t
                  JOIN syllabus_portion p ON p.id = t.portion_id
                  JOIN syllabus_unit u ON u.id = p.unit_id
                  LEFT JOIN syllabus_unit pa ON pa.id = u.parent_id
                  LEFT JOIN syllabus_unit gp ON gp.id = pa.parent_id
                 WHERE t.package_session_id = :ps AND u.syllabus_id = :s
                 ORDER BY t.taught_on DESC, u.depth, u.seq, p.seq
                """, Map.of("ps", packageSessionId, "s", syllabusId));
        Map<LocalDate, List<Map<String, Object>>> byDay = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            Object d = r.get("taught_on");
            LocalDate day = d instanceof java.sql.Date sd ? sd.toLocalDate() : LocalDate.parse(String.valueOf(d));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("unit", r.get("unit"));
            item.put("portion", r.get("portion"));
            byDay.computeIfAbsent(day, k -> new ArrayList<>()).add(item);
        }
        List<Map<String, Object>> days = new ArrayList<>();
        byDay.forEach((day, items) -> days.add(Map.of("date", day.toString(), "items", items)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ready", true);
        out.put("syllabus", plan.get(0).get("name"));
        out.put("covered", rows.size());
        out.put("total", total == null ? 0 : total);
        out.put("days", days);
        return out;
    }
}
