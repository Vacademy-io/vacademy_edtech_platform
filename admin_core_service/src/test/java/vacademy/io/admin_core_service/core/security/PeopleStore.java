package vacademy.io.admin_core_service.core.security;

import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;

/**
 * Test support: the tables that place a person in an institute, and the links of sub-organizations
 * to their institutes, in an in-memory database of their own; the real
 * {@link RecordInstituteResolver} reads them. Counts the statements that are run on those tables.
 */
public final class PeopleStore implements AutoCloseable {

    private static final List<String> TABLES = List.of("student_session_institute_group_mapping", "audience",
            "audience_response", "user_lead_profile", "institute_suborg");

    /** Something that reads the store, and may fail. */
    public interface Work {
        void run() throws Exception;
    }

    private final JdbcTemplate db;
    private final RecordInstituteResolver records;

    /** @param name of the database: one for each test class */
    public PeopleStore(String name) {
        String url = "jdbc:h2:mem:" + name + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        db = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        db.execute("DROP ALL OBJECTS");
        db.execute("CREATE TABLE student_session_institute_group_mapping (user_id VARCHAR(255), "
                + "institute_id VARCHAR(255), sub_org_id VARCHAR(255), status VARCHAR(255))");
        db.execute("CREATE TABLE audience (id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE audience_response "
                + "(audience_id VARCHAR(255), user_id VARCHAR(255), student_user_id VARCHAR(255))");
        db.execute("CREATE TABLE user_lead_profile (user_id VARCHAR(255), institute_id VARCHAR(255))");
        db.execute("CREATE TABLE institute_suborg (id VARCHAR(255), institute_id VARCHAR(255), "
                + "suborg_id VARCHAR(255), status VARCHAR(255))");

        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(url);
        database.setUsername("sa");
        database.setPassword("");
        records = new RecordInstituteResolver(database, 2, 5000);
    }

    public RecordInstituteResolver records() {
        return records;
    }

    /** An enrolment row of this status; the institute may be empty or null. */
    public PeopleStore enrolled(String userId, String instituteId, String status) {
        db.update("INSERT INTO student_session_institute_group_mapping (user_id, institute_id, status) VALUES (?, ?, ?)",
                userId, instituteId, status);
        return this;
    }

    public PeopleStore enrolled(String userId, String instituteId) {
        return enrolled(userId, instituteId, "ACTIVE");
    }

    /** The enrolment row of a learner of a sub-organization: it names the institute and the sub-organization. */
    public PeopleStore enrolledInSubOrg(String userId, String instituteId, String subOrgId) {
        db.update("INSERT INTO student_session_institute_group_mapping (user_id, institute_id, sub_org_id, status) "
                + "VALUES (?, ?, ?, 'ACTIVE')", userId, instituteId, subOrgId);
        return this;
    }

    /** A form of this institute. */
    public PeopleStore form(String formId, String instituteId) {
        db.update("INSERT INTO audience VALUES (?, ?)", formId, instituteId);
        return this;
    }

    /** A response to a form, given by {@code userId}, about {@code studentUserId} when there is one. */
    public PeopleStore response(String formId, String userId, String studentUserId) {
        db.update("INSERT INTO audience_response VALUES (?, ?, ?)", formId, userId, studentUserId);
        return this;
    }

    public PeopleStore leadProfile(String userId, String instituteId) {
        db.update("INSERT INTO user_lead_profile VALUES (?, ?)", userId, instituteId);
        return this;
    }

    /** A sub-organization linked under an institute, by a link of this status. */
    public PeopleStore subOrg(String instituteId, String subOrgId, String status) {
        db.update("INSERT INTO institute_suborg VALUES (?, ?, ?, ?)", "link-" + instituteId + "-" + subOrgId,
                instituteId, subOrgId, status);
        return this;
    }

    /** From now on every statement that reads this table fails. */
    public void drop(String table) {
        db.execute("DROP TABLE " + table);
    }

    /** How many times a statement on these tables ran while {@code work} did. */
    public int statementsDuring(Work work) throws Exception {
        db.execute("SET QUERY_STATISTICS FALSE");
        db.execute("SET QUERY_STATISTICS TRUE");
        try {
            work.run();
            int statements = 0;
            for (Map<String, Object> ran : db.queryForList(
                    "SELECT SQL_STATEMENT, EXECUTION_COUNT FROM INFORMATION_SCHEMA.QUERY_STATISTICS")) {
                String sql = String.valueOf(ran.get("SQL_STATEMENT")).toLowerCase();
                if (!sql.contains("information_schema") && TABLES.stream().anyMatch(sql::contains)) {
                    statements += ((Number) ran.get("EXECUTION_COUNT")).intValue();
                }
            }
            return statements;
        } finally {
            db.execute("SET QUERY_STATISTICS FALSE");
        }
    }

    @Override
    public void close() {
        records.close();
        db.execute("SHUTDOWN");
    }
}
