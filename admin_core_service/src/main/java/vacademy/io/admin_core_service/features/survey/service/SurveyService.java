package vacademy.io.admin_core_service.features.survey.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Option;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Question;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Section;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SurveyRow;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Building and managing surveys (staff side) and reading a survey's definition.
 *
 * <p>Times are stored as UTC {@link LocalDateTime}s and compared in Java, never against the
 * database clock, so the server's time zone does not matter.
 */
@Service
@RequiredArgsConstructor
public class SurveyService {

    static final Set<String> TYPES = Set.of("SINGLE_CHOICE", "MULTI_CHOICE", "DROPDOWN", "RATING", "SCALE",
            "SHORT_TEXT", "LONG_TEXT", "DATE", "EMAIL", "PHONE", "NUMBER", "URL");
    static final Set<String> CHOICE_TYPES = Set.of("SINGLE_CHOICE", "MULTI_CHOICE", "DROPDOWN", "RATING");
    static final Set<String> STATUSES = Set.of("DRAFT", "PUBLISHED", "CLOSED");
    private static final int MAX_QUESTIONS = 300;
    private static final int MAX_OPTIONS = 60;

    private final NamedParameterJdbcTemplate jdbc;

    // ------------------------------------------------------------------ list / read

    public List<SurveyRow> list(String instituteId) {
        return jdbc.query("""
                SELECT s.id, s.title, s.status, s.anonymous, s.allow_public, s.public_slug,
                       s.starts_at, s.ends_at, s.created_at,
                       (SELECT count(*) FROM survey_response r WHERE r.survey_id = s.id) AS responses,
                       (SELECT count(*) FROM survey_question q WHERE q.survey_id = s.id) AS questions
                FROM survey s WHERE s.institute_id = :inst ORDER BY s.created_at DESC
                """, new MapSqlParameterSource("inst", instituteId), (rs, i) -> SurveyRow.builder()
                .id(rs.getString("id"))
                .title(rs.getString("title"))
                .status(rs.getString("status"))
                .anonymous(rs.getBoolean("anonymous"))
                .allowPublic(rs.getBoolean("allow_public"))
                .publicSlug(rs.getString("public_slug"))
                .startsAt(iso(rs.getObject("starts_at", LocalDateTime.class)))
                .endsAt(iso(rs.getObject("ends_at", LocalDateTime.class)))
                .createdAt(iso(rs.getObject("created_at", LocalDateTime.class)))
                .responseCount(rs.getInt("responses"))
                .questionCount(rs.getInt("questions"))
                .build());
    }

    /** The whole survey, for the builder. 404 when it is not this institute's. */
    public Survey get(String instituteId, String surveyId) {
        Survey survey = loadSurvey(surveyId);
        if (survey == null || !instituteId.equals(survey.getInstituteId())) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Survey not found");
        }
        return survey;
    }

    /** Survey row plus structure, or null. Not institute-checked: callers do that. */
    public Survey loadSurvey(String surveyId) {
        List<Survey> rows = jdbc.query("SELECT * FROM survey WHERE id = :id",
                new MapSqlParameterSource("id", surveyId), (rs, i) -> Survey.builder()
                        .id(rs.getString("id"))
                        .instituteId(rs.getString("institute_id"))
                        .title(rs.getString("title"))
                        .description(rs.getString("description"))
                        .thankYouMessage(rs.getString("thank_you_message"))
                        .status(rs.getString("status"))
                        .anonymous(rs.getBoolean("anonymous"))
                        .minGroupSize(rs.getInt("min_group_size"))
                        .allowLearners(rs.getBoolean("allow_learners"))
                        .allowStaff(rs.getBoolean("allow_staff"))
                        .allowPublic(rs.getBoolean("allow_public"))
                        .publicSlug(rs.getString("public_slug"))
                        .allowMultiple(rs.getBoolean("allow_multiple"))
                        .startsAt(iso(rs.getObject("starts_at", LocalDateTime.class)))
                        .endsAt(iso(rs.getObject("ends_at", LocalDateTime.class)))
                        .build());
        if (rows.isEmpty()) {
            return null;
        }
        Survey survey = rows.get(0);
        survey.setTargetPackageIds(jdbc.queryForList(
                "SELECT package_id FROM survey_target_course WHERE survey_id = :id ORDER BY package_id",
                new MapSqlParameterSource("id", surveyId), String.class));
        survey.setTargetPackageSessionIds(jdbc.queryForList(
                "SELECT package_session_id FROM survey_target_batch WHERE survey_id = :id ORDER BY package_session_id",
                new MapSqlParameterSource("id", surveyId), String.class));
        survey.setTargetUserIds(jdbc.queryForList(
                "SELECT user_id FROM survey_target_user WHERE survey_id = :id ORDER BY user_id",
                new MapSqlParameterSource("id", surveyId), String.class));
        survey.setSections(loadSections(surveyId));
        survey.setResponseCount(jdbc.queryForObject("SELECT count(*) FROM survey_response WHERE survey_id = :id",
                new MapSqlParameterSource("id", surveyId), Integer.class));
        return survey;
    }

    public Survey loadBySlug(String slug) {
        List<String> ids = jdbc.queryForList("SELECT id FROM survey WHERE public_slug = :s",
                new MapSqlParameterSource("s", slug), String.class);
        return ids.isEmpty() ? null : loadSurvey(ids.get(0));
    }

    List<Section> loadSections(String surveyId) {
        MapSqlParameterSource p = new MapSqlParameterSource("id", surveyId);
        Map<String, List<Option>> optionsByQuestion = new LinkedHashMap<>();
        jdbc.query("SELECT id, question_id, label, score FROM survey_option WHERE survey_id = :id ORDER BY position",
                p, rs -> {
                    Integer score = rs.getObject("score") == null ? null : rs.getInt("score");
                    optionsByQuestion.computeIfAbsent(rs.getString("question_id"), k -> new ArrayList<>())
                            .add(Option.builder().id(rs.getString("id")).label(rs.getString("label")).score(score)
                                    .build());
                });
        Map<String, List<Question>> questionsBySection = new LinkedHashMap<>();
        jdbc.query("SELECT * FROM survey_question WHERE survey_id = :id ORDER BY position", p, rs -> {
            String qid = rs.getString("id");
            questionsBySection.computeIfAbsent(rs.getString("section_id"), k -> new ArrayList<>())
                    .add(Question.builder()
                            .id(qid)
                            .type(rs.getString("type"))
                            .title(rs.getString("title"))
                            .helpText(rs.getString("help_text"))
                            .required(rs.getBoolean("required"))
                            .options(optionsByQuestion.getOrDefault(qid, List.of()))
                            .minSelect(intOrNull(rs.getObject("min_select")))
                            .maxSelect(intOrNull(rs.getObject("max_select")))
                            .scaleMin(intOrNull(rs.getObject("scale_min")))
                            .scaleMax(intOrNull(rs.getObject("scale_max")))
                            .scaleMinLabel(rs.getString("scale_min_label"))
                            .scaleMaxLabel(rs.getString("scale_max_label"))
                            .reverseScored(rs.getBoolean("reverse_scored"))
                            .breakdown(rs.getBoolean("breakdown"))
                            .build());
        });
        return jdbc.query("SELECT id, title, description, kind FROM survey_section WHERE survey_id = :id ORDER BY position",
                p, (rs, i) -> Section.builder()
                        .id(rs.getString("id"))
                        .title(rs.getString("title"))
                        .description(rs.getString("description"))
                        .kind(rs.getString("kind"))
                        .questions(questionsBySection.getOrDefault(rs.getString("id"), List.of()))
                        .build());
    }

    // ------------------------------------------------------------------ write

    @Transactional
    public Survey create(String instituteId, String userId, Survey in) {
        validateSettings(in);
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        MapSqlParameterSource p = settingsParams(in).addValue("id", id).addValue("inst", instituteId)
                .addValue("by", userId).addValue("now", now)
                .addValue("slug", Boolean.TRUE.equals(in.getAllowPublic()) ? newSlug() : null);
        jdbc.update("""
                INSERT INTO survey (id, institute_id, title, description, thank_you_message, status, anonymous,
                    min_group_size, allow_learners, allow_staff, allow_public, public_slug, allow_multiple,
                    starts_at, ends_at, created_by, created_at, updated_at)
                VALUES (:id, :inst, :title, :description, :thanks, 'DRAFT', :anonymous, :minGroup, :learners, :staff,
                    :pub, :slug, :multiple, :startsAt, :endsAt, :by, :now, :now)
                """, p);
        replaceTargets(id, in.getTargetPackageIds(), in.getTargetPackageSessionIds(),
                in.getTargetUserIds());
        if (in.getSections() != null) {
            replaceStructure(id, in.getSections());
        }
        return get(instituteId, id);
    }

    @Transactional
    public Survey update(String instituteId, String surveyId, Survey in) {
        Survey current = get(instituteId, surveyId);
        validateSettings(in);
        boolean hasResponses = current.getResponseCount() != null && current.getResponseCount() > 0;
        if (hasResponses) {
            if (in.getSections() != null) {
                throw new VacademyException(HttpStatus.CONFLICT,
                        "The questions cannot be changed once responses have arrived.");
            }
            if (Boolean.TRUE.equals(in.getAnonymous()) != Boolean.TRUE.equals(current.getAnonymous())) {
                throw new VacademyException(HttpStatus.CONFLICT,
                        "Anonymous cannot be switched once responses have arrived.");
            }
        }
        boolean wantsPublic = Boolean.TRUE.equals(in.getAllowPublic());
        String slug = current.getPublicSlug();
        if (wantsPublic && !StringUtils.hasText(slug)) {
            slug = newSlug();
        }
        MapSqlParameterSource p = settingsParams(in).addValue("id", surveyId).addValue("slug", slug)
                .addValue("now", LocalDateTime.now(ZoneOffset.UTC));
        jdbc.update("""
                UPDATE survey SET title = :title, description = :description, thank_you_message = :thanks,
                    anonymous = :anonymous, min_group_size = :minGroup, allow_learners = :learners,
                    allow_staff = :staff, allow_public = :pub, public_slug = :slug, allow_multiple = :multiple,
                    starts_at = :startsAt, ends_at = :endsAt, updated_at = :now
                WHERE id = :id
                """, p);
        replaceTargets(surveyId, in.getTargetPackageIds(), in.getTargetPackageSessionIds(),
                in.getTargetUserIds());
        if (in.getSections() != null) {
            replaceStructure(surveyId, in.getSections());
        }
        return get(instituteId, surveyId);
    }

    @Transactional
    public Survey setStatus(String instituteId, String surveyId, String status) {
        Survey current = get(instituteId, surveyId);
        if (status == null || !STATUSES.contains(status)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Unknown status");
        }
        if ("PUBLISHED".equals(status)) {
            int questions = current.getSections().stream().mapToInt(s -> s.getQuestions().size()).sum();
            if (questions == 0) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Add at least one question before publishing.");
            }
            boolean anyone = Boolean.TRUE.equals(current.getAllowLearners())
                    || Boolean.TRUE.equals(current.getAllowStaff()) || Boolean.TRUE.equals(current.getAllowPublic());
            if (!anyone) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Choose who can fill this survey.");
            }
        }
        if ("DRAFT".equals(status) && current.getResponseCount() != null && current.getResponseCount() > 0) {
            throw new VacademyException(HttpStatus.CONFLICT, "A survey with responses cannot go back to draft; close it.");
        }
        jdbc.update("UPDATE survey SET status = :st, updated_at = :now WHERE id = :id", new MapSqlParameterSource()
                .addValue("st", status).addValue("id", surveyId).addValue("now", LocalDateTime.now(ZoneOffset.UTC)));
        return get(instituteId, surveyId);
    }

    /** Only a survey nobody has answered; otherwise close it. */
    @Transactional
    public void delete(String instituteId, String surveyId) {
        Survey current = get(instituteId, surveyId);
        if (current.getResponseCount() != null && current.getResponseCount() > 0) {
            throw new VacademyException(HttpStatus.CONFLICT, "This survey has responses; close it instead.");
        }
        jdbc.update("DELETE FROM survey WHERE id = :id", new MapSqlParameterSource("id", surveyId));
    }

    // ------------------------------------------------------------------ helpers

    private void validateSettings(Survey in) {
        if (in == null || !StringUtils.hasText(in.getTitle())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "A survey needs a title.");
        }
        if (in.getTitle().length() > 500) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The title is too long.");
        }
        if (Boolean.TRUE.equals(in.getAnonymous()) && minGroup(in) < 2) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "An anonymous survey needs a minimum group size of at least 2.");
        }
        Instant start = parse(in.getStartsAt());
        Instant end = parse(in.getEndsAt());
        if (start != null && end != null && !end.isAfter(start)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The end must be after the start.");
        }
        if (in.getSections() != null) {
            validateStructure(in.getSections());
        }
    }

    private void validateStructure(List<Section> sections) {
        int questions = 0;
        for (Section s : sections) {
            if (s == null || !StringUtils.hasText(s.getTitle())) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Every section needs a title.");
            }
            for (Question q : s.getQuestions() == null ? List.<Question>of() : s.getQuestions()) {
                questions++;
                if (q == null || !StringUtils.hasText(q.getTitle())) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Every question needs text.");
                }
                if (q.getType() == null || !TYPES.contains(q.getType())) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Unknown question type: " + q.getType());
                }
                int options = q.getOptions() == null ? 0 : q.getOptions().size();
                if (CHOICE_TYPES.contains(q.getType())) {
                    if (options < 2 && !"RATING".equals(q.getType())) {
                        throw new VacademyException(HttpStatus.BAD_REQUEST,
                                "\"" + q.getTitle() + "\" needs at least two options.");
                    }
                    if (options < 1 || options > MAX_OPTIONS) {
                        throw new VacademyException(HttpStatus.BAD_REQUEST,
                                "\"" + q.getTitle() + "\" has too few or too many options.");
                    }
                    for (Option o : q.getOptions()) {
                        if (o == null || !StringUtils.hasText(o.getLabel())) {
                            throw new VacademyException(HttpStatus.BAD_REQUEST, "An option has no text.");
                        }
                    }
                }
                if ("SCALE".equals(q.getType())) {
                    Integer lo = q.getScaleMin();
                    Integer hi = q.getScaleMax();
                    if (lo == null || hi == null || lo >= hi || lo < 0 || hi > 20) {
                        throw new VacademyException(HttpStatus.BAD_REQUEST,
                                "\"" + q.getTitle() + "\": a scale runs from a lower to a higher number, 0 to 20.");
                    }
                }
                if (Boolean.TRUE.equals(q.getBreakdown()) && !Set.of("SINGLE_CHOICE", "DROPDOWN").contains(q.getType())) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST,
                            "Only a single-choice question can be used to split results.");
                }
                if ("MULTI_CHOICE".equals(q.getType()) && q.getMaxSelect() != null && q.getMaxSelect() < 1) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "The most to select must be at least 1.");
                }
            }
        }
        if (questions > MAX_QUESTIONS) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "A survey can have up to " + MAX_QUESTIONS + " questions.");
        }
    }

    private MapSqlParameterSource settingsParams(Survey in) {
        boolean anonymous = Boolean.TRUE.equals(in.getAnonymous());
        return new MapSqlParameterSource()
                .addValue("title", in.getTitle().trim())
                .addValue("description", blankToNull(in.getDescription()))
                .addValue("thanks", blankToNull(in.getThankYouMessage()))
                .addValue("anonymous", anonymous)
                .addValue("minGroup", minGroup(in))
                .addValue("learners", in.getAllowLearners() == null || in.getAllowLearners())
                .addValue("staff", Boolean.TRUE.equals(in.getAllowStaff()))
                .addValue("pub", Boolean.TRUE.equals(in.getAllowPublic()))
                .addValue("multiple", Boolean.TRUE.equals(in.getAllowMultiple()))
                .addValue("startsAt", utc(parse(in.getStartsAt())))
                .addValue("endsAt", utc(parse(in.getEndsAt())));
    }

    private void replaceTargets(String surveyId, List<String> courseIds, List<String> batchIds,
                                List<String> userIds) {
        MapSqlParameterSource p = new MapSqlParameterSource("id", surveyId);
        jdbc.update("DELETE FROM survey_target_course WHERE survey_id = :id", p);
        jdbc.update("DELETE FROM survey_target_batch WHERE survey_id = :id", p);
        jdbc.update("DELETE FROM survey_target_user WHERE survey_id = :id", p);
        for (String u : distinct(userIds)) {
            jdbc.update("INSERT INTO survey_target_user (survey_id, user_id) VALUES (:id, :u)",
                    new MapSqlParameterSource("id", surveyId).addValue("u", u));
        }
        for (String c : distinct(courseIds)) {
            jdbc.update("INSERT INTO survey_target_course (survey_id, package_id) VALUES (:id, :c)",
                    new MapSqlParameterSource("id", surveyId).addValue("c", c));
        }
        for (String b : distinct(batchIds)) {
            jdbc.update("INSERT INTO survey_target_batch (survey_id, package_session_id) VALUES (:id, :b)",
                    new MapSqlParameterSource("id", surveyId).addValue("b", b));
        }
    }

    private static java.util.Set<String> distinct(List<String> ids) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (ids != null) {
            for (String id : ids) {
                if (StringUtils.hasText(id)) {
                    out.add(id.trim());
                }
            }
        }
        return out;
    }

    /** Replaces every section, question and option. Only called while the survey has no responses. */
    private void replaceStructure(String surveyId, List<Section> sections) {
        jdbc.update("DELETE FROM survey_section WHERE survey_id = :id", new MapSqlParameterSource("id", surveyId));
        int sectionPos = 0;
        int questionPos = 0;
        for (Section s : sections) {
            String sectionId = UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO survey_section (id, survey_id, position, title, description, kind)
                    VALUES (:id, :sid, :pos, :title, :desc, :kind)
                    """, new MapSqlParameterSource().addValue("id", sectionId).addValue("sid", surveyId)
                    .addValue("pos", sectionPos++).addValue("title", s.getTitle().trim())
                    .addValue("desc", blankToNull(s.getDescription()))
                    // Only the one kind the builder knows is stored; anything else is a plain section.
                    .addValue("kind", "DETAILS".equals(s.getKind()) ? "DETAILS" : null));
            for (Question q : s.getQuestions() == null ? List.<Question>of() : s.getQuestions()) {
                String questionId = UUID.randomUUID().toString();
                jdbc.update("""
                        INSERT INTO survey_question (id, survey_id, section_id, position, type, title, help_text,
                            required, min_select, max_select, scale_min, scale_max, scale_min_label, scale_max_label,
                            reverse_scored, breakdown)
                        VALUES (:id, :sid, :sec, :pos, :type, :title, :help, :req, :minSel, :maxSel, :sMin, :sMax,
                            :sMinL, :sMaxL, :rev, :brk)
                        """, new MapSqlParameterSource().addValue("id", questionId).addValue("sid", surveyId)
                        .addValue("sec", sectionId).addValue("pos", questionPos++).addValue("type", q.getType())
                        .addValue("title", q.getTitle().trim()).addValue("help", blankToNull(q.getHelpText()))
                        .addValue("req", Boolean.TRUE.equals(q.getRequired()))
                        .addValue("minSel", q.getMinSelect()).addValue("maxSel", q.getMaxSelect())
                        .addValue("sMin", q.getScaleMin()).addValue("sMax", q.getScaleMax())
                        .addValue("sMinL", blankToNull(q.getScaleMinLabel()))
                        .addValue("sMaxL", blankToNull(q.getScaleMaxLabel()))
                        .addValue("rev", Boolean.TRUE.equals(q.getReverseScored()))
                        .addValue("brk", Boolean.TRUE.equals(q.getBreakdown())));
                if (q.getOptions() != null && CHOICE_TYPES.contains(q.getType())) {
                    int optionPos = 0;
                    for (Option o : q.getOptions()) {
                        jdbc.update("""
                                INSERT INTO survey_option (id, survey_id, question_id, position, label, score)
                                VALUES (:id, :sid, :qid, :pos, :label, :score)
                                """, new MapSqlParameterSource().addValue("id", UUID.randomUUID().toString())
                                .addValue("sid", surveyId).addValue("qid", questionId).addValue("pos", optionPos++)
                                .addValue("label", o.getLabel().trim())
                                .addValue("score", "RATING".equals(q.getType()) ? o.getScore() : null));
                    }
                }
            }
        }
    }

    private static int minGroup(Survey in) {
        Integer v = in.getMinGroupSize();
        return v == null ? 5 : Math.max(1, Math.min(v, 1000));
    }

    static String newSlug() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    }

    static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    static Integer intOrNull(Object o) {
        return o == null ? null : ((Number) o).intValue();
    }

    static String iso(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC).toString();
    }

    static Instant parse(String s) {
        if (!StringUtils.hasText(s)) {
            return null;
        }
        try {
            return Instant.parse(s.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Dates must be ISO-8601, for example 2026-12-31T18:30:00Z.");
        }
    }

    static LocalDateTime utc(Instant i) {
        return i == null ? null : LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
