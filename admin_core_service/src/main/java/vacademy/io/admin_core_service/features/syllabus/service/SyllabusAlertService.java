package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.syllabus.planner.BatchPlanner.Span;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.Computed;
import vacademy.io.admin_core_service.features.syllabus.service.BatchPlanService.UnitRow;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess.Batch;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Units past their planned end that the batch has not completed. The daily job alerts the batch's
 * teachers once per unit (admin bell), and the admins once more when the unit is
 * admin_alert_after_days past its end. The same list shows on the batch's To mark list. Bell only:
 * no email or WhatsApp.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyllabusAlertService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final NamedParameterJdbcTemplate jdbc;
    private final SyllabusAccess access;
    private final BatchPlanService planService;
    private final SyllabusReportService reports;
    private final NotificationService notificationService;
    private final AuthService authService;

    public record OverdueUnit(String unitId, String title, LocalDate plannedEnd, int portionsLeft, long daysLate) {}

    /** Units (at the syllabus's alert depth) whose planned end is before today and that are not complete. */
    public List<OverdueUnit> overdueUnits(Computed c) {
        if (c == null || c.plan() == null) return List.of();
        LocalDate today = SyllabusAccess.today();
        boolean topOnly = !"ALL".equals(c.syllabus().get("alert_depth"));
        Map<String, int[]> counts = planService.unitCounts(c);
        Map<String, String> paths = new HashMap<>();
        Map<String, String> titles = new HashMap<>();
        c.units().forEach(u -> titles.put(u.id(), u.title()));
        List<OverdueUnit> out = new ArrayList<>();
        for (UnitRow u : c.units()) {
            if (topOnly && u.depth() != 1) continue;
            Span s = c.result().units().get(u.id());
            if (s == null || s.end() == null || !s.end().isBefore(today)) continue;
            int[] n = counts.getOrDefault(u.id(), new int[2]);
            if (n[0] == 0 || n[1] >= n[0]) continue;
            List<String> parts = new ArrayList<>();
            u.ancestors().forEach(a -> parts.add(titles.get(a)));
            parts.add(u.title());
            paths.put(u.id(), String.join(" › ", parts));
            out.add(new OverdueUnit(u.id(), paths.get(u.id()), s.end(), n[0] - n[1],
                    java.time.temporal.ChronoUnit.DAYS.between(s.end(), today)));
        }
        return out;
    }

    public List<OverdueUnit> overdueUnits(Batch batch) {
        return overdueUnits(planService.compute(batch));
    }

    /** The daily run, every institute with syllabus tracking on. Returns {teacher alerts, admin alerts}. */
    public int[] run() {
        List<String> institutes = jdbc.queryForList("""
                SELECT DISTINCT s.institute_id FROM syllabus s JOIN batch_plan bp ON bp.syllabus_id = s.id
                 WHERE bp.status = 'ACTIVE'
                """, Map.of(), String.class);
        int teacher = 0, admin = 0;
        for (String inst : institutes) {
            try {
                if (!access.settings(inst).enabled()) continue;
                int[] r = runInstitute(inst);
                teacher += r[0];
                admin += r[1];
            } catch (Exception e) {
                log.warn("[syllabus] alerts failed for {}: {}", inst, e.getMessage());
            }
        }
        return new int[]{teacher, admin};
    }

    public int[] runInstitute(String instituteId) {
        int adminDays = access.settings(instituteId).adminAlertAfterDays();
        int teacher = 0, admin = 0;
        List<String> adminIds = null;
        for (Batch b : reports.plannedBatches(instituteId, ps -> true)) {
            Computed c = planService.compute(b);
            if (c == null || c.plan() == null) continue;
            planService.recordCompletedUnits(b, instituteId); // backfill: units completed before this release
            String label = String.join(" · ", Arrays.stream(new String[]{b.courseName(), b.levelName(), b.batchName()})
                    .filter(s -> s != null && !s.isBlank()).toList());
            for (OverdueUnit u : overdueUnits(c)) {
                if (claim(instituteId, b.packageSessionId(), u, "TEACHER")) {
                    List<String> teachers = teacherIds(b.packageSessionId());
                    if (teachers.isEmpty()) {
                        if (adminIds == null) adminIds = adminIds(instituteId);
                        teachers = adminIds;
                    }
                    send(instituteId, teachers, label + ": " + shortTitle(u) + " is behind plan",
                            shortTitle(u) + " was planned to end on " + DAY.format(u.plannedEnd()) + " and has "
                                    + u.portionsLeft() + " portion" + (u.portionsLeft() == 1 ? "" : "s")
                                    + " still to teach. Mark what was covered from the batch's Syllabus tab.",
                            b.packageSessionId() + ":" + u.unitId());
                    teacher++;
                }
                if (u.daysLate() >= adminDays && claim(instituteId, b.packageSessionId(), u, "ADMIN")) {
                    if (adminIds == null) adminIds = adminIds(instituteId);
                    send(instituteId, adminIds, label + ": " + shortTitle(u) + " is " + u.daysLate() + " days behind",
                            shortTitle(u) + " was planned to end on " + DAY.format(u.plannedEnd()) + " and still has "
                                    + u.portionsLeft() + " portion" + (u.portionsLeft() == 1 ? "" : "s") + " to teach.",
                            b.packageSessionId() + ":" + u.unitId() + ":admin");
                    admin++;
                }
            }
        }
        return new int[]{teacher, admin};
    }

    /** Records the alert; false when it was already sent (one per batch, unit and audience). */
    private boolean claim(String instituteId, String ps, OverdueUnit u, String audience) {
        return jdbc.update("""
                INSERT INTO syllabus_unit_alert (id, institute_id, package_session_id, unit_id, audience, planned_end)
                VALUES (:id, :inst, :ps, :u, :a, :end)
                ON CONFLICT (package_session_id, unit_id, audience) DO NOTHING
                """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("inst", instituteId)
                .addValue("ps", ps).addValue("u", u.unitId()).addValue("a", audience).addValue("end", u.plannedEnd())) > 0;
    }

    protected void send(String instituteId, List<String> userIds, String title, String body, String entityId) {
        if (userIds == null || userIds.isEmpty()) return;
        try {
            Map<String, Object> settings = new HashMap<>();
            settings.put("priority", 2);
            settings.put("isDismissible", true);
            settings.put("showBadge", true);
            settings.put("isActive", true);
            notificationService.createSystemAlertAnnouncement(instituteId, userIds, title, body, "system", "Syllabus",
                    "ADMIN", settings, "SYLLABUS_UNIT", entityId);
        } catch (Exception e) {
            log.warn("[syllabus] alert not sent ({}): {}", entityId, e.getMessage());
        }
    }

    protected List<String> teacherIds(String ps) {
        return jdbc.queryForList("""
                SELECT DISTINCT i.user_id FROM live_session_instructors i JOIN live_session ls ON ls.id = i.session_id
                 WHERE i.status = 'ACTIVE' AND ls.status = 'LIVE' AND i.user_id IS NOT NULL
                   AND EXISTS (SELECT 1 FROM live_session_participants p WHERE p.session_id = ls.id
                                  AND p.source_type = 'BATCH' AND p.source_id = :ps)
                """, Map.of("ps", ps), String.class);
    }

    protected List<String> adminIds(String instituteId) {
        try {
            return authService.requireUsersByInstituteAndRoles(instituteId, List.of("ADMIN")).stream()
                    .map(UserDTO::getId).filter(id -> id != null && !id.isBlank()).distinct().toList();
        } catch (Exception e) {
            log.warn("[syllabus] admins of {} not found: {}", instituteId, e.getMessage());
            return List.of();
        }
    }

    private static String shortTitle(OverdueUnit u) {
        int i = u.title().lastIndexOf(" › ");
        return i < 0 ? u.title() : u.title().substring(i + 3);
    }
}
