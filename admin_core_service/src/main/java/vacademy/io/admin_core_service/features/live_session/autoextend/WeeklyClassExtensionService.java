package vacademy.io.admin_core_service.features.live_session.autoextend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.hr_attendance.entity.Holiday;
import vacademy.io.admin_core_service.features.hr_attendance.repository.HolidayRepository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * {@code LIVE_SESSION_SETTING.autoExtendEnabled} / {@code autoExtendMonths}: keeps every running weekly
 * class scheduled that many months ahead, so classes do not stop because their last date was reached.
 * Off unless the institute switched it on. A class with {@code auto_extend = FALSE} ends on its last date.
 *
 * <p>A new date copies the last date of its slot: time, link, attendance and the reminders that date
 * still has to send. A room made by a provider for one date is not copied; the new date gets its own.
 * Nobody is told about the new dates.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WeeklyClassExtensionService {

    static final int DEFAULT_MONTHS = 6;
    static final int MAX_MONTHS = 12;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactionManager;
    private final HolidayRepository holidayRepository;

    public record Institute(String id, int monthsAhead) {
    }

    public List<Institute> enabledInstitutes() {
        List<Institute> out = new ArrayList<>();
        jdbc.query("SELECT id, setting_json FROM institutes WHERE setting_json LIKE '%autoExtendEnabled%'", rs -> {
            try {
                int months = monthsAhead(rs.getString("setting_json"));
                if (months > 0) out.add(new Institute(rs.getString("id"), months));
            } catch (Exception e) {
                log.warn("[weekly-classes] unreadable setting for institute {}: {}", rs.getString("id"), e.getMessage());
            }
        });
        return out;
    }

    /** Months to keep scheduled; 0 when the institute has not switched this on. */
    static int monthsAhead(String settingJson) throws Exception {
        JsonNode data = MAPPER.readTree(settingJson).path("setting").path("LIVE_SESSION_SETTING").path("data");
        if (!data.path("autoExtendEnabled").asBoolean(false)) return 0;
        int months = data.path("autoExtendMonths").asInt(DEFAULT_MONTHS);
        return months < 1 || months > MAX_MONTHS ? DEFAULT_MONTHS : months;
    }

    /** Returns how many dates were added. One class failing never stops the others. */
    public int extend(Institute institute, LocalDate today) {
        LocalDate until = today.plusMonths(institute.monthsAhead());
        List<String> sessions = classesRunningShort(institute.id(), today, until);
        if (sessions.isEmpty()) return 0;
        Set<LocalDate> holidays = holidayRepository.findClassHolidays(institute.id(), today, until).stream()
                .map(Holiday::getDate).collect(Collectors.toSet());
        int added = 0;
        for (String sessionId : sessions) {
            try {
                Integer n = new TransactionTemplate(transactionManager)
                        .execute(tx -> extendClass(sessionId, today, until, holidays));
                added += n == null ? 0 : n;
            } catch (Exception e) {
                log.error("[weekly-classes] could not extend class {}: {}", sessionId, e.getMessage(), e);
            }
        }
        if (added > 0) {
            log.info("[weekly-classes] institute {}: {} dates added up to {}", institute.id(), added, until);
        }
        return added;
    }

    /** Weekly classes still running whose last date leaves room for at least one more week. */
    private List<String> classesRunningShort(String instituteId, LocalDate today, LocalDate until) {
        return jdbc.queryForList("""
                SELECT ls.id
                FROM live_session ls
                JOIN session_schedules ss ON ss.session_id = ls.id
                     AND ss.status = 'LIVE' AND LOWER(ss.recurrence_type) = 'weekly' AND ss.rescheduled_at IS NULL
                WHERE ls.institute_id = ? AND ls.status = 'LIVE'
                  AND ls.auto_extend IS NOT FALSE
                  AND COALESCE(ls.source, '') = '' AND ls.booking_type_id IS NULL
                  AND (NOT EXISTS (SELECT 1 FROM live_session_participants p
                                   WHERE p.session_id = ls.id AND p.source_type = 'BATCH')
                       OR EXISTS (SELECT 1 FROM live_session_participants p
                                  JOIN package_session ps ON ps.id = p.source_id
                                  WHERE p.session_id = ls.id AND p.source_type = 'BATCH'
                                    AND ps.status IN ('ACTIVE', 'HIDDEN')))
                GROUP BY ls.id
                HAVING MAX(ss.meeting_date) >= ? AND MIN(ss.meeting_date) < MAX(ss.meeting_date)
                   AND EXISTS (SELECT 1 FROM session_schedules s2
                               WHERE s2.session_id = ls.id AND s2.status = 'LIVE' AND s2.rescheduled_at IS NULL
                                 AND LOWER(s2.recurrence_type) = 'weekly'
                               GROUP BY LOWER(s2.recurrence_key), s2.start_time
                               HAVING MAX(s2.meeting_date) BETWEEN ? AND ?)
                """, String.class, instituteId, Date.valueOf(today), Date.valueOf(today),
                Date.valueOf(until.minusWeeks(1)));
    }

    private int extendClass(String sessionId, LocalDate today, LocalDate until, Set<LocalDate> holidays) {
        // Waits for an edit of the same class that is being saved right now.
        jdbc.queryForList("SELECT id FROM live_session WHERE id = ? FOR UPDATE", String.class, sessionId);
        List<WeeklyClassPlanner.ClassDate> dates = jdbc.query("""
                SELECT id, recurrence_key, start_time, meeting_date, status, rescheduled_at
                FROM session_schedules
                WHERE session_id = ? AND LOWER(recurrence_type) = 'weekly' AND meeting_date IS NOT NULL
                """, (rs, i) -> new WeeklyClassPlanner.ClassDate(rs.getString("id"), rs.getString("recurrence_key"),
                rs.getTime("start_time") == null ? null : rs.getTime("start_time").toLocalTime(),
                rs.getDate("meeting_date").toLocalDate(), "LIVE".equals(rs.getString("status")),
                rs.getTimestamp("rescheduled_at") != null), sessionId);
        int added = 0;
        for (WeeklyClassPlanner.NewDate d : WeeklyClassPlanner.plan(dates, today, until, holidays)) {
            String id = UUID.randomUUID().toString();
            int created = jdbc.update("""
                    INSERT INTO session_schedules (id, session_id, recurrence_type, recurrence_key, meeting_date,
                        start_time, last_entry_time, custom_meeting_link, custom_waiting_room_media_id, link_type,
                        status, thumbnail_file_id, daily_attendance, default_class_link, default_class_link_type,
                        default_class_name, learner_button_config)
                    SELECT ?, t.session_id, t.recurrence_type, t.recurrence_key, ?,
                        t.start_time, t.last_entry_time,
                        CASE WHEN t.provider_meeting_id IS NULL THEN t.custom_meeting_link END,
                        t.custom_waiting_room_media_id, t.link_type,
                        'LIVE', t.thumbnail_file_id, t.daily_attendance, t.default_class_link,
                        t.default_class_link_type, t.default_class_name, t.learner_button_config
                    FROM session_schedules t
                    WHERE t.id = ? AND NOT EXISTS (
                        SELECT 1 FROM session_schedules x WHERE x.session_id = t.session_id
                          AND x.meeting_date = ? AND x.start_time = t.start_time AND x.status <> 'DELETED')
                    """, id, Date.valueOf(d.date()), d.templateId(), Date.valueOf(d.date()));
            if (created == 0) continue;
            added++;
            copyReminders(d, id);
        }
        return added;
    }

    /** Reminders keep the class's own clock time, also across a daylight-saving change. */
    private void copyReminders(WeeklyClassPlanner.NewDate d, String scheduleId) {
        jdbc.update("""
                INSERT INTO schedule_notifications
                    (id, session_id, type, message, status, channel, trigger_time, offset_minutes, schedule_id)
                SELECT CAST(gen_random_uuid() AS VARCHAR), n.session_id, n.type, n.message, n.status, n.channel,
                    (((n.trigger_time AT TIME ZONE 'UTC') AT TIME ZONE COALESCE(NULLIF(ls.timezone, ''), 'UTC')
                        + make_interval(days => ?)) AT TIME ZONE COALESCE(NULLIF(ls.timezone, ''), 'UTC'))
                        AT TIME ZONE 'UTC',
                    n.offset_minutes, ?
                FROM schedule_notifications n
                JOIN live_session ls ON ls.id = n.session_id
                WHERE n.schedule_id = ? AND n.status = 'PENDING' AND n.trigger_time IS NOT NULL
                """, d.daysAfter(), scheduleId, d.templateId());
    }
}
