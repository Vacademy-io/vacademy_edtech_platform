package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.admin_core_service.features.hr_attendance.entity.Holiday;
import vacademy.io.admin_core_service.features.hr_attendance.repository.HolidayRepository;
import vacademy.io.admin_core_service.features.syllabus.planner.BatchPlanner;
import vacademy.io.admin_core_service.features.syllabus.planner.BatchPlanner.*;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess.Batch;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusDtos.*;
import vacademy.io.common.exceptions.VacademyException;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * One batch's plan (the syllabus on its calendar), what it was taught, and how far along it is.
 * Plan dates are calculated on every read from the start date, holidays, breaks, pins and the
 * batch's classes, so a new holiday or class moves the plan without any rewrite.
 */
@Service
@RequiredArgsConstructor
public class BatchPlanService {

    private static final int PLAN_YEARS = 3;
    private static final int LOG_DAYS = 120;
    private static final int TO_MARK_DAYS = 14;
    private static final int NEXT_SUGGESTIONS = 5;

    private final NamedParameterJdbcTemplate jdbc;
    private final HolidayRepository holidayRepository;
    private final SyllabusService syllabusService;

    // ------------------------------------------------------------------ the plan

    record PlanRow(String id, String syllabusId, LocalDate start, LocalDate end, int weekOffset) {}

    record UnitRow(String id, String parentId, int depth, String title, Integer length, List<String> ancestors) {}

    record PortionRow(String id, String unitId, String text) {}

    record TaughtRow(String portionId, LocalDate taughtOn, String byName, String source, String scheduleId) {}

    /** Everything a read needs, calculated once. */
    record Computed(Batch batch, Map<String, Object> syllabus, PlanRow plan, List<UnitRow> units,
                    List<PortionRow> portions, Map<String, TaughtRow> taught, Input input, Result result,
                    Map<String, LocalDate> pins, List<Map<String, Object>> breaks, List<Holiday> holidays) {
        boolean weeks() {
            return "WEEKS".equals(syllabus.get("pacing"));
        }
    }

    public Map<String, Object> overview(Batch batch, boolean admin) {
        Computed c = compute(batch);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", SyllabusAccess.today());
        out.put("batch", batchMap(batch));
        out.put("can_edit_syllabus", admin);
        if (c == null) {
            out.put("syllabus", null);
            out.put("plan", null);
            return out;
        }
        out.put("syllabus", Map.of("id", c.syllabus().get("id"), "name", c.syllabus().get("name"),
                "pacing", c.syllabus().get("pacing"), "coverage_mode", c.syllabus().get("coverage_mode"),
                "labels", List.of(c.syllabus().get("label_1"), c.syllabus().get("label_2"), c.syllabus().get("label_3"))));
        int offset = c.plan() == null ? 0 : (c.weeks() ? c.plan().weekOffset() : 0);
        Result r = c.result();

        Map<String, int[]> counts = new HashMap<>(); // unit → {total, taught}
        Map<String, UnitRow> unitById = c.units().stream().collect(Collectors.toMap(UnitRow::id, u -> u));
        for (PortionRow p : c.portions()) {
            UnitRow u = unitById.get(p.unitId());
            if (u == null) continue;
            List<String> chain = new ArrayList<>(u.ancestors());
            chain.add(u.id());
            for (String id : chain) {
                int[] n = counts.computeIfAbsent(id, k -> new int[2]);
                n[0]++;
                if (c.taught().containsKey(p.id())) n[1]++;
            }
        }
        List<Map<String, Object>> units = new ArrayList<>();
        for (UnitRow u : c.units()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", u.id());
            m.put("parent_id", u.parentId());
            m.put("depth", u.depth());
            m.put("title", u.title());
            m.put("length", u.length());
            Span s = r == null ? null : r.units().get(u.id());
            m.put("start", s == null ? null : s.start());
            m.put("end", s == null ? null : s.end());
            m.put("first", s == null || s.first() == null ? null : s.first() + offset);
            m.put("last", s == null || s.last() == null ? null : s.last() + offset);
            m.put("pinned_start", c.pins().get(u.id()));
            int[] n = counts.getOrDefault(u.id(), new int[2]);
            m.put("portions_total", n[0]);
            m.put("portions_taught", n[1]);
            units.add(m);
        }
        out.put("units", units);
        List<Map<String, Object>> portions = new ArrayList<>();
        for (PortionRow p : c.portions()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id());
            m.put("unit_id", p.unitId());
            m.put("text", p.text());
            m.put("due", r == null ? null : r.portionDue().get(p.id()));
            Integer slot = r == null ? null : r.portionSlot().get(p.id());
            m.put("slot", slot == null ? null : slot + offset);
            TaughtRow t = c.taught().get(p.id());
            m.put("taught_on", t == null ? null : t.taughtOn());
            m.put("taught_by", t == null ? null : t.byName());
            m.put("source", t == null ? null : t.source());
            m.put("session_schedule_id", t == null ? null : t.scheduleId());
            portions.add(m);
        }
        out.put("portions", portions);
        out.put("breaks", c.breaks());
        if (c.plan() == null) {
            out.put("plan", null);
            out.put("status", null);
            out.put("holidays", List.of());
            return out;
        }
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("id", c.plan().id());
        plan.put("start_date", c.plan().start());
        plan.put("end_date", c.plan().end());
        plan.put("week_offset", c.plan().weekOffset());
        plan.put("last_date", r.lastDate());
        plan.put("spare_weeks", r.spareWeeks());
        plan.put("missing_classes", r.missingClasses());
        plan.put("past_end", r.pastEnd());
        out.put("plan", plan);
        out.put("status", status(c));
        out.put("holidays", c.holidays().stream()
                .map(h -> Map.of("date", h.getDate(), "name", nz(h.getName()))).toList());
        return out;
    }

    /** Batch status: what was taught compared with the plan's due dates. */
    Map<String, Object> status(Computed c) {
        LocalDate today = SyllabusAccess.today();
        Result r = c.result();
        int due = 0, behind = 0, ahead = 0, taughtTotal = 0;
        Integer oldestMissingSlot = null;
        for (PortionRow p : c.portions()) {
            boolean taught = c.taught().containsKey(p.id());
            if (taught) taughtTotal++;
            LocalDate d = r.portionDue().get(p.id());
            boolean isDue = d != null && d.isBefore(today);
            if (isDue) {
                due++;
                if (!taught) {
                    behind++;
                    Integer slot = r.portionSlot().get(p.id());
                    if (slot != null && (oldestMissingSlot == null || slot < oldestMissingSlot)) oldestMissingSlot = slot;
                }
            } else if (taught) {
                ahead++;
            }
        }
        int current = currentSlot(c, today);
        Map<String, Object> s = new LinkedHashMap<>();
        String state = today.isBefore(c.plan().start()) ? "NOT_STARTED"
                : behind > 0 ? "BEHIND" : ahead > 0 ? "AHEAD" : "ON_SCHEDULE";
        s.put("state", state);
        s.put("behind_portions", behind);
        s.put("ahead_portions", ahead);
        s.put("behind_slots", oldestMissingSlot == null ? 0 : Math.max(1, current - oldestMissingSlot + 1));
        s.put("slot_unit", c.weeks() ? "WEEKS" : "CLASSES");
        s.put("due_portions", due);
        s.put("taught_portions", taughtTotal);
        s.put("total_portions", c.portions().size());
        int offset = c.weeks() ? c.plan().weekOffset() : 0;
        s.put("current_slot", current == 0 ? null : current + offset);
        return s;
    }

    int currentSlotOf(Computed c, LocalDate today) {
        return currentSlot(c, today);
    }

    /** The teaching week today is in (WEEKS), or how many planned classes are already past (CLASSES). */
    private int currentSlot(Computed c, LocalDate today) {
        if (c.weeks()) {
            Integer w = BatchPlanner.teachingWeekOf(c.input(), today);
            return w == null ? 0 : w;
        }
        LocalDate start = c.plan().start();
        return (int) c.input().classDates().stream()
                .filter(d -> !d.isBefore(start) && d.isBefore(today) && !c.input().offDays().contains(d)).count();
    }

    Computed compute(Batch batch) {
        PlanRow plan = activePlan(batch.packageSessionId());
        String syllabusId = plan != null ? plan.syllabusId()
                : syllabusService.activeSyllabusId(batch.packageId(), batch.levelId());
        if (syllabusId == null) return null;
        List<Map<String, Object>> s = jdbc.queryForList("SELECT * FROM syllabus WHERE id = :id", Map.of("id", syllabusId));
        if (s.isEmpty()) return null;
        Map<String, Object> syllabus = s.get(0);

        List<UnitRow> units = orderedUnits(syllabusId);
        List<PortionRow> portions = new ArrayList<>();
        Map<String, List<String>> portionsByUnit = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT p.id, p.unit_id, p.text FROM syllabus_portion p JOIN syllabus_unit u ON u.id = p.unit_id
                 WHERE u.syllabus_id = :id AND p.status = 'ACTIVE' AND u.status = 'ACTIVE'
                 ORDER BY p.seq
                """, Map.of("id", syllabusId));
        Map<String, List<PortionRow>> byUnit = new HashMap<>();
        for (Map<String, Object> p : rows) {
            byUnit.computeIfAbsent((String) p.get("unit_id"), k -> new ArrayList<>())
                    .add(new PortionRow((String) p.get("id"), (String) p.get("unit_id"), (String) p.get("text")));
        }
        Set<String> parents = units.stream().map(UnitRow::parentId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<Leaf> leaves = new ArrayList<>();
        for (UnitRow u : units) {
            List<PortionRow> ps = byUnit.getOrDefault(u.id(), List.of());
            portions.addAll(ps);
            portionsByUnit.put(u.id(), ps.stream().map(PortionRow::id).toList());
            if (!parents.contains(u.id())) {
                leaves.add(new Leaf(u.id(), u.length() == null ? 1 : u.length(), portionsByUnit.get(u.id()), u.ancestors()));
            }
        }
        Map<String, TaughtRow> taught = new HashMap<>();
        for (Map<String, Object> t : jdbc.queryForList("""
                SELECT portion_id, taught_on, marked_by_name, source, session_schedule_id FROM batch_portion_taught
                 WHERE package_session_id = :ps
                """, Map.of("ps", batch.packageSessionId()))) {
            taught.put((String) t.get("portion_id"), new TaughtRow((String) t.get("portion_id"),
                    toDate(t.get("taught_on")), (String) t.get("marked_by_name"), (String) t.get("source"),
                    (String) t.get("session_schedule_id")));
        }
        List<Map<String, Object>> breaks = plainDates(jdbc.queryForList("""
                SELECT id, from_date, to_date, reason FROM batch_break WHERE package_session_id = :ps ORDER BY from_date
                """, Map.of("ps", batch.packageSessionId())));
        if (plan == null) {
            return new Computed(batch, syllabus, null, units, portions, taught, null, null, Map.of(), breaks, List.of());
        }
        Map<String, LocalDate> pins = new HashMap<>();
        for (Map<String, Object> p : jdbc.queryForList("SELECT unit_id, pinned_start FROM batch_plan_pin WHERE plan_id = :id",
                Map.of("id", plan.id()))) {
            pins.put((String) p.get("unit_id"), toDate(p.get("pinned_start")));
        }
        LocalDate horizon = plan.start().plusYears(PLAN_YEARS);
        String instituteId = (String) syllabus.get("institute_id");
        List<Holiday> holidays = holidayRepository.findClassHolidays(instituteId, plan.start(), horizon);
        Set<LocalDate> off = new HashSet<>();
        holidays.forEach(h -> off.add(h.getDate()));
        for (Map<String, Object> b : breaks) {
            for (LocalDate d = toDate(b.get("from_date")); !d.isAfter(toDate(b.get("to_date"))); d = d.plusDays(1)) off.add(d);
        }
        List<LocalDate> classDates = jdbc.queryForList("""
                SELECT ss.meeting_date FROM session_schedules ss JOIN live_session ls ON ls.id = ss.session_id
                 WHERE ls.institute_id = :inst AND ls.status = 'LIVE'
                   AND ss.meeting_date BETWEEN :from AND :to
                   AND ss.status IS DISTINCT FROM 'DELETED' AND ss.status IS DISTINCT FROM 'CANCELLED'
                   AND EXISTS (SELECT 1 FROM live_session_participants p WHERE p.session_id = ls.id
                                  AND p.source_type = 'BATCH' AND p.source_id = :ps)
                 ORDER BY ss.meeting_date
                """, new MapSqlParameterSource("inst", instituteId).addValue("ps", batch.packageSessionId())
                .addValue("from", plan.start().minusDays(90)).addValue("to", horizon), LocalDate.class);
        Set<DayOfWeek> classDays = classDates.stream().map(LocalDate::getDayOfWeek)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(DayOfWeek.class)));
        Pacing pacing = "CLASSES".equals(syllabus.get("pacing")) ? Pacing.CLASSES : Pacing.WEEKS;
        Input input = new Input(pacing, plan.start(), plan.end(), leaves, off, classDays,
                classDates.stream().filter(d -> !d.isBefore(plan.start())).toList(), pins);
        Result result = BatchPlanner.plan(input);
        List<Holiday> shown = holidays.stream().filter(h -> result.lastDate() == null
                || !h.getDate().isAfter(result.lastDate())).toList();
        return new Computed(batch, syllabus, plan, units, portions, taught, input, result, pins, breaks, shown);
    }

    /** Units in syllabus order (depth first), each with its ancestors from the top down. */
    private List<UnitRow> orderedUnits(String syllabusId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, parent_id, depth, seq, title, length FROM syllabus_unit
                 WHERE syllabus_id = :id AND status = 'ACTIVE' ORDER BY seq
                """, Map.of("id", syllabusId));
        Map<String, List<Map<String, Object>>> children = new HashMap<>();
        for (Map<String, Object> r : rows) {
            children.computeIfAbsent(r.get("parent_id") == null ? "" : (String) r.get("parent_id"), k -> new ArrayList<>()).add(r);
        }
        List<UnitRow> out = new ArrayList<>();
        walk("", List.of(), children, out);
        return out;
    }

    private static void walk(String parent, List<String> ancestors, Map<String, List<Map<String, Object>>> children,
                             List<UnitRow> out) {
        for (Map<String, Object> r : children.getOrDefault(parent, List.of())) {
            String id = (String) r.get("id");
            out.add(new UnitRow(id, (String) r.get("parent_id"), ((Number) r.get("depth")).intValue(),
                    (String) r.get("title"), r.get("length") == null ? null : ((Number) r.get("length")).intValue(),
                    ancestors));
            List<String> next = new ArrayList<>(ancestors);
            next.add(id);
            walk(id, next, children, out);
        }
    }

    PlanRow activePlan(String packageSessionId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, syllabus_id, start_date, end_date, week_offset FROM batch_plan
                 WHERE package_session_id = :ps AND status = 'ACTIVE'
                """, Map.of("ps", packageSessionId));
        if (rows.isEmpty()) return null;
        Map<String, Object> r = rows.get(0);
        return new PlanRow((String) r.get("id"), (String) r.get("syllabus_id"), toDate(r.get("start_date")),
                r.get("end_date") == null ? null : toDate(r.get("end_date")), ((Number) r.get("week_offset")).intValue());
    }

    // ------------------------------------------------------------------ plan inputs

    /** Starts the batch's plan, or changes its dates if it has one. */
    @Transactional
    public void setPlan(Batch batch, PlanRequest req, String userId) {
        if (req.startDate() == null) throw new VacademyException("Choose a start date");
        if (req.endDate() != null && req.endDate().isBefore(req.startDate())) {
            throw new VacademyException("The end date is before the start date");
        }
        int offset = req.weekOffset() == null ? 0 : Math.max(0, Math.min(1000, req.weekOffset()));
        PlanRow plan = activePlan(batch.packageSessionId());
        MapSqlParameterSource p = new MapSqlParameterSource("start", req.startDate()).addValue("end", req.endDate())
                .addValue("offset", offset).addValue("ps", batch.packageSessionId());
        if (plan != null) {
            jdbc.update("""
                    UPDATE batch_plan SET start_date = :start, end_date = :end, week_offset = :offset, updated_at = now()
                     WHERE id = :id
                    """, p.addValue("id", plan.id()));
            return;
        }
        String syllabusId = syllabusService.activeSyllabusId(batch.packageId(), batch.levelId());
        if (syllabusId == null) throw new VacademyException("This batch's level has no syllabus yet");
        jdbc.update("""
                INSERT INTO batch_plan (id, institute_id, package_session_id, syllabus_id, start_date, end_date, week_offset,
                                        created_by_user_id)
                SELECT :id, s.institute_id, :ps, s.id, :start, :end, :offset, :user FROM syllabus s WHERE s.id = :syllabus
                """, p.addValue("id", UUID.randomUUID().toString()).addValue("syllabus", syllabusId).addValue("user", userId));
    }

    @Transactional
    public void setPin(Batch batch, PinRequest req) {
        PlanRow plan = requirePlan(batch);
        requireUnitOf(plan.syllabusId(), req.unitId());
        jdbc.update("DELETE FROM batch_plan_pin WHERE plan_id = :plan AND unit_id = :unit",
                Map.of("plan", plan.id(), "unit", req.unitId()));
        if (req.date() != null) {
            jdbc.update("""
                    INSERT INTO batch_plan_pin (id, plan_id, unit_id, pinned_start) VALUES (:id, :plan, :unit, :date)
                    """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("plan", plan.id())
                    .addValue("unit", req.unitId()).addValue("date", req.date()));
        }
    }

    @Transactional
    public String addBreak(Batch batch, String instituteId, BreakRequest req, String userId) {
        if (req.fromDate() == null || req.toDate() == null) throw new VacademyException("Choose the break's dates");
        if (req.toDate().isBefore(req.fromDate())) throw new VacademyException("The break ends before it starts");
        if (ChronoUnit.DAYS.between(req.fromDate(), req.toDate()) > 366) {
            throw new VacademyException("A break can be at most a year long");
        }
        String id = UUID.randomUUID().toString();
        String reason = nz(req.reason()).trim();
        jdbc.update("""
                INSERT INTO batch_break (id, institute_id, package_session_id, from_date, to_date, reason, created_by_user_id)
                VALUES (:id, :inst, :ps, :from, :to, :reason, :user)
                """, new MapSqlParameterSource("id", id).addValue("inst", instituteId).addValue("ps", batch.packageSessionId())
                .addValue("from", req.fromDate()).addValue("to", req.toDate())
                .addValue("reason", reason.isEmpty() ? null : (reason.length() > 255 ? reason.substring(0, 255) : reason))
                .addValue("user", userId));
        return id;
    }

    @Transactional
    public void deleteBreak(Batch batch, String breakId) {
        int n = jdbc.update("DELETE FROM batch_break WHERE id = :id AND package_session_id = :ps",
                Map.of("id", nz(breakId), "ps", batch.packageSessionId()));
        if (n == 0) throw new VacademyException("Break not found");
    }

    /**
     * Start dates for many batches from a sheet. A batch is named by its id or its name; it must belong
     * to the institute (and to the course when one is given) and its level must have a syllabus.
     */
    @Transactional
    public StartDatesResult startDates(String instituteId, StartDatesRequest req, String userId, boolean dryRun,
                                       java.util.function.Predicate<String> inScope) {
        List<Map<String, Object>> batches = jdbc.queryForList("""
                SELECT ps.id, ps.package_id, ps.level_id, s.session_name, p.package_name, l.level_name
                  FROM package_session ps
                  JOIN package_institute pi ON pi.package_id = ps.package_id AND pi.institute_id = :inst
                  JOIN package p ON p.id = ps.package_id
                  LEFT JOIN session s ON s.id = ps.session_id
                  LEFT JOIN level l ON l.id = ps.level_id
                 WHERE ps.status = 'ACTIVE' AND (CAST(:pkg AS varchar) IS NULL OR ps.package_id = CAST(:pkg AS varchar))
                """, new MapSqlParameterSource("inst", instituteId).addValue("pkg", req.packageId()));
        Map<String, Map<String, Object>> byId = new HashMap<>();
        Map<String, List<Map<String, Object>>> byName = new HashMap<>();
        for (Map<String, Object> b : batches) {
            byId.put((String) b.get("id"), b);
            byName.computeIfAbsent(norm((String) b.get("session_name")), k -> new ArrayList<>()).add(b);
        }
        List<RowError> errors = new ArrayList<>();
        List<StartDatePreview> previews = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int creates = 0, updates = 0;
        List<StartDateRow> rows = req.rows() == null ? List.of() : req.rows();
        for (int i = 0; i < rows.size(); i++) {
            StartDateRow row = rows.get(i);
            int rowNo = i + 2;
            String key = nz(row.batch()).trim();
            Map<String, Object> b = byId.get(key);
            if (b == null) {
                List<Map<String, Object>> named = byName.getOrDefault(norm(key), List.of());
                if (named.size() > 1) {
                    errors.add(new RowError(rowNo, "More than one batch is called \"" + key + "\". Use the batch id."));
                    continue;
                }
                b = named.isEmpty() ? null : named.get(0);
            }
            if (b == null) {
                errors.add(new RowError(rowNo, "No active batch \"" + key + "\""));
                continue;
            }
            String psId = (String) b.get("id");
            if (!inScope.test(psId)) {
                errors.add(new RowError(rowNo, "Batch \"" + key + "\" is not assigned to you"));
                continue;
            }
            if (!seen.add(psId)) {
                errors.add(new RowError(rowNo, "Batch \"" + key + "\" appears twice"));
                continue;
            }
            LocalDate start = parseDate(row.startDate());
            if (start == null) {
                errors.add(new RowError(rowNo, "Start date \"" + nz(row.startDate()) + "\" is not a date (use 2026-01-31)"));
                continue;
            }
            LocalDate end = null;
            if (StringUtils.hasText(row.endDate())) {
                end = parseDate(row.endDate());
                if (end == null || end.isBefore(start)) {
                    errors.add(new RowError(rowNo, "End date \"" + row.endDate() + "\" is not a date after the start"));
                    continue;
                }
            }
            int offset = 0;
            if (StringUtils.hasText(row.weekOffset())) {
                try {
                    offset = Integer.parseInt(row.weekOffset().trim());
                } catch (NumberFormatException e) {
                    offset = -1;
                }
                if (offset < 0 || offset > 1000) {
                    errors.add(new RowError(rowNo, "Week offset must be a whole number of 0 or more"));
                    continue;
                }
            }
            boolean hasPlan = activePlan(psId) != null;
            if (!hasPlan && syllabusService.activeSyllabusId((String) b.get("package_id"), (String) b.get("level_id")) == null) {
                errors.add(new RowError(rowNo, "\"" + b.get("level_name") + "\" of " + b.get("package_name")
                        + " has no syllabus yet"));
                continue;
            }
            if (hasPlan) updates++;
            else creates++;
            previews.add(new StartDatePreview(rowNo, psId, (String) b.get("session_name"), start, end, offset,
                    hasPlan ? "UPDATE" : "CREATE"));
        }
        if (rows.isEmpty()) errors.add(new RowError(0, "The sheet has no rows"));
        if (dryRun || !errors.isEmpty()) return new StartDatesResult(true, creates, updates, errors, previews);
        for (StartDatePreview pr : previews) {
            Map<String, Object> b = byId.get(pr.packageSessionId());
            Batch batch = new Batch(pr.packageSessionId(), (String) b.get("package_id"), (String) b.get("level_id"), null,
                    (String) b.get("package_name"), (String) b.get("level_name"), (String) b.get("session_name"));
            setPlan(batch, new PlanRequest(pr.packageSessionId(), pr.startDate(), pr.endDate(), pr.weekOffset()), userId);
        }
        return new StartDatesResult(false, creates, updates, List.of(), previews);
    }

    // ------------------------------------------------------------------ taught

    /**
     * What to show in the "Covered today" sheet for a date (and optionally one class): portions due in
     * this teaching week (or by this class) and not yet taught, ticked; earlier untaught portions and
     * the next few, unticked; and what this class already has marked.
     */
    public Map<String, Object> coveredToday(Batch batch, LocalDate date, String scheduleId) {
        Computed c = compute(batch);
        if (c == null || c.plan() == null) throw new VacademyException("Set this batch's start date first");
        LocalDate day = date == null ? SyllabusAccess.today() : date;
        LocalDate from = day, to = day;
        if (c.weeks()) {
            long weeksIn = Math.max(0, ChronoUnit.DAYS.between(c.plan().start(), day) / 7);
            from = c.plan().start().plusWeeks(weeksIn);
            to = from.plusDays(6);
        }
        Map<String, String> unitPath = unitPaths(c.units());
        List<Map<String, Object>> planned = new ArrayList<>(), earlier = new ArrayList<>(), next = new ArrayList<>(),
                thisClass = new ArrayList<>();
        for (PortionRow p : c.portions()) {
            TaughtRow t = c.taught().get(p.id());
            LocalDate due = c.result().portionDue().get(p.id());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id());
            m.put("text", p.text());
            m.put("unit", unitPath.get(p.unitId()));
            m.put("due", due);
            if (t != null) {
                if (scheduleId != null && scheduleId.equals(t.scheduleId())) thisClass.add(m);
                continue;
            }
            if (day.isBefore(c.plan().start())) {
                if (next.size() < NEXT_SUGGESTIONS) next.add(m);
            } else if (due != null && due.isBefore(from)) {
                earlier.add(m);
            } else if (due != null && !due.isAfter(to)) {
                planned.add(m);
            } else if (next.size() < NEXT_SUGGESTIONS) {
                next.add(m);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", day);
        out.put("period_start", from);
        out.put("period_end", to);
        out.put("this_class", thisClass);
        out.put("planned", planned);
        out.put("earlier", earlier);
        out.put("next", next);
        if (scheduleId != null) {
            List<Map<String, Object>> note = jdbc.queryForList("""
                    SELECT note FROM class_note WHERE session_schedule_id = :s AND package_session_id = :ps
                    """, Map.of("s", scheduleId, "ps", batch.packageSessionId()));
            out.put("note", note.isEmpty() ? null : note.get(0).get("note"));
            out.put("marked", !note.isEmpty());
        }
        return out;
    }

    /**
     * Records what a batch was taught. With a class, the ticked list replaces what that class had:
     * portions it no longer lists are unmarked; portions already taught in another class stay with
     * that class. The class counts as marked even when nothing is ticked.
     */
    @Transactional
    public Map<String, Object> markTaught(Batch batch, String instituteId, TaughtRequest req, String userId,
                                          String userName, String source) {
        PlanRow plan = requirePlan(batch);
        Set<String> portionIds = new LinkedHashSet<>(req.portionIds() == null ? List.of() : req.portionIds());
        if (!portionIds.isEmpty()) {
            List<String> valid = jdbc.queryForList("""
                    SELECT p.id FROM syllabus_portion p JOIN syllabus_unit u ON u.id = p.unit_id
                     WHERE u.syllabus_id = :s AND p.id IN (:ids) AND p.status = 'ACTIVE'
                    """, Map.of("s", plan.syllabusId(), "ids", portionIds), String.class);
            if (valid.size() != portionIds.size()) throw new VacademyException("Some portions are not in this batch's syllabus");
        }
        String scheduleId = StringUtils.hasText(req.sessionScheduleId()) ? req.sessionScheduleId() : null;
        LocalDate taughtOn = req.taughtOn();
        if (scheduleId != null) {
            List<LocalDate> date = jdbc.queryForList("""
                    SELECT ss.meeting_date FROM session_schedules ss JOIN live_session ls ON ls.id = ss.session_id
                     WHERE ss.id = :s AND ls.institute_id = :inst AND ls.status = 'LIVE'
                       AND ss.status IS DISTINCT FROM 'DELETED' AND ss.status IS DISTINCT FROM 'CANCELLED'
                       AND EXISTS (SELECT 1 FROM live_session_participants p WHERE p.session_id = ls.id
                                      AND p.source_type = 'BATCH' AND p.source_id = :ps)
                    """, Map.of("s", scheduleId, "inst", instituteId, "ps", batch.packageSessionId()), LocalDate.class);
            if (date.isEmpty()) throw new VacademyException("That class is not a class of this batch");
            taughtOn = date.get(0);
        }
        if (taughtOn == null) taughtOn = SyllabusAccess.today();
        if (taughtOn.isAfter(SyllabusAccess.today())) throw new VacademyException("A class in the future cannot be marked");

        int removed = 0;
        if (scheduleId != null) {
            List<String> had = jdbc.queryForList("""
                    SELECT portion_id FROM batch_portion_taught WHERE package_session_id = :ps AND session_schedule_id = :s
                    """, Map.of("ps", batch.packageSessionId(), "s", scheduleId), String.class);
            List<String> drop = had.stream().filter(id -> !portionIds.contains(id)).toList();
            if (!drop.isEmpty()) {
                removed = unmark(batch, instituteId, drop, userId, userName);
            }
        }
        int added = 0;
        for (String portionId : portionIds) {
            added += jdbc.update("""
                    INSERT INTO batch_portion_taught (id, institute_id, package_session_id, plan_id, portion_id, taught_on,
                                                      session_schedule_id, source, marked_by_user_id, marked_by_name)
                    VALUES (:id, :inst, :ps, :plan, :portion, :on, :s, :source, :user, :name)
                    ON CONFLICT (package_session_id, portion_id) DO NOTHING
                    """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                    .addValue("ps", batch.packageSessionId()).addValue("plan", plan.id()).addValue("portion", portionId)
                    .addValue("on", taughtOn).addValue("s", scheduleId).addValue("source", source)
                    .addValue("user", userId).addValue("name", userName));
        }
        if (scheduleId != null) {
            String note = nz(req.note()).trim();
            jdbc.update("""
                    INSERT INTO class_note (id, institute_id, session_schedule_id, package_session_id, note,
                                            marked_by_user_id, marked_by_name)
                    VALUES (:id, :inst, :s, :ps, :note, :user, :name)
                    ON CONFLICT (session_schedule_id, package_session_id)
                    DO UPDATE SET note = EXCLUDED.note, marked_by_user_id = EXCLUDED.marked_by_user_id,
                                  marked_by_name = EXCLUDED.marked_by_name, updated_at = now()
                    """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                    .addValue("s", scheduleId).addValue("ps", batch.packageSessionId())
                    .addValue("note", note.isEmpty() ? null : note).addValue("user", userId).addValue("name", userName));
        }
        if (added > 0) recordCompletedUnits(batch, instituteId);
        return Map.of("added", added, "removed", removed, "already_taught", portionIds.size() - added);
    }

    /**
     * Units whose every portion is now taught for the batch, recorded the first time (batch_unit_unlock).
     * Material unlocked by "When the batch completes a unit" reads this, so it stays open after an unmark.
     * Returns the units newly completed.
     */
    public List<String> recordCompletedUnits(Batch batch, String instituteId) {
        Computed c = compute(batch);
        if (c == null) return List.of();
        List<String> done = new ArrayList<>();
        unitCounts(c).forEach((unitId, n) -> {
            if (n[0] > 0 && n[0] == n[1]) done.add(unitId);
        });
        List<String> added = new ArrayList<>();
        for (String unitId : done) {
            int n = jdbc.update("""
                    INSERT INTO batch_unit_unlock (id, institute_id, package_session_id, unit_id)
                    VALUES (:id, :inst, :ps, :u) ON CONFLICT (package_session_id, unit_id) DO NOTHING
                    """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                    .addValue("ps", batch.packageSessionId()).addValue("u", unitId));
            if (n > 0) added.add(unitId);
        }
        return added;
    }

    /** unit → {portions in it (with descendants), portions taught}. */
    Map<String, int[]> unitCounts(Computed c) {
        Map<String, int[]> counts = new HashMap<>();
        Map<String, UnitRow> unitById = new HashMap<>();
        c.units().forEach(u -> unitById.put(u.id(), u));
        for (PortionRow p : c.portions()) {
            UnitRow u = unitById.get(p.unitId());
            if (u == null) continue;
            List<String> chain = new ArrayList<>(u.ancestors());
            chain.add(u.id());
            for (String id : chain) {
                int[] n = counts.computeIfAbsent(id, k -> new int[2]);
                n[0]++;
                if (c.taught().containsKey(p.id())) n[1]++;
            }
        }
        return counts;
    }

    /** Unmarks portions for a batch. The taught rows go; an audit entry keeps who did it. */
    @Transactional
    public int unmark(Batch batch, String instituteId, Collection<String> portionIds, String userId, String userName) {
        if (portionIds == null || portionIds.isEmpty()) return 0;
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT t.portion_id, t.taught_on, t.session_schedule_id, p.text FROM batch_portion_taught t
                  JOIN syllabus_portion p ON p.id = t.portion_id
                 WHERE t.package_session_id = :ps AND t.portion_id IN (:ids)
                """, Map.of("ps", batch.packageSessionId(), "ids", portionIds));
        if (rows.isEmpty()) return 0;
        jdbc.update("DELETE FROM batch_portion_taught WHERE package_session_id = :ps AND portion_id IN (:ids)",
                Map.of("ps", batch.packageSessionId(), "ids", portionIds));
        for (Map<String, Object> r : rows) {
            jdbc.update("""
                    INSERT INTO syllabus_audit (id, institute_id, package_session_id, action, detail, user_id, user_name)
                    VALUES (:id, :inst, :ps, 'UNMARK_TAUGHT', :detail, :user, :name)
                    """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                    .addValue("ps", batch.packageSessionId()).addValue("user", userId).addValue("name", userName)
                    .addValue("detail", "portion " + r.get("portion_id") + " (" + r.get("text") + "), taught on "
                            + r.get("taught_on") + (r.get("session_schedule_id") == null ? "" : ", class " + r.get("session_schedule_id"))));
        }
        return rows.size();
    }

    // ------------------------------------------------------------------ class log and "to mark"

    /** Classes held, newest first, with attendance, portions covered and the note; then marks made without a class. */
    public Map<String, Object> classLog(Batch batch, String instituteId) {
        LocalDate today = SyllabusAccess.today();
        List<Map<String, Object>> classes = batchClasses(instituteId, batch.packageSessionId(), today.minusDays(LOG_DAYS), today);
        Collections.reverse(classes);
        List<String> ids = classes.stream().map(c -> (String) c.get("schedule_id")).toList();
        Map<String, Integer> present = new HashMap<>();
        Map<String, List<String>> covered = new HashMap<>();
        Map<String, Map<String, Object>> notes = new HashMap<>();
        if (!ids.isEmpty()) {
            MapSqlParameterSource p = new MapSqlParameterSource("ids", ids).addValue("ps", batch.packageSessionId());
            jdbc.query("""
                    SELECT lsl.schedule_id, COUNT(DISTINCT lsl.user_source_id) AS n FROM live_session_logs lsl
                     WHERE lsl.schedule_id IN (:ids) AND lsl.log_type = 'ATTENDANCE_RECORDED' AND lsl.status = 'PRESENT'
                       AND lsl.user_source_type = 'USER'
                       AND lsl.user_source_id IN (SELECT m.user_id FROM student_session_institute_group_mapping m
                                                  WHERE m.package_session_id = :ps)
                     GROUP BY lsl.schedule_id
                    """, p, rs -> {
                present.put(rs.getString("schedule_id"), rs.getInt("n"));
            });
            jdbc.query("""
                    SELECT t.session_schedule_id, p.text FROM batch_portion_taught t JOIN syllabus_portion p ON p.id = t.portion_id
                      JOIN syllabus_unit u ON u.id = p.unit_id
                     WHERE t.package_session_id = :ps AND t.session_schedule_id IN (:ids)
                     ORDER BY u.depth, u.seq, p.seq
                    """, p, rs -> {
                covered.computeIfAbsent(rs.getString("session_schedule_id"), k -> new ArrayList<>()).add(rs.getString("text"));
            });
            for (Map<String, Object> n : jdbc.queryForList("""
                    SELECT session_schedule_id, note, marked_by_name, updated_at FROM class_note
                     WHERE package_session_id = :ps AND session_schedule_id IN (:ids)
                    """, p)) {
                notes.put((String) n.get("session_schedule_id"), n);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> c : classes) {
            String id = (String) c.get("schedule_id");
            Map<String, Object> m = new LinkedHashMap<>(c);
            m.put("present", present.getOrDefault(id, 0));
            m.put("covered", covered.getOrDefault(id, List.of()));
            Map<String, Object> note = notes.get(id);
            m.put("marked", note != null);
            m.put("note", note == null ? null : note.get("note"));
            m.put("marked_by", note == null ? null : note.get("marked_by_name"));
            out.add(m);
        }
        List<Map<String, Object>> withoutClass = plainDates(jdbc.queryForList("""
                SELECT t.taught_on, t.marked_by_name, string_agg(p.text, '\n' ORDER BY u.depth, u.seq, p.seq) AS covered,
                       COUNT(*) AS portions, MIN(t.source) AS source
                  FROM batch_portion_taught t JOIN syllabus_portion p ON p.id = t.portion_id
                  JOIN syllabus_unit u ON u.id = p.unit_id
                 WHERE t.package_session_id = :ps AND t.session_schedule_id IS NULL AND t.taught_on >= :from
                 GROUP BY t.taught_on, t.marked_by_name
                 ORDER BY t.taught_on DESC
                """, new MapSqlParameterSource("ps", batch.packageSessionId()).addValue("from", today.minusDays(LOG_DAYS))));
        return Map.of("classes", out, "without_class", withoutClass, "days", LOG_DAYS);
    }

    /** Classes of the last two weeks that ended more than a day ago and nobody has marked. */
    public List<Map<String, Object>> toMark(Batch batch, String instituteId) {
        LocalDate today = SyllabusAccess.today();
        Instant cutoff = Instant.now().minus(Duration.ofHours(24));
        List<Map<String, Object>> classes = batchClasses(instituteId, batch.packageSessionId(), today.minusDays(TO_MARK_DAYS), today);
        if (classes.isEmpty()) return List.of();
        Set<String> marked = new HashSet<>(jdbc.queryForList("""
                SELECT session_schedule_id FROM class_note WHERE package_session_id = :ps AND session_schedule_id IN (:ids)
                """, new MapSqlParameterSource("ps", batch.packageSessionId())
                .addValue("ids", classes.stream().map(c -> c.get("schedule_id")).toList()), String.class));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> c : classes) {
            if (marked.contains((String) c.get("schedule_id"))) continue;
            if (endsAt(c).isAfter(cutoff)) continue;
            out.add(c);
        }
        Collections.reverse(out);
        return out;
    }

    private List<Map<String, Object>> batchClasses(String instituteId, String packageSessionId, LocalDate from, LocalDate to) {
        return jdbc.queryForList("""
                SELECT ss.id AS schedule_id, ls.id AS session_id, ls.title, ls.timezone,
                       CAST(ss.meeting_date AS varchar) AS date, CAST(ss.start_time AS varchar) AS start_time,
                       CAST(ss.last_entry_time AS varchar) AS end_time,
                       COALESCE(own.ids, series.ids, ls.created_by_user_id) AS teacher_ids,
                       (SELECT COUNT(*) FROM live_session_participants p2 WHERE p2.session_id = ls.id
                           AND p2.source_type = 'BATCH') AS batch_count
                  FROM session_schedules ss
                  JOIN live_session ls ON ls.id = ss.session_id
                  LEFT JOIN LATERAL (SELECT string_agg(i.user_id, ',' ORDER BY i.user_id) AS ids
                                     FROM session_schedule_instructors i WHERE i.schedule_id = ss.id) own ON TRUE
                  LEFT JOIN LATERAL (SELECT string_agg(i.user_id, ',' ORDER BY i.user_id) AS ids
                                     FROM live_session_instructors i
                                     WHERE i.session_id = ls.id AND i.status = 'ACTIVE') series ON TRUE
                 WHERE ls.institute_id = :inst AND ls.status = 'LIVE'
                   AND ss.meeting_date BETWEEN :from AND :to AND ss.start_time IS NOT NULL
                   AND ss.status IS DISTINCT FROM 'DELETED' AND ss.status IS DISTINCT FROM 'CANCELLED'
                   AND EXISTS (SELECT 1 FROM live_session_participants p WHERE p.session_id = ls.id
                                  AND p.source_type = 'BATCH' AND p.source_id = :ps)
                 ORDER BY ss.meeting_date, ss.start_time, ss.id
                """, new MapSqlParameterSource("inst", instituteId).addValue("ps", packageSessionId)
                .addValue("from", from).addValue("to", to));
    }

    private static Instant endsAt(Map<String, Object> c) {
        ZoneId zone = ClassTimetableRepository.zone((String) c.get("timezone"));
        LocalDate date = LocalDate.parse((String) c.get("date"));
        LocalTime start = LocalTime.parse((String) c.get("start_time"));
        String endText = (String) c.get("end_time");
        LocalTime end = endText == null ? start : LocalTime.parse(endText);
        return date.plusDays(end.isBefore(start) ? 1 : 0).atTime(end).atZone(zone).toInstant();
    }

    // ------------------------------------------------------------------ helpers

    private PlanRow requirePlan(Batch batch) {
        PlanRow plan = activePlan(batch.packageSessionId());
        if (plan == null) throw new VacademyException("Set this batch's start date first");
        return plan;
    }

    private void requireUnitOf(String syllabusId, String unitId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM syllabus_unit WHERE id = :u AND syllabus_id = :s AND status = 'ACTIVE'
                """, Map.of("u", nz(unitId), "s", syllabusId), Integer.class);
        if (n == null || n == 0) throw new VacademyException("That unit is not in this batch's syllabus");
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

    private static Map<String, Object> batchMap(Batch b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("package_session_id", b.packageSessionId());
        m.put("package_id", b.packageId());
        m.put("level_id", b.levelId());
        m.put("course_name", b.courseName());
        m.put("level_name", b.levelName());
        m.put("batch_name", b.batchName());
        return m;
    }

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d/M/uuuu"), DateTimeFormatter.ofPattern("d-M-uuuu"),
            DateTimeFormatter.ofPattern("d.M.uuuu"), DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH));

    /** 2026-01-31, 31/1/2026, 31-01-2026, 31.1.2026, 31 Jan 2026. Day first: this is an Indian product. */
    static LocalDate parseDate(String text) {
        if (!StringUtils.hasText(text)) return null;
        String t = text.trim();
        if (t.length() > 10 && t.charAt(10) == 'T') t = t.substring(0, 10); // 2026-01-31T00:00:00 from a sheet
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(t, f);
            } catch (Exception ignored) {
                // try the next format
            }
        }
        return null;
    }

    /** SQL dates as LocalDate, so they reach the screen as 2026-01-31. */
    private static List<Map<String, Object>> plainDates(List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            r.forEach((k, v) -> m.put(k, v instanceof java.sql.Date d ? d.toLocalDate() : v));
            out.add(m);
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

    private static String norm(String s) {
        return nz(s).trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
