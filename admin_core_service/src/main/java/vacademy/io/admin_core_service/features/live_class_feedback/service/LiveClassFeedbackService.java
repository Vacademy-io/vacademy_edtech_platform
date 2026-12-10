package vacademy.io.admin_core_service.features.live_class_feedback.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.ClassStudent;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.Entry;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.PendingClass;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.ScheduleRemark;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.SubmitRequest;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.SubmitResponse;
import vacademy.io.admin_core_service.features.live_class_feedback.dto.LiveClassFeedbackDTO.VisibleFeedback;
import vacademy.io.admin_core_service.features.live_session.dto.LiveClassDashboardDetails.ClassLearner;
import vacademy.io.admin_core_service.features.live_session.dto.LiveClassDashboardRequest;
import vacademy.io.admin_core_service.features.live_session.service.LiveClassDashboardDetailService;
import vacademy.io.admin_core_service.features.live_session.util.TimezoneNormalizer;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.timeline.entity.TimelineEvent;
import vacademy.io.admin_core_service.features.timeline.enums.TimelineCategory;
import vacademy.io.admin_core_service.features.timeline.repository.TimelineEventRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The tutor's feedback after a class.
 *
 * <p>A class opts in with {@code live_session.tutor_feedback_enabled}. Once an occurrence has
 * ended (its scheduled date + last-entry time, in the class's timezone, so it works the same
 * for every meeting provider) each instructor is asked to write about the learners. Each
 * answer becomes a {@code LIVE_CLASS_FEEDBACK} remark on the learner, the same timeline rows
 * the Overview "Remarks" card lists; the learner and the parent read back only the ones the
 * tutor left visible.
 *
 * <p>"Handled" is recorded per instructor and occurrence as a {@code LIVE_CLASS_FEEDBACK_HANDLED}
 * row keyed to the schedule (type {@code LIVE_SCHEDULE}, no student), so it never appears in a
 * learner's remarks, note count or lead history.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiveClassFeedbackService {

    public static final String ACTION_FEEDBACK = "LIVE_CLASS_FEEDBACK";
    public static final String ACTION_HANDLED = "LIVE_CLASS_FEEDBACK_HANDLED";
    static final String TYPE_SCHEDULE = "LIVE_SCHEDULE";
    static final String OUTCOME_SUBMITTED = "SUBMITTED";
    static final String OUTCOME_SKIPPED = "SKIPPED";
    static final String SETTING_KEY = "LIVE_SESSION_SETTING";
    static final String SETTING_NODE = "tutorFeedbackEnabled";

    /** Only classes that ended within this many days are asked about. */
    static final int PENDING_WINDOW_DAYS = 7;
    static final int MAX_PENDING = 10;
    static final int MAX_TEXT = 4000;
    static final int MAX_VISIBLE = 100;

    private final NamedParameterJdbcTemplate jdbc;
    private final TimelineEventRepository timelineEventRepository;
    private final LiveClassDashboardDetailService classDetailService;
    private final InstituteSettingService instituteSettingService;
    private final ObjectMapper objectMapper;

    // ───────────────────────── institute switch ─────────────────────────

    /**
     * {@code LIVE_SESSION_SETTING.tutorFeedbackEnabled}: the institute's master switch for the whole
     * feature. Off when absent or unreadable, so no institute is asked for feedback until an admin
     * turns it on. Never throws.
     */
    public boolean isEnabled(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            Object raw = instituteSettingService.getSettingByInstituteIdAndKey(instituteId, SETTING_KEY);
            return raw != null && objectMapper.valueToTree(raw).path(SETTING_NODE).asBoolean(false);
        } catch (Exception e) {
            log.warn("live_class_feedback.settings_read_failed instituteId={}: {}", instituteId, e.getMessage());
            return false;
        }
    }

    // ───────────────────────── tutor ─────────────────────────

    /** Finished classes of this institute the caller teaches, feedback on, and has not handled. */
    @Transactional(readOnly = true)
    public List<PendingClass> pending(CustomUserDetails user, String instituteId) {
        return pending(user, instituteId, null);
    }

    /**
     * {@link #pending(CustomUserDetails, String)}, or with a {@code scheduleId} just that one class
     * (when the caller teaches it, it has feedback on and is not handled), even if its scheduled end
     * has not passed yet: a presenter who ends the room early is sent straight to this class's form.
     */
    @Transactional(readOnly = true)
    public List<PendingClass> pending(CustomUserDetails user, String instituteId, String scheduleId) {
        if (!isEnabled(instituteId)) {
            return List.of();
        }
        boolean one = StringUtils.hasText(scheduleId);
        LocalDate today = LocalDate.now();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", user.getUserId())
                .addValue("instituteId", instituteId);
        if (one) {
            params.addValue("scheduleId", scheduleId);
        } else {
            params.addValue("from", java.sql.Date.valueOf(today.minusDays(PENDING_WINDOW_DAYS + 1L)))
                    .addValue("to", java.sql.Date.valueOf(today.plusDays(1)));
        }
        List<Row> rows = jdbc.query(one ? PENDING_ONE_SQL : PENDING_SQL, params, (rs, i) -> new Row(
                rs.getString("schedule_id"), rs.getString("session_id"), rs.getString("title"),
                rs.getString("subject"), rs.getString("timezone"),
                rs.getDate("meeting_date") == null ? null : rs.getDate("meeting_date").toLocalDate(),
                rs.getTime("start_time") == null ? null : rs.getTime("start_time").toLocalTime(),
                rs.getTime("last_entry_time") == null ? null : rs.getTime("last_entry_time").toLocalTime()));

        Instant now = Instant.now();
        Instant oldest = now.minus(PENDING_WINDOW_DAYS, ChronoUnit.DAYS);
        List<PendingClass> out = new ArrayList<>();
        for (Row r : rows) {
            Instant endedAt = endOf(r);
            if (!one && (endedAt == null || endedAt.isAfter(now) || endedAt.isBefore(oldest))) {
                continue;
            }
            out.add(PendingClass.builder()
                    .scheduleId(r.scheduleId())
                    .sessionId(r.sessionId())
                    .title(r.title())
                    .subject(r.subject())
                    .classDate(r.date().toString())
                    .startTime(r.start() == null ? null : r.start().toString())
                    .endedAt(endedAt == null ? null : endedAt.toString())
                    .build());
            if (out.size() >= MAX_PENDING) {
                break;
            }
        }
        return out;
    }

    /** The learners the tutor can write about: registered users of the class (guests are skipped). */
    @Transactional(readOnly = true)
    public List<ClassStudent> students(String instituteId, String scheduleId) {
        requireSchedule(instituteId, scheduleId);
        return classLearners(instituteId, scheduleId).stream()
                .map(l -> ClassStudent.builder()
                        .userId(l.getId())
                        .name(l.getName())
                        .attendance(l.getStatus())
                        .build())
                .toList();
    }

    @Transactional
    public SubmitResponse submit(CustomUserDetails user, SubmitRequest body) {
        if (body == null || !StringUtils.hasText(body.getInstituteId())
                || !StringUtils.hasText(body.getScheduleId())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "institute_id and schedule_id are required");
        }
        ScheduleInfo info = requireSchedule(body.getInstituteId(), body.getScheduleId());
        Set<String> allowed = new HashSet<>();
        for (ClassLearner learner : classLearners(body.getInstituteId(), body.getScheduleId())) {
            allowed.add(learner.getId());
        }

        int saved = 0;
        Set<String> seen = new HashSet<>();
        for (Entry entry : body.getEntries() == null ? List.<Entry>of() : body.getEntries()) {
            if (entry == null || !StringUtils.hasText(entry.getStudentUserId())
                    || !seen.add(entry.getStudentUserId())) {
                continue;
            }
            String feedback = clean(entry.getFeedback());
            String topics = clean(entry.getTopicsCovered());
            String improve = clean(entry.getImprovementAreas());
            String homework = clean(entry.getHomework());
            if (feedback == null && topics == null && improve == null && homework == null) {
                continue;
            }
            if (!allowed.contains(entry.getStudentUserId())) {
                throw new VacademyException(HttpStatus.BAD_REQUEST,
                        "A learner in the request is not part of this class");
            }
            ObjectNode meta = objectMapper.createObjectNode();
            meta.put("schedule_id", body.getScheduleId());
            meta.put("session_id", info.sessionId());
            meta.put("class_title", info.title());
            meta.put("class_date", info.date() == null ? null : info.date().toString());
            meta.put("teacher_user_id", user.getUserId());
            meta.put("teacher_name", displayName(user));
            meta.put("visible_to_learner", !Boolean.FALSE.equals(entry.getVisibleToLearner()));
            putIfPresent(meta, "topics_covered", topics);
            putIfPresent(meta, "improvement_areas", improve);
            putIfPresent(meta, "homework", homework);

            String description = feedback != null ? feedback : firstNonNull(topics, improve, homework);
            // Saving again for the same class, learner and tutor edits the earlier remark rather
            // than adding a second one (the attendance sheet lets a tutor revisit a remark).
            TimelineEvent existing = findOwnRemark(entry.getStudentUserId(), body.getScheduleId(), user.getUserId());
            if (existing != null) {
                existing.setDescription(description);
                existing.setMetadataJson(meta.toString());
                timelineEventRepository.save(existing);
            } else {
                timelineEventRepository.save(TimelineEvent.builder()
                        .type("STUDENT")
                        .typeId(entry.getStudentUserId())
                        // student_user_id stays empty on purpose: the lead SLA / last-activity and
                        // note-count queries treat any ACTIVITY row carrying it as a counsellor
                        // touch, and a tutor's feedback must not reset a lead's response clock.
                        // The Overview Remarks card reads STUDENT rows by type_id, so it still lists these.
                        .actionType(ACTION_FEEDBACK)
                        .actorType("ADMIN")
                        .actorId(user.getUserId())
                        .actorName(user.getUsername())
                        .title("Live class feedback")
                        .description(description)
                        .metadataJson(meta.toString())
                        .category(TimelineCategory.ACTIVITY)
                        .instituteId(body.getInstituteId())
                        .build());
            }
            saved++;
        }
        markHandled(user, body.getInstituteId(), body.getScheduleId(), OUTCOME_SUBMITTED);
        return SubmitResponse.builder().saved(saved).build();
    }

    /**
     * One remark per learner of the class, for the attendance sheet: the caller's own when they
     * have written one (that is the row a save from the sheet edits), otherwise the latest from
     * anyone else.
     */
    @Transactional(readOnly = true)
    public List<ScheduleRemark> remarksForSchedule(String instituteId, String scheduleId, String callerUserId) {
        requireSchedule(instituteId, scheduleId);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("meta", scheduleMarker(scheduleId))
                .addValue("instituteId", instituteId)
                .addValue("actorId", callerUserId == null ? "" : callerUserId);
        return jdbc.query(SCHEDULE_REMARKS_SQL, params, (rs, i) -> {
            JsonNode meta = parse(rs.getString("metadata_json"));
            return ScheduleRemark.builder()
                    .studentUserId(rs.getString("type_id"))
                    .feedback(rs.getString("description"))
                    .topicsCovered(text(meta, "topics_covered"))
                    .improvementAreas(text(meta, "improvement_areas"))
                    .homework(text(meta, "homework"))
                    .visibleToLearner(meta == null || !meta.path("visible_to_learner").isBoolean()
                            || meta.path("visible_to_learner").asBoolean())
                    .teacherName(text(meta, "teacher_name"))
                    .build();
        });
    }

    @Transactional
    public void skip(CustomUserDetails user, String instituteId, String scheduleId) {
        if (!StringUtils.hasText(instituteId) || !StringUtils.hasText(scheduleId)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "institute_id and schedule_id are required");
        }
        requireSchedule(instituteId, scheduleId);
        markHandled(user, instituteId, scheduleId, OUTCOME_SKIPPED);
    }

    // ───────────────────── learner / parent ─────────────────────

    /** The feedback tutors left visible for this learner, newest first. */
    @Transactional(readOnly = true)
    public List<VisibleFeedback> visibleFor(String learnerUserId, String instituteId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", learnerUserId)
                .addValue("instituteId", instituteId)
                .addValue("limit", MAX_VISIBLE);
        return jdbc.query(VISIBLE_SQL, params, (rs, i) -> {
            JsonNode meta = parse(rs.getString("metadata_json"));
            return VisibleFeedback.builder()
                    .id(rs.getString("id"))
                    .classTitle(text(meta, "class_title"))
                    .classDate(text(meta, "class_date"))
                    .teacherName(text(meta, "teacher_name"))
                    .feedback(rs.getString("description"))
                    .topicsCovered(text(meta, "topics_covered"))
                    .improvementAreas(text(meta, "improvement_areas"))
                    .homework(text(meta, "homework"))
                    .createdAt(rs.getTimestamp("created_at") == null
                            ? null : rs.getTimestamp("created_at").toInstant().toString())
                    .build();
        });
    }

    // ───────────────────────── helpers ─────────────────────────

    private TimelineEvent findOwnRemark(String studentUserId, String scheduleId, String actorId) {
        List<String> ids = jdbc.query(OWN_REMARK_SQL,
                new MapSqlParameterSource()
                        .addValue("userId", studentUserId)
                        .addValue("actorId", actorId)
                        .addValue("meta", scheduleMarker(scheduleId)),
                (rs, i) -> rs.getString(1));
        return ids.isEmpty() ? null : timelineEventRepository.findById(ids.get(0)).orElse(null);
    }

    /** JSON the schedule's remarks are matched on, using the table's GIN index on metadata_json. */
    private String scheduleMarker(String scheduleId) {
        ObjectNode marker = objectMapper.createObjectNode();
        marker.put("schedule_id", scheduleId);
        return marker.toString();
    }

    private void markHandled(CustomUserDetails user, String instituteId, String scheduleId, String outcome) {
        ObjectNode meta = objectMapper.createObjectNode();
        meta.put("outcome", outcome);
        timelineEventRepository.save(TimelineEvent.builder()
                .type(TYPE_SCHEDULE)
                .typeId(scheduleId)
                .actionType(ACTION_HANDLED)
                .actorType("ADMIN")
                .actorId(user.getUserId())
                .actorName(user.getUsername())
                .title("Live class feedback " + outcome.toLowerCase())
                .metadataJson(meta.toString())
                .category(TimelineCategory.ACTIVITY)
                .instituteId(instituteId)
                .build());
    }

    /** The class must exist, belong to the institute and not be deleted. */
    private ScheduleInfo requireSchedule(String instituteId, String scheduleId) {
        List<ScheduleInfo> found = jdbc.query("""
                SELECT ss.id, ls.id AS session_id, ls.title, ss.meeting_date
                FROM session_schedules ss
                JOIN live_session ls ON ls.id = ss.session_id
                WHERE ss.id = :scheduleId AND ls.institute_id = :instituteId
                  AND COALESCE(ss.status, '') <> 'DELETED'
                """,
                new MapSqlParameterSource().addValue("scheduleId", scheduleId).addValue("instituteId", instituteId),
                (rs, i) -> new ScheduleInfo(rs.getString("session_id"), rs.getString("title"),
                        rs.getDate("meeting_date") == null ? null : rs.getDate("meeting_date").toLocalDate()));
        if (found.isEmpty()) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Class not found");
        }
        return found.get(0);
    }

    private List<ClassLearner> classLearners(String instituteId, String scheduleId) {
        LiveClassDashboardRequest request = new LiveClassDashboardRequest();
        request.setInstituteId(instituteId);
        request.setScheduleId(scheduleId);
        return classDetailService.getClassLearners(request).getLearners().stream()
                .filter(l -> "USER".equals(l.getSourceType()) && StringUtils.hasText(l.getId()))
                .toList();
    }

    /** Scheduled end: date + last-entry time in the class's zone; a past-midnight class ends next day. */
    static Instant endOf(Row r) {
        if (r.date() == null || r.start() == null) {
            return null;
        }
        ZoneId zone = zoneOf(r.timezone());
        Instant start = r.date().atTime(r.start()).atZone(zone).toInstant();
        // A class with no last-entry time is treated as ending when it starts.
        Instant end = r.end() == null ? start : r.date().atTime(r.end()).atZone(zone).toInstant();
        return end.isBefore(start) ? end.plus(1, ChronoUnit.DAYS) : end;
    }

    private static ZoneId zoneOf(String raw) {
        try {
            return ZoneId.of(TimezoneNormalizer.normalize(raw));
        } catch (Exception e) {
            return ZoneId.of(TimezoneNormalizer.DEFAULT_TIMEZONE);
        }
    }

    private JsonNode parse(String json) {
        try {
            return json == null ? null : objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null || node.path(field).isMissingNode() || node.path(field).isNull()) {
            return null;
        }
        String v = node.path(field).asText();
        return v.isBlank() ? null : v;
    }

    private static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }

    private static void putIfPresent(ObjectNode node, String key, String value) {
        if (value != null) {
            node.put(key, value);
        }
    }

    private static String firstNonNull(String... values) {
        for (String v : values) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static String displayName(CustomUserDetails user) {
        return StringUtils.hasText(user.getFullName()) ? user.getFullName() : user.getUsername();
    }

    record Row(String scheduleId, String sessionId, String title, String subject, String timezone,
            LocalDate date, LocalTime start, LocalTime end) {
    }

    private record ScheduleInfo(String sessionId, String title, LocalDate date) {
    }

    private static final String PENDING_HEAD = """
            SELECT ss.id AS schedule_id, ls.id AS session_id, ls.title, ls.subject, ls.timezone,
                   ss.meeting_date, ss.start_time, ss.last_entry_time
            FROM live_session ls
            JOIN session_schedules ss ON ss.session_id = ls.id
            WHERE ls.institute_id = :instituteId
              AND ls.tutor_feedback_enabled IS TRUE
              AND ls.status = 'LIVE'
              AND COALESCE(ss.status, '') <> 'DELETED'
            """;

    private static final String PENDING_TAIL = """
              AND (EXISTS (SELECT 1 FROM live_session_instructors i
                           WHERE i.session_id = ls.id AND i.user_id = :userId AND i.status = 'ACTIVE')
                   OR (ls.created_by_user_id = :userId
                       AND NOT EXISTS (SELECT 1 FROM live_session_instructors i2
                                       WHERE i2.session_id = ls.id AND i2.status = 'ACTIVE')))
              AND NOT EXISTS (SELECT 1 FROM timeline_event te
                              WHERE te.type = 'LIVE_SCHEDULE' AND te.type_id = ss.id
                                AND te.action_type = 'LIVE_CLASS_FEEDBACK_HANDLED'
                                AND te.actor_id = :userId)
            ORDER BY ss.meeting_date DESC, ss.start_time DESC
            """;

    private static final String PENDING_SQL = PENDING_HEAD + "  AND ss.meeting_date BETWEEN :from AND :to\n" + PENDING_TAIL;

    private static final String PENDING_ONE_SQL = PENDING_HEAD + "  AND ss.id = :scheduleId\n" + PENDING_TAIL;

    private static final String OWN_REMARK_SQL = """
            SELECT te.id
            FROM timeline_event te
            WHERE te.type = 'STUDENT' AND te.type_id = :userId
              AND te.action_type = 'LIVE_CLASS_FEEDBACK'
              AND te.actor_id = :actorId
              AND te.metadata_json @> CAST(:meta AS jsonb)
            ORDER BY te.created_at DESC
            LIMIT 1
            """;

    private static final String SCHEDULE_REMARKS_SQL = """
            SELECT DISTINCT ON (te.type_id) te.type_id, te.description, te.metadata_json
            FROM timeline_event te
            WHERE te.type = 'STUDENT'
              AND te.action_type = 'LIVE_CLASS_FEEDBACK'
              AND te.metadata_json @> CAST(:meta AS jsonb)
              AND (te.institute_id IS NULL OR te.institute_id = :instituteId)
            ORDER BY te.type_id, (te.actor_id = :actorId) DESC, te.created_at DESC
            """;

    private static final String VISIBLE_SQL = """
            SELECT te.id, te.description, te.metadata_json, te.created_at
            FROM timeline_event te
            WHERE te.type = 'STUDENT' AND te.type_id = :userId
              AND te.action_type = 'LIVE_CLASS_FEEDBACK'
              AND (te.institute_id IS NULL OR te.institute_id = :instituteId)
              AND COALESCE(te.metadata_json ->> 'visible_to_learner', 'true') = 'true'
            ORDER BY te.created_at DESC
            LIMIT :limit
            """;
}
