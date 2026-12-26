package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.syllabus.planner.Coverage;
import vacademy.io.admin_core_service.features.syllabus.planner.Coverage.*;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.Computed;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.PortionRow;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.UnitRow;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess.Batch;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusDtos.*;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Per-student coverage, status and catch-up lists, the after-class sheet for a whole class (one save
 * marks every batch in a combined class), and the return check after a temporary break.
 * Staff only: no learner endpoint reaches any of this.
 */
@Service
@RequiredArgsConstructor
public class LearnerCoverageService {

    private final NamedParameterJdbcTemplate jdbc;
    private final BatchPlanService planService;
    private final SyllabusAccess access;
    private final JourneyStatusLookup journey;

    record StudentRow(String userId, String name, LocalDate joinedOn) {}

    // ------------------------------------------------------------------ status

    /** Every active student of the batch with their status. */
    public Map<String, Object> students(Batch batch, String instituteId) {
        Computed c = requirePlanned(batch);
        List<StudentRow> students = studentsOf(batch.packageSessionId(), null);
        Map<String, StudentResult> results = Coverage.compute(input(c, students));
        Map<String, String> journeys = journey.statuses(instituteId, batch.packageSessionId(),
                students.stream().map(StudentRow::userId).toList());
        Set<String> openChecks = openReturnCheckUsers(batch.packageSessionId());
        int total = c.portions().size();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (StudentRow s : students) {
            StudentResult r = results.get(s.userId());
            Map<String, Object> m = statusMap(c, r, total);
            m.put("user_id", s.userId());
            m.put("full_name", s.name());
            m.put("joined_on", s.joinedOn());
            m.put("journey_status", journeys.get(s.userId()));
            m.put("return_check_open", openChecks.contains(s.userId()));
            rows.add(m);
        }
        rows.sort(Comparator.comparing((Map<String, Object> m) -> -((Integer) m.get("behind")))
                .thenComparing(m -> String.valueOf(m.get("full_name")).toLowerCase(Locale.ROOT)));
        return Map.of("students", rows, "coverage_mode", c.syllabus().get("coverage_mode"),
                "slot_unit", c.weeks() ? "WEEKS" : "CLASSES");
    }

    /** One student: status, catch-up list grouped by unit (oldest first) and any open return check. */
    public Map<String, Object> student(Batch batch, String instituteId, String userId) {
        Computed c = requirePlanned(batch);
        List<StudentRow> one = studentsOf(batch.packageSessionId(), userId);
        if (one.isEmpty()) throw new VacademyException("This student is not in the batch");
        StudentRow s = one.get(0);
        StudentResult r = Coverage.compute(input(c, one)).get(userId);
        Map<String, Object> out = statusMap(c, r, c.portions().size());
        out.put("user_id", userId);
        out.put("full_name", s.name());
        out.put("joined_on", s.joinedOn());
        out.put("journey_status", journey.statuses(instituteId, batch.packageSessionId(), List.of(userId)).get(userId));
        out.put("coverage_mode", c.syllabus().get("coverage_mode"));
        out.put("slot_unit", c.weeks() ? "WEEKS" : "CLASSES");
        out.put("batch", Map.of("package_session_id", batch.packageSessionId(), "course_name", nz(batch.courseName()),
                "level_name", nz(batch.levelName()), "batch_name", nz(batch.batchName())));

        Map<String, PortionRow> portionById = c.portions().stream().collect(Collectors.toMap(PortionRow::id, p -> p));
        Map<String, String> paths = unitPaths(c.units());
        Map<String, List<Map<String, Object>>> byUnit = new LinkedHashMap<>();
        for (String id : r.catchUp()) {
            PortionRow p = portionById.get(id);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("text", p.text());
            m.put("due", c.result().portionDue().get(id));
            m.put("taught_to_batch", c.taught().containsKey(id));
            byUnit.computeIfAbsent(p.unitId(), k -> new ArrayList<>()).add(m);
        }
        List<Map<String, Object>> groups = new ArrayList<>();
        byUnit.forEach((unitId, ps) -> groups.add(Map.of("unit_id", unitId, "unit", nz(paths.get(unitId)), "portions", ps)));
        out.put("catch_up", groups);

        List<Map<String, Object>> check = jdbc.queryForList("""
                SELECT id, opened_on FROM syllabus_return_check
                 WHERE package_session_id = :ps AND user_id = :u AND outcome IS NULL
                """, Map.of("ps", batch.packageSessionId(), "u", userId));
        out.put("return_check", check.isEmpty() ? null
                : Map.of("id", check.get(0).get("id"), "opened_on", toDate(check.get(0).get("opened_on"))));
        return out;
    }

    private Map<String, Object> statusMap(Computed c, StudentResult r, int total) {
        int offset = c.weeks() ? c.plan().weekOffset() : 0;
        Map<String, Object> m = new LinkedHashMap<>();
        boolean notStarted = SyllabusAccess.today().isBefore(c.plan().start());
        m.put("state", notStarted && r.behind() == 0 ? "NOT_STARTED" : r.state());
        m.put("behind", r.behind());
        m.put("behind_slots", r.behindSlots());
        m.put("ahead", r.ahead());
        m.put("covered", r.covered());
        m.put("total", total);
        m.put("offset", offset);
        return m;
    }

    // ------------------------------------------------------------------ marks

    /**
     * Records students' coverage of some portions: done users DONE, not-done users NOT_DONE. A mark
     * replaces any earlier mark for that student and portion.
     */
    @Transactional
    public Map<String, Object> mark(Batch batch, String instituteId, LearnerMarksRequest req, String source,
                                    String userId, String userName) {
        Computed c = requirePlanned(batch);
        Set<String> portions = new LinkedHashSet<>(req.portionIds() == null ? List.of() : req.portionIds());
        if (portions.isEmpty()) return Map.of("saved", 0);
        Set<String> inSyllabus = c.portions().stream().map(PortionRow::id).collect(Collectors.toSet());
        if (!inSyllabus.containsAll(portions)) throw new VacademyException("Some portions are not in this batch's syllabus");
        Set<String> done = new LinkedHashSet<>(req.doneUserIds() == null ? List.of() : req.doneUserIds());
        Set<String> notDone = new LinkedHashSet<>(req.notDoneUserIds() == null ? List.of() : req.notDoneUserIds());
        notDone.removeAll(done);
        Set<String> all = new HashSet<>(done);
        all.addAll(notDone);
        if (all.isEmpty()) return Map.of("saved", 0);
        Set<String> members = new HashSet<>(jdbc.queryForList("""
                SELECT user_id FROM student_session_institute_group_mapping
                 WHERE package_session_id = :ps AND user_id IN (:ids)
                """, Map.of("ps", batch.packageSessionId(), "ids", all), String.class));
        if (!members.containsAll(all)) throw new VacademyException("Some students are not in this batch");
        String scheduleId = StringUtils.hasText(req.sessionScheduleId()) ? req.sessionScheduleId() : null;
        LocalDate on = SyllabusAccess.today();
        int saved = 0;
        for (String portionId : portions) {
            saved += upsert(instituteId, batch.packageSessionId(), portionId, done, "DONE", source, scheduleId, on, userId, userName);
            saved += upsert(instituteId, batch.packageSessionId(), portionId, notDone, "NOT_DONE", source, scheduleId, on, userId, userName);
        }
        return Map.of("saved", saved);
    }

    /** Removes students' marks for some portions (back to coverage from attendance, or not covered). */
    @Transactional
    public int clearMarks(Batch batch, Collection<String> userIds, Collection<String> portionIds) {
        if (userIds == null || userIds.isEmpty() || portionIds == null || portionIds.isEmpty()) return 0;
        return jdbc.update("""
                DELETE FROM learner_portion_mark
                 WHERE package_session_id = :ps AND user_id IN (:u) AND portion_id IN (:p)
                """, Map.of("ps", batch.packageSessionId(), "u", userIds, "p", portionIds));
    }

    private int upsert(String instituteId, String ps, String portionId, Set<String> users, String state, String source,
                       String scheduleId, LocalDate on, String userId, String userName) {
        int n = 0;
        for (String u : users) {
            n += jdbc.update("""
                    INSERT INTO learner_portion_mark (id, institute_id, user_id, package_session_id, portion_id, state, source,
                                                      session_schedule_id, marked_on, marked_by_user_id, marked_by_name)
                    VALUES (:id, :inst, :u, :ps, :p, :state, :source, :s, :on, :by, :name)
                    ON CONFLICT (user_id, package_session_id, portion_id)
                    DO UPDATE SET state = EXCLUDED.state, source = EXCLUDED.source,
                                  session_schedule_id = EXCLUDED.session_schedule_id, marked_on = EXCLUDED.marked_on,
                                  marked_by_user_id = EXCLUDED.marked_by_user_id, marked_by_name = EXCLUDED.marked_by_name,
                                  updated_at = now()
                    """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                    .addValue("u", u).addValue("ps", ps).addValue("p", portionId).addValue("state", state)
                    .addValue("source", source).addValue("s", scheduleId).addValue("on", on)
                    .addValue("by", userId).addValue("name", userName));
        }
        return n;
    }

    // ------------------------------------------------------------------ the after-class sheet (one class, all its batches)

    /**
     * Everything the after-class sheet needs for one class: for each of its batches the caller may
     * mark and that has a plan, the suggested portions and (for the student step) who was present and
     * how each was marked in this class. Batches without a plan are listed with a reason.
     */
    public Map<String, Object> classSheet(String instituteId, String scheduleId, Predicate<String> canSee) {
        Map<String, Object> cls = classOf(instituteId, scheduleId);
        LocalDate date = toDate(cls.get("date"));
        List<String> batchIds = jdbc.queryForList("""
                SELECT DISTINCT p.source_id FROM live_session_participants p JOIN session_schedules ss ON ss.session_id = p.session_id
                 WHERE ss.id = :s AND p.source_type = 'BATCH'
                """, Map.of("s", scheduleId), String.class);
        Set<String> present = presentAt(scheduleId);
        List<Map<String, Object>> batches = new ArrayList<>();
        for (String psId : batchIds) {
            if (!canSee.test(psId)) continue;
            Batch b;
            try {
                b = access.batchOf(instituteId, psId);
            } catch (VacademyException e) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("package_session_id", psId);
            m.put("course_name", nz(b.courseName()));
            m.put("level_name", nz(b.levelName()));
            m.put("batch_name", nz(b.batchName()));
            Computed c = planService.compute(b);
            if (c == null || c.plan() == null) {
                m.put("ready", false);
                m.put("reason", c == null ? "No syllabus for this level yet" : "This batch has no start date yet");
                batches.add(m);
                continue;
            }
            m.put("ready", true);
            m.put("syllabus_id", c.syllabus().get("id"));
            m.put("coverage_mode", c.syllabus().get("coverage_mode"));
            m.put("covered", planService.coveredToday(b, date, scheduleId));
            Map<String, Map<String, String>> marks = new HashMap<>();
            jdbc.query("""
                    SELECT user_id, portion_id, state FROM learner_portion_mark
                     WHERE package_session_id = :ps AND session_schedule_id = :s
                    """, Map.of("ps", psId, "s", scheduleId), rs -> {
                marks.computeIfAbsent(rs.getString("user_id"), k -> new HashMap<>())
                        .put(rs.getString("portion_id"), rs.getString("state"));
            });
            List<Map<String, Object>> students = new ArrayList<>();
            for (StudentRow s : studentsOf(psId, null)) {
                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("user_id", s.userId());
                sm.put("full_name", s.name());
                sm.put("present", present.contains(s.userId()));
                sm.put("marks", marks.getOrDefault(s.userId(), Map.of()));
                students.add(sm);
            }
            students.sort(Comparator.comparing((Map<String, Object> x) -> !(Boolean) x.get("present"))
                    .thenComparing(x -> String.valueOf(x.get("full_name")).toLowerCase(Locale.ROOT)));
            m.put("students", students);
            batches.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>(cls);
        out.put("date", date);
        out.put("batches", batches);
        out.put("attendance_taken", !present.isEmpty());
        return out;
    }

    /**
     * Saves the after-class sheet: for each batch, what was taught in this class (replacing what the
     * class had), then the student exceptions or ticks for the portions just taught.
     */
    @Transactional
    public Map<String, Object> saveClass(String instituteId, ClassSaveRequest req, Predicate<String> canSee,
                                         String userId, String userName) {
        if (!StringUtils.hasText(req.sessionScheduleId())) throw new VacademyException("Choose a class");
        classOf(instituteId, req.sessionScheduleId());
        if (req.batches() == null || req.batches().isEmpty()) throw new VacademyException("Nothing to save");
        int added = 0, removed = 0, marks = 0;
        for (ClassBatchSave b : req.batches()) {
            if (!canSee.test(b.packageSessionId())) {
                throw new vacademy.io.common.exceptions.ForbiddenException("You cannot mark this batch");
            }
            Batch batch = access.batchOf(instituteId, b.packageSessionId());
            Map<String, Object> t = planService.markTaught(batch, instituteId,
                    new TaughtRequest(b.packageSessionId(), req.sessionScheduleId(), null, b.portionIds(), req.note()),
                    userId, userName, "AFTER_CLASS");
            added += (Integer) t.get("added");
            removed += (Integer) t.get("removed");
            List<String> portions = b.portionIds() == null ? List.of() : b.portionIds();
            // Student marks made in this class for portions it no longer covers go too.
            if (portions.isEmpty()) {
                jdbc.update("DELETE FROM learner_portion_mark WHERE package_session_id = :ps AND session_schedule_id = :s",
                        Map.of("ps", b.packageSessionId(), "s", req.sessionScheduleId()));
            } else {
                jdbc.update("""
                        DELETE FROM learner_portion_mark WHERE package_session_id = :ps AND session_schedule_id = :s
                           AND portion_id NOT IN (:p)
                        """, Map.of("ps", b.packageSessionId(), "s", req.sessionScheduleId(), "p", portions));
            }
            if (!portions.isEmpty() && (b.doneUserIds() != null || b.notDoneUserIds() != null)) {
                Map<String, Object> r = mark(batch, instituteId, new LearnerMarksRequest(b.packageSessionId(),
                        req.sessionScheduleId(), portions, b.doneUserIds(), b.notDoneUserIds()), "AFTER_CLASS", userId, userName);
                marks += (Integer) r.get("saved");
            }
        }
        return Map.of("added", added, "removed", removed, "student_marks", marks);
    }

    private Map<String, Object> classOf(String instituteId, String scheduleId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT ss.id AS schedule_id, ls.id AS session_id, ls.title, ss.meeting_date AS date,
                       CAST(ss.start_time AS varchar) AS start_time, CAST(ss.last_entry_time AS varchar) AS end_time
                  FROM session_schedules ss JOIN live_session ls ON ls.id = ss.session_id
                 WHERE ss.id = :s AND ls.institute_id = :inst AND ls.status = 'LIVE'
                   AND ss.status IS DISTINCT FROM 'DELETED' AND ss.status IS DISTINCT FROM 'CANCELLED'
                """, Map.of("s", nz(scheduleId), "inst", instituteId));
        if (rows.isEmpty()) throw new VacademyException("Class not found");
        Map<String, Object> m = new LinkedHashMap<>(rows.get(0));
        LocalDate date = toDate(m.get("date"));
        if (date.isAfter(SyllabusAccess.today())) throw new VacademyException("A class in the future cannot be marked");
        m.put("date", date);
        return m;
    }

    // ------------------------------------------------------------------ return check

    /** Opens a return check when a student comes back from a temporary break (no-op if one is open). */
    public void openReturnCheck(String instituteId, String packageSessionId, String userId) {
        if (!access.settings(instituteId).enabled()) return;
        if (planService.activePlan(packageSessionId) == null) return;
        jdbc.update("""
                INSERT INTO syllabus_return_check (id, institute_id, user_id, package_session_id, opened_on)
                VALUES (:id, :inst, :u, :ps, :on)
                ON CONFLICT (user_id, package_session_id) WHERE outcome IS NULL DO NOTHING
                """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                .addValue("u", userId).addValue("ps", packageSessionId).addValue("on", SyllabusAccess.today()));
    }

    @Transactional
    public void recordReturnCheck(Batch batch, ReturnCheckRequest req, String userId, String userName) {
        String outcome = nz(req.outcome()).toUpperCase(Locale.ROOT);
        if (!outcome.equals("READY") && !outcome.equals("NEEDS_SUPPORT")) throw new VacademyException("Choose Ready or Needs support");
        int n = jdbc.update("""
                UPDATE syllabus_return_check SET outcome = :o, note = :note, recorded_by_user_id = :by,
                       recorded_by_name = :name, recorded_at = now()
                 WHERE id = :id AND package_session_id = :ps AND outcome IS NULL
                """, new MapSqlParameterSource("o", outcome).addValue("note", StringUtils.hasText(req.note()) ? req.note().trim() : null)
                .addValue("by", userId).addValue("name", userName).addValue("id", nz(req.id()))
                .addValue("ps", batch.packageSessionId()));
        if (n == 0) throw new VacademyException("This return check is already recorded");
    }

    private Set<String> openReturnCheckUsers(String ps) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT user_id FROM syllabus_return_check WHERE package_session_id = :ps AND outcome IS NULL
                """, Map.of("ps", ps), String.class));
    }

    // ------------------------------------------------------------------ inputs

    private Computed requirePlanned(Batch batch) {
        Computed c = planService.compute(batch);
        if (c == null) throw new VacademyException("This level has no syllabus yet");
        if (c.plan() == null) throw new VacademyException("Set this batch's start date first");
        return c;
    }

    Input input(Computed c, List<StudentRow> students) {
        List<Portion> portions = new ArrayList<>();
        for (PortionRow p : c.portions()) {
            portions.add(new Portion(p.id(), c.result().portionDue().get(p.id()), c.result().portionSlot().get(p.id())));
        }
        Map<String, Taught> taught = new HashMap<>();
        c.taught().forEach((id, t) -> taught.put(id, new Taught(t.scheduleId(), t.taughtOn())));
        Set<String> scheduleIds = taught.values().stream().map(Taught::scheduleId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, Set<String>> present = new HashMap<>();
        if (!scheduleIds.isEmpty()) {
            jdbc.query("""
                    SELECT DISTINCT schedule_id, user_source_id FROM live_session_logs
                     WHERE schedule_id IN (:ids) AND log_type = 'ATTENDANCE_RECORDED' AND status = 'PRESENT'
                       AND user_source_type = 'USER'
                    """, Map.of("ids", scheduleIds), rs -> {
                present.computeIfAbsent(rs.getString("schedule_id"), k -> new HashSet<>()).add(rs.getString("user_source_id"));
            });
        }
        Map<String, Map<String, Boolean>> marks = new HashMap<>();
        MapSqlParameterSource p = new MapSqlParameterSource("ps", c.batch().packageSessionId());
        String onlyUser = students.size() == 1 ? " AND user_id = :u" : "";
        if (!onlyUser.isEmpty()) p.addValue("u", students.get(0).userId());
        jdbc.query("SELECT user_id, portion_id, state FROM learner_portion_mark WHERE package_session_id = :ps" + onlyUser,
                p, rs -> {
                    marks.computeIfAbsent(rs.getString("user_id"), k -> new HashMap<>())
                            .put(rs.getString("portion_id"), "DONE".equals(rs.getString("state")));
                });
        Mode mode = "TEACHER_MARKS".equals(c.syllabus().get("coverage_mode")) ? Mode.TEACHER_MARKS : Mode.FROM_ATTENDANCE;
        int current = planService.currentSlotOf(c, SyllabusAccess.today());
        return new Input(mode, SyllabusAccess.today(), current, portions, taught, present, marks,
                students.stream().map(s -> new Student(s.userId(), s.joinedOn())).toList());
    }

    List<StudentRow> studentsOf(String ps, String onlyUserId) {
        MapSqlParameterSource p = new MapSqlParameterSource("ps", ps);
        String filter = "";
        if (onlyUserId != null) {
            filter = " AND m.user_id = :u";
            p.addValue("u", onlyUserId);
        }
        return jdbc.query("""
                SELECT m.user_id, MAX(st.full_name) AS full_name,
                       GREATEST(MIN(m.enrolled_date), (SELECT lcs.start_date FROM learner_class_start lcs
                           WHERE lcs.user_id = m.user_id AND lcs.package_session_id = :ps)) AS joined_on
                  FROM student_session_institute_group_mapping m
                  LEFT JOIN student st ON st.user_id = m.user_id
                 WHERE m.package_session_id = :ps AND m.status = 'ACTIVE'
                """ + filter + " GROUP BY m.user_id", p, (rs, i) -> new StudentRow(rs.getString("user_id"),
                nz(rs.getString("full_name")), rs.getDate("joined_on") == null ? null : rs.getDate("joined_on").toLocalDate()));
    }

    private Set<String> presentAt(String scheduleId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT user_source_id FROM live_session_logs
                 WHERE schedule_id = :s AND log_type = 'ATTENDANCE_RECORDED' AND status = 'PRESENT' AND user_source_type = 'USER'
                """, Map.of("s", scheduleId), String.class));
    }

    private static Map<String, String> unitPaths(List<UnitRow> units) {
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

    private static LocalDate toDate(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof java.sql.Timestamp t) return t.toLocalDateTime().toLocalDate();
        return LocalDate.parse(o.toString().substring(0, 10));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
