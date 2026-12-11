package vacademy.io.admin_core_service.features.class_timetable.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What is known about who taught a class: joins and leaves, time in the room, roll call, corrections. */
@Repository
@RequiredArgsConstructor
public class TeachingRecordRepository {

    private final NamedParameterJdbcTemplate jdbc;

    /** {@code reported}: from the platform's end-of-class report, not the click on Start. */
    public record StaffEvent(String scheduleId, String userId, boolean in, boolean reported, Instant at) {
    }

    /** {@code seconds}: time in the online room; null when the platform gave none. */
    public record PresentLog(String scheduleId, String userId, Long seconds) {
    }

    /** {@code minutes} is null when the last entry took the correction back. */
    public record Correction(String scheduleId, String userId, Integer minutes, String reason) {
    }

    public List<StaffEvent> findStaffEvents(Collection<String> scheduleIds) {
        return scheduleIds.isEmpty() ? List.of() : jdbc.query("""
                SELECT schedule_id, user_id, direction, source, occurred_at FROM class_checkin_event
                WHERE schedule_id IN (:ids) AND person_type = 'STAFF'
                ORDER BY occurred_at
                """, Map.of("ids", scheduleIds), (rs, n) -> new StaffEvent(rs.getString("schedule_id"),
                rs.getString("user_id"), "IN".equals(rs.getString("direction")),
                "PROVIDER_REPORT".equals(rs.getString("source")), instant(rs, "occurred_at")));
    }

    /** Attendance rows of these people that say they were there. */
    public List<PresentLog> findPresentLogs(Collection<String> scheduleIds, Collection<String> userIds) {
        return scheduleIds.isEmpty() || userIds.isEmpty() ? List.of() : jdbc.query("""
                SELECT schedule_id, user_source_id,
                       COALESCE(NULLIF(provider_total_duration_seconds, 0),
                                NULLIF(provider_total_duration_minutes, 0) * 60) AS seconds
                FROM live_session_logs
                WHERE schedule_id IN (:ids) AND user_source_id IN (:userIds)
                  AND log_type = 'ATTENDANCE_RECORDED' AND status = 'PRESENT'
                """, Map.of("ids", scheduleIds, "userIds", userIds), (rs, n) -> {
            long seconds = rs.getLong("seconds");
            return new PresentLog(rs.getString("schedule_id"), rs.getString("user_source_id"), rs.wasNull() ? null : seconds);
        });
    }

    /** Schedule to when its roll was last saved. Only dates where someone marked students by hand. */
    public Map<String, Instant> findRollCallTimes(Collection<String> scheduleIds) {
        Map<String, Instant> times = new HashMap<>();
        if (!scheduleIds.isEmpty()) {
            jdbc.query("""
                    SELECT schedule_id, MAX(updated_at) AT TIME ZONE 'UTC' AS at FROM live_session_logs
                    WHERE schedule_id IN (:ids) AND log_type = 'ATTENDANCE_RECORDED' AND status_type = 'OFFLINE'
                    GROUP BY schedule_id
                    """, Map.of("ids", scheduleIds), rs -> {
                times.put(rs.getString("schedule_id"), instant(rs, "at"));
            });
        }
        return times;
    }

    /** Schedule to the one regular teacher being stood in for. */
    public Map<String, String> findReplaced(Collection<String> scheduleIds) {
        Map<String, String> replaced = new HashMap<>();
        if (!scheduleIds.isEmpty()) {
            jdbc.query("""
                    SELECT DISTINCT schedule_id, replaces_user_id FROM session_schedule_instructors
                    WHERE schedule_id IN (:ids) AND replaces_user_id IS NOT NULL
                    """, Map.of("ids", scheduleIds), rs -> {
                replaced.put(rs.getString("schedule_id"), rs.getString("replaces_user_id"));
            });
        }
        return replaced;
    }

    public List<Correction> findCorrections(Collection<String> scheduleIds) {
        return scheduleIds.isEmpty() ? List.of() : jdbc.query("""
                SELECT DISTINCT ON (schedule_id, user_id) schedule_id, user_id, minutes, reason
                FROM class_teaching_correction WHERE schedule_id IN (:ids)
                ORDER BY schedule_id, user_id, created_at DESC
                """, Map.of("ids", scheduleIds), (rs, n) -> new Correction(rs.getString("schedule_id"),
                rs.getString("user_id"), rs.getObject("minutes", Integer.class), rs.getString("reason")));
    }

    public void insertCorrection(String id, String instituteId, String scheduleId, String userId, Integer minutes,
                                 String reason, String by) {
        jdbc.update("""
                INSERT INTO class_teaching_correction (id, institute_id, schedule_id, user_id, minutes, reason, created_by)
                VALUES (:id, :instituteId, :scheduleId, :userId, :minutes, :reason, :by)
                """, new MapSqlParameterSource("id", id).addValue("instituteId", instituteId)
                .addValue("scheduleId", scheduleId).addValue("userId", userId)
                .addValue("minutes", minutes, java.sql.Types.INTEGER).addValue("reason", reason).addValue("by", by));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
