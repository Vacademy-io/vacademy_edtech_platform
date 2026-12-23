package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.INSTITUTE;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.MODES;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.OTHER_INSTITUTE;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.refusedLine;

/**
 * Which rows place a person in an institute: the statements of
 * {@link RecordInstituteResolver#ofLearnerOrLead} and {@link RecordInstituteResolver#ofPerson} run
 * against an in-memory database, and the person rule of {@link CredentialSendGuard} on top of the
 * first.
 */
class PersonInstitutesDbTest {

    private static final String URL = "jdbc:h2:mem:person_institutes;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    private static final String PERSON = "person-1";

    private JdbcTemplate db;
    private RecordInstituteResolver records;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        db.execute("DROP ALL OBJECTS");
        db.execute("CREATE TABLE student_session_institute_group_mapping "
                + "(user_id VARCHAR(255), institute_id VARCHAR(255), status VARCHAR(255))");
        db.execute("CREATE TABLE audience (id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE audience_response "
                + "(audience_id VARCHAR(255), user_id VARCHAR(255), student_user_id VARCHAR(255))");
        db.execute("CREATE TABLE user_lead_profile (user_id VARCHAR(255), institute_id VARCHAR(255))");
        db.update("INSERT INTO audience VALUES ('form-1', ?), ('form-2', ?)", INSTITUTE, OTHER_INSTITUTE);

        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(URL);
        database.setUsername("sa");
        database.setPassword("");
        records = new RecordInstituteResolver(database, 2, 5000);
        // Rows of somebody else in every table: never the person's.
        enrolled("person-9", "inst-9", "ACTIVE");
        db.update("INSERT INTO audience VALUES ('form-9', 'inst-9')");
        db.update("INSERT INTO audience_response VALUES ('form-9', 'person-9', 'person-8')");
        db.update("INSERT INTO user_lead_profile VALUES ('person-9', 'inst-9')");
    }

    @AfterEach
    void tearDown() {
        records.close();
        db.execute("SHUTDOWN");
    }

    private void enrolled(String userId, String instituteId, String status) {
        db.update("INSERT INTO student_session_institute_group_mapping VALUES (?, ?, ?)", userId, instituteId, status);
    }

    /** A form response the person gave, or one another person gave about them. */
    private void response(String formId, String userId, String studentUserId) {
        db.update("INSERT INTO audience_response VALUES (?, ?, ?)", formId, userId, studentUserId);
    }

    @Test
    @DisplayName("an enrolment row places the person in its institute, whatever its status")
    void anEnrolmentRow() {
        for (String status : List.of("ACTIVE", "INVITED", "INACTIVE", "DELETED")) {
            db.update("DELETE FROM student_session_institute_group_mapping WHERE user_id = ?", PERSON);
            assertEquals(List.of(), records.ofLearnerOrLead(PERSON), status);
            enrolled(PERSON, INSTITUTE, status);
            assertEquals(List.of(INSTITUTE), records.ofLearnerOrLead(PERSON), status);
            assertEquals(List.of(INSTITUTE), records.ofPerson(PERSON), status);
        }
    }

    @Test
    @DisplayName("a form response places the person who gave it, and the student it is about, in the form's institute")
    void aFormResponse() {
        response("form-1", "parent-1", "child-1");
        for (String person : List.of("parent-1", "child-1")) {
            assertEquals(List.of(INSTITUTE), records.ofLearnerOrLead(person), person);
            assertEquals(List.of(INSTITUTE), records.ofPerson(person), person);
        }
    }

    @Test
    @DisplayName("a lead profile counts for ofPerson when the person has no other row, and never for ofLearnerOrLead")
    void aLeadProfile() {
        db.update("INSERT INTO user_lead_profile VALUES (?, ?)", PERSON, INSTITUTE);
        assertEquals(List.of(INSTITUTE), records.ofPerson(PERSON));
        assertEquals(List.of(), records.ofLearnerOrLead(PERSON));

        // A form response to another institute: the lead profile places them nowhere else.
        response("form-2", PERSON, null);
        assertEquals(List.of(OTHER_INSTITUTE), records.ofPerson(PERSON));
        assertEquals(List.of(OTHER_INSTITUTE), records.ofLearnerOrLead(PERSON));

        // The same next to an enrolment row, also one that has ended.
        db.update("DELETE FROM audience_response WHERE user_id = ?", PERSON);
        enrolled(PERSON, OTHER_INSTITUTE, "INACTIVE");
        assertEquals(List.of(OTHER_INSTITUTE), records.ofPerson(PERSON));
    }

    @Test
    @DisplayName("several rows give each institute once; no id gives none")
    void everyInstituteOnce() {
        enrolled(PERSON, INSTITUTE, "ACTIVE");
        enrolled(PERSON, INSTITUTE, "INACTIVE");
        response("form-1", PERSON, null);
        response("form-2", PERSON, null);
        List<String> institutes = records.ofLearnerOrLead(PERSON);
        assertEquals(2, institutes.size());
        assertEquals(Set.of(INSTITUTE, OTHER_INSTITUTE), Set.copyOf(institutes));

        for (String none : new String[]{null, "", " ", "nobody-1"}) {
            assertEquals(List.of(), records.ofPerson(none));
            assertEquals(List.of(), records.ofLearnerOrLead(none));
        }
    }

    @Test
    @DisplayName("the person rule of a credential send: a lead profile is not enough, a form response is")
    void thePersonRuleOfACredentialSend() {
        String route = CredentialSendGuard.LEARNER_CREDENTIALS_SEND;
        try (CredentialSendFixture fx = new CredentialSendFixture()) {
            CustomUserDetails staff = fx.member("staff-1", "TEACHER");
            fx.role(PERSON, OTHER_INSTITUTE, "STUDENT");
            db.update("INSERT INTO user_lead_profile VALUES (?, ?)", PERSON, INSTITUTE);

            fx.guard("log", records, fx.authService).requirePersonOfInstitute(route, staff, INSTITUTE, PERSON);
            assertEquals(List.of(refusedLine(route, "staff-1", PERSON, "not_member", "log")), fx.written());
            CredentialSendGuard enforce = fx.guard("enforce", records, fx.authService);
            assertThrows(ForbiddenException.class,
                    () -> enforce.requirePersonOfInstitute(route, staff, INSTITUTE, PERSON));

            response("form-1", PERSON, null);
            fx.clearLines();
            for (String mode : MODES) {
                CredentialSendGuard guard = fx.guard(mode, records, fx.authService);
                assertDoesNotThrow(() -> guard.requirePersonOfInstitute(route, staff, INSTITUTE, PERSON), mode);
            }
            assertEquals(List.of(), fx.written());
        }
    }
}
