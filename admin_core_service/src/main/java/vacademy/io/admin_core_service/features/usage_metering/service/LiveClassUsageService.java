package vacademy.io.admin_core_service.features.usage_metering.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.live_session.util.TimezoneNormalizer;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Settings → Live class usage: how many hours the institute's live-class server
 * was up each day. We charge per server hour:
 * <ul>
 *   <li>One hour before the day's first class and one hour after its last class,
 *       once a day (classes from 4 PM to 10 PM count 3 PM – 11 PM = 8 hours).</li>
 *   <li>A gap of up to two hours between classes is charged (the server stays
 *       on); a longer gap is not, so the day splits into separate windows. Only
 *       the first window gets the hour before and only the last the hour after.</li>
 * </ul>
 *
 * <p>Only classes on Vacademy Meet (BBB) count: Google Meet, Zoom, Zoho, YouTube and
 * recorded classes never use our server. See {@link #isVacademyMeet}.
 *
 * <p>Which of those count:
 * <ul>
 *   <li>A published class whose start time has passed, as scheduled.</li>
 *   <li>A deleted or cancelled class (or one in a session left as a draft) counts
 *       only if it ran: someone's attendance was recorded, it has a recording, or
 *       it was deleted after its start time ({@code deleted_at}, recorded since
 *       V794). Classes deleted before they happened never count.</li>
 * </ul>
 * Class times are the scheduled ones (meeting date + start/end in the session's
 * timezone); a class with no end time counts one hour. Days are calendar days in
 * the institute's timezone (the one most of its classes use).
 */
@Service
public class LiveClassUsageService {

    /** Server time charged before the first and after the last class of a day. */
    public static final int PADDING_MINUTES = 60;

    /** A gap between classes longer than this is not charged. */
    public static final int MAX_CHARGED_GAP_MINUTES = 120;

    private final JdbcTemplate jdbcTemplate;

    public LiveClassUsageService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public LiveClassUsageResponse usage(String instituteId, String month) {
        ZoneId zone = instituteZone(instituteId);
        YearMonth ym;
        try {
            ym = month == null || month.isBlank() ? YearMonth.now(zone) : YearMonth.parse(month);
        } catch (Exception e) {
            throw new IllegalArgumentException("month must look like 2026-12");
        }
        LocalDate from = ym.atDay(1);
        LocalDate to = ym.atEndOfMonth();
        Instant now = Instant.now();

        // One day of slack each side: a class's own timezone can move it across midnight.
        List<ClassRow> rows = jdbcTemplate.query("""
                SELECT ss.id, ls.id AS session_id, ls.title, ss.meeting_date, ss.start_time, ss.last_entry_time,
                       ls.timezone, ls.status AS session_status, ss.status AS schedule_status,
                       ss.link_type AS schedule_link_type, ls.link_type AS session_link_type,
                       ss.bbb_server_id, ss.provider_meeting_id, ss.custom_meeting_link,
                       ss.deleted_at AS schedule_deleted_at, ls.deleted_at AS session_deleted_at,
                       EXISTS (SELECT 1 FROM live_session_logs l
                               WHERE l.schedule_id = ss.id AND l.log_type = 'ATTENDANCE_RECORDED') AS has_attendance,
                       (ss.provider_recordings_json IS NOT NULL
                        AND btrim(ss.provider_recordings_json) NOT IN ('', '[]', 'null')) AS has_recording
                FROM session_schedules ss
                JOIN live_session ls ON ls.id = ss.session_id
                WHERE ls.institute_id = ?
                  AND ss.meeting_date BETWEEN ? AND ?
                  AND ss.start_time IS NOT NULL
                """, (rs, i) -> {
            ClassRow r = new ClassRow();
            r.scheduleId = rs.getString("id");
            r.sessionId = rs.getString("session_id");
            r.title = rs.getString("title");
            r.meetingDate = rs.getDate("meeting_date");
            r.startTime = rs.getTime("start_time");
            r.endTime = rs.getTime("last_entry_time");
            r.timezone = rs.getString("timezone");
            r.sessionStatus = rs.getString("session_status");
            r.scheduleStatus = rs.getString("schedule_status");
            r.scheduleLinkType = rs.getString("schedule_link_type");
            r.sessionLinkType = rs.getString("session_link_type");
            r.bbbServerId = rs.getString("bbb_server_id");
            r.providerMeetingId = rs.getString("provider_meeting_id");
            r.meetingLink = rs.getString("custom_meeting_link");
            r.scheduleDeletedAt = rs.getTimestamp("schedule_deleted_at");
            r.sessionDeletedAt = rs.getTimestamp("session_deleted_at");
            r.hasAttendance = rs.getBoolean("has_attendance");
            r.hasRecording = rs.getBoolean("has_recording");
            return r;
        }, instituteId, Date.valueOf(from.minusDays(1)), Date.valueOf(to.plusDays(1)));

        Map<LocalDate, List<CountedClass>> byDay = new TreeMap<>();
        for (ClassRow r : rows) {
            if (!isVacademyMeet(r)) continue;
            CountedClass c = evaluate(r, zone, now);
            if (c == null) continue;
            LocalDate day = c.startLocal.toLocalDate();
            if (day.isBefore(from) || day.isAfter(to)) continue;
            byDay.computeIfAbsent(day, d -> new ArrayList<>()).add(c);
        }

        LiveClassUsageResponse resp = new LiveClassUsageResponse();
        resp.setInstituteId(instituteId);
        resp.setMonth(ym.toString());
        resp.setTimezone(zone.getId());
        resp.setPaddingMinutes(PADDING_MINUTES);
        List<DayUsage> days = new ArrayList<>();
        for (Map.Entry<LocalDate, List<CountedClass>> e : byDay.entrySet()) {
            List<CountedClass> classes = e.getValue();
            classes.sort(Comparator.comparing(c -> c.start));
            Instant first = classes.get(0).start;
            Instant last = classes.stream().map(c -> c.end).max(Comparator.naturalOrder()).orElse(first);
            List<Instant[]> windows = serverWindows(classes);
            Instant serverStart = windows.get(0)[0];
            Instant serverEnd = windows.get(windows.size() - 1)[1];

            DayUsage d = new DayUsage();
            d.setDate(e.getKey());
            d.setFirstClassStart(LocalDateTime.ofInstant(first, zone));
            d.setLastClassEnd(LocalDateTime.ofInstant(last, zone));
            d.setServerStart(LocalDateTime.ofInstant(serverStart, zone));
            d.setServerEnd(LocalDateTime.ofInstant(serverEnd, zone));
            long billed = 0;
            List<ServerWindow> ws = new ArrayList<>();
            for (Instant[] w : windows) {
                long m = Duration.between(w[0], w[1]).toMinutes();
                billed += m;
                ServerWindow sw = new ServerWindow();
                sw.setStart(LocalDateTime.ofInstant(w[0], zone));
                sw.setEnd(LocalDateTime.ofInstant(w[1], zone));
                sw.setMinutes(m);
                ws.add(sw);
            }
            d.setServerWindows(ws);
            d.setBilledMinutes(billed);
            d.setClassMinutes(mergedMinutes(classes));
            d.setClasses(classes.size());
            d.setDeletedClasses((int) classes.stream().filter(c -> c.deleted).count());
            d.setInProgress(serverEnd.isAfter(now));
            List<ClassUsage> list = new ArrayList<>();
            for (CountedClass c : classes) {
                ClassUsage cu = new ClassUsage();
                cu.setScheduleId(c.row.scheduleId);
                cu.setSessionId(c.row.sessionId);
                cu.setTitle(c.row.title);
                cu.setStart(LocalDateTime.ofInstant(c.start, zone));
                cu.setEnd(LocalDateTime.ofInstant(c.end, zone));
                cu.setMinutes(Duration.between(c.start, c.end).toMinutes());
                cu.setDeleted(c.deleted);
                cu.setCountedBecause(c.reason);
                list.add(cu);
            }
            d.setClassList(list);
            days.add(d);
        }
        resp.setDays(days);
        resp.setTotalBilledMinutes(days.stream().mapToLong(DayUsage::getBilledMinutes).sum());
        resp.setTotalClassMinutes(days.stream().mapToLong(DayUsage::getClassMinutes).sum());
        resp.setTotalClasses(days.stream().mapToInt(DayUsage::getClasses).sum());
        resp.setTotalDeletedClasses(days.stream().mapToInt(DayUsage::getDeletedClasses).sum());
        resp.setDaysWithClasses(days.size());
        return resp;
    }

    /**
     * Whether the class runs on our own server. The class's own meeting type decides;
     * a blank or "UNKNOWN" one says nothing, so the session's is used. A class switched
     * to RECORDED after it ran still counts when it had a room on our server.
     */
    static boolean isVacademyMeet(ClassRow r) {
        String type = strip(r.scheduleLinkType);
        boolean hadRoom = hasText(r.bbbServerId)
                || (hasText(r.providerMeetingId) && r.meetingLink != null
                && r.meetingLink.toLowerCase().contains("/bigbluebutton/"));
        if (type.isEmpty() || "UNKNOWN".equalsIgnoreCase(type)) {
            return hadRoom || isBbb(strip(r.sessionLinkType));
        }
        if ("RECORDED".equalsIgnoreCase(type)) return hadRoom;
        return isBbb(type);
    }

    private static boolean isBbb(String type) {
        return "bbb".equalsIgnoreCase(type) || "bigbluebutton".equalsIgnoreCase(type)
                || "BBB_MEETING".equalsIgnoreCase(type);
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    /** Null when the class does not count; otherwise its times and why it counts. */
    static CountedClass evaluate(ClassRow r, ZoneId reportZone, Instant now) {
        ZoneId classZone = zoneOf(r.timezone, reportZone);
        LocalDate date = r.meetingDate.toLocalDate();
        LocalTime startT = r.startTime.toLocalTime();
        ZonedDateTime start = date.atTime(startT).atZone(classZone);
        ZonedDateTime end;
        if (r.endTime == null) {
            end = start.plusHours(1);
        } else {
            end = date.atTime(r.endTime.toLocalTime()).atZone(classZone);
            if (!end.isAfter(start)) end = end.plusDays(1); // runs past midnight
        }
        Instant startI = start.toInstant();
        if (startI.isAfter(now)) return null; // not happened yet

        boolean scheduleGone = isGone(r.scheduleStatus);
        boolean sessionGone = isGone(r.sessionStatus);
        boolean draft = "DRAFT".equalsIgnoreCase(strip(r.sessionStatus));
        boolean deleted = scheduleGone || sessionGone;

        String reason;
        if (!deleted && !draft) {
            reason = "scheduled";
        } else if (r.hasAttendance) {
            reason = "attendance";
        } else if (r.hasRecording) {
            reason = "recording";
        } else if (deletedAfterStart(r, startI)) {
            reason = "deleted_after_start";
        } else {
            return null;
        }
        CountedClass c = new CountedClass();
        c.row = r;
        c.start = startI;
        c.end = end.toInstant();
        c.startLocal = LocalDateTime.ofInstant(startI, reportZone);
        c.deleted = deleted;
        c.reason = reason;
        return c;
    }

    private static boolean deletedAfterStart(ClassRow r, Instant start) {
        // deleted_at is stored as UTC wall time.
        Timestamp at = r.scheduleDeletedAt != null ? r.scheduleDeletedAt : r.sessionDeletedAt;
        if (r.scheduleDeletedAt != null && r.sessionDeletedAt != null
                && r.sessionDeletedAt.before(r.scheduleDeletedAt)) {
            at = r.sessionDeletedAt;
        }
        return at != null && at.toLocalDateTime().toInstant(ZoneOffset.UTC).isAfter(start);
    }

    private static boolean isGone(String status) {
        String s = strip(status);
        return "DELETED".equalsIgnoreCase(s) || "CANCELLED".equalsIgnoreCase(s);
    }

    /** A handful of legacy rows store the status with quotes ('LIVE'). */
    private static String strip(String s) {
        return s == null ? "" : s.replace("'", "").trim();
    }

    /**
     * Classes (sorted by start) joined into blocks wherever the gap is at most
     * {@link #MAX_CHARGED_GAP_MINUTES}; the first block starts an hour early and
     * the last ends an hour late. Never empty for a non-empty list.
     */
    static List<Instant[]> serverWindows(List<CountedClass> sorted) {
        List<Instant[]> blocks = new ArrayList<>();
        for (CountedClass c : sorted) {
            Instant[] cur = blocks.isEmpty() ? null : blocks.get(blocks.size() - 1);
            if (cur != null && !c.start.isAfter(cur[1].plus(Duration.ofMinutes(MAX_CHARGED_GAP_MINUTES)))) {
                if (c.end.isAfter(cur[1])) cur[1] = c.end;
            } else {
                blocks.add(new Instant[]{c.start, c.end});
            }
        }
        blocks.get(0)[0] = blocks.get(0)[0].minus(Duration.ofMinutes(PADDING_MINUTES));
        Instant[] lastBlock = blocks.get(blocks.size() - 1);
        lastBlock[1] = lastBlock[1].plus(Duration.ofMinutes(PADDING_MINUTES));
        return blocks;
    }

    private static long mergedMinutes(List<CountedClass> sorted) {
        long total = 0;
        Instant curStart = null, curEnd = null;
        for (CountedClass c : sorted) {
            if (curEnd == null || c.start.isAfter(curEnd)) {
                if (curEnd != null) total += Duration.between(curStart, curEnd).toMinutes();
                curStart = c.start;
                curEnd = c.end;
            } else if (c.end.isAfter(curEnd)) {
                curEnd = c.end;
            }
        }
        if (curEnd != null) total += Duration.between(curStart, curEnd).toMinutes();
        return total;
    }

    private ZoneId instituteZone(String instituteId) {
        List<String> zones = jdbcTemplate.queryForList("""
                SELECT timezone FROM live_session
                WHERE institute_id = ? AND timezone IS NOT NULL AND timezone <> ''
                GROUP BY timezone ORDER BY count(*) DESC LIMIT 1
                """, String.class, instituteId);
        return zoneOf(zones.isEmpty() ? null : zones.get(0), ZoneId.of(TimezoneNormalizer.DEFAULT_TIMEZONE));
    }

    private static ZoneId zoneOf(String raw, ZoneId fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return ZoneId.of(TimezoneNormalizer.normalize(strip(raw), fallback.getId()));
        } catch (Exception e) {
            return fallback;
        }
    }

    static class ClassRow {
        String scheduleId, sessionId, title, timezone, sessionStatus, scheduleStatus;
        String scheduleLinkType, sessionLinkType, bbbServerId, providerMeetingId, meetingLink;
        Date meetingDate;
        Time startTime, endTime;
        Timestamp scheduleDeletedAt, sessionDeletedAt;
        boolean hasAttendance, hasRecording;
    }

    static class CountedClass {
        ClassRow row;
        Instant start, end;
        LocalDateTime startLocal;
        boolean deleted;
        String reason;
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class LiveClassUsageResponse {
        private String instituteId;
        private String month;
        private String timezone;
        private int paddingMinutes;
        private long totalBilledMinutes;
        private long totalClassMinutes;
        private int totalClasses;
        private int totalDeletedClasses;
        private int daysWithClasses;
        private List<DayUsage> days;
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class DayUsage {
        private LocalDate date;
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime firstClassStart;
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime lastClassEnd;
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime serverStart;
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime serverEnd;
        private long billedMinutes;
        private long classMinutes;
        private int classes;
        private int deletedClasses;
        /** When the server was on; more than one when a gap was longer than two hours. */
        private List<ServerWindow> serverWindows;
        /** True while the day's server window has not closed yet. */
        private boolean inProgress;
        private List<ClassUsage> classList;
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class ServerWindow {
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime start;
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime end;
        private long minutes;
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class ClassUsage {
        private String scheduleId;
        private String sessionId;
        private String title;
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime start;
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm")
        private LocalDateTime end;
        private long minutes;
        private boolean deleted;
        /** scheduled | attendance | recording | deleted_after_start */
        private String countedBecause;
    }
}
