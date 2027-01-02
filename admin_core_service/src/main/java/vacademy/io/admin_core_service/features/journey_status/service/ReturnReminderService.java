package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakGuard;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.workflow.enums.WorkflowTriggerEvent;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Return reminders: a learner coming back from a break hears about it a few days before, and staff
 * get one alert. Off unless {@code JOURNEY_STATUS_SETTING.data.return_reminder.enabled} (and journey
 * status itself on); see {@link ReturnReminderSettings}.
 *
 * <p><b>Which date is the return date.</b> Two places hold one:
 * <ul>
 *   <li>a running break (enrolment_break, status ACTIVE, PAUSE or HOLD) with a planned last day
 *       ({@code ends_on}): the learner is back the day after, {@code ends_on + 1}. Open-ended breaks
 *       have no date and are never reminded;</li>
 *   <li>the journey status's next action date, for statuses of kind BREAK (staff type the planned
 *       return there) and REENTRY (the re-entry flow stores the return date there). STOPPED, RISK
 *       and ACTIVE statuses are left out: their next action date is a staff follow-up, not a
 *       return. A status row is skipped when the same batch (or the whole learner) has a running
 *       break with its own end date: the break's date wins.</li>
 * </ul>
 * A return date counts when it falls after today and at most {@code days_before} days ahead (in the
 * institute's time zone), so a break created late still gets its reminder once.
 *
 * <p><b>What is sent.</b> Nothing directly. The learner side fires the workflow event
 * LEARNER_RETURN_REMINDER, so the institute's own workflow picks the channel and wording; with no
 * active workflow for that event the learner part is skipped with a log line. Staff get one bell
 * alert (system alert, no email) per run listing who returns, sent to the institute's admins. Each
 * learner and return date is handled once (return_reminder_log).
 */
@Slf4j
@Service
public class ReturnReminderService {

    static final String STATEMENT_TIMEOUT = "60s";
    /** Rows read per source per institute; a school never has this many returns in one window. */
    static final int MAX_ROWS = 2000;
    /** Local hour (institute time zone) from which the day's reminders go out. */
    static final int SEND_HOUR = 9;
    static final int ALERT_LINES = 10;
    static final String EVENT = WorkflowTriggerEvent.LEARNER_RETURN_REMINDER.name();
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private JourneyStatusService statusService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private AuthService authService;
    @Autowired private NotificationService notificationService;
    @Autowired(required = false) private EnrolmentBreakGuard guard;
    @Autowired @Lazy private WorkflowTriggerService workflowTriggerService;

    /** One learner-in-batch coming back. packageSessionId null = a break on every batch. */
    public record Due(String userId, String packageSessionId, LocalDate returnDate, String source,
                      String statusLabel, String courseLabel) {
        String key() {
            return userId + "|" + (packageSessionId == null ? "" : packageSessionId) + "|" + returnDate;
        }
    }

    // ------------------------------------------------------------------ settings

    /** The rule for one institute, read fresh; off when journey status is off. */
    public ReturnReminderSettings settings(String instituteId) {
        try {
            String json = jdbc.query("SELECT setting_json FROM institutes WHERE id = ?",
                    rs -> rs.next() ? rs.getString(1) : null, instituteId);
            if (json == null || json.isBlank()) return ReturnReminderSettings.off();
            return ReturnReminderSettings.from(MAPPER.readTree(json).path("setting")
                    .path(JourneyStatusConfig.SETTING_KEY).path("data"));
        } catch (Exception e) {
            log.warn("[return-reminder] unreadable setting for institute {}: {}", instituteId, e.getMessage());
            return ReturnReminderSettings.off();
        }
    }

    /** Institutes with journey status and the return reminder on. One query; others are never touched. */
    List<String> institutes() {
        List<String> out = new ArrayList<>();
        jdbc.query("SELECT id, setting_json FROM institutes WHERE setting_json LIKE '%" + ReturnReminderSettings.KEY + "%'",
                rs -> {
                    try {
                        JsonNode data = MAPPER.readTree(rs.getString("setting_json"))
                                .path("setting").path(JourneyStatusConfig.SETTING_KEY).path("data");
                        if (JourneyStatusConfig.from(data).enabled() && ReturnReminderSettings.from(data).enabled()) {
                            out.add(rs.getString("id"));
                        }
                    } catch (Exception e) {
                        log.warn("[return-reminder] unreadable setting for institute {}: {}", rs.getString("id"), e.getMessage());
                    }
                });
        return out;
    }

    private ZoneId zone(String instituteId) {
        return guard != null ? guard.zone(instituteId) : ZoneId.of("Asia/Kolkata");
    }

    // ------------------------------------------------------------------ find

    /**
     * Returns due after {@code today} and at most {@code daysBefore} days ahead. Read-only, with a
     * statement timeout, at most {@link #MAX_ROWS} per source.
     */
    public List<Due> due(String instituteId, JourneyStatusConfig cfg, LocalDate today, int daysBefore) {
        LocalDate last = today.plusDays(daysBefore);
        List<String> statusKeys = cfg.statuses().stream()
                .filter(s -> "BREAK".equals(s.kind()) || "REENTRY".equals(s.kind()))
                .map(JourneyStatusConfig.Status::key).toList();
        TransactionTemplate read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        Object[] rows = read.execute(s -> {
            jdbc.execute("SET LOCAL statement_timeout = '" + STATEMENT_TIMEOUT + "'");
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(jdbc);
            // Running breaks with a planned last day: back the day after it.
            List<Map<String, Object>> breaks = named.queryForList("""
                    SELECT b.user_id, b.package_session_id, b.kind, b.ends_on
                      FROM enrolment_break b
                     WHERE b.institute_id = :institute AND b.status = 'ACTIVE' AND b.ends_on IS NOT NULL
                       AND b.ends_on >= :today AND b.ends_on < :last
                     ORDER BY b.ends_on, b.user_id
                     LIMIT :max
                    """, new MapSqlParameterSource("institute", instituteId)
                    .addValue("today", Date.valueOf(today)).addValue("last", Date.valueOf(last))
                    .addValue("max", MAX_ROWS));
            List<Map<String, Object>> statuses = statusKeys.isEmpty() ? List.of() : named.queryForList("""
                    SELECT j.user_id, j.package_session_id, j.status_key, j.next_action_date
                      FROM learner_journey_status j
                     WHERE j.institute_id = :institute AND j.status_key IN (:keys)
                       AND j.next_action_date > :today AND j.next_action_date <= :last
                     ORDER BY j.next_action_date, j.user_id
                     LIMIT :max
                    """, new MapSqlParameterSource("institute", instituteId).addValue("keys", statusKeys)
                    .addValue("today", Date.valueOf(today)).addValue("last", Date.valueOf(last))
                    .addValue("max", MAX_ROWS));
            // Every running break with its own end date, so a status row never doubles it.
            Set<String> dated = new HashSet<>();
            jdbc.query("SELECT user_id, package_session_id FROM enrolment_break "
                            + "WHERE institute_id = ? AND status = 'ACTIVE' AND ends_on IS NOT NULL",
                    rs -> {
                        String ps = rs.getString("package_session_id");
                        dated.add(rs.getString("user_id") + "|" + (ps == null ? "" : ps));
                    }, instituteId);
            return new Object[]{breaks, statuses, dated};
        });
        @SuppressWarnings("unchecked") List<Map<String, Object>> breaks = (List<Map<String, Object>>) rows[0];
        @SuppressWarnings("unchecked") List<Map<String, Object>> statuses = (List<Map<String, Object>>) rows[1];
        @SuppressWarnings("unchecked") Set<String> dated = (Set<String>) rows[2];

        Map<String, Due> out = new LinkedHashMap<>();
        for (Map<String, Object> r : breaks) {
            LocalDate back = toDate(r.get("ends_on")).plusDays(1);
            Due d = new Due((String) r.get("user_id"), (String) r.get("package_session_id"), back,
                    (String) r.get("kind"), null, null);
            out.putIfAbsent(d.key(), d);
        }
        for (Map<String, Object> r : statuses) {
            String userId = (String) r.get("user_id"), psId = (String) r.get("package_session_id");
            if (dated.contains(userId + "|" + psId) || dated.contains(userId + "|")) continue;
            Due d = new Due(userId, psId, toDate(r.get("next_action_date")), "STATUS",
                    cfg.labelOf((String) r.get("status_key")), null);
            out.putIfAbsent(d.key(), d);
        }
        return withCourseLabels(new ArrayList<>(out.values()));
    }

    private List<Due> withCourseLabels(List<Due> due) {
        List<String> psIds = due.stream().map(Due::packageSessionId).filter(p -> p != null).distinct().toList();
        if (psIds.isEmpty()) return due;
        Map<String, String> labels = new HashMap<>();
        new NamedParameterJdbcTemplate(jdbc).query("""
                SELECT ps.id, p.package_name, l.level_name, s.session_name
                  FROM package_session ps
                  LEFT JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                 WHERE ps.id IN (:ids)
                """, new MapSqlParameterSource("ids", psIds), rs -> {
            labels.put(rs.getString("id"), JourneyStatusService.label(rs.getString("package_name"),
                    rs.getString("level_name"), rs.getString("session_name")));
        });
        List<Due> out = new ArrayList<>(due.size());
        for (Due d : due) {
            out.add(new Due(d.userId(), d.packageSessionId(), d.returnDate(), d.source(), d.statusLabel(),
                    d.packageSessionId() == null ? null : labels.get(d.packageSessionId())));
        }
        return out;
    }

    private Set<String> alreadySent(String instituteId, List<Due> due) {
        Set<String> out = new HashSet<>();
        if (due.isEmpty()) return out;
        List<String> users = due.stream().map(Due::userId).distinct().toList();
        new NamedParameterJdbcTemplate(jdbc).query("""
                SELECT user_id, package_session_key, return_date FROM return_reminder_log
                 WHERE institute_id = :institute AND user_id IN (:users)
                """, new MapSqlParameterSource("institute", instituteId).addValue("users", users), rs -> {
            String ps = rs.getString("package_session_key");
            out.add(rs.getString("user_id") + "|" + (ps == null ? "" : ps) + "|" + toDate(rs.getObject("return_date")));
        });
        return out;
    }

    // ------------------------------------------------------------------ preview (dry run)

    /**
     * Who would be reminded if the job ran on {@code onDate} (default: today in the institute's
     * zone), with {@code daysBefore} (default: the saved setting). Sends nothing, writes nothing,
     * works while the setting is off.
     */
    public Map<String, Object> preview(String instituteId, LocalDate onDate, Integer daysBefore) {
        ReturnReminderSettings s = settings(instituteId);
        statusService.forget(instituteId);
        JourneyStatusConfig cfg = statusService.config(instituteId);
        LocalDate today = onDate != null ? onDate : LocalDate.now(zone(instituteId));
        int days = daysBefore != null ? ReturnReminderSettings.clampDays(daysBefore) : s.daysBefore();
        List<Due> due = due(instituteId, cfg, today, days);
        Set<String> sent = alreadySent(instituteId, due);
        Map<String, String> names = new HashMap<>();
        try {
            if (!due.isEmpty()) {
                authService.getUsersFromAuthServiceByUserIds(due.stream().map(Due::userId).distinct().toList())
                        .forEach(u -> names.put(u.getId(), u.getFullName()));
            }
        } catch (Exception e) {
            log.warn("[return-reminder] user lookup failed for institute {}: {}", instituteId, e.getMessage());
        }
        boolean workflow = false;
        try {
            workflow = workflowTriggerService.hasActiveWorkflow(EVENT, instituteId, instituteId);
        } catch (Exception e) {
            log.warn("[return-reminder] workflow lookup failed for institute {}: {}", instituteId, e.getMessage());
        }
        List<Map<String, Object>> items = new ArrayList<>();
        Map<String, Integer> bySource = new LinkedHashMap<>();
        for (Due d : due) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("user_id", d.userId());
            m.put("full_name", names.get(d.userId()));
            m.put("package_session_id", d.packageSessionId());
            m.put("course_label", d.courseLabel());
            m.put("return_date", d.returnDate().toString());
            m.put("days_to_return", ChronoUnit.DAYS.between(today, d.returnDate()));
            m.put("source", d.source());
            m.put("status_label", d.statusLabel());
            m.put("already_sent", sent.contains(d.key()));
            items.add(m);
            bySource.merge(d.source(), 1, Integer::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dry_run", true);
        out.put("enabled", cfg.enabled() && s.enabled());
        out.put("journey_status_enabled", cfg.enabled());
        out.put("setting", s.toJson());
        out.put("date", today.toString());
        out.put("days_before", days);
        out.put("window_from", today.plusDays(1).toString());
        out.put("window_to", today.plusDays(days).toString());
        out.put("learner_workflow_active", workflow);
        out.put("count", items.size());
        out.put("would_send", items.stream().filter(i -> !Boolean.TRUE.equals(i.get("already_sent"))).count());
        out.put("by_source", bySource);
        out.put("items", items);
        return out;
    }

    // ------------------------------------------------------------------ send

    /** One pass over every opted-in institute whose local send hour has come. Returns reminders handled. */
    public int run() {
        int handled = 0;
        for (String instituteId : institutes()) {
            try {
                ZonedDateTime now = ZonedDateTime.now(zone(instituteId));
                if (now.getHour() < SEND_HOUR) continue;
                handled += runInstitute(instituteId, now.toLocalDate());
            } catch (Exception e) {
                log.error("[return-reminder] institute {} failed: {}", instituteId, e.getMessage(), e);
            }
        }
        return handled;
    }

    int runInstitute(String instituteId, LocalDate today) {
        ReturnReminderSettings s = settings(instituteId);
        statusService.forget(instituteId);
        JourneyStatusConfig cfg = statusService.config(instituteId);
        if (!cfg.enabled() || !s.enabled() || (!s.notifyLearner() && !s.notifyStaff())) return 0;
        List<Due> due = due(instituteId, cfg, today, s.daysBefore());
        if (due.isEmpty()) return 0;

        Map<String, UserDTO> users = new HashMap<>();
        try {
            authService.getUsersFromAuthServiceByUserIds(due.stream().map(Due::userId).distinct().toList())
                    .forEach(u -> users.put(u.getId(), u));
        } catch (Exception e) {
            log.warn("[return-reminder] user lookup failed for institute {}: {}", instituteId, e.getMessage());
        }
        boolean workflow = false;
        if (s.notifyLearner()) {
            try {
                workflow = workflowTriggerService.hasActiveWorkflow(EVENT, instituteId, instituteId);
            } catch (Exception e) {
                log.warn("[return-reminder] workflow lookup failed for institute {}: {}", instituteId, e.getMessage());
            }
            if (!workflow) {
                log.info("[return-reminder] institute {}: no active {} workflow, learner reminders skipped", instituteId, EVENT);
            }
        }

        List<Due> claimed = new ArrayList<>();
        List<String> claimedIds = new ArrayList<>();
        for (Due d : due) {
            String id = claim(instituteId, d);
            if (id == null) continue; // already handled
            claimed.add(d);
            claimedIds.add(id);
            String result = "OFF";
            if (s.notifyLearner()) {
                result = workflow ? fire(instituteId, d, users.get(d.userId()), today) : "NO_WORKFLOW";
            }
            jdbc.update("UPDATE return_reminder_log SET learner_result = ? WHERE id = ?", result, id);
        }
        if (claimed.isEmpty()) return 0;
        if (s.notifyStaff() && alertStaff(instituteId, claimed, users, s.daysBefore())) {
            new NamedParameterJdbcTemplate(jdbc).update(
                    "UPDATE return_reminder_log SET staff_alerted = TRUE WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", claimedIds));
        }
        log.info("[return-reminder] institute {}: {} return(s) handled", instituteId, claimed.size());
        return claimed.size();
    }

    /** Records the return; the row id, or null when it was already handled (unique key). */
    String claim(String instituteId, Due d) {
        String id = UUID.randomUUID().toString();
        int n = jdbc.update("""
                INSERT INTO return_reminder_log (id, institute_id, user_id, package_session_key, return_date, source)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (institute_id, user_id, package_session_key, return_date) DO NOTHING
                """, id, instituteId, d.userId(), d.packageSessionId() == null ? "" : d.packageSessionId(),
                Date.valueOf(d.returnDate()), d.source());
        return n > 0 ? id : null;
    }

    private String fire(String instituteId, Due d, UserDTO user, LocalDate today) {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("userId", d.userId());
        ctx.put("packageSessionId", d.packageSessionId());
        ctx.put("courseName", d.courseLabel());
        ctx.put("returnDate", d.returnDate().toString());
        ctx.put("daysToReturn", ChronoUnit.DAYS.between(today, d.returnDate()));
        ctx.put("source", d.source());
        ctx.put("statusLabel", d.statusLabel());
        if (user != null) {
            ctx.put("learnerName", user.getFullName());
            ctx.put("learnerEmail", user.getEmail());
            ctx.put("learnerMobile", user.getMobileNumber());
        }
        String eventId = d.userId() + ":" + (d.packageSessionId() == null ? "all" : d.packageSessionId()) + ":" + d.returnDate();
        try {
            workflowTriggerService.handleTriggerEvents(EVENT, eventId, instituteId, ctx);
            return "SENT";
        } catch (Exception e) {
            log.warn("[return-reminder] {} for {} failed: {}", EVENT, eventId, e.getMessage());
            return "FAILED";
        }
    }

    /** One bell alert (no email) to the institute's admins. True when it was handed over. */
    private boolean alertStaff(String instituteId, List<Due> claimed, Map<String, UserDTO> users, int daysBefore) {
        try {
            List<String> adminIds = authService.requireUsersByInstituteAndRoles(instituteId, List.of("ADMIN")).stream()
                    .map(UserDTO::getId).filter(id -> id != null && !id.isBlank()).distinct().toList();
            if (adminIds.isEmpty()) return false;
            Map<String, Object> settings = new HashMap<>();
            settings.put("priority", 2);
            settings.put("isDismissible", true);
            settings.put("showBadge", true);
            settings.put("isActive", true);
            notificationService.createSystemAlertAnnouncement(instituteId, adminIds,
                    alertTitle(claimed.size(), daysBefore), alertBody(claimed, users), "system", "Return reminders",
                    "ADMIN", settings, "RETURN_REMINDER", instituteId + ":" + LocalDate.now(zone(instituteId)));
            return true;
        } catch (Exception e) {
            log.warn("[return-reminder] staff alert failed for institute {}: {}", instituteId, e.getMessage());
            return false;
        }
    }

    static String alertTitle(int n, int daysBefore) {
        return n == 1 ? "1 learner returns from a break in the next " + daysBefore + " days"
                : n + " learners return from a break in the next " + daysBefore + " days";
    }

    static String alertBody(List<Due> claimed, Map<String, UserDTO> users) {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < claimed.size() && i < ALERT_LINES; i++) {
            Due d = claimed.get(i);
            UserDTO u = users.get(d.userId());
            String name = u != null && u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName() : "A learner";
            lines.add(name + (d.courseLabel() != null ? " (" + d.courseLabel() + ")" : "") + " on " + SHORT.format(d.returnDate()));
        }
        if (claimed.size() > ALERT_LINES) lines.add("and " + (claimed.size() - ALERT_LINES) + " more");
        return String.join("; ", lines) + ". See each learner's journey for details.";
    }

    private static LocalDate toDate(Object o) {
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof java.util.Date d) return new java.sql.Date(d.getTime()).toLocalDate();
        return LocalDate.parse(String.valueOf(o).substring(0, 10));
    }
}
