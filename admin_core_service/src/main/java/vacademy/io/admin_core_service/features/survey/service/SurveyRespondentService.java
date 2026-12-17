package vacademy.io.admin_core_service.features.survey.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.AnswerIn;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.AvailableSurvey;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Option;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Question;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.RespondentSurvey;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Section;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SubmitRequest;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SubmitResponse;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Filling a survey: which surveys a signed-in person can see, the survey as the respondent sees
 * it, and the submit (signed-in and public link).
 *
 * <p>An anonymous survey stores the answers with no user id. "Has this person answered" goes to
 * {@code survey_participation} in the same transaction, with no answer and no response id.
 */
@Service
@RequiredArgsConstructor
public class SurveyRespondentService {

    public static final String LEARNER = "LEARNER";
    public static final String STAFF = "STAFF";
    public static final String PUBLIC = "PUBLIC";
    private static final int MAX_TEXT = 5000;

    private final NamedParameterJdbcTemplate jdbc;
    private final SurveyService surveyService;

    // ------------------------------------------------------------------ signed in

    public List<AvailableSurvey> available(String instituteId, String userId, boolean staff) {
        List<AvailableSurvey> out = new ArrayList<>();
        List<String> ids = jdbc.queryForList(
                "SELECT id FROM survey WHERE institute_id = :inst AND status = 'PUBLISHED' ORDER BY created_at DESC",
                new MapSqlParameterSource("inst", instituteId), String.class);
        Instant now = Instant.now();
        for (String id : ids) {
            Survey s = surveyService.loadSurvey(id);
            if (s == null || !isOpen(s, now) || !eligible(s, userId, staff)) {
                continue;
            }
            s.setSections(SurveyContactFields.forSignedIn(s));
            out.add(AvailableSurvey.builder()
                    .id(s.getId())
                    .title(s.getTitle())
                    .description(s.getDescription())
                    .anonymous(s.getAnonymous())
                    .allowMultiple(s.getAllowMultiple())
                    .submitted(hasParticipated(s.getId(), userId))
                    .endsAt(s.getEndsAt())
                    .questionCount(s.getSections().stream().mapToInt(x -> x.getQuestions().size()).sum())
                    .build());
        }
        return out;
    }

    public RespondentSurvey forRespondent(String instituteId, String surveyId, String userId, boolean staff) {
        Survey s = surveyService.loadSurvey(surveyId);
        if (s == null || !instituteId.equals(s.getInstituteId()) || !"PUBLISHED".equals(s.getStatus())
                || !isOpen(s, Instant.now()) || !eligible(s, userId, staff)) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Survey not found");
        }
        s.setSections(SurveyContactFields.forSignedIn(s));
        return toRespondent(s, hasParticipated(s.getId(), userId));
    }

    @Transactional
    public SubmitResponse submitSignedIn(String instituteId, String surveyId, String userId, boolean staff,
                                         SubmitRequest req) {
        Survey s = surveyService.loadSurvey(surveyId);
        if (s == null || !instituteId.equals(s.getInstituteId()) || !"PUBLISHED".equals(s.getStatus())
                || !isOpen(s, Instant.now()) || !eligible(s, userId, staff)) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Survey not found");
        }
        s.setSections(SurveyContactFields.forSignedIn(s));
        return store(s, staff ? STAFF : LEARNER, userId, req);
    }

    // ------------------------------------------------------------------ public link

    public RespondentSurvey forPublic(String slug) {
        Survey s = openPublic(slug);
        s.setSections(SurveyContactFields.forPublicLink(s));
        return toRespondent(s, false);
    }

    /** The survey behind a public link, or 404. */
    public Survey openPublic(String slug) {
        Survey s = surveyService.loadBySlug(slug);
        if (s == null || !Boolean.TRUE.equals(s.getAllowPublic()) || !"PUBLISHED".equals(s.getStatus())
                || !isOpen(s, Instant.now())) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Survey not found");
        }
        return s;
    }

    @Transactional
    public SubmitResponse submitPublic(String slug, SubmitRequest req) {
        Survey s = openPublic(slug);
        // A person never sees this field; a bot fills every field it finds.
        if (req != null && StringUtils.hasText(req.getWebsite())) {
            return SubmitResponse.builder().ok(true).thankYouMessage(s.getThankYouMessage()).build();
        }
        saveContactQuestions(s);
        s.setSections(SurveyContactFields.forPublicLink(s));
        return store(s, PUBLIC, null, req);
    }

    /**
     * Answers hang off a saved question, so the contact questions the public link adds are saved with
     * the first response. A failed submit rolls them back with everything else.
     */
    private void saveContactQuestions(Survey s) {
        List<Question> added = SurveyContactFields.missing(s);
        if (added.isEmpty()) {
            return;
        }
        String sectionId = SurveyContactFields.targetSectionId(s);
        if (s.getSections().stream().noneMatch(sec -> sectionId.equals(sec.getId()))) {
            jdbc.update("""
                    INSERT INTO survey_section (id, survey_id, position, title, kind)
                    VALUES (:id, :sid, -1, :title, :kind) ON CONFLICT (id) DO NOTHING
                    """, new MapSqlParameterSource().addValue("id", sectionId).addValue("sid", s.getId())
                    .addValue("title", SurveyContactFields.SECTION_TITLE)
                    .addValue("kind", SurveyContactFields.DETAILS));
        }
        for (Question q : added) {
            jdbc.update("""
                    INSERT INTO survey_question (id, survey_id, section_id, position, type, title, required)
                    VALUES (:id, :sid, :sec, :pos, :type, :title, TRUE) ON CONFLICT (id) DO NOTHING
                    """, new MapSqlParameterSource().addValue("id", q.getId()).addValue("sid", s.getId())
                    .addValue("sec", sectionId).addValue("pos", SurveyContactFields.position(s.getId(), q.getId()))
                    .addValue("type", q.getType()).addValue("title", q.getTitle()));
        }
    }

    // ------------------------------------------------------------------ rules

    static boolean isOpen(Survey s, Instant now) {
        Instant start = s.getStartsAt() == null ? null : Instant.parse(s.getStartsAt());
        Instant end = s.getEndsAt() == null ? null : Instant.parse(s.getEndsAt());
        return (start == null || !now.isBefore(start)) && (end == null || now.isBefore(end));
    }

    private boolean eligible(Survey s, String userId, boolean staff) {
        if (staff) {
            return Boolean.TRUE.equals(s.getAllowStaff());
        }
        if (!Boolean.TRUE.equals(s.getAllowLearners())) {
            return false;
        }
        List<String> batches = s.getTargetPackageSessionIds() == null ? List.of() : s.getTargetPackageSessionIds();
        List<String> courses = s.getTargetPackageIds() == null ? List.of() : s.getTargetPackageIds();
        List<String> users = s.getTargetUserIds() == null ? List.of() : s.getTargetUserIds();
        if (batches.isEmpty() && courses.isEmpty() && users.isEmpty()) {
            return true;
        }
        // Named one by one, or through a batch or course below: either is enough.
        if (users.contains(userId)) {
            return true;
        }
        if (batches.isEmpty() && courses.isEmpty()) {
            return false;
        }
        // Enrolled (active) in any assigned batch, or in any batch of an assigned course. A learner who
        // enrols later qualifies from then on: this is checked each time, not copied at publish.
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM student_session_institute_group_mapping m
                JOIN package_session ps ON ps.id = m.package_session_id
                WHERE m.user_id = :uid AND m.institute_id = :inst AND m.status = 'ACTIVE'
                  AND (m.package_session_id IN (:batches) OR ps.package_id IN (:courses))
                """, new MapSqlParameterSource().addValue("uid", userId).addValue("inst", s.getInstituteId())
                .addValue("batches", batches.isEmpty() ? List.of("-") : batches)
                .addValue("courses", courses.isEmpty() ? List.of("-") : courses), Integer.class);
        return n != null && n > 0;
    }

    private boolean hasParticipated(String surveyId, String userId) {
        if (userId == null) {
            return false;
        }
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM survey_participation WHERE survey_id = :sid AND user_id = :uid",
                new MapSqlParameterSource().addValue("sid", surveyId).addValue("uid", userId), Integer.class);
        return n != null && n > 0;
    }

    private static RespondentSurvey toRespondent(Survey s, boolean submitted) {
        return RespondentSurvey.builder()
                .id(s.getId())
                .title(s.getTitle())
                .description(s.getDescription())
                .thankYouMessage(s.getThankYouMessage())
                .anonymous(s.getAnonymous())
                .submitted(submitted)
                .allowMultiple(Boolean.TRUE.equals(s.getAllowMultiple()))
                .sections(forRespondent(s.getSections()))
                .build();
    }

    /** The structure without how answers are scored or split: the respondent needs none of it. */
    private static List<Section> forRespondent(List<Section> sections) {
        List<Section> out = new ArrayList<>();
        for (Section sec : sections) {
            List<Question> questions = new ArrayList<>();
            for (Question q : sec.getQuestions()) {
                List<Option> options = new ArrayList<>();
                if (q.getOptions() != null) {
                    for (Option o : q.getOptions()) {
                        options.add(Option.builder().id(o.getId()).label(o.getLabel()).build());
                    }
                }
                questions.add(Question.builder().id(q.getId()).type(q.getType()).title(q.getTitle())
                        .helpText(q.getHelpText()).required(q.getRequired()).options(options)
                        .minSelect(q.getMinSelect()).maxSelect(q.getMaxSelect())
                        .scaleMin(q.getScaleMin()).scaleMax(q.getScaleMax())
                        .scaleMinLabel(q.getScaleMinLabel()).scaleMaxLabel(q.getScaleMaxLabel()).build());
            }
            out.add(Section.builder().id(sec.getId()).title(sec.getTitle()).description(sec.getDescription())
                    .questions(questions).build());
        }
        return out;
    }

    // ------------------------------------------------------------------ store

    private SubmitResponse store(Survey s, String kind, String userId, SubmitRequest req) {
        List<AnswerIn> answers = req == null || req.getAnswers() == null ? List.of() : req.getAnswers();
        Map<String, AnswerIn> byQuestion = new HashMap<>();
        Set<String> known = new HashSet<>();
        for (Section sec : s.getSections()) {
            for (Question q : sec.getQuestions()) {
                known.add(q.getId());
            }
        }
        for (AnswerIn a : answers) {
            if (a == null || a.getQuestionId() == null || !known.contains(a.getQuestionId())) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "An answer is for a question that is not in this survey.");
            }
            if (byQuestion.put(a.getQuestionId(), a) != null) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "A question was answered twice.");
            }
        }

        // Validate everything before writing anything.
        List<Checked> checked = new ArrayList<>();
        for (Section sec : s.getSections()) {
            for (Question q : sec.getQuestions()) {
                Checked c = check(q, byQuestion.get(q.getId()));
                if (c == null && Boolean.TRUE.equals(q.getRequired())) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Please answer: " + q.getTitle());
                }
                if (c != null) {
                    checked.add(c);
                }
            }
        }

        // Who answered, kept apart from what they answered.
        if (userId != null) {
            int added = jdbc.update("""
                    INSERT INTO survey_participation (survey_id, user_id, submitted_on)
                    VALUES (:sid, :uid, :on) ON CONFLICT DO NOTHING
                    """, new MapSqlParameterSource().addValue("sid", s.getId()).addValue("uid", userId)
                    .addValue("on", LocalDate.now(ZoneOffset.UTC)));
            if (added == 0 && !Boolean.TRUE.equals(s.getAllowMultiple())) {
                throw new VacademyException(HttpStatus.CONFLICT, "You have already filled this survey.");
            }
        }

        boolean named = !Boolean.TRUE.equals(s.getAnonymous()) && userId != null;
        String responseId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO survey_response (id, survey_id, institute_id, respondent_kind, user_id, submitted_on)
                VALUES (:id, :sid, :inst, :kind, :uid, :on)
                """, new MapSqlParameterSource().addValue("id", responseId).addValue("sid", s.getId())
                .addValue("inst", s.getInstituteId()).addValue("kind", kind)
                .addValue("uid", named ? userId : null).addValue("on", LocalDate.now(ZoneOffset.UTC)));

        for (Checked c : checked) {
            if (c.text != null || c.number != null) {
                jdbc.update("""
                        INSERT INTO survey_answer (id, response_id, survey_id, question_id, text_value, number_value)
                        VALUES (:id, :rid, :sid, :qid, :text, :num)
                        """, new MapSqlParameterSource().addValue("id", UUID.randomUUID().toString())
                        .addValue("rid", responseId).addValue("sid", s.getId()).addValue("qid", c.questionId)
                        .addValue("text", c.text).addValue("num", c.number));
            }
            for (String optionId : c.optionIds) {
                jdbc.update("""
                        INSERT INTO survey_answer_choice (response_id, survey_id, question_id, option_id)
                        VALUES (:rid, :sid, :qid, :oid)
                        """, new MapSqlParameterSource().addValue("rid", responseId).addValue("sid", s.getId())
                        .addValue("qid", c.questionId).addValue("oid", optionId));
            }
        }
        return SubmitResponse.builder().ok(true).thankYouMessage(s.getThankYouMessage()).build();
    }

    private record Checked(String questionId, List<String> optionIds, String text, Double number) {
    }

    /** The valid, non-empty answer to a question, or null when it was left blank. */
    private static Checked check(Question q, AnswerIn a) {
        if (a == null) {
            return null;
        }
        switch (q.getType()) {
            case "SINGLE_CHOICE", "DROPDOWN", "RATING", "MULTI_CHOICE" -> {
                List<String> ids = a.getOptionIds() == null ? List.of() : new ArrayList<>(new HashSet<>(a.getOptionIds()));
                if (ids.isEmpty()) {
                    return null;
                }
                Set<String> valid = new HashSet<>();
                for (Option o : q.getOptions()) {
                    valid.add(o.getId());
                }
                for (String id : ids) {
                    if (!valid.contains(id)) {
                        throw new VacademyException(HttpStatus.BAD_REQUEST, "An option is not part of: " + q.getTitle());
                    }
                }
                boolean multi = "MULTI_CHOICE".equals(q.getType());
                if (!multi && ids.size() != 1) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Choose one option for: " + q.getTitle());
                }
                if (multi) {
                    int min = q.getMinSelect() == null ? 0 : q.getMinSelect();
                    if (ids.size() < min) {
                        throw new VacademyException(HttpStatus.BAD_REQUEST,
                                "Choose at least " + min + " for: " + q.getTitle());
                    }
                    if (q.getMaxSelect() != null && ids.size() > q.getMaxSelect()) {
                        throw new VacademyException(HttpStatus.BAD_REQUEST,
                                "Choose at most " + q.getMaxSelect() + " for: " + q.getTitle());
                    }
                }
                return new Checked(q.getId(), ids, null, null);
            }
            case "SCALE" -> {
                if (a.getNumber() == null) {
                    return null;
                }
                double v = a.getNumber();
                if (v != Math.rint(v) || v < q.getScaleMin() || v > q.getScaleMax()) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Pick a value on the scale for: " + q.getTitle());
                }
                return new Checked(q.getId(), List.of(), null, v);
            }
            case "DATE" -> {
                if (!StringUtils.hasText(a.getText())) {
                    return null;
                }
                try {
                    LocalDate.parse(a.getText().trim());
                } catch (DateTimeParseException e) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter a date for: " + q.getTitle());
                }
                return new Checked(q.getId(), List.of(), a.getText().trim(), null);
            }
            case "EMAIL", "PHONE", "NUMBER", "URL" -> {
                if (!StringUtils.hasText(a.getText())) {
                    return null;
                }
                String text = a.getText().trim();
                boolean ok = switch (q.getType()) {
                    case "EMAIL" -> SurveyFieldFormats.validEmail(text);
                    case "PHONE" -> SurveyFieldFormats.validPhone(text);
                    case "NUMBER" -> SurveyFieldFormats.validNumber(text);
                    default -> SurveyFieldFormats.validUrl(text);
                };
                if (!ok) {
                    String what = switch (q.getType()) {
                        case "EMAIL" -> "a valid email address";
                        case "PHONE" -> "a valid phone number";
                        case "NUMBER" -> "a number";
                        default -> "a web address starting with http:// or https://";
                    };
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter " + what + " for: " + q.getTitle());
                }
                return new Checked(q.getId(), List.of(), text, null);
            }
            default -> {
                if (!StringUtils.hasText(a.getText())) {
                    return null;
                }
                if (a.getText().length() > MAX_TEXT) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "The answer is too long for: " + q.getTitle());
                }
                return new Checked(q.getId(), List.of(), a.getText().trim(), null);
            }
        }
    }
}
