package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.syllabus.planner.Coverage;
import vacademy.io.admin_core_service.features.syllabus.planner.Coverage.StudentResult;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.Computed;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.PortionRow;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.TaughtRow;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.UnitRow;
import vacademy.io.admin_core_service.features.syllabus.service.LearnerCoverageService.StudentRow;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess.Batch;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Predicate;

/**
 * The three syllabus reports (staff only; a teacher limited to their batches sees only those):
 * plan vs delivered for one batch, syllabus completion for every planned batch, and the students
 * behind across the institute. Rows only; the screen exports them as CSV and PDF.
 */
@Service
@RequiredArgsConstructor
public class SyllabusReportService {

    private final NamedParameterJdbcTemplate jdbc;
    private final SyllabusAccess access;
    private final BatchPlanService planService;
    private final LearnerCoverageService coverage;

    /** Every portion of one batch's plan: planned date, taught date, who taught it and days late. */
    public Map<String, Object> planVsDelivered(Batch batch) {
        Computed c = planService.compute(batch);
        if (c == null || c.plan() == null) return Map.of("rows", List.of(), "ready", false);
        LocalDate today = SyllabusAccess.today();
        Map<String, String> paths = paths(c.units());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (PortionRow p : c.portions()) {
            LocalDate due = c.result().portionDue().get(p.id());
            TaughtRow t = c.taught().get(p.id());
            Integer late = null;
            if (due != null) {
                if (t != null && t.taughtOn().isAfter(due)) late = (int) ChronoUnit.DAYS.between(due, t.taughtOn());
                else if (t == null && due.isBefore(today)) late = (int) ChronoUnit.DAYS.between(due, today);
                else late = 0;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("unit", paths.get(p.unitId()));
            m.put("portion", p.text());
            m.put("planned", due);
            m.put("taught", t == null ? null : t.taughtOn());
            m.put("taught_by", t == null ? null : t.byName());
            m.put("days_late", late);
            m.put("status", t != null ? "TAUGHT" : due != null && due.isBefore(today) ? "OVERDUE" : "PLANNED");
            rows.add(m);
        }
        return Map.of("rows", rows, "ready", true, "batch", label(batch), "syllabus", c.syllabus().get("name"));
    }

    /** Taught compared with planned-by-today, for every batch with a plan. */
    public List<Map<String, Object>> completion(String instituteId, Predicate<String> canSee) {
        LocalDate today = SyllabusAccess.today();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Batch b : plannedBatches(instituteId, canSee)) {
            Computed c = planService.compute(b);
            if (c == null || c.plan() == null) continue;
            int total = c.portions().size(), taught = 0, due = 0;
            for (PortionRow p : c.portions()) {
                if (c.taught().containsKey(p.id())) taught++;
                LocalDate d = c.result().portionDue().get(p.id());
                if (d != null && d.isBefore(today)) due++;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> st = planService.status(c);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("package_session_id", b.packageSessionId());
            m.put("course", nz(b.courseName()));
            m.put("level", nz(b.levelName()));
            m.put("batch", nz(b.batchName()));
            m.put("syllabus", c.syllabus().get("name"));
            m.put("start_date", c.plan().start());
            m.put("total", total);
            m.put("taught", taught);
            m.put("planned_by_today", due);
            m.put("taught_pct", total == 0 ? 0 : Math.round(taught * 1000.0 / total) / 10.0);
            m.put("planned_pct", total == 0 ? 0 : Math.round(due * 1000.0 / total) / 10.0);
            m.put("state", st.get("state"));
            m.put("behind_portions", st.get("behind_portions"));
            m.put("teacher_ids", teacherIds(b.packageSessionId()));
            rows.add(m);
        }
        rows.sort(Comparator.comparing((Map<String, Object> m) -> -((Integer) m.get("behind_portions")))
                .thenComparing(m -> (String) m.get("course")).thenComparing(m -> (String) m.get("batch")));
        return rows;
    }

    /** Every student with a due portion not covered: how many, the oldest one, and their last class attended. */
    public List<Map<String, Object>> studentsBehind(String instituteId, Predicate<String> canSee) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Batch b : plannedBatches(instituteId, canSee)) {
            Computed c = planService.compute(b);
            if (c == null || c.plan() == null) continue;
            List<StudentRow> students = coverage.studentsOf(b.packageSessionId(), null);
            if (students.isEmpty()) continue;
            Map<String, StudentResult> results = Coverage.compute(coverage.input(c, students));
            Map<String, PortionRow> byId = new HashMap<>();
            c.portions().forEach(p -> byId.put(p.id(), p));
            Map<String, String> paths = paths(c.units());
            Map<String, LocalDate> lastClass = lastAttended(b.packageSessionId());
            for (StudentRow s : students) {
                StudentResult r = results.get(s.userId());
                if (r == null || r.behind() == 0) continue;
                PortionRow oldest = byId.get(r.catchUp().get(0));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("user_id", s.userId());
                m.put("student", s.name());
                m.put("package_session_id", b.packageSessionId());
                m.put("batch", label(b));
                m.put("behind", r.behind());
                m.put("behind_slots", r.behindSlots());
                m.put("slot_unit", c.weeks() ? "WEEKS" : "CLASSES");
                m.put("oldest_missing", oldest == null ? null : paths.get(oldest.unitId()) + " › " + oldest.text());
                m.put("last_attended", lastClass.get(s.userId()));
                rows.add(m);
            }
        }
        rows.sort(Comparator.comparing((Map<String, Object> m) -> -((Integer) m.get("behind")))
                .thenComparing(m -> String.valueOf(m.get("student"))));
        return rows;
    }

    List<Batch> plannedBatches(String instituteId, Predicate<String> canSee) {
        List<String> ids = jdbc.queryForList("""
                SELECT bp.package_session_id FROM batch_plan bp JOIN syllabus s ON s.id = bp.syllabus_id
                 JOIN package_session ps ON ps.id = bp.package_session_id
                 WHERE s.institute_id = :inst AND bp.status = 'ACTIVE' AND ps.status = 'ACTIVE'
                """, Map.of("inst", instituteId), String.class);
        List<Batch> out = new ArrayList<>();
        for (String id : ids) {
            if (!canSee.test(id)) continue;
            try {
                out.add(access.batchOf(instituteId, id));
            } catch (Exception ignored) {
                // a batch that left the institute is not reported
            }
        }
        return out;
    }

    private String teacherIds(String ps) {
        List<String> ids = jdbc.queryForList("""
                SELECT DISTINCT i.user_id FROM live_session_instructors i JOIN live_session ls ON ls.id = i.session_id
                 WHERE i.status = 'ACTIVE' AND ls.status = 'LIVE'
                   AND EXISTS (SELECT 1 FROM live_session_participants p WHERE p.session_id = ls.id
                                  AND p.source_type = 'BATCH' AND p.source_id = :ps)
                """, Map.of("ps", ps), String.class);
        return String.join(",", ids);
    }

    private Map<String, LocalDate> lastAttended(String ps) {
        Map<String, LocalDate> out = new HashMap<>();
        jdbc.query("""
                SELECT lsl.user_source_id, MAX(ss.meeting_date) AS last_date FROM live_session_logs lsl
                  JOIN session_schedules ss ON ss.id = lsl.schedule_id
                 WHERE lsl.log_type = 'ATTENDANCE_RECORDED' AND lsl.status = 'PRESENT' AND lsl.user_source_type = 'USER'
                   AND EXISTS (SELECT 1 FROM live_session_participants p WHERE p.session_id = ss.session_id
                                  AND p.source_type = 'BATCH' AND p.source_id = :ps)
                   AND lsl.user_source_id IN (SELECT m.user_id FROM student_session_institute_group_mapping m
                                              WHERE m.package_session_id = :ps AND m.status = 'ACTIVE')
                 GROUP BY lsl.user_source_id
                """, new MapSqlParameterSource("ps", ps), rs -> {
            out.put(rs.getString(1), rs.getDate(2) == null ? null : rs.getDate(2).toLocalDate());
        });
        return out;
    }

    private static Map<String, String> paths(List<UnitRow> units) {
        Map<String, String> title = new HashMap<>();
        units.forEach(u -> title.put(u.id(), u.title()));
        Map<String, String> out = new HashMap<>();
        for (UnitRow u : units) {
            List<String> parts = new ArrayList<>();
            u.ancestors().forEach(a -> parts.add(title.get(a)));
            parts.add(u.title());
            out.put(u.id(), String.join(" › ", parts));
        }
        return out;
    }

    private static String label(Batch b) {
        List<String> parts = new ArrayList<>();
        for (String s : new String[]{b.courseName(), b.levelName(), b.batchName()}) if (s != null && !s.isBlank()) parts.add(s);
        return String.join(" · ", parts);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
