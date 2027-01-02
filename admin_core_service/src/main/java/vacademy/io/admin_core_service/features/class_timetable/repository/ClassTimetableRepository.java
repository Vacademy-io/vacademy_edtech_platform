package vacademy.io.admin_core_service.features.class_timetable.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Named;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Venue;
import vacademy.io.admin_core_service.features.live_session.util.TimezoneNormalizer;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** SQL of the class timetable. Plain JDBC, so the live-session entities stay as they were. */
@Repository
@RequiredArgsConstructor
public class ClassTimetableRepository {

    private final NamedParameterJdbcTemplate jdbc;

    /** One date of a class with what applies on that date: its teachers, mode and room. */
    public record ClassDate(String scheduleId, String sessionId, String instituteId, String title, String subject,
                            LocalDate date, LocalTime start, LocalTime end, String timezone, DeliveryMode mode,
                            String venueId, List<String> teacherIds, boolean substituted, boolean placeChanged,
                            List<String> batchIds) {

        public Instant startsAt() {
            return date.atTime(start).atZone(zone(timezone)).toInstant();
        }

        /** An end before the start is the next day; no end counts as a minute. */
        public Instant endsAt() {
            if (end == null || end.equals(start)) {
                return startsAt().plusSeconds(60);
            }
            return date.plusDays(end.isBefore(start) ? 1 : 0).atTime(end).atZone(zone(timezone)).toInstant();
        }
    }

    public static ZoneId zone(String timezone) {
        try {
            return ZoneId.of(TimezoneNormalizer.normalize(timezone));
        } catch (Exception e) {
            return ZoneId.of(TimezoneNormalizer.DEFAULT_TIMEZONE);
        }
    }

    /**
     * Teachers of a date: that date's own rows, else the series' teachers, else its creator (the rule of
     * LiveSessionInstructorService).
     */
    private static final String CLASS_DATES = """
            SELECT ss.id AS schedule_id, ls.id AS session_id, ls.institute_id, ls.title, ls.subject, ls.timezone,
                   CAST(ss.meeting_date AS varchar)    AS meeting_date,
                   CAST(ss.start_time AS varchar)      AS start_time,
                   CAST(ss.last_entry_time AS varchar) AS end_time,
                   COALESCE(ss.delivery_mode, ls.delivery_mode) AS mode,
                   COALESCE(ss.venue_id, ls.venue_id)           AS venue_id,
                   (ss.delivery_mode IS NOT NULL OR ss.venue_id IS NOT NULL) AS place_changed,
                   COALESCE(own.ids, series.ids, ls.created_by_user_id)      AS teacher_ids,
                   own.ids IS NOT NULL AS substituted,
                   batch.ids           AS batch_ids
            FROM session_schedules ss
            JOIN live_session ls ON ls.id = ss.session_id
            LEFT JOIN LATERAL (SELECT string_agg(i.user_id, ',' ORDER BY i.user_id) AS ids
                               FROM session_schedule_instructors i WHERE i.schedule_id = ss.id) own ON TRUE
            LEFT JOIN LATERAL (SELECT string_agg(i.user_id, ',' ORDER BY i.user_id) AS ids
                               FROM live_session_instructors i
                               WHERE i.session_id = ls.id AND i.status = 'ACTIVE') series ON TRUE
            LEFT JOIN LATERAL (SELECT string_agg(p.source_id, ',' ORDER BY p.source_id) AS ids
                               FROM live_session_participants p
                               WHERE p.session_id = ls.id AND p.source_type = 'BATCH') batch ON TRUE
            WHERE ss.meeting_date IS NOT NULL AND ss.start_time IS NOT NULL
              AND ss.status IS DISTINCT FROM 'DELETED' AND ss.status IS DISTINCT FROM 'CANCELLED'
            """;

    /** CLASS_DATES for a date whatever its status: a cancelled date being brought back is checked as it will be. */
    private static final String ANY_STATUS_CLASS_DATES = CLASS_DATES.replace(
            "AND ss.status IS DISTINCT FROM 'DELETED' AND ss.status IS DISTINCT FROM 'CANCELLED'", "");

    private static final RowMapper<ClassDate> CLASS_DATE = (rs, n) -> {
        DeliveryMode mode = DeliveryMode.of(rs.getString("mode"));
        String end = rs.getString("end_time");
        return new ClassDate(rs.getString("schedule_id"), rs.getString("session_id"), rs.getString("institute_id"),
                rs.getString("title"), rs.getString("subject"), LocalDate.parse(rs.getString("meeting_date")),
                LocalTime.parse(rs.getString("start_time")), end == null ? null : LocalTime.parse(end),
                rs.getString("timezone"), mode, mode.hasRoom() ? rs.getString("venue_id") : null,
                split(rs.getString("teacher_ids")), rs.getBoolean("substituted"), rs.getBoolean("place_changed"),
                split(rs.getString("batch_ids")));
    };

    /** Published classes of an institute between two dates, both included. */
    public List<ClassDate> findPublished(String instituteId, LocalDate from, LocalDate to) {
        return jdbc.query(CLASS_DATES + """
                  AND ls.institute_id = :instituteId AND ls.status = 'LIVE'
                  AND ss.meeting_date BETWEEN CAST(:from AS date) AND CAST(:to AS date)
                ORDER BY ss.meeting_date, ss.start_time, ls.title, ss.id
                """, new MapSqlParameterSource("instituteId", instituteId)
                .addValue("from", from.toString()).addValue("to", to.toString()), CLASS_DATE);
    }

    public List<ClassDate> findBySession(String sessionId) {
        return jdbc.query(CLASS_DATES + " AND ls.id = :sessionId ORDER BY ss.meeting_date, ss.start_time, ss.id",
                Map.of("sessionId", sessionId), CLASS_DATE);
    }

    public Optional<ClassDate> findBySchedule(String scheduleId) {
        return jdbc.query(CLASS_DATES + " AND ss.id = :scheduleId AND ls.status IS DISTINCT FROM 'DELETED'",
                Map.of("scheduleId", scheduleId), CLASS_DATE).stream().findFirst();
    }

    /** One date with its teachers and batches, also when it is cancelled (moving or bringing it back). */
    public Optional<ClassDate> findScheduleForMove(String scheduleId) {
        return jdbc.query(ANY_STATUS_CLASS_DATES + " AND ss.id = :scheduleId", Map.of("scheduleId", scheduleId),
                CLASS_DATE).stream().findFirst();
    }

    /** Of these dates, the ones that are not plain online classes with their regular teacher. */
    public List<ClassDate> findSpecial(Collection<String> scheduleIds) {
        if (scheduleIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query(CLASS_DATES + """
                  AND ss.id IN (:ids)
                  AND (COALESCE(ss.delivery_mode, ls.delivery_mode, 'ONLINE') <> 'ONLINE' OR own.ids IS NOT NULL)
                """, Map.of("ids", scheduleIds), CLASS_DATE);
    }

    /** The teachers of the series itself, whatever its single dates say. */
    public List<String> findSeriesTeachers(String sessionId) {
        return jdbc.query("""
                SELECT COALESCE((SELECT string_agg(i.user_id, ',' ORDER BY i.user_id) FROM live_session_instructors i
                                 WHERE i.session_id = ls.id AND i.status = 'ACTIVE'), ls.created_by_user_id) AS ids
                FROM live_session ls WHERE ls.id = :sessionId
                """, Map.of("sessionId", sessionId), (rs, n) -> split(rs.getString("ids")))
                .stream().findFirst().orElse(List.of());
    }

    // ------------------------------------------------------------------ one date

    public void replaceDateTeachers(String scheduleId, Collection<String> userIds, String replacesUserId,
                                    String reason, String by) {
        jdbc.update("DELETE FROM session_schedule_instructors WHERE schedule_id = :scheduleId",
                Map.of("scheduleId", scheduleId));
        for (String userId : userIds) {
            jdbc.update("""
                    INSERT INTO session_schedule_instructors (schedule_id, user_id, replaces_user_id, reason, created_by)
                    VALUES (:scheduleId, :userId, :replaces, :reason, :by)
                    ON CONFLICT (schedule_id, user_id) DO NOTHING
                    """, new MapSqlParameterSource("scheduleId", scheduleId).addValue("userId", userId)
                    .addValue("replaces", replacesUserId).addValue("reason", reason).addValue("by", by));
        }
    }

    public void updateDatePlace(String scheduleId, String mode, String venueId) {
        jdbc.update("UPDATE session_schedules SET delivery_mode = :mode, venue_id = :venueId WHERE id = :id",
                new MapSqlParameterSource("id", scheduleId).addValue("mode", mode).addValue("venueId", venueId));
    }

    /** The date's own mode and room, not the series'. */
    public String[] findDatePlace(String scheduleId) {
        return jdbc.query("SELECT delivery_mode, venue_id FROM session_schedules WHERE id = :id",
                Map.of("id", scheduleId), (rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).get(0);
    }

    public void insertClashOverride(String id, String instituteId, String sessionId, String scheduleId,
                                    String userId, String reason, String clashes) {
        jdbc.update("""
                INSERT INTO class_clash_override (id, institute_id, session_id, schedule_id, user_id, reason, clashes)
                VALUES (:id, :instituteId, :sessionId, :scheduleId, :userId, :reason, :clashes)
                """, new MapSqlParameterSource("id", id).addValue("instituteId", instituteId)
                .addValue("sessionId", sessionId).addValue("scheduleId", scheduleId).addValue("userId", userId)
                .addValue("reason", reason).addValue("clashes", clashes));
    }

    // ------------------------------------------------------------------ venues

    private static Venue venue(ResultSet rs, int n) throws SQLException {
        return new Venue(rs.getString("id"), rs.getString("sub_org_id"), rs.getString("name"), rs.getString("building"),
                rs.getString("floor"), rs.getObject("capacity", Integer.class), rs.getObject("latitude", Double.class),
                rs.getObject("longitude", Double.class), rs.getObject("radius_m", Integer.class),
                rs.getString("classroom_room_id"));
    }

    public List<Venue> findVenues(String instituteId) {
        return jdbc.query("""
                SELECT * FROM class_venue WHERE institute_id = :instituteId AND status = 'ACTIVE'
                ORDER BY building NULLS FIRST, name
                """, Map.of("instituteId", instituteId), ClassTimetableRepository::venue);
    }

    /** Deleted rooms are included: past classes still name the room they were in. */
    public Map<String, Venue> findVenuesByIds(Collection<String> ids) {
        Map<String, Venue> byId = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            jdbc.query("SELECT * FROM class_venue WHERE id IN (:ids)", Map.of("ids", ids),
                    ClassTimetableRepository::venue).forEach(v -> byId.put(v.id(), v));
        }
        return byId;
    }

    public boolean isActiveVenueOf(String venueId, String instituteId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM class_venue
                               WHERE id = :id AND institute_id = :instituteId AND status = 'ACTIVE')
                """, Map.of("id", venueId, "instituteId", instituteId), Boolean.class));
    }

    /** Whether {@code branchId} is one of the institute's active branches. */
    public boolean isActiveBranchOf(String branchId, String instituteId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM institute_suborg
                               WHERE suborg_id = :id AND institute_id = :instituteId
                                 AND COALESCE(status, 'ACTIVE') = 'ACTIVE')
                """, Map.of("id", branchId, "instituteId", instituteId), Boolean.class));
    }

    public void saveVenue(String instituteId, Venue v, String by) {
        jdbc.update("""
                INSERT INTO class_venue (id, institute_id, sub_org_id, name, building, floor, capacity,
                                         latitude, longitude, radius_m, classroom_room_id, created_by)
                VALUES (:id, :instituteId, :subOrgId, :name, :building, :floor, :capacity,
                        :latitude, :longitude, :radiusM, :roomId, :by)
                ON CONFLICT (id) DO UPDATE SET
                    sub_org_id = EXCLUDED.sub_org_id, name = EXCLUDED.name, building = EXCLUDED.building,
                    floor = EXCLUDED.floor, capacity = EXCLUDED.capacity, latitude = EXCLUDED.latitude,
                    longitude = EXCLUDED.longitude, radius_m = EXCLUDED.radius_m,
                    classroom_room_id = EXCLUDED.classroom_room_id, updated_at = NOW()
                WHERE class_venue.institute_id = EXCLUDED.institute_id
                """, new MapSqlParameterSource("id", v.id()).addValue("instituteId", instituteId)
                .addValue("subOrgId", v.subOrgId()).addValue("name", v.name()).addValue("building", v.building())
                .addValue("floor", v.floor()).addValue("capacity", v.capacity(), java.sql.Types.INTEGER)
                .addValue("latitude", v.latitude(), java.sql.Types.DOUBLE)
                .addValue("longitude", v.longitude(), java.sql.Types.DOUBLE)
                .addValue("radiusM", v.radiusM(), java.sql.Types.INTEGER)
                .addValue("roomId", v.classroomRoomId()).addValue("by", by));
    }

    public void deleteVenue(String venueId, String instituteId) {
        jdbc.update("UPDATE class_venue SET status = 'DELETED', updated_at = NOW() "
                + "WHERE id = :id AND institute_id = :instituteId", Map.of("id", venueId, "instituteId", instituteId));
    }

    // ------------------------------------------------------------------ names

    public Map<String, Named> findBatchNames(Collection<String> batchIds) {
        Map<String, Named> byId = new LinkedHashMap<>();
        if (!batchIds.isEmpty()) {
            jdbc.query("""
                    SELECT ps.id, CONCAT_WS(' ', CASE WHEN UPPER(l.level_name) <> 'DEFAULT' THEN l.level_name END, p.package_name,
                                            CASE WHEN UPPER(s.session_name) <> 'DEFAULT' THEN s.session_name END) AS name
                    FROM package_session ps
                    LEFT JOIN package p ON p.id = ps.package_id
                    LEFT JOIN level l ON l.id = ps.level_id
                    LEFT JOIN session s ON s.id = ps.session_id
                    WHERE ps.id IN (:ids)
                    """, Map.of("ids", batchIds), (rs, n) -> new Named(rs.getString("id"), rs.getString("name")))
                    .forEach(b -> byId.put(b.id(), b));
        }
        return byId;
    }

    // ------------------------------------------------------------------ roll call

    /** A learner of the class with their attendance row, if any. */
    public record RosterRow(String userId, String name, String status, Integer lateMinutes, String absenceReason,
                            String markSource, String details) {
    }

    public List<RosterRow> findRoster(String sessionId, String scheduleId) {
        return jdbc.query("""
                WITH roster AS (
                    SELECT p.source_id AS user_id FROM live_session_participants p
                    WHERE p.session_id = :sessionId AND p.source_type = 'USER'
                    UNION
                    SELECT m.user_id FROM live_session_participants p
                    JOIN student_session_institute_group_mapping m
                      ON m.package_session_id = p.source_id AND m.status = 'ACTIVE'
                    WHERE p.session_id = :sessionId AND p.source_type = 'BATCH'
                      AND NOT EXISTS (SELECT 1 FROM learner_class_start lcs
                                      JOIN session_schedules cd ON cd.id = :scheduleId
                                      WHERE lcs.user_id = m.user_id AND lcs.package_session_id = m.package_session_id
                                        AND cd.meeting_date < lcs.start_date)
                )
                SELECT r.user_id,
                       (SELECT s.full_name FROM student s WHERE s.user_id = r.user_id
                        ORDER BY s.created_at DESC NULLS LAST LIMIT 1) AS name,
                       l.status, l.late_minutes, l.absence_reason, l.mark_source, l.details
                FROM roster r
                LEFT JOIN live_session_logs l ON l.schedule_id = :scheduleId AND l.user_source_id = r.user_id
                                             AND l.log_type = 'ATTENDANCE_RECORDED'
                WHERE r.user_id IS NOT NULL
                ORDER BY LOWER(COALESCE((SELECT s.full_name FROM student s WHERE s.user_id = r.user_id
                        ORDER BY s.created_at DESC NULLS LAST LIMIT 1), '')), r.user_id
                """, Map.of("sessionId", sessionId, "scheduleId", scheduleId),
                (rs, n) -> new RosterRow(rs.getString("user_id"), rs.getString("name"), rs.getString("status"),
                        rs.getObject("late_minutes", Integer.class), rs.getString("absence_reason"),
                        rs.getString("mark_source"), rs.getString("details")));
    }

    public void saveRollCallMark(String id, ClassDate c, String userId, String status, Integer lateMinutes,
                                 String absenceReason, String note, String by) {
        jdbc.update("""
                INSERT INTO live_session_logs (id, session_id, schedule_id, user_source_type, user_source_id, log_type,
                                               status, status_type, details, late_minutes, absence_reason,
                                               marked_by_user_id, mark_source, updated_at)
                VALUES (:id, :sessionId, :scheduleId, 'USER', :userId, 'ATTENDANCE_RECORDED',
                        :status, 'OFFLINE', :note, :late, :reason, :by, :source, NOW())
                ON CONFLICT (schedule_id, user_source_id) WHERE log_type = 'ATTENDANCE_RECORDED'
                DO UPDATE SET status = EXCLUDED.status, status_type = EXCLUDED.status_type,
                              user_source_type = EXCLUDED.user_source_type,
                              details = COALESCE(EXCLUDED.details, live_session_logs.details),
                              late_minutes = EXCLUDED.late_minutes, absence_reason = EXCLUDED.absence_reason,
                              marked_by_user_id = EXCLUDED.marked_by_user_id, mark_source = EXCLUDED.mark_source,
                              updated_at = NOW()
                """, new MapSqlParameterSource("id", id).addValue("sessionId", c.sessionId())
                .addValue("scheduleId", c.scheduleId()).addValue("userId", userId).addValue("status", status)
                .addValue("note", note).addValue("late", lateMinutes, java.sql.Types.INTEGER)
                .addValue("reason", absenceReason).addValue("by", by)
                .addValue("source", c.mode() == DeliveryMode.IN_PERSON ? "ROLL_CALL" : "MANUAL"));
    }

    public List<String> findSchedulesWithRollCall(Collection<String> scheduleIds) {
        if (scheduleIds.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("""
                SELECT DISTINCT schedule_id FROM live_session_logs
                WHERE schedule_id IN (:ids) AND log_type = 'ATTENDANCE_RECORDED' AND status_type = 'OFFLINE'
                """, Map.of("ids", scheduleIds), String.class);
    }

    private static List<String> split(String ids) {
        return ids == null || ids.isEmpty() ? List.of() : Arrays.asList(ids.split(","));
    }
}
