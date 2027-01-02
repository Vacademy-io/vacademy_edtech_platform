package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Types;
import java.util.List;

/**
 * What the rules in this package read from the database: one statement per question, each by
 * primary key, by the registration's (assessment, user) key or by the institute of a mapping. Only
 * for a registration that carries no institute are the mappings of its test read by the test.
 * Every method throws when the statement cannot be run; the rule that asked decides what follows.
 */
@Component
public class ScopeReads {

    static final String TEST_OF_INSTITUTE = """
            SELECT COUNT(*) FROM assessment_institute_mapping im
             WHERE im.institute_id = :institute AND im.assessment_id = :assessment
            """;

    /**
     * Always one row: an assessment, a registration and an attempt each have one row at most. The
     * institutes of the test are read only for a registration that carries none.
     */
    static final String REQUEST_FACTS = """
            SELECT a.id IS NOT NULL AS test_exists,
                   r.id IS NOT NULL AS registered,
                   r.institute_id AS registration_institute,
                   CASE WHEN r.id IS NOT NULL AND r.institute_id IS NULL THEN
                       (SELECT MIN(im.institute_id) FROM assessment_institute_mapping im
                         WHERE im.assessment_id = :assessment HAVING COUNT(DISTINCT im.institute_id) = 1)
                   END AS only_institute_of_test,
                   o.user_id AS attempt_user,
                   o.assessment_id AS attempt_assessment
              FROM (SELECT 1) AS one
              LEFT JOIN assessment a ON a.id = :assessment
              LEFT JOIN assessment_user_registration r ON r.assessment_id = :assessment AND r.user_id = :user
              LEFT JOIN student_attempt t ON t.id = :attempt
              LEFT JOIN assessment_user_registration o ON o.id = t.registration_id
            """;

    /**
     * No row when the institute has no such request. The registration is read by its (assessment,
     * user) key and its institute compared afterwards, so a test with many registrations costs no
     * more; the comparison is null, read as false, for a registration that carries no institute.
     */
    static final String REVIEW_FACTS = """
            SELECT EXISTS (SELECT 1 FROM assessment_institute_mapping im
                            WHERE im.institute_id = :institute AND im.assessment_id = q.assessment_id) AS test_of_institute,
                   :institute IN (SELECT r.institute_id FROM assessment_user_registration r
                                   WHERE r.assessment_id = q.assessment_id AND r.user_id = q.user_id) AS registered_in_institute
              FROM assessment_reattempt_request q
             WHERE q.id = :request AND q.institute_id = :institute
            """;

    /**
     * What a request for another attempt or more time names. {@code registrationInstitute} is the
     * institute of the caller's registration for the test (null when not registered or when the
     * registration carries none); {@code onlyInstituteOfTest} is read for a registration that
     * carries none: the institute the test is mapped to, null when that is not exactly one;
     * {@code attemptUser} and {@code attemptAssessment} are the owner and the test of the attempt
     * named (null when none is named or it does not exist).
     */
    public record RequestFacts(boolean testExists, boolean registered, String registrationInstitute,
                               String onlyInstituteOfTest, String attemptUser, String attemptAssessment) {
    }

    /** Whether the test of a request, or the requester's registration for it, is of the institute. */
    public record ReviewFacts(boolean testOfInstitute, boolean registeredInInstitute) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public ScopeReads(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether the test is mapped to the institute. */
    public boolean testIsOfInstitute(String assessmentId, String instituteId) {
        Integer found = jdbc.queryForObject(TEST_OF_INSTITUTE, new MapSqlParameterSource()
                .addValue("assessment", assessmentId, Types.VARCHAR)
                .addValue("institute", instituteId, Types.VARCHAR), Integer.class);
        return found != null && found > 0;
    }

    public RequestFacts requestFacts(String userId, String assessmentId, String attemptId) {
        List<RequestFacts> rows = jdbc.query(REQUEST_FACTS, new MapSqlParameterSource()
                        .addValue("user", userId, Types.VARCHAR)
                        .addValue("assessment", assessmentId, Types.VARCHAR)
                        .addValue("attempt", attemptId, Types.VARCHAR),
                (rs, n) -> new RequestFacts(rs.getBoolean("test_exists"), rs.getBoolean("registered"),
                        rs.getString("registration_institute"), rs.getString("only_institute_of_test"),
                        rs.getString("attempt_user"), rs.getString("attempt_assessment")));
        if (rows.size() != 1) {
            throw new IllegalStateException("Expected one row about a request, found " + rows.size());
        }
        return rows.get(0);
    }

    /** Null when no request with this id is filed under the institute. */
    public ReviewFacts reviewFacts(String requestId, String instituteId) {
        List<ReviewFacts> rows = jdbc.query(REVIEW_FACTS, new MapSqlParameterSource()
                        .addValue("request", requestId, Types.VARCHAR)
                        .addValue("institute", instituteId, Types.VARCHAR),
                (rs, n) -> new ReviewFacts(rs.getBoolean("test_of_institute"), rs.getBoolean("registered_in_institute")));
        return rows.isEmpty() ? null : rows.get(0);
    }
}
