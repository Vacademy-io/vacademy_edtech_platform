package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The lookups of {@link RecordInstituteResolver} for leads and what hangs on them, against an in-memory database. */
class LeadRecordInstituteDbTest {

    private static final String URL = "jdbc:h2:mem:lead_records;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

    private static final String APPLICANT_B = "11111111-1111-4111-8111-111111111111";
    private static final String APPLICANT_WITHOUT_STAGE = "22222222-2222-4222-8222-222222222222";
    private static final String APPLICANT_ODD_STAGE = "33333333-3333-4333-8333-333333333333";
    private static final String STAGE_B = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";

    private JdbcTemplate db;
    private RecordInstituteResolver records;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        db.execute("DROP ALL OBJECTS");
        db.execute("CREATE TABLE audience (id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE audience_response (id VARCHAR(255), audience_id VARCHAR(255), applicant_id VARCHAR(255))");
        db.execute("CREATE TABLE applicant (id UUID, application_stage_id VARCHAR(255))");
        db.execute("CREATE TABLE application_stage (id UUID, institute_id VARCHAR(255))");
        db.execute("CREATE TABLE lead_followup (id VARCHAR(255), audience_response_id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE lead_status (id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE lead_tier (id VARCHAR(255), institute_id VARCHAR(255))");
        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(URL);
        database.setUsername("sa");
        database.setPassword("");
        records = new RecordInstituteResolver(database, 2, 5000);

        row("audience", "list-a", "a");
        row("audience", "list-without", null);
        row("audience", "list-blank", " ");
        db.update("INSERT INTO application_stage VALUES (CAST(? AS UUID), ?)", STAGE_B, "b");
        applicant(APPLICANT_B, STAGE_B);
        applicant(APPLICANT_WITHOUT_STAGE, null);
        applicant(APPLICANT_ODD_STAGE, "not-a-uuid");
        lead("of-list", "list-a", null);
        // The list says it, whatever application the lead also names.
        lead("of-list-and-application", "list-a", APPLICANT_B);
        lead("of-application", null, APPLICANT_B);
        lead("of-list-without", "list-without", null);
        lead("of-list-blank", "list-blank", null);
        lead("of-lost-list", "list-that-is-gone", APPLICANT_B);
        lead("of-application-without-stage", null, APPLICANT_WITHOUT_STAGE);
        lead("of-application-odd-stage", null, APPLICANT_ODD_STAGE);
        lead("of-odd-applicant", null, "not-a-uuid");
        lead("of-nothing", null, null);
    }

    @AfterEach
    void tearDown() {
        records.close();
        db.execute("SHUTDOWN");
    }

    private void row(String table, String... values) {
        db.update("INSERT INTO " + table + " VALUES (" + String.join(", ", java.util.Collections.nCopies(values.length, "?"))
                + ")", (Object[]) values);
    }

    private void applicant(String id, String stage) {
        db.update("INSERT INTO applicant VALUES (CAST(? AS UUID), ?)", id, stage);
    }

    private void lead(String id, String list, String applicant) {
        row("audience_response", id, list, applicant);
    }

    /** id, institute, id, institute ... */
    private static Map<String, String> map(String... idsAndInstitutes) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < idsAndInstitutes.length; i += 2) {
            map.put(idsAndInstitutes[i], idsAndInstitutes[i + 1]);
        }
        return map;
    }

    @Test
    void aLeadBelongsToTheInstituteOfItsListOrOfItsApplicationsStage() {
        assertEquals(map("of-list", "a", "of-list-and-application", "a", "of-application", "b", "of-list-without", null,
                        "of-list-blank", null, "of-lost-list", null, "of-application-without-stage", null,
                        "of-application-odd-stage", null, "of-odd-applicant", null, "of-nothing", null),
                records.institutesByLead(Arrays.asList("of-list", "of-list-and-application", "of-application",
                        "of-list-without", "of-list-blank", "of-lost-list", "of-application-without-stage",
                        "of-application-odd-stage", "of-odd-applicant", "of-nothing", "no-such-lead")));
    }

    @Test
    void aFollowUpBelongsToItsLeadsInstituteAndToItsOwnOnlyWhenTheLeadHasNone() {
        row("lead_followup", "on-list", "of-list", "c");
        row("lead_followup", "on-application", "of-application", null);
        row("lead_followup", "on-nothing", "of-nothing", "c");
        row("lead_followup", "on-lost-lead", "no-such-lead", "c");
        row("lead_followup", "without", "of-nothing", null);
        assertEquals(map("on-list", "a", "on-application", "b", "on-nothing", "c", "on-lost-lead", "c", "without", null),
                records.institutesByLeadFollowup(List.of("on-list", "on-application", "on-nothing", "on-lost-lead",
                        "without", "no-such-follow-up")));
    }

    @Test
    void aListAStatusAndATierNameTheirInstitute() {
        for (String table : List.of("lead_status", "lead_tier")) {
            row(table, "here", "a");
            row(table, "there", "b");
            row(table, "without", null);
        }
        Map<String, String> expected = map("here", "a", "there", "b", "without", null);
        List<String> asked = List.of("here", "there", "without", "no-such-row");
        assertEquals(expected, records.institutesByLeadStatus(asked));
        assertEquals(expected, records.institutesByLeadTier(asked));
        assertEquals(map("list-a", "a", "list-without", null, "list-blank", null),
                records.institutesByAudience(List.of("list-a", "list-without", "list-blank", "no-such-list")));
    }
}
