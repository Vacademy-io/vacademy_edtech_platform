package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.assessment_service.features.assessment.dto.LeaderBoardDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.AssessmentOverviewDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.MarksRankDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.ParticipantsQuestionOverallDetailDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportSettings;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.learner_assessment.repository.ReleasedClassFiguresRepository;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.lang.reflect.Method;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The statements of the learner report rules against a real Postgres with the service's tables: the
 * institute a report is made for, whether the option distribution has anything to show, the tests
 * whose questions a caller gets, and the seven class figures. The tests belong to one institute, to
 * two or to none, and one of them has attempts of every status and release mark. Everything is
 * rolled back. Skipped unless ASSESSMENT_TEST_DB_URL is set.
 */
@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = LearnerReportRulesDbTest.OrmOnlyConfig.class)
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL", matches = ".+")
class LearnerReportRulesDbTest {

    @Configuration
    @EntityScan(basePackages = "vacademy.io")
    @EnableJpaRepositories(basePackages = {
            "vacademy.io.assessment_service.features.assessment.repository",
            "vacademy.io.assessment_service.features.learner_assessment.repository"})
    static class OrmOnlyConfig {
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("ASSESSMENT_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_USER", ""));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("ASSESSMENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    @Autowired ReleasedClassFiguresRepository counted;
    @Autowired StudentAttemptRepository attempts;
    @Autowired QuestionWiseMarksRepository marks;
    @Autowired JdbcTemplate jdbc;

    private final String run = UUID.randomUUID().toString();
    private final String a = "inst-a-" + run;
    private final String b = "inst-b-" + run;
    /** No test of these belongs to it. */
    private final String c = "inst-c-" + run;
    private final CustomUserDetails learner = ReportRuleFixtures.user("u-1");

    private NamedParameterJdbcTemplate named;
    private ReportProfileService profiles;
    private int ids;

    @BeforeEach
    void readers() {
        named = new NamedParameterJdbcTemplate(jdbc);
        profiles = new ReportProfileService(jdbc);
    }

    private String id(String kind) {
        return kind + "-" + ids++ + "-" + run;
    }

    /** An exam that ran from ten to three days ago and belongs to these institutes. */
    private String test(String... institutes) {
        String test = id("as");
        jdbc.update("""
                INSERT INTO assessment (id, name, play_mode, evaluation_type, can_switch_section, assessment_visibility,
                    submission_type, status, can_request_reattempt, can_request_time_increase, duration, bound_start_time, bound_end_time)
                VALUES (?, 'Test', 'EXAM', 'AUTO', false, 'PRIVATE', 'MANUAL', 'PUBLISHED', false, false, 60,
                    (now() AT TIME ZONE 'UTC') - interval '10 days', (now() AT TIME ZONE 'UTC') - interval '3 days')
                """, test);
        for (String institute : institutes) {
            jdbc.update("INSERT INTO assessment_institute_mapping (id, assessment_id, institute_id, subject_id, assessment_url)"
                    + " VALUES (?, ?, ?, ?, ?)", id("aim"), test, institute, "subject-of-" + institute, id("url"));
        }
        return test;
    }

    // ---- the institute a report is made for ----

    /** {@code registered}: the institute of the learner's registration, null = no registration. */
    private record Asked(String what, String test, String registered, String names, String institute, String reason) {
    }

    @Test
    void theInstituteIsTheRegistrationsThenTheNamedOneThenTheFirstOfTheTest() {
        String one = test(a);
        String two = test(a, b);
        String none = test();
        String first = jdbc.queryForObject("SELECT institute_id FROM assessment_institute_mapping WHERE assessment_id = ? LIMIT 1",
                String.class, two);
        List<Asked> table = List.of(
                new Asked("its own", one, a, a, a, null),
                new Asked("another one named", one, a, b, a, "registration"),
                new Asked("none named", one, a, null, a, "registration"),
                new Asked("an empty one named", one, a, "", a, "registration"),
                new Asked("not an id", one, a, a + "\0", a, "registration"),
                new Asked("registered through another institute", one, c, b, a, "mapping"),
                new Asked("registered elsewhere, its own named", one, c, a, a, null),
                new Asked("no registration", one, null, b, a, "mapping"),
                new Asked("no registration, its own named", one, null, a, a, null),
                new Asked("two: the registration's", two, b, b, b, null),
                new Asked("two: the other one named", two, b, a, b, "registration"),
                new Asked("two: the request decides for a", two, c, a, a, "named_own"),
                new Asked("two: the request decides for b", two, c, b, b, "named_own"),
                new Asked("two: the request decides without a registration", two, null, b, b, "named_own"),
                new Asked("two: neither", two, c, c, first, "mapping"),
                new Asked("two: not an id", two, null, b + "\0", first, "mapping"),
                new Asked("no institute", none, a, a, null, "no_mapping"),
                new Asked("no institute, another one named", none, a, b, null, "no_mapping"));
        for (Asked asked : table) {
            AssessmentUserRegistration registration = asked.registered() == null ? null
                    : ReportRuleFixtures.registration("reg", "u-1", asked.registered(), null);
            for (String mode : new String[] {"log", "enforce"}) {
                try (ReportRuleFixtures.Lines lines = new ReportRuleFixtures.Lines(ReportInstitute.class)) {
                    String used = new ReportInstitute(mode, named, profiles)
                            .resolve("detail", learner, asked.test(), registration, asked.names()).institute();
                    // A test without an institute keeps the one the request names, as in log mode.
                    assertThat(used).as(mode + ": " + asked.what())
                            .isEqualTo("log".equals(mode) || asked.institute() == null ? asked.names() : asked.institute());
                    assertThat(lines.of("REPORT_INSTITUTE_MISMATCH").stream().map(line -> line.replaceAll(".* reason=", "")).toList())
                            .as(mode + ": " + asked.what()).isEqualTo(asked.reason() == null ? List.of() : List.of(asked.reason()));
                }
            }
        }
    }

    @Test
    void aTextWithAZeroByteIsRefusedByTheDatabaseAndNeverBoundByTheRules() {
        String test = test(a);
        String refused = a + "\0";
        profile(a, "{\"report_options\": {\"question_wise\": \"HIDE\"}}", true, "ACTIVE");
        assertThat(new ReportInstitute("enforce", named, profiles).resolve("detail", learner, test, null, refused).institute())
                .isEqualTo(a);
        assertThat(hidden(test, null, refused, false)).isTrue();
        assertThatThrownBy(() -> named.queryForList(ReportInstitute.SQL, new MapSqlParameterSource()
                .addValue("assessmentId", test, Types.VARCHAR)
                .addValue("registrationInstitute", null, Types.VARCHAR)
                .addValue("namedInstitute", refused, Types.VARCHAR))).isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- what the option distribution may show ----

    private String profile(String institute, String config, boolean instituteDefault, String status) {
        String profile = id("rp");
        jdbc.update("INSERT INTO assessment_report_profile (id, institute_id, name, config_json, is_institute_default, status)"
                + " VALUES (?, ?, 'Reports', ?, ?, ?)", profile, institute, config, instituteDefault, status);
        return profile;
    }

    private String linked(String test, String profile) {
        jdbc.update("INSERT INTO assessment_report_profile_link (assessment_id, profile_id) VALUES (?, ?)", test, profile);
        return test;
    }

    private String withOptions(String test, String options) {
        jdbc.update("UPDATE assessment SET report_options = CAST(? AS jsonb) WHERE id = ?", options, test);
        return test;
    }

    /** Opened and ends this many days from now; a negative number lies in the past. */
    private String running(String test, String playMode, int opened, int ends) {
        jdbc.update("UPDATE assessment SET play_mode = ?, bound_start_time = (now() AT TIME ZONE 'UTC') + make_interval(days => ?),"
                + " bound_end_time = (now() AT TIME ZONE 'UTC') + make_interval(days => ?) WHERE id = ?", playMode, opened, ends, test);
        return test;
    }

    /** What the rule answers, and whether it says that it could not tell. */
    private boolean hidden(String test, String registered, String names, boolean unknown) {
        try (ReportRuleFixtures.Lines lines = new ReportRuleFixtures.Lines(LeaderboardRelease.class)) {
            boolean hidden = new LeaderboardRelease("enforce", 30, named, profiles)
                    .questionWiseHidden(learner, test, registered, names, null, null);
            assertThat(lines.of("LEADERBOARD_BEFORE_RELEASE")).hasSize(unknown ? 1 : 0)
                    .allSatisfy(line -> assertThat(line).endsWith(" reason=unknown"));
            return hidden;
        }
    }

    private record Stored(String what, String test, String registered, String names, String institute, boolean hidden) {
    }

    @Test
    void theOptionDistributionIsHiddenWhereTheReportSettingsHideTheQuestions() {
        profile(a, "{\"report_options\": {\"question_wise\": \"HIDE\"}}", true, "ACTIVE");
        profile(b, "{\"report_options\": {\"show_correct_answer\": false}}", true, "ACTIVE");
        String shows = profile(a, "{\"before\": []}", false, "ACTIVE");
        String hides = profile(b, "{\"report_options\": {\"show_question_wise\": false}}", false, "ACTIVE");
        String deleted = profile(b, "{\"report_options\": {\"show_question_wise\": false}}", false, "DELETED");
        // The later default of the first institute, but deleted: it plays no part.
        jdbc.update("UPDATE assessment_report_profile SET updated_at = updated_at + interval '1 hour' WHERE id = ?",
                profile(a, "{}", true, "DELETED"));
        String two = test(a, b);
        String none = test();
        List<Stored> table = new ArrayList<>(List.of(
                new Stored("the default of its institute", two, a, a, a, true),
                new Stored("the default of its institute, another one named", two, a, b, a, true),
                new Stored("the default of the other institute", two, b, b, b, false),
                new Stored("no registration: the named one's", two, null, a, a, true),
                new Stored("no registration: the other named one's", two, null, b, b, false),
                new Stored("no institute: the named one's", none, a, a, a, true),
                new Stored("no institute: the other named one's", none, a, b, b, false),
                new Stored("no institute and none named", none, a, null, null, false),
                new Stored("linked to one that shows", linked(test(a, b), shows), a, a, a, false),
                new Stored("linked to one that hides", linked(test(a, b), hides), b, b, b, true),
                new Stored("linked to one of another institute", linked(test(a, b), hides), a, a, a, false),
                new Stored("linked to a deleted one", linked(test(a, b), deleted), b, b, b, false),
                new Stored("linked to none", linked(test(a, b), ReportProfileService.NONE), a, a, a, false),
                new Stored("options of its own that show", withOptions(test(a), "{\"show_question_wise\": true}"), a, a, a, false),
                new Stored("options of its own that hide", withOptions(test(b), "{\"show_question_wise\": false}"), b, b, b, true),
                new Stored("own options without a switch", withOptions(test(a), "{\"student_fields\": [\"College\"]}"), a, a, a, true),
                new Stored("a test that is not there", "as-gone-" + run, a, a, a, false),
                new Stored("an exam still open", running(test(b), "EXAM", -1, 1), b, b, b, true),
                new Stored("an exam that has ended", running(test(b), "EXAM", -2, -1), b, b, b, false),
                new Stored("an exam open for more than thirty days", running(test(b), "EXAM", -1, 40), b, b, b, false),
                new Stored("the same, solutions after its end",
                        withOptions(running(test(b), "EXAM", -1, 40), "{\"solutions_after_end\": true}"), b, b, b, true),
                new Stored("a practice test", running(test(b), "PRACTICE", -1, 1), b, b, b, false)));
        // The test that is not there has no settings, not even its institute's.
        for (Stored stored : table) {
            boolean there = !stored.test().startsWith("as-gone");
            assertThat(hidden(stored.test(), stored.registered(), stored.names(), false)).as(stored.what()).isEqualTo(stored.hidden());
            if (there) {
                assertThat(profiles.hideQuestionWise(stored.test(), stored.institute())).as(stored.what()).isEqualTo(stored.hidden());
            }
            // The settings a report reads for itself say the same, with nothing left unread.
            List<RuntimeException> unread = new ArrayList<>();
            ReportOptions options = new ReportSettings(profiles, stored.test(), stored.institute(), true, unread::add).options();
            assertThat(options).as(stored.what()).isEqualTo(profiles.reportOptions(stored.test(), stored.institute()));
            assertThat(unread).as(stored.what()).isEmpty();
        }
    }

    @Test
    void aChangedProfileIsReadAgainAndAnUnreadableOneHides() {
        String profile = profile(a, "{}", true, "ACTIVE");
        String test = test(a);
        LeaderboardRelease rule = new LeaderboardRelease("enforce", 30, named, profiles);
        assertThat(rule.questionWiseHidden(learner, test, a, a, null, null)).isFalse();
        // Stored without a new version: still what was read before.
        jdbc.update("UPDATE assessment_report_profile SET config_json = ? WHERE id = ?",
                "{\"report_options\": {\"question_wise\": \"HIDE\"}}", profile);
        assertThat(rule.questionWiseHidden(learner, test, a, a, null, null)).isFalse();
        jdbc.update("UPDATE assessment_report_profile SET updated_at = updated_at + interval '1 second' WHERE id = ?", profile);
        assertThat(rule.questionWiseHidden(learner, test, a, a, null, null)).isTrue();

        jdbc.update("UPDATE assessment_report_profile SET config_json = 'not json', updated_at = updated_at + interval '1 second'"
                + " WHERE id = ?", profile);
        assertThat(hidden(test, a, a, true)).isTrue();
        List<RuntimeException> unread = new ArrayList<>();
        assertThat(new ReportSettings(profiles, test, a, true, unread::add).options()).isEqualTo(ReportOptions.HELD);
        assertThat(unread).hasSize(1);
        assertThat(profiles.reportOptions(test, a)).isEqualTo(ReportOptions.ALL);
    }

    // ---- the tests whose questions a caller gets ----

    /** A registration of this account for the test, with one attempt in each of the statuses. */
    private String registered(String test, String user, String status, String... attemptStatuses) {
        String registration = id("reg");
        jdbc.update("INSERT INTO assessment_user_registration (id, assessment_id, user_id, participant_name, source_id, institute_id, status)"
                + " VALUES (?, ?, ?, 'Learner', 'batch', ?, ?)", registration, test, user, a, status);
        for (String attemptStatus : attemptStatuses) {
            jdbc.update("INSERT INTO student_attempt (id, registration_id, status, attempt_number, max_time, preview_start_time, start_time)"
                    + " VALUES (?, ?, ?, 1, 60, now(), now())", id("att"), registration, attemptStatus);
        }
        return test;
    }

    /**
     * The tests whose questions are left out, asked for in one request with a section for each test.
     * The read answers with the others, and with no test that was not asked for.
     */
    private Set<String> leftOut(String mode, String user, String... tests) {
        Map<String, Assessment> sections = new TreeMap<>();
        for (String test : tests) {
            sections.put(test, ReportRuleFixtures.assessment(test, "EXAM", null, null));
        }
        List<String> found = new ArrayList<>();
        NamedParameterJdbcTemplate read = new NamedParameterJdbcTemplate(jdbc) {
            @Override
            public <T> List<T> queryForList(String sql, SqlParameterSource given, Class<T> type) {
                List<T> rows = super.queryForList(sql, given, type);
                rows.forEach(row -> found.add(row.toString()));
                return rows;
            }
        };
        try (ReportRuleFixtures.Lines lines = new ReportRuleFixtures.Lines(ResultBeforeEnd.class)) {
            Set<String> leftOut = new QuestionsBeforeStart(new ResultBeforeEnd(mode), read)
                    .leftOut(ReportRuleFixtures.user(user), sections);
            assertThat(lines.of("RESULT_BEFORE_END")).hasSize(found.size() == tests.length ? 0 : 1)
                    .allSatisfy(line -> assertThat(line).endsWith(" reason=no_attempt"));
            assertThat(lines.of("assessment.result-before-end.mode")).isEmpty();
            if ("enforce".equals(mode)) {
                assertThat(Stream.concat(found.stream(), leftOut.stream())).containsExactlyInAnyOrder(tests);
            }
            return leftOut;
        }
    }

    @Test
    void theQuestionsAreThoseOfATestTheCallerHasAnAttemptOfInAnyStatus() {
        String me = "me@" + run;
        String other = "other@" + run;
        Map<String, String> started = new TreeMap<>();
        for (String status : new String[] {"PREVIEW", "LIVE", "ENDED"}) {
            started.put("an attempt " + status, registered(test(a), me, "ACTIVE", status));
        }
        started.put("two attempts", registered(test(a), me, "ACTIVE", "ENDED", "LIVE"));
        started.put("a registration that was removed", registered(test(a), me, "DELETED", "ENDED"));
        started.put("a test of two institutes", registered(test(a, b), me, "ACTIVE", "LIVE"));
        started.put("a test of no institute", registered(test(), me, "ACTIVE", "ENDED"));
        Map<String, String> without = new TreeMap<>(Map.of(
                "registered", registered(test(a), me, "ACTIVE"),
                "not registered", test(a),
                "somebody else's attempt", registered(test(a), other, "ACTIVE", "ENDED"),
                "registered, and somebody else has an attempt", registered(registered(test(a), me, "ACTIVE"), other, "ACTIVE", "LIVE"),
                "a test that is not there", "as-gone-" + run));
        started.forEach((what, test) -> assertThat(leftOut("enforce", me, test)).as(what).isEmpty());
        without.forEach((what, test) -> {
            assertThat(leftOut("enforce", me, test)).as(what).containsExactly(test);
            assertThat(leftOut("log", me, test)).as(what).isEmpty();
        });

        // All of them in one request.
        String[] all = Stream.concat(started.values().stream(), without.values().stream()).toArray(String[]::new);
        assertThat(leftOut("enforce", me, all)).containsExactlyInAnyOrderElementsOf(without.values());
        assertThat(leftOut("log", me, all)).isEmpty();
    }

    @Test
    void theTestsOfTheInstitutesInAStaffTokenAreFoundByTheSameRead() {
        String me = "me@" + run;
        String one = test(a);
        String two = test(a, b);
        String theirs = test(b);
        String none = test();
        String sat = registered(test(c), me, "ACTIVE", "ENDED");
        // Of both institutes, and not asked for.
        test(a, b);
        String[] all = {one, two, theirs, none, sat};
        try {
            signedInWith(QuestionListFixtures.at(b, "ADMIN"));
            assertThat(leftOut("enforce", me, all)).containsExactlyInAnyOrder(one, none);
            signedInWith(QuestionListFixtures.at(a, "TEACHER"), QuestionListFixtures.at(b, "STUDENT"));
            assertThat(leftOut("enforce", me, all)).containsExactlyInAnyOrder(theirs, none);
            signedInWith(QuestionListFixtures.at(a, "ADMIN"), QuestionListFixtures.at(b, "ADMIN"));
            assertThat(leftOut("enforce", me, all)).containsExactly(none);
            signedInWith(QuestionListFixtures.at(a, "STUDENT"));
            assertThat(leftOut("enforce", me, all)).containsExactlyInAnyOrder(one, two, theirs, none);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    private static void signedInWith(UserRole... roles) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", QuestionListFixtures.bearer("me", roles));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    // ---- the class figures ----

    private String mixed;
    private String sectionOne;
    private String sectionTwo;
    private final List<String> questions = new ArrayList<>();
    private final Map<String, String> attemptOf = new TreeMap<>();

    /** A test of both institutes with attempts of every status and release mark, two sections and three questions. */
    private void attemptsOfEveryKind() {
        mixed = test(a, b);
        sectionOne = section(1);
        sectionTwo = section(2);
        questions.addAll(List.of(question(sectionOne), question(sectionOne), question(sectionTwo)));

        learner("released-1", a, "ACTIVE").attempt("released-1", "ENDED", "RELEASED", 8, 100, 50);
        learner("released-2", a, "ACTIVE").attempt("released-2", "ENDED", "RELEASED", 4, 300, 50);
        learner("open-1", a, "ACTIVE").attempt("open-1", "ENDED", null, 6, 200, 50);
        learner("open-2", a, "ACTIVE").attempt("open-2", "ENDED", null, 4, 400, 50);
        learner("held", a, "ACTIVE").attempt("held", "ENDED", "PENDING", 9, 90, 50);
        learner("live", a, "ACTIVE").attempt("live", "LIVE", null, 10, 30, 50);
        learner("live-held", a, "ACTIVE").attempt("live-held", "LIVE", "PENDING", 9.5, 40, 50);
        learner("live-released", a, "ACTIVE").attempt("live-released", "LIVE", "RELEASED", 9.75, 50, 50);
        learner("preview", a, "ACTIVE").attempt("preview", "PREVIEW", null, 0, null, 50);
        // A second attempt under way: the first one counts until the second has ended.
        learner("again", a, "ACTIVE").attempt("again", "ENDED", "RELEASED", 5, 250, 60);
        attempt("again", "LIVE", null, 7, 60, 10);
        learner("gone", a, "DELETED").attempt("gone", "ENDED", "RELEASED", 7.5, 80, 50);
        learner("b-released", b, "ACTIVE").attempt("b-released", "ENDED", "RELEASED", 2, 500, 50);
        learner("b-open", b, "ACTIVE").attempt("b-open", "ENDED", null, 1, 600, 50);
        learner("b-live", b, "ACTIVE").attempt("b-live", "LIVE", null, 9.9, 20, 50);
    }

    private String section(int order) {
        String section = id("sec");
        jdbc.update("INSERT INTO section (id, assessment_id, name, section_order, status, total_marks) VALUES (?, ?, 'Section', ?, 'ACTIVE', 10)",
                section, mixed, order);
        return section;
    }

    private String question(String section) {
        String question = id("q");
        jdbc.update("INSERT INTO assessment_rich_text_data (id, type, content) VALUES (?, 'HTML', 'Question')", "t-" + question);
        jdbc.update("INSERT INTO question (id, text_id, question_response_type, question_type, access_level)"
                + " VALUES (?, ?, 'OPTION', 'MCQS', 'PRIVATE')", question, "t-" + question);
        jdbc.update("INSERT INTO question_assessment_section_mapping (id, question_id, section_id, question_order, marking_json, status)"
                + " VALUES (?, ?, ?, 1, '{\"data\":{\"totalMark\":\"5\"}}', 'ACTIVE')", id("qasm"), question, section);
        return question;
    }

    private LearnerReportRulesDbTest learner(String name, String institute, String status) {
        jdbc.update("INSERT INTO assessment_user_registration (id, assessment_id, user_id, participant_name, source_id, institute_id, status)"
                + " VALUES (?, ?, ?, ?, 'batch', ?, ?)", "reg-" + name + run, mixed, name + "@" + run, "Learner " + name, institute, status);
        return this;
    }

    /** Half of the marks in the first question, a quarter in each of the other two; the first is right from five marks on. */
    private void attempt(String name, String status, String release, double total, Integer seconds, int minutesAgo) {
        String attempt = id("att");
        attemptOf.put(attempt, name + (attemptOf.containsValue(name) ? "-2" : ""));
        jdbc.update("""
                INSERT INTO student_attempt (id, registration_id, status, report_release_status, total_marks, total_time_in_seconds,
                    attempt_number, max_time, preview_start_time, start_time, submit_time, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, 60, now(), now(), now(), now() - make_interval(mins => ?))
                """, attempt, "reg-" + name + run, status, release, total, seconds, minutesAgo);
        for (int i = 0; i < questions.size(); i++) {
            jdbc.update("INSERT INTO question_wise_marks (id, assessment_id, attempt_id, question_id, section_id, marks, status, response_json)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id("qwm"), mixed, attempt, questions.get(i), i < 2 ? sectionOne : sectionTwo,
                    i == 0 ? total / 2 : total / 4, i == 0 ? total >= 5 ? "CORRECT" : "INCORRECT" : "PARTIAL_CORRECT",
                    i == 0 ? "chosen by " + attemptOf.get(attempt) : null);
        }
    }

    private String attemptId(String name) {
        return attemptOf.entrySet().stream().filter(e -> e.getValue().equals(name)).map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    private List<String> board(List<LeaderBoardDto> rows) {
        return rows.stream().map(r -> {
            assertThat(attemptOf.get(r.getAttemptId())).isEqualTo(r.getUserId().replace("@" + run, ""));
            assertThat(r.getStudentName()).isEqualTo("Learner " + attemptOf.get(r.getAttemptId()));
            assertThat(r.getBatchId()).isEqualTo("batch");
            return r.getRank() + ". " + attemptOf.get(r.getAttemptId()) + " " + r.getAchievedMarks() + " in "
                    + r.getCompletionTimeInSeconds() + " s, " + r.getPercentile();
        }).toList();
    }

    @Test
    void theLeaderboardIsBuiltFromEndedAttemptsWithAnOpenResult() {
        attemptsOfEveryKind();
        List<String> active = List.of("ACTIVE");
        assertThat(board(counted.findLeaderBoardForAssessmentAndInstituteId(mixed, a, active, false))).containsExactly(
                "1. released-1 8.0 in 100 s, 100.0", "2. open-1 6.0 in 200 s, 80.0", "3. again 5.0 in 250 s, 60.0",
                "4. released-2 4.0 in 300 s, 40.0", "5. open-2 4.0 in 400 s, 20.0");
        assertThat(board(counted.findLeaderBoardForAssessmentAndInstituteId(mixed, a, active, true))).containsExactly(
                "1. released-1 8.0 in 100 s, 100.0", "2. again 5.0 in 250 s, 66.67", "3. released-2 4.0 in 300 s, 33.33");
        assertThat(board(counted.findLeaderBoardForAssessmentAndInstituteId(mixed, a, List.of("ACTIVE", "DELETED"), true)))
                .hasSize(4).element(1).isEqualTo("2. gone 7.5 in 80 s, 75.0");
        assertThat(board(counted.findLeaderBoardForAssessmentAndInstituteId(mixed, b, active, false))).containsExactly(
                "1. b-released 2.0 in 500 s, 100.0", "2. b-open 1.0 in 600 s, 50.0");
        assertThat(board(counted.findLeaderBoardForAssessmentAndInstituteId(mixed, b, active, true))).containsExactly(
                "1. b-released 2.0 in 500 s, 100.0");
        assertThat(counted.findLeaderBoardForAssessmentAndInstituteId(mixed, c, active, false)).isEmpty();
        // The attempts that do not count are there: every started one is on the leaderboard of the other query.
        assertThat(attempts.findLeaderBoardForAssessmentAndInstituteId(mixed, a, active).stream()
                .map(r -> r.getUserId().replace("@" + run, "") + " " + r.getAchievedMarks()).toList()).containsExactly(
                "live 10.0", "live-released 9.75", "live-held 9.5", "held 9.0", "released-1 8.0", "again 7.0", "open-1 6.0",
                "released-2 4.0", "open-2 4.0");
    }

    @Test
    void theOverviewTheMarksAndTheSectionsAreBuiltFromEndedAttemptsWithAnOpenResult() {
        attemptsOfEveryKind();
        AssessmentOverviewDto overview = counted.findAssessmentOverviewDetails(mixed, a, false);
        assertThat(overview.getTotalParticipants()).isEqualTo(6);
        assertThat(overview.getTotalAttempted()).isEqualTo(6);
        assertThat(overview.getTotalOngoing()).isZero();
        assertThat(overview.getAverageMarks()).isEqualTo((8 + 4 + 6 + 4 + 5 + 7.5) / 6);
        assertThat(overview.getAverageDuration()).isCloseTo(1330 / 6.0, org.assertj.core.data.Offset.offset(0.001));
        assertThat(overview.getSubjectId()).isEqualTo("subject-of-" + a);
        assertThat(overview.getDurationInMin()).isEqualTo(60);
        overview = counted.findAssessmentOverviewDetails(mixed, a, true);
        assertThat(overview.getTotalParticipants()).isEqualTo(4);
        assertThat(overview.getAverageMarks()).isEqualTo(6.125);
        assertThat(overview.getAverageDuration()).isEqualTo(182.5);
        // A test nobody has finished still has its overview.
        assertThat(counted.findAssessmentOverviewDetails(test(a), a, true).getTotalParticipants()).isZero();

        assertThat(marksAndRanks(counted.findMarkRankForAssessment(mixed, a, false))).containsExactly(
                "1. 8.0 x1, 100.0", "2. 7.5 x1, 83.33", "3. 6.0 x1, 66.67", "4. 5.0 x1, 50.0", "5. 4.0 x2, 33.33");
        assertThat(marksAndRanks(counted.findMarkRankForAssessment(mixed, a, true))).containsExactly(
                "1. 8.0 x1, 100.0", "2. 7.5 x1, 75.0", "3. 5.0 x1, 50.0", "4. 4.0 x1, 25.0");

        List<String> sections = List.of(sectionOne, sectionTwo);
        // Three quarters of an attempt's marks are in the first section: average, highest, right answers, answers.
        assertThat(rows(counted.findSectionWiseAggregation(mixed, a, sections, false))).containsExactly(
                List.of(sectionOne, 34.5 / 6 * 0.75, 6.0, 4.0, 12.0), List.of(sectionTwo, 34.5 / 6 / 4, 2.0, 0.0, 6.0));
        assertThat(rows(counted.findSectionWiseAggregation(mixed, a, sections, true))).containsExactly(
                List.of(sectionOne, 24.5 / 4 * 0.75, 6.0, 3.0, 8.0), List.of(sectionTwo, 24.5 / 4 / 4, 2.0, 0.0, 4.0));
        assertThat(rows(counted.findSectionWiseAggregation(mixed, a, List.of(sectionTwo), true))).hasSize(1);

        assertThat(counted.findSectionAnswerMarks(mixed, a, sections, false).stream().map(r -> attemptOf.get((String) r[0])))
                .hasSize(18).containsOnly("released-1", "released-2", "open-1", "open-2", "again", "gone");
        assertThat(rows(counted.findSectionAnswerMarks(mixed, a, List.of(sectionTwo), true))).containsExactlyInAnyOrder(
                List.of(attemptId("released-1"), sectionTwo, questions.get(2), 2.0, 8.0),
                List.of(attemptId("released-2"), sectionTwo, questions.get(2), 1.0, 4.0),
                List.of(attemptId("again"), sectionTwo, questions.get(2), 1.25, 5.0),
                List.of(attemptId("gone"), sectionTwo, questions.get(2), 1.875, 7.5));
    }

    private static List<String> marksAndRanks(List<MarksRankDto> rows) {
        return rows.stream().map(r -> r.getRank() + ". " + r.getMarks() + " x" + r.getNoOfParticipants() + ", " + r.getPercentile()).toList();
    }

    /** Rows with every number as a double, in the order of their first column. */
    private static List<List<Object>> rows(List<Object[]> rows) {
        return rows.stream().map(row -> Arrays.stream(row).map(v -> v instanceof Number n ? (Object) n.doubleValue() : v).toList())
                .sorted(Comparator.comparing(row -> row.get(0) + "|" + row.get(1))).toList();
    }

    @Test
    void theOptionAnswersAreThoseOfEndedAttemptsWithAnOpenResultInEveryInstitute() {
        attemptsOfEveryKind();
        assertThat(choices(counted.findOptionResponsesByAssessmentId(mixed, false))).containsExactlyInAnyOrder(
                "released-1", "released-2", "open-1", "open-2", "again", "gone", "b-released", "b-open");
        assertThat(choices(counted.findOptionResponsesByAssessmentId(mixed, true))).containsExactlyInAnyOrder(
                "released-1", "released-2", "again", "gone", "b-released");
        assertThat(choices(marks.findOptionResponsesByAssessmentId(mixed))).hasSize(15)
                .contains("held", "live", "live-held", "live-released", "preview", "again-2", "b-live");
    }

    private List<String> choices(List<Object[]> rows) {
        return rows.stream().map(row -> {
            assertThat(row[0]).isEqualTo(questions.get(0));
            return ((String) row[1]).replace("chosen by ", "");
        }).toList();
    }

    @Test
    void anAttemptIsRankedAmongThoseThatCountAndAlwaysFindsItself() {
        attemptsOfEveryKind();
        // Ranked among the learners of both institutes; fourteen are registered.
        for (boolean releasedOnly : new boolean[] {false, true}) {
            ParticipantsQuestionOverallDetailDto open = one("open-1", releasedOnly);
            assertThat(open.getRank()).isEqualTo(2);
            assertThat(open.getPercentile()).isEqualTo(92.86);
            assertThat(open.getAchievedMarks()).isEqualTo(6.0);
            assertThat(open.getCompletionTimeInSeconds()).isEqualTo(200);
            assertThat(open.getUserId()).isEqualTo("open-1@" + run);
            assertThat(open.getSubjectId()).isEqualTo("subject-of-" + a);
            assertThat(open.getCorrectAttempt()).isEqualTo(1);
            assertThat(open.getPartialCorrectAttempt()).isEqualTo(2);
            assertThat(open.getWrongAttempt()).isZero();
            assertThat(open.getTotalCorrectMarks()).isEqualTo(3.0);
            assertThat(open.getTotalPartialMarks()).isEqualTo(3.0);
            // Attempts that do not count for the others find themselves, ranked above eight marks.
            for (String own : new String[] {"held", "live", "live-held", "live-released"}) {
                assertThat(one(own, releasedOnly).getRank()).as(own).isEqualTo(1);
            }
            // The first attempt counts while the second is under way; each is found when it is asked for.
            assertThat(one("again", releasedOnly).getAchievedMarks()).isEqualTo(5.0);
            assertThat(one("again-2", releasedOnly).getAchievedMarks()).isEqualTo(7.0);
        }
        assertThat(one("released-2", false).getRank()).isEqualTo(4);
        assertThat(one("released-2", true).getRank()).isEqualTo(3);
        // The registration was deleted.
        assertThat(one("gone", false)).isNull();
    }

    private ParticipantsQuestionOverallDetailDto one(String name, boolean releasedOnly) {
        return counted.findParticipantsQuestionOverallDetails(mixed, a, attemptId(name), releasedOnly);
    }

    /**
     * Every column of the seven statements: what they answer is what the statements for every started
     * attempt answer once the attempts that do not count are gone.
     */
    @Test
    void theFiguresAreThoseOfEveryStartedAttemptOnceTheOthersAreGone() {
        attemptsOfEveryKind();
        for (boolean releasedOnly : new boolean[] {false, true}) {
            Map<String, List<?>> figures = countedFigures(releasedOnly);
            Map<String, List<?>> every = everyStarted();
            assertThat(every.keySet()).isEqualTo(figures.keySet()).hasSize(14);
            figures.forEach((what, rows) -> {
                assertThat(rows).as(what).isNotEmpty();
                assertThat(every.get(what)).as(what + ", every started attempt").isNotEqualTo(rows);
            });
            String others = "SELECT id FROM student_attempt WHERE registration_id LIKE '%" + run + "' AND (status <> 'ENDED'"
                    + " OR report_release_status = 'PENDING'" + (releasedOnly ? " OR report_release_status IS NULL)" : ")");
            assertThat(jdbc.update("DELETE FROM question_wise_marks WHERE attempt_id IN (" + others + ")")).isPositive();
            assertThat(jdbc.update("DELETE FROM student_attempt WHERE id IN (" + others + ")")).isPositive();
            Map<String, List<?>> left = everyStarted();
            figures.forEach((what, rows) -> assertThat(left.get(what)).as(what + ", released only: " + releasedOnly).isEqualTo(rows));
        }
    }

    private Map<String, List<?>> countedFigures(boolean releasedOnly) {
        Map<String, List<?>> figures = new TreeMap<>();
        List<String> sections = List.of(sectionOne, sectionTwo);
        for (String institute : new String[] {a, b}) {
            figures.put("leaderboard " + institute, values(LeaderBoardDto.class,
                    counted.findLeaderBoardForAssessmentAndInstituteId(mixed, institute, List.of("ACTIVE"), releasedOnly)));
            figures.put("overview " + institute, values(AssessmentOverviewDto.class,
                    List.of(counted.findAssessmentOverviewDetails(mixed, institute, releasedOnly))));
            figures.put("marks " + institute, values(MarksRankDto.class,
                    counted.findMarkRankForAssessment(mixed, institute, releasedOnly)));
            figures.put("one attempt " + institute, values(ParticipantsQuestionOverallDetailDto.class,
                    List.of(counted.findParticipantsQuestionOverallDetails(mixed, institute, attemptId("released-2"), releasedOnly))));
            figures.put("sections " + institute, rows(counted.findSectionWiseAggregation(mixed, institute, sections, releasedOnly)));
            figures.put("section answers " + institute, sorted(counted.findSectionAnswerMarks(mixed, institute, sections, releasedOnly)));
            figures.put("option answers " + institute, sorted(counted.findOptionResponsesByAssessmentId(mixed, releasedOnly)));
        }
        return figures;
    }

    private Map<String, List<?>> everyStarted() {
        Map<String, List<?>> figures = new TreeMap<>();
        List<String> sections = List.of(sectionOne, sectionTwo);
        for (String institute : new String[] {a, b}) {
            figures.put("leaderboard " + institute, values(LeaderBoardDto.class,
                    attempts.findLeaderBoardForAssessmentAndInstituteId(mixed, institute, List.of("ACTIVE"))));
            figures.put("overview " + institute, values(AssessmentOverviewDto.class,
                    List.of(attempts.findAssessmentOverviewDetails(mixed, institute))));
            figures.put("marks " + institute, values(MarksRankDto.class, attempts.findMarkRankForAssessment(mixed, institute)));
            figures.put("one attempt " + institute, values(ParticipantsQuestionOverallDetailDto.class,
                    List.of(attempts.findParticipantsQuestionOverallDetails(mixed, institute, attemptId("released-2")))));
            figures.put("sections " + institute, rows(marks.findSectionWiseAggregation(mixed, institute, sections)));
            figures.put("section answers " + institute, sorted(marks.findSectionAnswerMarks(mixed, institute, sections)));
            figures.put("option answers " + institute, sorted(marks.findOptionResponsesByAssessmentId(mixed)));
        }
        return figures;
    }

    private static List<String> sorted(List<Object[]> rows) {
        return rows.stream().map(Arrays::toString).sorted().toList();
    }

    /** Every property of each row, by its getter. */
    private static <T> List<Map<String, Object>> values(Class<T> type, List<T> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> values = new TreeMap<>();
            for (Method getter : type.getMethods()) {
                try {
                    values.put(getter.getName(), getter.invoke(row));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
            return values;
        }).toList();
    }
}
