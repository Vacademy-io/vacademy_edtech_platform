package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vacademy.io.assessment_service.features.learner_assessment.scope.ScopeReads.RequestFacts;
import vacademy.io.assessment_service.features.learner_assessment.scope.ScopeReads.ReviewFacts;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The three statements of the rules: every parameter a statement names is bound as text (a missing
 * value as a typed null), every column the code reads is one the statement returns, and a
 * statement that cannot be run is an error for the rule that asked.
 */
class ScopeReadsTest {

    private static final Pattern PARAMETER = Pattern.compile("(?<![:\\w]):([a-z_]+)");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ScopeReads reads = new ScopeReads(jdbc);

    private static Set<String> named(String sql) {
        Set<String> names = new TreeSet<>();
        Matcher matcher = PARAMETER.matcher(sql);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    private static void assertBoundAsText(String sql, SqlParameterSource bound, String... expected) {
        assertThat(named(sql)).containsExactlyInAnyOrder(expected);
        assertThat(((MapSqlParameterSource) bound).getParameterNames()).containsExactlyInAnyOrder(expected);
        for (String name : expected) {
            assertThat(bound.getSqlType(name)).as(name).isEqualTo(Types.VARCHAR);
        }
    }

    /** One row whose columns are read by label; a label the statement does not return fails the test. */
    private static ResultSet row(String sql, Object... labelsAndValues) throws SQLException {
        ResultSet row = mock(ResultSet.class, read -> {
            throw new AssertionError("not a column of the row: " + Arrays.toString(read.getArguments()));
        });
        for (int i = 0; i < labelsAndValues.length; i += 2) {
            String label = (String) labelsAndValues[i];
            assertThat(sql).as("the statement returns %s", label).contains(" AS " + label);
            if (labelsAndValues[i + 1] instanceof Boolean flag) {
                doReturn(flag).when(row).getBoolean(label);
            } else {
                doReturn(labelsAndValues[i + 1]).when(row).getString(label);
            }
        }
        return row;
    }

    @SuppressWarnings("unchecked")
    private <T> void answerWith(String sql, List<ResultSet> rows) {
        when(jdbc.query(eq(sql), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(call -> {
            RowMapper<T> mapper = call.getArgument(2);
            List<T> mapped = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                mapped.add(mapper.mapRow(rows.get(i), i));
            }
            return mapped;
        });
    }

    @SuppressWarnings("unchecked")
    private SqlParameterSource boundTo(String sql) {
        ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).query(eq(sql), bound.capture(), any(RowMapper.class));
        return bound.getValue();
    }

    @Test
    void whetherATestIsOfAnInstitute() {
        ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
        when(jdbc.queryForObject(eq(ScopeReads.TEST_OF_INSTITUTE), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1, 0, 2, null);

        assertThat(reads.testIsOfInstitute("test-1", "inst-1")).isTrue();
        assertThat(reads.testIsOfInstitute("test-1", "inst-1")).isFalse();
        assertThat(reads.testIsOfInstitute("test-1", "inst-1")).isTrue();
        assertThat(reads.testIsOfInstitute("test-1", "inst-1")).isFalse();

        verify(jdbc, times(4)).queryForObject(eq(ScopeReads.TEST_OF_INSTITUTE), bound.capture(), eq(Integer.class));
        assertBoundAsText(ScopeReads.TEST_OF_INSTITUTE, bound.getValue(), "assessment", "institute");
        assertThat(bound.getValue().getValue("assessment")).isEqualTo("test-1");
        assertThat(bound.getValue().getValue("institute")).isEqualTo("inst-1");
    }

    @Test
    void whatARequestNames() throws SQLException {
        answerWith(ScopeReads.REQUEST_FACTS, List.of(row(ScopeReads.REQUEST_FACTS, "test_exists", true, "registered", true,
                "registration_institute", "inst-1", "only_institute_of_test", null, "attempt_user", "u-1",
                "attempt_assessment", "test-1")));

        assertThat(reads.requestFacts("u-1", "test-1", "att-1"))
                .isEqualTo(new RequestFacts(true, true, "inst-1", null, "u-1", "test-1"));

        SqlParameterSource bound = boundTo(ScopeReads.REQUEST_FACTS);
        assertBoundAsText(ScopeReads.REQUEST_FACTS, bound, "assessment", "attempt", "user");
        assertThat(bound.getValue("user")).isEqualTo("u-1");
        assertThat(bound.getValue("assessment")).isEqualTo("test-1");
        assertThat(bound.getValue("attempt")).isEqualTo("att-1");
    }

    /** The registration carries no institute: the one the test is mapped to comes in its own column. */
    @Test
    void aRegistrationWithoutAnInstitute() throws SQLException {
        answerWith(ScopeReads.REQUEST_FACTS, List.of(row(ScopeReads.REQUEST_FACTS, "test_exists", true, "registered", true,
                "registration_institute", null, "only_institute_of_test", "inst-7", "attempt_user", null,
                "attempt_assessment", null)));

        assertThat(reads.requestFacts("u-1", "test-1", null))
                .isEqualTo(new RequestFacts(true, true, null, "inst-7", null, null));
    }

    @Test
    void aRequestThatNamesNoAttemptAndATestNobodyKnows() throws SQLException {
        answerWith(ScopeReads.REQUEST_FACTS, List.of(row(ScopeReads.REQUEST_FACTS, "test_exists", false, "registered", false,
                "registration_institute", null, "only_institute_of_test", null, "attempt_user", null, "attempt_assessment", null)));

        assertThat(reads.requestFacts("u-1", "made-up", null)).isEqualTo(new RequestFacts(false, false, null, null, null, null));

        SqlParameterSource bound = boundTo(ScopeReads.REQUEST_FACTS);
        assertThat(bound.hasValue("attempt")).isTrue();
        assertThat(bound.getValue("attempt")).isNull();
        assertThat(bound.getSqlType("attempt")).isEqualTo(Types.VARCHAR);
    }

    /** One row is the only answer the statement has; anything else is not an answer. */
    @Test
    void anAnswerAboutARequestIsOneRow() throws SQLException {
        ResultSet one = row(ScopeReads.REQUEST_FACTS, "test_exists", true, "registered", true,
                "registration_institute", "inst-1", "only_institute_of_test", null, "attempt_user", null,
                "attempt_assessment", null);
        answerWith(ScopeReads.REQUEST_FACTS, Arrays.asList(one, one));
        assertThatThrownBy(() -> reads.requestFacts("u-1", "test-1", null)).isInstanceOf(IllegalStateException.class);

        answerWith(ScopeReads.REQUEST_FACTS, List.of());
        assertThatThrownBy(() -> reads.requestFacts("u-1", "test-1", null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void whoseARequestUnderReviewIs() throws SQLException {
        answerWith(ScopeReads.REVIEW_FACTS, List.of(row(ScopeReads.REVIEW_FACTS, "test_of_institute", false,
                "registered_in_institute", true)));

        assertThat(reads.reviewFacts("req-1", "inst-1")).isEqualTo(new ReviewFacts(false, true));

        SqlParameterSource bound = boundTo(ScopeReads.REVIEW_FACTS);
        assertBoundAsText(ScopeReads.REVIEW_FACTS, bound, "institute", "request");
        assertThat(bound.getValue("request")).isEqualTo("req-1");
        assertThat(bound.getValue("institute")).isEqualTo("inst-1");
    }

    /** No request with this id, or none filed under this institute: the statement returns no row. */
    @Test
    void aRequestTheInstituteDoesNotHaveIsNoAnswer() {
        answerWith(ScopeReads.REVIEW_FACTS, List.of());
        assertThat(reads.reviewFacts("made-up", "inst-1")).isNull();
    }

    @Test
    void aStatementThatCannotBeRunIsAnErrorForTheRuleThatAsked() {
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenThrow(new QueryTimeoutException("timed out"));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenThrow(new QueryTimeoutException("timed out"));

        assertThatThrownBy(() -> reads.testIsOfInstitute("test-1", "inst-1")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reads.requestFacts("u-1", "test-1", null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reads.reviewFacts("req-1", "inst-1")).isInstanceOf(RuntimeException.class);
    }

    /** The statements read; they change nothing and lock nothing. */
    @Test
    void theStatementsOnlyRead() {
        for (String sql : List.of(ScopeReads.TEST_OF_INSTITUTE, ScopeReads.REQUEST_FACTS, ScopeReads.REVIEW_FACTS)) {
            assertThat(sql.stripLeading()).startsWith("SELECT");
            assertThat(sql.toUpperCase()).doesNotContain("UPDATE ", "INSERT ", "DELETE ", " FOR SHARE", " FOR UPDATE", ";");
        }
    }
}
