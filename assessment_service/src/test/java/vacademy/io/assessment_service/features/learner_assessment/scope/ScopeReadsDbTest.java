package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import vacademy.io.assessment_service.features.learner_assessment.scope.ScopeReads.RequestFacts;
import vacademy.io.assessment_service.features.learner_assessment.scope.ScopeReads.ReviewFacts;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the three statements of {@link ScopeReads} say about rows, on a real Postgres: the tables of
 * the service's own scripts in a schema of this test, which is dropped at the end. The rows are
 * written once and only read after that. Skipped unless ASSESSMENT_TEST_DB_URL names a local one.
 */
@EnabledIfEnvironmentVariable(named = "ASSESSMENT_TEST_DB_URL", matches = "jdbc:postgresql://(localhost|127\\.0\\.0\\.1)[:/].*")
class ScopeReadsDbTest {

    private static final String A = "inst-a";
    private static final String B = "inst-b";
    private static final String C = "inst-c";

    /** Registered for the test of A in A, and for the tests of B and of C in B; one attempt of the first two. */
    private static final String LEARNER = "u-1";
    /** Registered for the test of A, in the learner's batch; one attempt of it. */
    private static final String CLASSMATE = "u-2";
    /** Registered for four tests; none of these registrations carries an institute. */
    private static final String WITHOUT_INSTITUTE = "u-3";
    private static final String NOT_REGISTERED = "u-4";
    private static final String BATCH = "ps-1";

    private static SingleConnectionDataSource ds;
    private static JdbcTemplate jdbc;
    private static ScopeReads reads;
    private static String schema;

    @BeforeAll
    static void createTablesAndRows() throws Exception {
        ds = new SingleConnectionDataSource(System.getenv("ASSESSMENT_TEST_DB_URL"),
                System.getenv().getOrDefault("ASSESSMENT_TEST_DB_USER", ""),
                System.getenv().getOrDefault("ASSESSMENT_TEST_DB_PASSWORD", ""), true);
        jdbc = new JdbcTemplate(ds);
        reads = new ScopeReads(new NamedParameterJdbcTemplate(ds));
        schema = "scope_reads_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("SET search_path TO " + schema);
        String first = new ClassPathResource("db/migration/V1__Initial_schema.sql").getContentAsString(StandardCharsets.UTF_8);
        for (String table : List.of("assessment", "assessment_institute_mapping", "assessment_user_registration",
                "assessment_set_mapping", "student_attempt")) {
            jdbc.execute(createTable(first, table));
        }
        try (Connection connection = ds.getConnection()) {
            for (String script : List.of("V40__assessment_reattempt_request", "V78__assessment_request_problem_report",
                    "V79__assessment_request_granted_minutes")) {
                ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/" + script + ".sql"));
            }
        }

        test("test-a", A);
        test("test-b", B);
        test("test-c", C);
        test("test-ab", A, B);
        test("test-aa", A, A);
        test("test-of-none");

        registration("reg-a-1", "test-a", LEARNER, A);
        registration("reg-b-1", "test-b", LEARNER, B);
        registration("reg-c-1", "test-c", LEARNER, B);
        registration("reg-a-2", "test-a", CLASSMATE, A);
        for (String test : List.of("test-a", "test-ab", "test-aa", "test-of-none")) {
            registration("reg-of-" + test, test, WITHOUT_INSTITUTE, null);
        }
        attempt("att-a-1", "reg-a-1");
        attempt("att-b-1", "reg-b-1");
        attempt("att-a-2", "reg-a-2");

        request("req-a-1", "test-a", CLASSMATE, A);
        request("req-a-2", "test-a", LEARNER, B);
        request("req-a-3", "test-a", WITHOUT_INSTITUTE, B);
        request("req-a-4", "test-a", NOT_REGISTERED, A);
        request("req-c-1", "test-c", LEARNER, B);
        request("req-c-2", "test-c", CLASSMATE, B);
    }

    @AfterAll
    static void dropTheSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        ds.destroy();
    }

    /** The statement of the script that creates the table, in this test's schema instead of the one it names. */
    private static String createTable(String script, String table) {
        Matcher statement = Pattern.compile("(?s)CREATE TABLE public\\." + table + " \\(.*?\\n\\);").matcher(script);
        assertThat(statement.find()).as(table).isTrue();
        return statement.group().replace("public.", "");
    }

    /** A test, mapped once to each institute given. */
    private static void test(String id, String... institutes) {
        jdbc.update("INSERT INTO assessment (id, name, play_mode, evaluation_type, can_switch_section, assessment_visibility)"
                + " VALUES (?, 'Test', 'EXAM', 'AUTO', false, 'PRIVATE')", id);
        for (int i = 0; i < institutes.length; i++) {
            jdbc.update("INSERT INTO assessment_institute_mapping (id, assessment_id, institute_id) VALUES (?, ?, ?)",
                    "map-" + i + "-of-" + id, id, institutes[i]);
        }
    }

    /** A registration made through a batch: its source id is the batch's. */
    private static void registration(String id, String test, String user, String institute) {
        jdbc.update("INSERT INTO assessment_user_registration (id, assessment_id, user_id, status, source, source_id, institute_id)"
                + " VALUES (?, ?, ?, 'ACTIVE', 'BATCH_PREVIEW_REGISTRATION', ?, ?)", id, test, user, BATCH, institute);
    }

    private static void attempt(String id, String registration) {
        jdbc.update("INSERT INTO student_attempt (id, registration_id, attempt_number, start_time, preview_start_time, max_time, status)"
                + " VALUES (?, ?, 1, now(), now(), 60, 'LIVE')", id, registration);
    }

    private static void request(String id, String test, String user, String institute) {
        jdbc.update("INSERT INTO assessment_reattempt_request (id, assessment_id, institute_id, user_id, request_type)"
                + " VALUES (?, ?, ?, ?, 'TIME_INCREASE')", id, test, institute, user);
    }

    @Test
    void whetherATestIsOfAnInstitute() {
        Object[][] expected = {
                // test            institute   of it
                {"test-a",        A,          true},
                {"test-a",        B,          false},
                {"test-b",        A,          false},
                {"test-ab",       A,          true},
                {"test-ab",       B,          true},
                {"test-aa",       A,          true},
                {"test-of-none",  A,          false},
                {"made-up",       A,          false},
                {"test-a",        null,       false},
        };
        for (Object[] row : expected) {
            assertThat(reads.testIsOfInstitute((String) row[0], (String) row[1])).as("%s of %s", row[0], row[1]).isEqualTo(row[2]);
        }
    }

    // ------------------------------------------------------------------ what a request names

    @Test
    void theRegistrationIsTheCallersForTheTestNamed() {
        assertThat(reads.requestFacts(LEARNER, "test-a", null)).isEqualTo(new RequestFacts(true, true, A, null, null, null));
        assertThat(reads.requestFacts(LEARNER, "test-c", null)).isEqualTo(new RequestFacts(true, true, B, null, null, null));
        // Registered for other tests only, and for none.
        assertThat(reads.requestFacts(CLASSMATE, "test-b", null)).isEqualTo(new RequestFacts(true, false, null, null, null, null));
        assertThat(reads.requestFacts(NOT_REGISTERED, "test-a", null)).isEqualTo(new RequestFacts(true, false, null, null, null, null));
    }

    /** A registration also carries the id of what it was made through; its user_id alone tells who is registered. */
    @Test
    void theSourceIdOfARegistrationDoesNotTellWhoIsRegistered() {
        assertThat(reads.requestFacts(BATCH, "test-b", null)).isEqualTo(new RequestFacts(true, false, null, null, null, null));
    }

    @Test
    void aTestThatDoesNotExist() {
        assertThat(reads.requestFacts(LEARNER, "made-up", null)).isEqualTo(new RequestFacts(false, false, null, null, null, null));
        assertThat(reads.requestFacts(LEARNER, "made-up", "att-a-1")).isEqualTo(new RequestFacts(false, false, null, null, LEARNER, "test-a"));
    }

    /** The owner and the test of an attempt are those of the registration it was started on, whoever asks. */
    @Test
    void whoseAnAttemptIs() {
        String[][] expected = {
                // caller          attempt      its user    its test
                {LEARNER,         "att-a-1",   LEARNER,    "test-a"},
                {LEARNER,         "att-b-1",   LEARNER,    "test-b"},
                {LEARNER,         "att-a-2",   CLASSMATE,  "test-a"},
                {CLASSMATE,       "att-b-1",   LEARNER,    "test-b"},
                {NOT_REGISTERED,  "att-a-1",   LEARNER,    "test-a"},
                {LEARNER,         "made-up",   null,       null},
                {LEARNER,         null,        null,       null},
        };
        for (String[] row : expected) {
            RequestFacts facts = reads.requestFacts(row[0], "test-a", row[1]);
            String what = row[1] + " named by " + row[0];
            assertThat(facts.attemptUser()).as(what).isEqualTo(row[2]);
            assertThat(facts.attemptAssessment()).as(what).isEqualTo(row[3]);
            assertThat(facts.registered()).as(what).isEqualTo(!NOT_REGISTERED.equals(row[0]));
        }
    }

    /** The test's institute is given only for a registration that carries none, and only when it is one. */
    @Test
    void theInstituteOfATestForARegistrationWithoutOne() {
        String[][] expected = {
                // test             its only institute
                {"test-a",         A},
                {"test-aa",        A},
                {"test-ab",        null},
                {"test-of-none",   null},
        };
        for (String[] row : expected) {
            assertThat(reads.requestFacts(WITHOUT_INSTITUTE, row[0], null)).as(row[0])
                    .isEqualTo(new RequestFacts(true, true, null, row[1], null, null));
        }
        assertThat(reads.requestFacts(LEARNER, "test-a", null).onlyInstituteOfTest()).isNull();
        assertThat(reads.requestFacts(NOT_REGISTERED, "test-a", null).onlyInstituteOfTest()).isNull();
    }

    // ------------------------------------------------------------------ the review

    @Test
    void whoseARequestUnderReviewIs() {
        Object[][] expected = {
                // request     filed under   test of it   requester registered in it
                {"req-a-1",   A,            true,        true},
                // Registered in B, but for other tests; for this one in A.
                {"req-a-2",   B,            false,       false},
                // The registration carries no institute.
                {"req-a-3",   B,            false,       false},
                {"req-a-4",   A,            true,        false},
                {"req-c-1",   B,            false,       true},
                // Somebody else is registered in B for this test.
                {"req-c-2",   B,            false,       false},
        };
        for (Object[] row : expected) {
            assertThat(reads.reviewFacts((String) row[0], (String) row[1])).as("%s", row[0])
                    .isEqualTo(new ReviewFacts((Boolean) row[2], (Boolean) row[3]));
        }
    }

    @Test
    void aRequestFiledUnderAnotherInstituteAndOneThatDoesNotExistHaveNoAnswer() {
        assertThat(reads.reviewFacts("req-a-1", B)).isNull();
        assertThat(reads.reviewFacts("req-a-2", A)).isNull();
        assertThat(reads.reviewFacts("made-up", A)).isNull();
    }
}
