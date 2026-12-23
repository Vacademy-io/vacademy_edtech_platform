package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.sql.Types;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.registration;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.user;

/**
 * The institute a learner's report is made for: the one of their registration when the test
 * belongs to it, else the test's own (the one the request names when the test belongs to that
 * one, otherwise the first row of the test), else the one the request names. Off, the request's
 * institute is used and nothing is read; in log mode the same, with a line when the rule finds
 * another one; in enforce mode the rule's institute is used.
 */
class ReportInstituteTest {

    private static final String MISMATCH = "REPORT_INSTITUTE_MISMATCH";
    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    private static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";
    private static final String C = "cccccccc-0000-4000-8000-00000000000c";

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final CustomUserDetails learner = user("u-1", "STUDENT");
    private ReportRuleFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ReportRuleFixtures.Lines(ReportInstitute.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    /** What the statement returns for a test of these institutes, in the order the database has them. */
    static String found(List<String> testOf, SqlParameterSource given) {
        for (String asked : new String[] {"registrationInstitute", "namedInstitute"}) {
            Object institute = given.getValue(asked);
            if (institute != null && testOf.contains((String) institute)) {
                return (String) institute;
            }
        }
        return testOf.isEmpty() ? null : testOf.get(0);
    }

    private void testBelongsTo(String... institutes) {
        // doAnswer: stubbing again must not run the answer that is already there.
        doAnswer(call -> found(List.of(institutes), call.getArgument(1)))
                .when(jdbc).queryForObject(eq(ReportInstitute.SQL), any(SqlParameterSource.class), eq(String.class));
    }

    private void theReadFails() {
        doThrow(new QueryTimeoutException("timeout"))
                .when(jdbc).queryForObject(anyString(), any(SqlParameterSource.class), eq(String.class));
    }

    private ReportInstitute rule(String mode) {
        return new ReportInstitute(mode, jdbc);
    }

    private static AssessmentUserRegistration registeredThrough(String institute) {
        return registration("reg-1", "u-1", institute, null);
    }

    private static String line(String named, String report, String mode, String reason) {
        return MISMATCH + " route=detail user=u-1 assessment=as-1 named_institute=" + named + " report_institute="
                + report + " mode=" + mode + " reason=" + reason;
    }

    /**
     * One row per case: the test's institutes, the registration's, the named one (which is the one
     * used today); then the one enforce uses, and the reason in the line, null when there is none.
     */
    private record Case(List<String> testOf, String registered, String named, String enforced, String reason) {
        @Override
        public String toString() {
            return "test of " + testOf + ", registered through " + registered + ", request names " + named;
        }
    }

    private static final List<Case> CASES = List.of(
            // The usual learner: registered through the test's institute.
            new Case(List.of(A), A, A, A, null),
            new Case(List.of(A), A, B, A, "registration"),
            new Case(List.of(A), A, "", A, "registration"),
            new Case(List.of(A), A, "not-an-institute", A, "registration"),
            // A registration without an institute: the same report as today when the request names the test's own.
            new Case(List.of(A), null, A, A, null),
            new Case(List.of(A), "", A, A, null),
            new Case(List.of(A), null, B, A, "mapping"),
            new Case(List.of(A), "", "", A, "mapping"),
            // Registered through an institute the test is not of.
            new Case(List.of(A), C, C, A, "mapping"),
            new Case(List.of(A), C, A, A, null),
            // A test of two institutes.
            new Case(List.of(A, B), B, A, B, "registration"),
            new Case(List.of(A, B), A, B, A, "registration"),
            new Case(List.of(A, B), B, B, B, null),
            new Case(List.of(A, B), null, B, B, null),
            new Case(List.of(A, B), null, A, A, null),
            new Case(List.of(A, B), null, C, A, "mapping"),
            new Case(List.of(B, A), null, C, B, "mapping"),
            new Case(List.of(A, B), C, C, A, "mapping"),
            // A test without an institute row keeps the request's institute; the line says so.
            new Case(List.of(), A, A, A, "no_mapping"),
            new Case(List.of(), A, B, B, "no_mapping"),
            new Case(List.of(), null, C, C, "no_mapping"));

    @Test
    void theInstituteOfTheReportInEachMode() {
        for (Case c : CASES) {
            testBelongsTo(c.testOf().toArray(String[]::new));
            AssessmentUserRegistration registration = registeredThrough(c.registered());
            String inLine = c.named().isEmpty() ? "-" : c.named();
            String found = "no_mapping".equals(c.reason()) ? "none" : c.enforced();

            // Off, and today: the institute the request names; nothing is written.
            lines.clear();
            assertThat(rule("off").resolve("detail", learner, "as-1", registration, c.named()))
                    .as("off: " + c).isEqualTo(c.named());
            assertThat(lines.of(MISMATCH)).as("off: " + c).isEmpty();

            // Log: the same institute; a line when enforce would use another one or finds none.
            assertThat(rule("log").resolve("detail", learner, "as-1", registration, c.named()))
                    .as("log: " + c).isEqualTo(c.named());
            assertThat(lines.of(MISMATCH)).as("log: " + c).isEqualTo(
                    c.reason() == null ? List.of() : List.of(line(inLine, found, "log", c.reason())));

            // Enforce: the rule's institute, the same line.
            lines.clear();
            assertThat(rule("enforce").resolve("detail", learner, "as-1", registration, c.named()))
                    .as("enforce: " + c).isEqualTo(c.enforced());
            assertThat(lines.of(MISMATCH)).as("enforce: " + c).isEqualTo(
                    c.reason() == null ? List.of() : List.of(line(inLine, found, "enforce", c.reason())));
        }
    }

    @Test
    void offReadsNothingAndTheOtherModesReadOnce() {
        testBelongsTo(A);
        assertThat(rule("off").resolve("detail", learner, "as-1", registeredThrough(A), B)).isEqualTo(B);
        verifyNoInteractions(jdbc);
        int reads = 0;
        for (String mode : new String[] {"log", "enforce"}) {
            rule(mode).resolve("detail", learner, "as-1", registeredThrough(A), B);
            reads++;
            verify(jdbc, times(reads)).queryForObject(anyString(), any(SqlParameterSource.class), eq(String.class));
        }
        verifyNoMoreInteractions(jdbc);
        assertThat(lines.of(MISMATCH)).hasSize(2);
    }

    @Test
    void theReadIsTheStatementWithThreeTextParameters() {
        testBelongsTo(A);
        rule("log").resolve("pdf", learner, "as-1", registeredThrough(null), B);
        rule("log").resolve("pdf", learner, "as-1", null, B);
        rule("log").resolve("pdf", learner, "as-1", registeredThrough(""), null);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> given = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc, times(3)).queryForObject(sql.capture(), given.capture(), eq(String.class));
        assertThat(sql.getAllValues()).containsOnly(ReportInstitute.SQL);
        for (SqlParameterSource source : given.getAllValues()) {
            assertThat(source.getParameterNames())
                    .containsExactlyInAnyOrder("assessmentId", "registrationInstitute", "namedInstitute");
            for (String name : source.getParameterNames()) {
                assertThat(source.getSqlType(name)).as(name).isEqualTo(Types.VARCHAR);
            }
            assertThat(source.getValue("assessmentId")).isEqualTo("as-1");
        }
        // A registration without an institute, no registration, and an empty one: null, null, "".
        assertThat(given.getAllValues()).extracting(source -> source.getValue("registrationInstitute"))
                .containsExactly(null, null, "");
        assertThat(given.getAllValues()).extracting(source -> source.getValue("namedInstitute"))
                .containsExactly(B, B, null);
    }

    @Test
    void theStatementAsksForTheRegistrationsInstituteThenTheNamedOneThenAnyOfTheTest() {
        String sql = ReportInstitute.SQL.replaceAll("\\s+", " ").trim();
        String ofTheTest = "SELECT aim.institute_id FROM assessment_institute_mapping aim WHERE ";
        assertThat(sql).isEqualTo("SELECT COALESCE("
                + " (" + ofTheTest + "aim.institute_id = :registrationInstitute AND aim.assessment_id = :assessmentId LIMIT 1),"
                + " (" + ofTheTest + "aim.institute_id = :namedInstitute AND aim.assessment_id = :assessmentId LIMIT 1),"
                + " (" + ofTheTest + "aim.assessment_id = :assessmentId LIMIT 1)) AS institute_id");
    }

    @Test
    void aReadThatFailsChangesNothingAndIsWrittenAsUnknown() {
        theReadFails();
        for (String mode : new String[] {"log", "enforce"}) {
            lines.clear();
            assertThat(rule(mode).resolve("comparison", learner, "as-1", registeredThrough(A), B)).isEqualTo(B);
            assertThat(lines.atLevel(Level.WARN)).containsExactly(
                    "assessment.report-institute.mode could not be decided: QueryTimeoutException",
                    MISMATCH + " route=comparison user=u-1 assessment=as-1 named_institute=" + B
                            + " report_institute=none mode=" + mode + " reason=unknown");
        }
        // The same request with a read that works is decided.
        testBelongsTo(A);
        assertThat(rule("enforce").resolve("comparison", learner, "as-1", registeredThrough(A), B)).isEqualTo(A);
    }

    @Test
    void aPlatformSuperAdminKeepsTheInstituteNamedAndNothingIsRead() {
        testBelongsTo(A);
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B)).isEqualTo(B);
            assertThat(rule("log").resolve("detail", learner, "as-1", registeredThrough(A), B)).isEqualTo(B);
        }
        verifyNoInteractions(jdbc);
        assertThat(lines.of(MISMATCH)).isEmpty();
        // The same person off the allowlist is a learner.
        assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B)).isEqualTo(A);
        assertThat(lines.of(MISMATCH)).hasSize(1);
    }

    @Test
    void aRequestWithoutACallerKeepsTheInstituteNamed() {
        testBelongsTo(A);
        assertThat(rule("enforce").resolve("detail", null, "as-1", registeredThrough(A), B)).isEqualTo(B);
        verifyNoInteractions(jdbc);
        assertThat(lines.of(MISMATCH)).isEmpty();
    }

    @Test
    void theLineIsWrittenOnceInTenMinutesForACallerTestRouteAndReason() {
        testBelongsTo(A);
        AtomicLong nanos = new AtomicLong();
        ReportInstitute rule = new ReportInstitute("enforce", jdbc, new ReportRuleLines(nanos::get));
        for (int i = 0; i < 30; i++) {
            assertThat(rule.resolve("detail", learner, "as-1", registeredThrough(A), B)).isEqualTo(A);
        }
        assertThat(lines.of(MISMATCH)).hasSize(1);
        rule.resolve("pdf", learner, "as-1", registeredThrough(A), B);
        rule.resolve("detail", learner, "as-2", registeredThrough(A), B);
        rule.resolve("detail", user("u-2"), "as-1", registeredThrough(A), B);
        rule.resolve("detail", learner, "as-1", registeredThrough(null), B);
        assertThat(lines.of(MISMATCH)).hasSize(5);
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        rule.resolve("detail", learner, "as-1", registeredThrough(A), B);
        assertThat(lines.of(MISMATCH)).hasSize(6);
    }

    @Test
    void withoutARegistrationTheLineIsWrittenOnceForTheCallerWhateverTheTest() {
        testBelongsTo(A);
        ReportInstitute rule = rule("log");
        for (int i = 0; i < 30; i++) {
            assertThat(rule.resolve("ai-pdf", learner, "as-" + i, null, B)).isEqualTo(B);
        }
        assertThat(lines.of(MISMATCH)).containsExactly(MISMATCH + " route=ai-pdf user=u-1 assessment=as-0"
                + " named_institute=" + B + " report_institute=" + A + " mode=log reason=mapping");
    }

    @Test
    void theLineCarriesIdsOnly() {
        testBelongsTo(A);
        rule("log").resolve("detail", user("u 1\nx"), "as-1", registeredThrough(A), "Some Institute <name>");
        testBelongsTo("an institute, with text");
        rule("log").resolve("detail", learner, "as 1", registeredThrough(null), B);
        assertThat(lines.of(MISMATCH)).containsExactly(
                MISMATCH + " route=detail user=invalid assessment=as-1 named_institute=invalid report_institute=" + A
                        + " mode=log reason=registration",
                MISMATCH + " route=detail user=u-1 assessment=invalid named_institute=" + B
                        + " report_institute=invalid mode=log reason=mapping");
    }

    @Test
    void theSwitchValueIsWrittenOnceWhenTheRuleIsBuilt() {
        rule("enforce");
        rule(null);
        rule("off");
        assertThat(lines.atLevel(Level.INFO)).containsExactly(
                "assessment.report-institute.mode=enforce",
                "assessment.report-institute.mode=log",
                "assessment.report-institute.mode=off");
    }
}
