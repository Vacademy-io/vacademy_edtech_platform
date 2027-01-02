package vacademy.io.admin_core_service.features.absence_followup.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.admin_core_service.features.journey_status.service.JourneyStatusConfig;
import vacademy.io.admin_core_service.features.journey_status.service.JourneyStatusService;
import vacademy.io.admin_core_service.features.workflow.enums.WorkflowTriggerEvent;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Absence follow-up: counts each learner's classes missed in a row, per batch, and makes sure someone
 * follows up (ABSENCE_FOLLOWUP_SETTING, off by default).
 *
 * <p><b>Which classes count.</b> A class counts once it has ended (plus a short grace for attendance to
 * arrive) and attendance was taken for it (at least one mark), on or after {@code count_from}, the day the
 * learner joined the batch and their first class day. A class on a day covered by a break of the learner
 * (a reminder hold or a pause, on that batch or on every batch: an informed leave) never counts, and does
 * not end the run either. Missed = no PRESENT mark. Attending any counted class ends the run.
 *
 * <p><b>Stages.</b> UL1, UL2… up to {@code max_stage} (the stage stays there for later misses). A learner
 * who missed their first class and has not attended since is on F1, F2… instead. The first class is the
 * first class day set by staff, or without one the first class after joining the institute. A missed extra
 * class (a short visit to another batch) or the first class after changing batches is UL1, never F1.
 *
 * <p><b>What happens.</b> Right after a miss at a student-message stage the learner gets the "you missed
 * class" message; before the next class, learners at a reminder stage get a reminder and staff get a
 * follow-up alert for learners at an alert stage (and every F stage). No reminder or alert is sent for a
 * class the learner already took leave for. Learner messages and staff WhatsApp go through the
 * institute's automation (workflow events {@code LEARNER_ABSENCE} and {@code LEARNER_ABSENCE_STAFF_ALERT});
 * the in-app bell, push and email to staff are sent directly. Still missing classes {@code risk_after_days}
 * after the first miss: staff are told, or the journey status is set to At Risk.
 */
@Slf4j
@Service
public class AbsenceFollowupService {

    public static final String OPEN = "OPEN";
    public static final String DONE = "DONE";
    public static final String CLOSED = "CLOSED";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Minutes after a class ends before it is judged: provider attendance arrives within this. */
    static final int GRACE_MINUTES = 45;
    /** Each batch's latest held classes looked at; far more than any stage needs. */
    static final int CLASSES_PER_BATCH = 40;
    static final int FEEDBACK_LOG_MAX = 50;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AuthService authService;
    @Autowired private InstituteTimezoneService timezoneService;
    @Autowired private WorkflowTriggerService workflowTriggerService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private AbsenceStaffNotifier staffNotifier;
    @Autowired(required = false) private JourneyStatusService journeyStatusService;

    // ------------------------------------------------------------------ settings

    public record InstituteRow(String id, AbsenceFollowupSettings settings) {}

    /** Institutes with the feature on. One query; others are never touched. */
    public List<InstituteRow> enabledInstitutes() {
        List<InstituteRow> out = new ArrayList<>();
        jdbc.query("SELECT id, setting_json FROM institutes WHERE setting_json LIKE '%" + AbsenceFollowupSettings.SETTING_KEY + "%'",
                rs -> {
                    try {
                        AbsenceFollowupSettings s = parse(rs.getString("setting_json"));
                        if (s.enabled()) out.add(new InstituteRow(rs.getString("id"), s));
                    } catch (Exception e) {
                        log.warn("[absence] unreadable setting for institute {}: {}", rs.getString("id"), e.getMessage());
                    }
                });
        return out;
    }

    public AbsenceFollowupSettings settings(String instituteId) {
        List<String> rows = jdbc.queryForList("SELECT setting_json FROM institutes WHERE id = ?", String.class, instituteId);
        if (rows.isEmpty() || rows.get(0) == null) return AbsenceFollowupSettings.off();
        try {
            return parse(rows.get(0));
        } catch (Exception e) {
            return AbsenceFollowupSettings.off();
        }
    }

    private static AbsenceFollowupSettings parse(String json) throws Exception {
        JsonNode data = MAPPER.readTree(json).path("setting").path(AbsenceFollowupSettings.SETTING_KEY).path("data");
        return AbsenceFollowupSettings.from(data);
    }

    /**
     * The day counting starts. When the setting has none (saved outside the settings page), today is
     * written into it once, so absences from before the feature was on never count.
     */
    LocalDate countFrom(String instituteId, AbsenceFollowupSettings s, LocalDate today) {
        if (s.countFrom() != null) return s.countFrom();
        jdbc.update("""
                UPDATE institutes SET setting_json = jsonb_set(setting_json::jsonb,
                       '{setting,ABSENCE_FOLLOWUP_SETTING,data,count_from}', to_jsonb(?::text))::text
                 WHERE id = ? AND (setting_json::jsonb #> '{setting,ABSENCE_FOLLOWUP_SETTING,data,count_from}') IS NULL
                """, today.toString(), instituteId);
        return today;
    }

    // ------------------------------------------------------------------ counting

    /** One counted class of a learner in a batch. */
    record ClassMark(String scheduleId, LocalDate date, boolean present) {}

    /** A learner's current run in one batch, worked out from attendance. */
    record Run(String userId, String packageSessionId, boolean firstClass, List<ClassMark> missed) {
        int count() { return missed.size(); }
        LocalDate latest() { return missed.isEmpty() ? null : missed.get(missed.size() - 1).date(); }
        LocalDate first() { return missed.isEmpty() ? null : missed.get(0).date(); }
    }

    /**
     * Every learner-in-batch with counted classes → their current run (empty = attended the latest).
     * Key "userId|packageSessionId".
     */
    Map<String, Run> runs(String instituteId, LocalDate from) {
        Map<String, List<ClassMark>> marks = new LinkedHashMap<>();
        Set<String> extraOnly = new HashSet<>();
        jdbc.query("""
                WITH held AS (
                    SELECT DISTINCT ss.id AS schedule_id, lsp.source_id AS package_session_id, ss.meeting_date, ss.start_time
                      FROM live_session ls
                      JOIN live_session_participants lsp ON lsp.session_id = ls.id AND lsp.source_type = 'BATCH'
                      JOIN session_schedules ss ON ss.session_id = ls.id
                     WHERE ls.institute_id = ?
                       AND ls.status = 'LIVE'
                       AND ss.status <> 'DELETED' AND ss.deleted_at IS NULL
                       AND ss.meeting_date >= ? AND ss.meeting_date <= CURRENT_DATE
                       AND ((ss.meeting_date + COALESCE(ss.last_entry_time, ss.start_time)
                             + CASE WHEN ss.last_entry_time < ss.start_time THEN INTERVAL '1 day' ELSE INTERVAL '0 day' END)
                               AT TIME ZONE COALESCE(NULLIF(ls.timezone, ''), 'Asia/Kolkata')) <= now() - make_interval(mins => ?)
                       AND EXISTS (SELECT 1 FROM live_session_logs l
                                    WHERE l.schedule_id = ss.id AND l.log_type = 'ATTENDANCE_RECORDED')
                ),
                recent AS (
                    SELECT h.*, ROW_NUMBER() OVER (PARTITION BY h.package_session_id
                                                   ORDER BY h.meeting_date DESC, h.start_time DESC) AS brn
                      FROM held h
                ),
                learner AS (
                    SELECT m.user_id, m.package_session_id, MIN(m.enrolled_date) AS enrolled_date,
                           bool_and(m.source IS NOT DISTINCT FROM 'EXTRA_CLASS') AS extra_only
                      FROM student_session_institute_group_mapping m
                     WHERE m.institute_id = ? AND m.status = 'ACTIVE'
                     GROUP BY m.user_id, m.package_session_id
                )
                SELECT e.user_id, e.package_session_id, e.extra_only,
                       h.schedule_id, h.meeting_date,
                       EXISTS (SELECT 1 FROM live_session_logs l
                                WHERE l.schedule_id = h.schedule_id AND l.user_source_id = e.user_id
                                  AND l.log_type = 'ATTENDANCE_RECORDED' AND l.status = 'PRESENT') AS present
                  FROM learner e
                  JOIN recent h ON h.package_session_id = e.package_session_id AND h.brn <= ?
                 WHERE (e.enrolled_date IS NULL OR h.meeting_date >= CAST(e.enrolled_date AS DATE))
                   AND NOT EXISTS (SELECT 1 FROM learner_class_start lcs
                                    WHERE lcs.user_id = e.user_id AND lcs.package_session_id = e.package_session_id
                                      AND h.meeting_date < lcs.start_date)
                   AND NOT EXISTS (SELECT 1 FROM enrolment_break b
                                    WHERE b.institute_id = ? AND b.user_id = e.user_id
                                      AND b.status IN ('ACTIVE', 'ENDED')
                                      AND (b.package_session_id IS NULL OR b.package_session_id = e.package_session_id)
                                      AND h.meeting_date >= b.starts_on
                                      AND h.meeting_date <= COALESCE(CAST(b.ended_at AS DATE), b.ends_on, DATE '9999-12-31'))
                 ORDER BY e.user_id, e.package_session_id, h.meeting_date ASC, h.start_time ASC
                """, rs -> {
                    String key = rs.getString("user_id") + "|" + rs.getString("package_session_id");
                    marks.computeIfAbsent(key, k -> new ArrayList<>()).add(new ClassMark(rs.getString("schedule_id"),
                            rs.getDate("meeting_date").toLocalDate(), rs.getBoolean("present")));
                    if (rs.getBoolean("extra_only")) extraOnly.add(key);
                }, instituteId, Date.valueOf(from), GRACE_MINUTES, instituteId, CLASSES_PER_BATCH, instituteId);
        if (marks.isEmpty()) return Map.of();

        Set<String> everPresent = everPresent(instituteId);
        Set<String> withStartDay = new HashSet<>(jdbc.queryForList(
                "SELECT user_id || '|' || package_session_id FROM learner_class_start WHERE institute_id = ?",
                String.class, instituteId));
        Set<String> attendedAny = everPresent.stream().map(k -> k.split("\\|", 2)[0]).collect(Collectors.toSet());
        Map<String, LocalDate> joined = joinedInstitute(instituteId);
        Map<String, Run> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<ClassMark>> e : marks.entrySet()) {
            String[] k = e.getKey().split("\\|", 2);
            List<ClassMark> all = e.getValue();
            int i = all.size();
            while (i > 0 && !all.get(i - 1).present()) i--;
            List<ClassMark> missed = new ArrayList<>(all.subList(i, all.size()));
            boolean first = !missed.isEmpty() && missedFirstClass(extraOnly.contains(e.getKey()),
                    everPresent.contains(e.getKey()), withStartDay.contains(e.getKey()),
                    attendedAny.contains(k[0]), joined.get(k[0]), from);
            out.put(e.getKey(), new Run(k[0], k[1], first, missed));
        }
        return out;
    }

    /**
     * Whether a learner missing classes of a batch missed their first class (F1, F2…) rather than a later
     * one (UL1, UL2…).
     *
     * @param extraOnly     they are in the batch only for extra classes
     * @param attendedBatch ever present in a class of the batch
     * @param startDaySet   staff set their first class day in the batch
     * @param attendedAny   ever present in any class of the institute
     * @param joined        the day they joined the institute; null when not known
     * @param from          the day counting starts
     */
    static boolean missedFirstClass(boolean extraOnly, boolean attendedBatch, boolean startDaySet,
                                    boolean attendedAny, LocalDate joined, LocalDate from) {
        if (extraOnly || attendedBatch) return false;
        if (startDaySet) return true;
        // No first class day: only someone new to the institute, not a learner who changed batches.
        return !attendedAny && joined != null && !joined.isBefore(from);
    }

    /** userId → the first day of their first enrolment in the institute, past ones too, extra classes aside. */
    private Map<String, LocalDate> joinedInstitute(String instituteId) {
        Map<String, LocalDate> out = new HashMap<>();
        jdbc.query("""
                SELECT m.user_id, CAST(MIN(m.enrolled_date) AS DATE) AS joined_on
                  FROM student_session_institute_group_mapping m
                 WHERE m.institute_id = ? AND m.enrolled_date IS NOT NULL AND m.user_id IS NOT NULL
                   AND m.source IS DISTINCT FROM 'EXTRA_CLASS'
                   AND m.status IN ('ACTIVE', 'INACTIVE', 'EXPIRED', 'TERMINATED')
                 GROUP BY m.user_id
                """, rs -> {
            out.put(rs.getString("user_id"), rs.getDate("joined_on").toLocalDate());
        }, instituteId);
        return out;
    }

    /** "userId|packageSessionId" of learners with any PRESENT mark in a class of the batch. */
    private Set<String> everPresent(String instituteId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT l.user_source_id || '|' || lsp.source_id
                  FROM live_session_logs l
                  JOIN session_schedules ss ON ss.id = l.schedule_id
                  JOIN live_session ls ON ls.id = ss.session_id
                  JOIN live_session_participants lsp ON lsp.session_id = ls.id AND lsp.source_type = 'BATCH'
                 WHERE ls.institute_id = ? AND l.log_type = 'ATTENDANCE_RECORDED' AND l.status = 'PRESENT'
                """, String.class, instituteId));
    }

    // ------------------------------------------------------------------ the hourly pass

    /** What one pass did, or would do (dry run). */
    public record PassResult(int opened, int moved, int closed, int studentMessages, int riskFlags,
                             Map<String, Integer> byStage) {}

    public PassResult evaluate(InstituteRow inst, boolean dryRun) {
        return evaluate(inst, dryRun, null);
    }

    /** {@code fromOverride}: dry runs only, count from this day instead of the saved one. */
    public PassResult evaluate(InstituteRow inst, boolean dryRun, LocalDate fromOverride) {
        AbsenceFollowupSettings s = inst.settings();
        ZoneId zone = timezoneService.getZone(inst.id());
        LocalDate today = LocalDate.now(zone);
        LocalDate from = dryRun && fromOverride != null ? fromOverride
                : dryRun && s.countFrom() == null ? today : countFrom(inst.id(), s, today);
        TransactionTemplate read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        Map<String, Run> runs = read.execute(st -> {
            jdbc.execute("SET LOCAL statement_timeout = '60s'");
            return runs(inst.id(), from);
        });
        Map<String, Map<String, Object>> open = openRows(inst.id());
        boolean studentBound = workflowBound(inst.id(), WorkflowTriggerEvent.LEARNER_ABSENCE.name());

        int opened = 0, moved = 0, closed = 0, messages = 0, risk = 0;
        Map<String, Integer> byStage = new LinkedHashMap<>();
        Map<String, UserDTO> users = new HashMap<>();
        Set<String> keys = new HashSet<>(runs.keySet());
        keys.addAll(open.keySet());
        for (String key : keys) {
            Run run = runs.get(key);
            Map<String, Object> row = open.get(key);
            if (run != null && !s.includes(run.userId())) continue;
            if (row != null && !s.includes((String) row.get("user_id"))) continue;
            try {
                if (run == null || run.count() == 0) {
                    if (row != null) {
                        if (!dryRun) close((String) row.get("id"), run == null ? "NO_CLASS" : "ATTENDED");
                        closed++;
                    }
                    continue;
                }
                int n = s.stageNumber(run.count());
                String stage = AbsenceFollowupSettings.stageLabel(run.firstClass(), n);
                byStage.merge(stage, 1, Integer::sum);
                String id;
                int messaged;
                if (row == null) {
                    id = UUID.randomUUID().toString();
                    if (!dryRun) insert(id, inst.id(), run, stage);
                    opened++;
                    messaged = 0;
                } else {
                    id = (String) row.get("id");
                    int before = ((Number) row.get("missed_count")).intValue();
                    messaged = ((Number) row.get("student_messaged_count")).intValue();
                    if (before == run.count() && stage.equals(row.get("stage"))
                            && String.valueOf(row.get("missed_dates")).equals(datesJson(run))) {
                        continue;
                    }
                    if (!dryRun) update(id, run, stage, run.count() > before);
                    moved++;
                }
                // "You missed class" to the learner: only for a fresh miss (yesterday or today), once per count.
                boolean fresh = run.latest() != null && !run.latest().isBefore(today.minusDays(1));
                if (!run.firstClass() && s.studentMessageStages().contains(n) && messaged < run.count() && fresh) {
                    if (!dryRun && studentBound) {
                        UserDTO u = user(users, run.userId());
                        Map<String, Object> ctx = learnerContext(inst.id(), id, run, stage, u, AbsenceMessages.STUDENT_MISSED,
                                s, null, zone);
                        ctx.put("kind", "MISSED");
                        fire(WorkflowTriggerEvent.LEARNER_ABSENCE.name(),
                                id + ":" + run.missed().get(run.count() - 1).scheduleId() + ":MISSED", inst.id(), ctx);
                    }
                    if (!dryRun) jdbc.update("UPDATE absence_followup SET student_messaged_count = ? WHERE id = ?", run.count(), id);
                    messages++;
                }
            } catch (Exception e) {
                log.warn("[absence] {} in institute {} failed: {}", key, inst.id(), e.getMessage());
            }
        }
        if (s.riskAfterDays() > 0) risk = riskPass(inst, today, zone, dryRun);
        if (!dryRun && (opened + moved + closed + messages + risk) > 0) {
            log.info("[absence] institute {}: {} opened, {} moved, {} closed, {} learner messages, {} risk",
                    inst.id(), opened, moved, closed, messages, risk);
        }
        return new PassResult(opened, moved, closed, messages, risk, byStage);
    }

    /** Learners still missing classes {@code risk_after_days} after the first miss: tell staff or set At Risk, once. */
    int riskPass(InstituteRow inst, LocalDate today, ZoneId zone, boolean dryRun) {
        AbsenceFollowupSettings s = inst.settings();
        List<Map<String, Object>> due = jdbc.queryForList("""
                SELECT * FROM absence_followup
                 WHERE institute_id = ? AND status <> 'CLOSED' AND risk_flagged_at IS NULL AND started_on <= ?
                """, inst.id(), Date.valueOf(today.minusDays(s.riskAfterDays())));
        int done = 0;
        for (Map<String, Object> row : due) {
            String userId = (String) row.get("user_id");
            if (!s.includes(userId)) continue;
            if (dryRun) { done++; continue; }
            try {
                String psId = (String) row.get("package_session_id");
                long days = ChronoUnit.DAYS.between(((Date) row.get("started_on")).toLocalDate(), today);
                boolean set = false;
                if (AbsenceFollowupSettings.RISK_AUTO.equals(s.riskAction()) && journeyStatusService != null) {
                    set = setAtRisk(inst.id(), userId, psId, (String) row.get("stage"), days);
                }
                if (!set) {
                    staffAlert(inst, row, AbsenceMessages.STAFF_RISK, extraValues(row, days), null, zone, "risk");
                }
                jdbc.update("UPDATE absence_followup SET risk_flagged_at = now(), updated_at = now() WHERE id = ?", row.get("id"));
                done++;
            } catch (Exception e) {
                log.warn("[absence] risk step for {} failed: {}", row.get("id"), e.getMessage());
            }
        }
        return done;
    }

    private boolean setAtRisk(String instituteId, String userId, String psId, String stage, long days) {
        JourneyStatusConfig cfg = journeyStatusService.config(instituteId);
        if (!cfg.enabled()) return false;
        String risk = cfg.autoRisk() != null ? cfg.autoRisk().status() : null;
        if (risk == null || cfg.status(risk) == null) {
            risk = cfg.statuses().stream().map(JourneyStatusConfig.Status::key)
                    .filter(k -> k.toLowerCase(Locale.ROOT).contains("risk")).findFirst().orElse(null);
        }
        if (risk == null) return false;
        String to = risk;
        String why = "Missed classes for " + days + " days with no response (" + stage + ")";
        String category = cfg.autoReason("absence", to);
        Boolean ok = new TransactionTemplate(transactionManager).execute(st -> journeyStatusService.apply(instituteId, cfg,
                userId, psId, to, why, category, null, JourneyStatusService.SOURCE_AUTO_RISK, null, "Absence follow-up", null,
                true, null, null));
        return Boolean.TRUE.equals(ok);
    }

    private Map<String, String> extraValues(Map<String, Object> row, long days) {
        Map<String, String> v = new HashMap<>();
        v.put("days", String.valueOf(days));
        return v;
    }

    // ------------------------------------------------------------------ the pre-class sweep

    /** A class of a batch that starts soon. */
    record NextClass(String scheduleId, String sessionId, String packageSessionId, LocalDate date, ZonedDateTime start) {}

    /**
     * Every few minutes: for open follow-ups whose batch has a class starting within {@code minutes_before},
     * the learner reminder and the staff alert, each once per class. Not for a class the learner took leave for.
     */
    public int sweep(InstituteRow inst) {
        AbsenceFollowupSettings s = inst.settings();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM absence_followup WHERE institute_id = ? AND status = 'OPEN'", inst.id());
        if (rows.isEmpty()) return 0;
        ZoneId zone = timezoneService.getZone(inst.id());
        Set<String> batches = rows.stream().map(r -> (String) r.get("package_session_id")).collect(Collectors.toSet());
        Map<String, NextClass> soon = classesStartingWithin(inst.id(), batches, s.minutesBefore());
        if (soon.isEmpty()) return 0;
        boolean studentBound = workflowBound(inst.id(), WorkflowTriggerEvent.LEARNER_ABSENCE.name());
        Map<String, UserDTO> users = new HashMap<>();
        int sent = 0;
        for (Map<String, Object> row : rows) {
            String userId = (String) row.get("user_id");
            NextClass next = soon.get((String) row.get("package_session_id"));
            if (next == null || !s.includes(userId)) continue;
            try {
                if (onLeave(inst.id(), userId, next.packageSessionId(), next.date())) continue;
                boolean first = Boolean.TRUE.equals(row.get("first_class"));
                int missed = ((Number) row.get("missed_count")).intValue();
                int n = s.stageNumber(missed);
                String id = (String) row.get("id");
                if (!first && s.studentReminderStages().contains(n)
                        && claim(id, "reminded_schedule_id", next.scheduleId())) {
                    if (studentBound) {
                        Run run = runOf(row);
                        Map<String, Object> ctx = learnerContext(inst.id(), id, run, (String) row.get("stage"),
                                user(users, userId), AbsenceMessages.STUDENT_REMINDER, s, next, zone);
                        ctx.put("kind", "REMINDER");
                        fire(WorkflowTriggerEvent.LEARNER_ABSENCE.name(), id + ":" + next.scheduleId() + ":REMINDER", inst.id(), ctx);
                    }
                    sent++;
                }
                if (s.alertsStaff(first, missed) && claim(id, "alerted_schedule_id", next.scheduleId())) {
                    staffAlert(inst, row, AbsenceMessages.STAFF_ALERT, Map.of(), next, zone, next.scheduleId());
                    sent++;
                }
            } catch (Exception e) {
                log.warn("[absence] pre-class step for {} failed: {}", row.get("id"), e.getMessage());
            }
        }
        return sent;
    }

    /** Records that this class was handled for this column; false when it already was. */
    private boolean claim(String id, String column, String scheduleId) {
        return jdbc.update("UPDATE absence_followup SET " + column + " = ?, updated_at = now() WHERE id = ? AND "
                + column + " IS DISTINCT FROM ?", scheduleId, id, scheduleId) > 0;
    }

    /** Per batch, its class starting from now to {@code minutes} ahead (the earliest). */
    Map<String, NextClass> classesStartingWithin(String instituteId, Collection<String> batches, int minutes) {
        return nextClasses(instituteId, batches, minutes);
    }

    /** Per batch, its next class from now (limited to {@code withinMinutes} when given). */
    Map<String, NextClass> nextClasses(String instituteId, Collection<String> batches, Integer withinMinutes) {
        Map<String, NextClass> out = new HashMap<>();
        if (batches.isEmpty()) return out;
        String in = String.join(",", batches.stream().map(b -> "?").toList());
        List<Object> args = new ArrayList<>();
        args.add(instituteId);
        args.addAll(batches);
        String window = withinMinutes == null ? "now() + INTERVAL '60 day'" : "now() + make_interval(mins => " + withinMinutes + ")";
        jdbc.query("""
                SELECT DISTINCT ON (lsp.source_id) lsp.source_id AS package_session_id, ss.id AS schedule_id,
                       ls.id AS session_id, ss.meeting_date, ss.start_time,
                       COALESCE(NULLIF(ls.timezone, ''), 'Asia/Kolkata') AS tz
                  FROM live_session ls
                  JOIN live_session_participants lsp ON lsp.session_id = ls.id AND lsp.source_type = 'BATCH'
                  JOIN session_schedules ss ON ss.session_id = ls.id
                 WHERE ls.institute_id = ? AND ls.status = 'LIVE'
                   AND ss.status <> 'DELETED' AND ss.deleted_at IS NULL
                   AND lsp.source_id IN (""" + in + """
                )
                   AND ss.meeting_date BETWEEN CURRENT_DATE - 1 AND CURRENT_DATE + 61
                   AND ((ss.meeting_date + ss.start_time) AT TIME ZONE COALESCE(NULLIF(ls.timezone, ''), 'Asia/Kolkata')) > now()
                   AND ((ss.meeting_date + ss.start_time) AT TIME ZONE COALESCE(NULLIF(ls.timezone, ''), 'Asia/Kolkata')) <= """ + window + """

                 ORDER BY lsp.source_id, ss.meeting_date, ss.start_time
                """, rs -> {
                    ZoneId tz;
                    try { tz = ZoneId.of(rs.getString("tz")); } catch (Exception e) { tz = ZoneId.of("Asia/Kolkata"); }
                    LocalDate d = rs.getDate("meeting_date").toLocalDate();
                    ZonedDateTime start = LocalDateTime.of(d, rs.getTime("start_time").toLocalTime()).atZone(tz);
                    out.put(rs.getString("package_session_id"), new NextClass(rs.getString("schedule_id"),
                            rs.getString("session_id"), rs.getString("package_session_id"), d, start));
                }, args.toArray());
        return out;
    }

    /** The learner took leave for that day: a hold or pause on the batch, or on every batch, covers it. */
    boolean onLeave(String instituteId, String userId, String psId, LocalDate day) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM enrolment_break b
                 WHERE b.institute_id = ? AND b.user_id = ? AND b.status IN ('ACTIVE', 'ENDED')
                   AND (b.package_session_id IS NULL OR b.package_session_id = ?)
                   AND ? >= b.starts_on
                   AND ? <= COALESCE(CAST(b.ended_at AS DATE), b.ends_on, DATE '9999-12-31')
                """, Integer.class, instituteId, userId, psId, Date.valueOf(day), Date.valueOf(day));
        return n != null && n > 0;
    }

    /**
     * One staff alert about one learner: the in-app bell, push and email to every recipient (as the
     * settings say), and the staff WhatsApp automation once per recipient with a mobile number.
     */
    void staffAlert(InstituteRow inst, Map<String, Object> row, String key, Map<String, String> extra,
                    NextClass next, ZoneId zone, String occurrence) {
        AbsenceFollowupSettings s = inst.settings();
        String psId = (String) row.get("package_session_id");
        Run run = runOf(row);
        List<String> teacherIds = next != null
                ? staffNotifier.teachersBySession(Set.of(next.sessionId())).getOrDefault(next.sessionId(), List.of())
                : List.of();
        Set<String> lookup = new HashSet<>(teacherIds);
        lookup.add(run.userId());
        Map<String, UserDTO> users = users(lookup);
        List<String> teacherNames = new ArrayList<>();
        for (String t : teacherIds) {
            UserDTO tu = users.get(t);
            if (tu != null && tu.getFullName() != null) teacherNames.add(tu.getFullName());
        }
        Map<String, String> v = values(inst.id(), run, (String) row.get("stage"), users.get(run.userId()), next, teacherNames,
                (String) row.get("last_feedback"), zone);
        v.putAll(extra);
        AbsenceMessages.Filled m = AbsenceMessages.fill(s.messages(), key, v);
        List<UserDTO> to = staffNotifier.recipients(inst.id(), s, psId, next == null ? null : next.sessionId());
        if (to.isEmpty()) {
            log.info("[absence] no staff to alert for {} in institute {}", row.get("id"), inst.id());
            return;
        }
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("followupId", row.get("id"));
        ctx.put("userId", run.userId());
        ctx.put("packageSessionId", psId);
        ctx.put("stage", row.get("stage"));
        ctx.put("kind", AbsenceMessages.STAFF_RISK.equals(key) ? "RISK" : "FOLLOW_UP");
        ctx.put("missedCount", run.count());
        ctx.put("missedDates", v.get("missed_dates"));
        ctx.put("batchName", v.get("batch"));
        ctx.put("nextClassTime", v.get("next_class_time"));
        ctx.put("learnerName", v.get("name"));
        ctx.put("learnerMobile", v.get("mobile"));
        putMessage(ctx, m);
        boolean whatsapp = workflowBound(inst.id(), WorkflowTriggerEvent.LEARNER_ABSENCE_STAFF_ALERT.name());
        staffNotifier.deliver(inst.id(), s, to, m, (String) row.get("id"));
        if (!whatsapp) return;
        for (UserDTO staff : to) {
            if (staff.getMobileNumber() == null || staff.getMobileNumber().isBlank()) continue;
            Map<String, Object> c = new HashMap<>(ctx);
            c.put("staffUserId", staff.getId());
            c.put("staffName", staff.getFullName());
            c.put("staffMobile", staff.getMobileNumber());
            c.put("staffEmail", staff.getEmail());
            fire(WorkflowTriggerEvent.LEARNER_ABSENCE_STAFF_ALERT.name(),
                    row.get("id") + ":" + occurrence + ":" + staff.getId(), inst.id(), c);
        }
    }

    // ------------------------------------------------------------------ staff page

    /** The follow-up list for staff: open (to call), done (called), or recently closed. */
    public List<Map<String, Object>> list(String instituteId, String status) {
        String st = status == null ? "OPEN" : status.toUpperCase(Locale.ROOT);
        String where = switch (st) {
            case "DONE" -> "status = 'DONE'";
            case "CLOSED" -> "status = 'CLOSED' AND closed_at > now() - INTERVAL '30 day'";
            case "ALL" -> "(status <> 'CLOSED' OR closed_at > now() - INTERVAL '30 day')";
            default -> "status = 'OPEN'";
        };
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM absence_followup WHERE institute_id = ? AND " + where + " ORDER BY missed_count DESC, started_on ASC LIMIT 2000",
                instituteId);
        if (rows.isEmpty()) return List.of();
        ZoneId zone = timezoneService.getZone(instituteId);
        LocalDate today = LocalDate.now(zone);
        Set<String> batches = rows.stream().map(r -> (String) r.get("package_session_id")).collect(Collectors.toSet());
        Map<String, NextClass> next = nextClasses(instituteId, batches, null);
        Map<String, String> labels = batchLabels(batches);
        Map<String, List<String>> teacherIds = staffNotifier.teachersBySession(next.values().stream()
                .map(NextClass::sessionId).collect(Collectors.toSet()));
        Set<String> userIds = new HashSet<>();
        rows.forEach(r -> userIds.add((String) r.get("user_id")));
        teacherIds.values().forEach(userIds::addAll);
        Map<String, UserDTO> users = users(userIds);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String userId = (String) r.get("user_id"), psId = (String) r.get("package_session_id");
            UserDTO u = users.get(userId);
            NextClass nc = next.get(psId);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.get("id"));
            m.put("user_id", userId);
            m.put("learner_name", u != null ? u.getFullName() : null);
            m.put("mobile", u != null ? u.getMobileNumber() : null);
            m.put("email", u != null ? u.getEmail() : null);
            m.put("package_session_id", psId);
            m.put("batch", labels.get(psId));
            m.put("stage", r.get("stage"));
            m.put("first_class", r.get("first_class"));
            m.put("missed_count", r.get("missed_count"));
            m.put("missed_dates", dates((String) r.get("missed_dates")));
            LocalDate started = ((Date) r.get("started_on")).toLocalDate();
            m.put("started_on", started.toString());
            m.put("days", ChronoUnit.DAYS.between(started, today));
            m.put("status", r.get("status"));
            m.put("closed_reason", r.get("closed_reason"));
            m.put("last_feedback", r.get("last_feedback"));
            m.put("last_feedback_at", r.get("last_feedback_at") == null ? null : ((Timestamp) r.get("last_feedback_at")).toInstant().toString());
            m.put("last_feedback_by", r.get("last_feedback_by_name"));
            m.put("feedback_log", feedbackLog((String) r.get("feedback_log")));
            m.put("risk_flagged", r.get("risk_flagged_at") != null);
            if (nc != null) {
                m.put("next_class_at", nc.start().toInstant().toString());
                m.put("next_class_on_leave", onLeave(instituteId, userId, psId, nc.date()));
                List<String> names = new ArrayList<>();
                for (String t : teacherIds.getOrDefault(nc.sessionId(), List.of())) {
                    UserDTO tu = users.get(t);
                    if (tu != null && tu.getFullName() != null) names.add(tu.getFullName());
                }
                m.put("teachers", names);
            } else {
                m.put("next_class_at", null);
                m.put("teachers", List.of());
            }
            out.add(m);
        }
        return out;
    }

    /** Open follow-ups of these learners, for badges (fee dues, learner lists): userId → stages, worst first. */
    public Map<String, List<Map<String, Object>>> stagesOf(String instituteId, Collection<String> userIds) {
        Map<String, List<Map<String, Object>>> out = new HashMap<>();
        if (userIds == null || userIds.isEmpty()) return out;
        List<String> ids = new ArrayList<>(userIds);
        for (int i = 0; i < ids.size(); i += 500) {
            List<String> chunk = ids.subList(i, Math.min(ids.size(), i + 500));
            String in = String.join(",", chunk.stream().map(x -> "?").toList());
            List<Object> args = new ArrayList<>();
            args.add(instituteId);
            args.addAll(chunk);
            jdbc.query("SELECT user_id, package_session_id, stage, missed_count, status FROM absence_followup "
                    + "WHERE institute_id = ? AND status <> 'CLOSED' AND user_id IN (" + in + ") ORDER BY missed_count DESC", rs -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("package_session_id", rs.getString("package_session_id"));
                m.put("stage", rs.getString("stage"));
                m.put("missed_count", rs.getInt("missed_count"));
                m.put("status", rs.getString("status"));
                out.computeIfAbsent(rs.getString("user_id"), k -> new ArrayList<>()).add(m);
            }, args.toArray());
        }
        return out;
    }

    /** Saves what the call found; {@code done} marks the follow-up done until the learner misses again. */
    public Map<String, Object> saveFeedback(String instituteId, String id, String text, boolean done,
                                            String actorId, String actorName) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM absence_followup WHERE id = ? AND institute_id = ?", id, instituteId);
        if (rows.isEmpty()) throw new VacademyException("Follow-up not found");
        Map<String, Object> row = rows.get(0);
        if (CLOSED.equals(row.get("status"))) throw new VacademyException("This follow-up is closed: the student attended again");
        String note = text == null ? "" : text.trim();
        if (note.isEmpty() && !done) throw new VacademyException("Write what the call found, or mark it done");
        if (note.length() > 4000) note = note.substring(0, 4000);
        List<Map<String, Object>> logList = feedbackLog((String) row.get("feedback_log"));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("at", Instant.now().toString());
        entry.put("by", actorName);
        entry.put("by_user_id", actorId);
        entry.put("stage", row.get("stage"));
        entry.put("text", note);
        entry.put("done", done);
        logList.add(0, entry);
        if (logList.size() > FEEDBACK_LOG_MAX) logList = new ArrayList<>(logList.subList(0, FEEDBACK_LOG_MAX));
        String logJson;
        try { logJson = MAPPER.writeValueAsString(logList); } catch (Exception e) { logJson = "[]"; }
        jdbc.update("""
                UPDATE absence_followup
                   SET last_feedback = COALESCE(NULLIF(?, ''), last_feedback),
                       last_feedback_at = CASE WHEN ? <> '' THEN now() ELSE last_feedback_at END,
                       last_feedback_by_name = CASE WHEN ? <> '' THEN ? ELSE last_feedback_by_name END,
                       feedback_log = ?, status = CASE WHEN ? THEN 'DONE' ELSE status END, updated_at = now()
                 WHERE id = ?
                """, note, note, note, actorName, logJson, done, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("status", done ? DONE : row.get("status"));
        out.put("feedback_log", logList);
        return out;
    }

    // ------------------------------------------------------------------ rows

    private Map<String, Map<String, Object>> openRows(String instituteId) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT * FROM absence_followup WHERE institute_id = ? AND status <> 'CLOSED'", instituteId)) {
            out.put(r.get("user_id") + "|" + r.get("package_session_id"), r);
        }
        return out;
    }

    private void insert(String id, String instituteId, Run run, String stage) {
        jdbc.update("""
                INSERT INTO absence_followup (id, institute_id, user_id, package_session_id, first_class, missed_count,
                       stage, missed_dates, last_missed_schedule_id, started_on, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN')
                ON CONFLICT DO NOTHING
                """, id, instituteId, run.userId(), run.packageSessionId(), run.firstClass(), run.count(), stage,
                datesJson(run), run.missed().get(run.count() - 1).scheduleId(), Date.valueOf(run.first()));
    }

    /** A new miss reopens a follow-up staff marked done; a later leave that excuses a class only lowers the count. */
    private void update(String id, Run run, String stage, boolean newMiss) {
        jdbc.update("""
                UPDATE absence_followup
                   SET missed_count = ?, stage = ?, missed_dates = ?, last_missed_schedule_id = ?, first_class = ?,
                       started_on = ?, status = CASE WHEN ? THEN 'OPEN' ELSE status END,
                       student_messaged_count = LEAST(student_messaged_count, ?), updated_at = now()
                 WHERE id = ?
                """, run.count(), stage, datesJson(run), run.missed().get(run.count() - 1).scheduleId(), run.firstClass(),
                Date.valueOf(run.first()), newMiss, run.count(), id);
    }

    private void close(String id, String reason) {
        jdbc.update("UPDATE absence_followup SET status = 'CLOSED', closed_reason = ?, closed_at = now(), updated_at = now() WHERE id = ?",
                reason, id);
    }

    static String datesJson(Run run) {
        try {
            return MAPPER.writeValueAsString(run.missed().stream().map(m -> m.date().toString()).toList());
        } catch (Exception e) {
            return "[]";
        }
    }

    static List<String> dates(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return MAPPER.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    static List<Map<String, Object>> feedbackLog(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return MAPPER.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** The run as stored (for messages sent from the sweep). */
    static Run runOf(Map<String, Object> row) {
        List<ClassMark> marks = new ArrayList<>();
        for (String d : dates((String) row.get("missed_dates"))) marks.add(new ClassMark(null, LocalDate.parse(d), false));
        return new Run((String) row.get("user_id"), (String) row.get("package_session_id"),
                Boolean.TRUE.equals(row.get("first_class")), marks);
    }

    // ------------------------------------------------------------------ messages

    /** Values for the wording: the learner, their run, the batch and the next class. */
    Map<String, String> values(String instituteId, Run run, String stage, UserDTO u, NextClass next,
                               List<String> teacherNames, String lastFeedback, ZoneId zone) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("name", u != null ? u.getFullName() : null);
        v.put("mobile", u != null ? u.getMobileNumber() : null);
        v.put("stage", stage);
        v.put("missed_count", String.valueOf(run.count()));
        v.put("missed_date", run.latest() == null ? null : run.latest().format(DAY));
        v.put("first_missed_date", run.first() == null ? null : run.first().format(DAY));
        v.put("missed_dates", run.missed().stream().map(m -> m.date().format(DAY)).collect(Collectors.joining(", ")));
        v.put("batch", batchLabels(List.of(run.packageSessionId())).get(run.packageSessionId()));
        v.put("teacher", teacherNames == null || teacherNames.isEmpty() ? null : String.join(", ", teacherNames));
        v.put("next_class_time", next == null ? null : next.start().format(WHEN) + " " + shortZone(next.start()));
        v.put("last_feedback", lastFeedback);
        if (run.first() != null) v.put("days", String.valueOf(ChronoUnit.DAYS.between(run.first(), LocalDate.now(zone))));
        return v;
    }

    private static String shortZone(ZonedDateTime t) {
        return "Asia/Kolkata".equals(t.getZone().getId()) || "Asia/Calcutta".equals(t.getZone().getId())
                ? "IST" : t.getZone().getId();
    }

    private Map<String, Object> learnerContext(String instituteId, String followupId, Run run, String stage, UserDTO u,
                                               String key, AbsenceFollowupSettings s, NextClass next, ZoneId zone) {
        Map<String, String> v = values(instituteId, run, stage, u, next, null, null, zone);
        AbsenceMessages.Filled m = AbsenceMessages.fill(s.messages(), key, v);
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("followupId", followupId);
        ctx.put("userId", run.userId());
        ctx.put("packageSessionId", run.packageSessionId());
        ctx.put("stage", stage);
        ctx.put("missedCount", run.count());
        ctx.put("missedDates", v.get("missed_dates"));
        ctx.put("batchName", v.get("batch"));
        ctx.put("nextClassTime", v.get("next_class_time"));
        ctx.put("learnerName", u != null ? u.getFullName() : null);
        ctx.put("learnerEmail", u != null ? u.getEmail() : null);
        ctx.put("learnerMobile", u != null ? u.getMobileNumber() : null);
        putMessage(ctx, m);
        return ctx;
    }

    static void putMessage(Map<String, Object> ctx, AbsenceMessages.Filled m) {
        ctx.put("templateKey", m.key());
        ctx.put("messageSubject", m.subject());
        ctx.put("messageText", m.text());
        ctx.put("messageHtml", m.html());
        ctx.put("whatsappTemplate", m.whatsappTemplate());
        for (int i = 0; i < m.whatsappParams().size(); i++) ctx.put("wa" + (i + 1), m.whatsappParams().get(i));
    }

    Map<String, String> batchLabels(Collection<String> ids) {
        Map<String, String> out = new HashMap<>();
        if (ids == null || ids.isEmpty()) return out;
        String in = String.join(",", ids.stream().map(x -> "?").toList());
        jdbc.query("""
                SELECT ps.id, p.package_name, l.level_name, s.session_name
                  FROM package_session ps
                  LEFT JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                 WHERE ps.id IN (""" + in + ")", rs -> {
            List<String> parts = new ArrayList<>();
            for (String c : new String[]{"package_name", "level_name", "session_name"}) {
                String v = rs.getString(c);
                if (v != null && !v.isBlank() && !"DEFAULT".equalsIgnoreCase(v.trim())) parts.add(v.trim());
            }
            out.put(rs.getString("id"), String.join(" · ", parts));
        }, ids.toArray());
        return out;
    }

    UserDTO user(Map<String, UserDTO> cache, String userId) {
        if (!cache.containsKey(userId)) cache.putAll(users(List.of(userId)));
        return cache.get(userId);
    }

    Map<String, UserDTO> users(Collection<String> ids) {
        Map<String, UserDTO> out = new HashMap<>();
        List<String> all = new ArrayList<>(new HashSet<>(ids));
        for (int i = 0; i < all.size(); i += 200) {
            try {
                for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(all.subList(i, Math.min(all.size(), i + 200)))) {
                    if (u != null && u.getId() != null) out.put(u.getId(), u);
                }
            } catch (Exception e) {
                log.warn("[absence] user lookup failed: {}", e.getMessage());
            }
        }
        return out;
    }

    /** An institute workflow is listening for this event (else nothing would be sent). */
    public boolean workflowBound(String instituteId, String event) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM workflow_trigger wt JOIN workflow w ON w.id = wt.workflow_id
                 WHERE wt.institute_id = ? AND wt.trigger_event_name = ?
                   AND wt.status = 'ACTIVE' AND w.status = 'ACTIVE'
                """, Integer.class, instituteId, event);
        return n != null && n > 0;
    }

    void fire(String event, String eventId, String instituteId, Map<String, Object> ctx) {
        try {
            workflowTriggerService.handleTriggerEvents(event, eventId, instituteId, ctx);
        } catch (Exception e) {
            log.warn("[absence] {} {} failed: {}", event, eventId, e.getMessage());
        }
    }
}
