package vacademy.io.admin_core_service.features.class_start.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakGuard;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakSettings;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The first day a learner attends live classes of a batch, set by staff (table
 * learner_class_start). Until then that batch's classes are left out of the learner's lists,
 * reminders and attendance, and cannot be joined. Course material and recordings are not affected.
 *
 * <p>Lists and reports read the table in their own SQL; this service writes it and answers the
 * join and reminder checks. A class the learner also reaches another way (added by name, or through
 * another of their batches) is never held back.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassStartService {

    static final int MAX_DAYS_AHEAD = 365;
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final NamedParameterJdbcTemplate jdbc;
    private final EnrolmentBreakGuard guard;
    private final EnrolmentBreakSettings settings;

    // ------------------------------------------------------------------ staff

    /** The learner's active batches, each with its first class day when one is set. */
    public List<Map<String, Object>> forLearner(String instituteId, String userId) {
        return jdbc.queryForList("""
                SELECT DISTINCT ON (m.package_session_id) m.package_session_id,
                       concat_ws(' · ', p.package_name, NULLIF(l.level_name, 'default'), NULLIF(s.session_name, 'default')) AS batch_label,
                       CAST(c.start_date AS varchar) AS start_date, c.set_by_name AS set_by
                  FROM student_session_institute_group_mapping m
                  JOIN package_session ps ON ps.id = m.package_session_id
                  LEFT JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                  LEFT JOIN learner_class_start c ON c.user_id = m.user_id AND c.package_session_id = m.package_session_id
                 WHERE m.user_id = :u AND m.institute_id = :i AND m.status = 'ACTIVE'
                   AND m.source IS DISTINCT FROM 'EXTRA_CLASS'
                 ORDER BY m.package_session_id
                """, new MapSqlParameterSource("u", userId).addValue("i", instituteId));
    }

    /** Checks a date before anyone is enrolled with it. */
    public void validate(String instituteId, LocalDate startDate) {
        if (!settings.isEnabled(instituteId)) {
            throw new VacademyException("A first class day is part of Breaks and holds, which is switched off for this "
                    + "institute. An admin can switch it on in Settings → Breaks and holds.");
        }
        validateDate(startDate, guard.today(instituteId));
    }

    static void validateDate(LocalDate startDate, LocalDate today) {
        if (startDate == null) throw new VacademyException("Choose the first class day");
        if (startDate.isBefore(today)) throw new VacademyException("The first class day cannot be in the past");
        if (startDate.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            throw new VacademyException("The first class day can be at most a year away");
        }
    }

    public void set(String instituteId, String userId, String packageSessionId, LocalDate startDate,
                    String byUserId, String byName) {
        validate(instituteId, startDate);
        int rows = jdbc.update("""
                INSERT INTO learner_class_start (user_id, package_session_id, institute_id, start_date,
                                                 set_by_user_id, set_by_name, updated_at)
                SELECT :u, :ps, :i, CAST(:d AS date), :by, :name, now()
                 WHERE EXISTS (SELECT 1 FROM student_session_institute_group_mapping m
                                WHERE m.user_id = :u AND m.package_session_id = :ps AND m.institute_id = :i
                                  AND m.status NOT IN ('DELETED', 'TERMINATED'))
                ON CONFLICT (user_id, package_session_id) DO UPDATE
                   SET start_date = EXCLUDED.start_date, institute_id = EXCLUDED.institute_id,
                       set_by_user_id = EXCLUDED.set_by_user_id, set_by_name = EXCLUDED.set_by_name, updated_at = now()
                """, new MapSqlParameterSource("u", userId).addValue("ps", packageSessionId).addValue("i", instituteId)
                .addValue("d", startDate.toString()).addValue("by", byUserId).addValue("name", byName));
        if (rows == 0) throw new VacademyException("This learner is not in that batch");
    }

    /** Back to showing classes from the enrolment. */
    public void clear(String instituteId, String userId, String packageSessionId) {
        jdbc.update("DELETE FROM learner_class_start WHERE user_id = :u AND package_session_id = :ps AND institute_id = :i",
                new MapSqlParameterSource("u", userId).addValue("ps", packageSessionId).addValue("i", instituteId));
    }

    // ------------------------------------------------------------------ join

    /**
     * Refuses a class held before the learner's first class day. Public classes, and classes the
     * learner also reaches by name or through another batch, stay open.
     */
    public void assertStarted(String scheduleId, String userId) {
        LocalDate start = heldUntil(scheduleId, userId);
        if (start != null) {
            log.warn("live.join.denied scheduleId={} userId={} reason=before_first_class_day", scheduleId, userId);
            throw new VacademyException(HttpStatus.FORBIDDEN, "Your classes start on " + SHOWN.format(start));
        }
    }

    LocalDate heldUntil(String scheduleId, String userId) {
        if (!StringUtils.hasText(scheduleId) || !StringUtils.hasText(userId)) return null;
        return jdbc.query("""
                SELECT MIN(c.start_date)
                  FROM learner_class_start c
                  JOIN live_session_participants p ON p.source_type = 'BATCH' AND p.source_id = c.package_session_id
                  JOIN session_schedules ss ON ss.session_id = p.session_id AND ss.id = :s
                  JOIN live_session ls ON ls.id = ss.session_id
                 WHERE c.user_id = :u AND ss.meeting_date < c.start_date
                   AND LOWER(COALESCE(ls.access_level, '')) <> 'public'
                   AND NOT EXISTS (SELECT 1 FROM live_session_participants d
                                    WHERE d.session_id = ss.session_id AND d.source_type = 'USER' AND d.source_id = :u)
                   AND NOT EXISTS (SELECT 1 FROM live_session_participants o
                                     JOIN student_session_institute_group_mapping m
                                       ON m.package_session_id = o.source_id AND m.user_id = :u AND m.status = 'ACTIVE'
                                    WHERE o.session_id = ss.session_id AND o.source_type = 'BATCH'
                                      AND NOT EXISTS (SELECT 1 FROM learner_class_start x
                                                       WHERE x.user_id = :u AND x.package_session_id = o.source_id
                                                         AND ss.meeting_date < x.start_date))
                """, new MapSqlParameterSource("s", scheduleId).addValue("u", userId), ClassStartService::firstDate);
    }

    private static LocalDate firstDate(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (!rs.next()) return null;
        java.sql.Date d = rs.getDate(1);
        return d == null ? null : d.toLocalDate();
    }

    // ------------------------------------------------------------------ reminders

    /**
     * Drops the batch rows of learners whose first class day is after this class. Takes the rows of
     * findMappingsWithStudentContactsByInstitute (user id at 1, batch id at 7); shorter rows are
     * people added by name and stay. Never throws: a failed lookup must not stop a reminder.
     */
    public void dropNotStarted(List<Object[]> rows, Date classDate) {
        if (rows == null || rows.isEmpty() || classDate == null) return;
        try {
            List<String> batches = rows.stream().filter(r -> r.length >= 8).map(r -> (String) r[7])
                    .filter(Objects::nonNull).distinct().toList();
            if (batches.isEmpty()) return;
            LocalDate day = new java.sql.Date(classDate.getTime()).toLocalDate();
            Map<String, LocalDate> starts = startsAfter(batches, day);
            removeNotStarted(rows, starts, day);
        } catch (Exception e) {
            log.warn("[class-start] could not check first class days: {}", e.getMessage());
        }
    }

    private Map<String, LocalDate> startsAfter(Collection<String> batches, LocalDate day) {
        Map<String, LocalDate> out = new HashMap<>();
        jdbc.query("""
                SELECT user_id, package_session_id, start_date FROM learner_class_start
                 WHERE package_session_id IN (:ps) AND start_date > CAST(:d AS date)
                """, new MapSqlParameterSource("ps", batches).addValue("d", day.toString()),
                (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                        out.put(key(rs.getString(1), rs.getString(2)), rs.getDate(3).toLocalDate()));
        return out;
    }

    static void removeNotStarted(List<Object[]> rows, Map<String, LocalDate> starts, LocalDate day) {
        if (starts.isEmpty()) return;
        rows.removeIf(r -> {
            LocalDate start = r.length >= 8 ? starts.get(key((String) r[1], (String) r[7])) : null;
            return start != null && day.isBefore(start);
        });
    }

    static String key(String userId, String packageSessionId) {
        return Stream.of(userId, packageSessionId).map(String::valueOf).collect(Collectors.joining("|"));
    }
}
