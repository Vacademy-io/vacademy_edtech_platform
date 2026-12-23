package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The statements of {@link InstituteRecord} against an in-memory database. */
class InstituteRecordDbTest {

    private static final String URL = "jdbc:h2:mem:institute_records;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

    private JdbcTemplate db;
    private RecordInstituteResolver records;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        db.execute("DROP ALL OBJECTS");
        db.execute("CREATE TABLE package (id VARCHAR(255))");
        db.execute("CREATE TABLE package_institute (package_id VARCHAR(255), institute_id VARCHAR(255), created_at TIMESTAMP)");
        db.execute("CREATE TABLE package_session (id VARCHAR(255), package_id VARCHAR(255))");
        db.execute("CREATE TABLE live_session (id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE complex_payment_option (id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE enroll_invite (id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE package_session_learner_invitation_to_payment_option "
                + "(enroll_invite_id VARCHAR(255), payment_option_id VARCHAR(255), created_at TIMESTAMP)");
        db.execute("CREATE TABLE payment_option (id VARCHAR(255), source VARCHAR(255), source_id VARCHAR(255), "
                + "complex_payment_option_id VARCHAR(255))");
        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(URL);
        database.setUsername("sa");
        database.setPassword("");
        records = new RecordInstituteResolver(database, 2, 5000);
        course("course-a", "a", "2026-01-01 10:00:00");
        course("course-b", "b", "2026-01-01 10:00:00");
    }

    @AfterEach
    void tearDown() {
        records.close();
        db.execute("SHUTDOWN");
    }

    private void course(String id, String institute, String linkedAt) {
        db.update("INSERT INTO package VALUES (?)", id);
        link(id, institute, linkedAt);
        db.update("INSERT INTO package_session VALUES (?, ?)", "batch-of-" + id, id);
    }

    private void link(String course, String institute, String at) {
        db.update("INSERT INTO package_institute VALUES (?, ?, CAST(? AS TIMESTAMP))", course, institute, at);
    }

    private void option(String id, String source, String sourceId, String plan) {
        db.update("INSERT INTO payment_option VALUES (?, ?, ?, ?)", id, source, sourceId, plan);
    }

    private void offered(String option, String invite, String institute, String at) {
        db.update("INSERT INTO enroll_invite VALUES (?, ?)", invite, institute);
        db.update("INSERT INTO package_session_learner_invitation_to_payment_option VALUES (?, ?, CAST(? AS TIMESTAMP))",
                invite, option, at);
    }

    @Test
    void aCourseBelongsToTheInstituteItWasLinkedToFirst() {
        link("course-a", "b", "2026-02-01 10:00:00");
        course("course-ab", "a", "2026-01-01 10:00:00");
        link("course-ab", "b", "2026-01-01 10:00:00");
        db.update("INSERT INTO package VALUES ('course-of-nobody')");

        List<String> all = List.of("course-a", "course-b", "course-ab", "course-of-nobody", "no-such-course");
        assertEquals(Map.of("course-a", Set.of("a"), "course-b", Set.of("b"), "course-ab", Set.of("a", "b"),
                "course-of-nobody", Set.of()), records.institutesOf(InstituteRecord.COURSE_OWNER, all));
        assertEquals(Map.of("course-a", Set.of("a", "b"), "course-b", Set.of("b"), "course-ab", Set.of("a", "b"),
                "course-of-nobody", Set.of()), records.institutesOf(InstituteRecord.COURSE, all));
    }

    @Test
    void aCourseLinkWithoutATimeDoesNotSettleWhoWasFirst() {
        link("course-a", "b", null);
        assertEquals(Map.of("course-a", Set.of()), records.institutesOf(InstituteRecord.COURSE_OWNER, List.of("course-a")));
    }

    @Test
    void aPaymentOptionBelongsToWhatItIsFor() {
        db.update("INSERT INTO live_session VALUES ('class-b', 'b')");
        db.update("INSERT INTO complex_payment_option VALUES ('plan-b', 'b')");
        option("of-institute", "INSTITUTE", "a", null);
        option("of-institute-small-letters", "institute", "a", "plan-b");
        option("of-batch", "PACKAGE_SESSION", "batch-of-course-b", null);
        link("course-b", "a", "2026-03-01 10:00:00");
        option("of-class", "LIVE_SESSION", "class-b", null);
        option("of-plan", "INSTITUTE", "", "plan-b");
        option("of-invite", "INSTITUTE", null, null);
        offered("of-invite", "invite-later", "a", "2026-02-01 10:00:00");
        offered("of-invite", "invite-first", "b", "2026-01-01 10:00:00");
        option("of-nobody", null, null, null);

        assertEquals(Map.of("of-institute", Set.of("a"), "of-institute-small-letters", Set.of("a"),
                        "of-batch", Set.of("b"), "of-class", Set.of("b"), "of-plan", Set.of("b"),
                        "of-invite", Set.of("b"), "of-nobody", Set.of()),
                records.institutesOf(InstituteRecord.PAYMENT_OPTION, List.of("of-institute", "of-institute-small-letters",
                        "of-batch", "of-class", "of-plan", "of-invite", "of-nobody", "no-such-option")));
    }

    @Test
    void noIdsAskNothing() {
        db.execute("DROP ALL OBJECTS");
        assertEquals(Map.of(), records.institutesOf(InstituteRecord.COURSE, java.util.Arrays.asList(null, " ", "")));
        assertEquals(Map.of(), records.institutesOf(InstituteRecord.COURSE, null));
    }
}
