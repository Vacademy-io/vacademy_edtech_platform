package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.sql.ResultSet;
import java.sql.SQLException;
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
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.registration;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.user;

/**
 * The institute a learner's report is made for: the one of their registration when the test
 * belongs to it, else the test's own (the one the request names when the test belongs to that
 * one, otherwise the first row of the test), else the one the request names. Off, the request's
 * institute is used and nothing is read; in log mode the same, with a line when the rule finds
 * another one or when the request decides among several; in enforce mode the rule's institute is
 * used, and the report's settings come with it.
 */
class ReportInstituteTest {

    private static final String MISMATCH = "REPORT_INSTITUTE_MISMATCH";
    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    private static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";
    private static final String C = "cccccccc-0000-4000-8000-00000000000c";

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ReportProfileService profiles = mock(ReportProfileService.class);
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

    /** The row of the statement for a test of these institutes, in the order the database has them. */
    static ResultSet row(List<String> testOf, SqlParameterSource given) throws SQLException {
        String found = found(testOf, given);
        boolean chosen = found != null && found.equals(given.getValue("namedInstitute"))
                && !found.equals(given.getValue("registrationInstitute"))
                && testOf.stream().anyMatch(institute -> !institute.equals(found));
        ResultSet row = mock(ResultSet.class);
        when(row.getString("institute_id")).thenReturn(found);
        when(row.getBoolean("chosen_by_request")).thenReturn(chosen);
        return row;
    }

    private static String found(List<String> testOf, SqlParameterSource given) {
        for (String asked : new String[] {"registrationInstitute", "namedInstitute"}) {
            Object institute = given.getValue(asked);
            if (institute != null && testOf.contains((String) institute)) {
                return (String) institute;
            }
        }
        return testOf.isEmpty() ? null : testOf.get(0);
    }

    @SuppressWarnings("unchecked")
    private void testBelongsTo(String... institutes) {
        // doAnswer: stubbing again must not run the answer that is already there.
        doAnswer(call -> ((RowMapper<Object>) call.getArgument(2)).mapRow(row(List.of(institutes), call.getArgument(1)), 0))
                .when(jdbc).queryForObject(eq(ReportInstitute.SQL), any(SqlParameterSource.class), any(RowMapper.class));
    }

    @SuppressWarnings("unchecked")
    private void theReadFails() {
        doThrow(new QueryTimeoutException("timeout"))
                .when(jdbc).queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
    }

    private ReportInstitute rule(String mode) {
        return new ReportInstitute(mode, jdbc, profiles);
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
            // The registration names none of the two: the request decides when it names one of them.
            new Case(List.of(A, B), null, B, B, "named_own"),
            new Case(List.of(A, B), null, A, A, "named_own"),
            new Case(List.of(A, B), "", B, B, "named_own"),
            new Case(List.of(A, B), C, B, B, "named_own"),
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
                    .as("off: " + c).isEqualTo(new ReportInstitute.Report(c.named(), null));
            assertThat(lines.of(MISMATCH)).as("off: " + c).isEmpty();

            // Log: the same institute; a line when enforce would use another one, finds none, or lets the
            // request decide among several.
            assertThat(rule("log").resolve("detail", learner, "as-1", registration, c.named()))
                    .as("log: " + c).isEqualTo(new ReportInstitute.Report(c.named(), null));
            assertThat(lines.of(MISMATCH)).as("log: " + c).isEqualTo(
                    c.reason() == null ? List.of() : List.of(line(inLine, found, "log", c.reason())));

            // Enforce: the rule's institute with the settings of the report, the same line.
            lines.clear();
            ReportInstitute.Report report = rule("enforce").resolve("detail", learner, "as-1", registration, c.named());
            assertThat(report.institute()).as("enforce: " + c).isEqualTo(c.enforced());
            assertThat(report.settings()).as("enforce: " + c).isNotNull();
            assertThat(lines.of(MISMATCH)).as("enforce: " + c).isEqualTo(
                    c.reason() == null ? List.of() : List.of(line(inLine, found, "enforce", c.reason())));
        }
        // The settings are read by the route, when it needs them.
        verifyNoInteractions(profiles);
    }

    @Test
    void aNamedInstituteWithoutTheFormOfAnIdIsNoPartOfTheReadAndTheTestsOwnDecides() {
        testBelongsTo(A, B);
        int reads = 0;
        for (String named : new String[] {"", " ", "in st", "inst\0", B + "\0", "x".repeat(65), "caf\u00e9"}) {
            lines.clear();
            // Log: the route goes on with what the request names, as today; the line says what the rule finds.
            assertThat(rule("log").resolve("detail", learner, "as-1", registeredThrough(null), named).institute()).isEqualTo(named);
            assertThat(lines.of(MISMATCH)).containsExactly(line(named.isBlank() ? "-" : "invalid", A, "log", "mapping"));
            // Enforce: the test's own.
            assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(null), named).institute()).isEqualTo(A);
            assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(B), named).institute()).isEqualTo(B);
            reads += 3;
            assertThat(given(reads)).extracting(source -> source.getValue("namedInstitute")).containsOnlyNulls();
        }
        // The same request with the id of an institute of the test: it is asked for, and decides.
        assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(null), B).institute()).isEqualTo(B);
        assertThat(given(reads + 1).get(reads).getValue("namedInstitute")).isEqualTo(B);
    }

    /** The parameters of the reads so far. */
    @SuppressWarnings("unchecked")
    private List<SqlParameterSource> given(int reads) {
        ArgumentCaptor<SqlParameterSource> given = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc, times(reads)).queryForObject(anyString(), given.capture(), any(RowMapper.class));
        return given.getAllValues();
    }

    @Test
    @SuppressWarnings("unchecked")
    void offReadsNothingAndTheOtherModesReadOnce() {
        testBelongsTo(A);
        assertThat(rule("off").resolve("detail", learner, "as-1", registeredThrough(A), B).institute()).isEqualTo(B);
        verifyNoInteractions(jdbc);
        int reads = 0;
        for (String mode : new String[] {"log", "enforce"}) {
            rule(mode).resolve("detail", learner, "as-1", registeredThrough(A), B);
            reads++;
            verify(jdbc, times(reads)).queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        }
        verifyNoMoreInteractions(jdbc);
        assertThat(lines.of(MISMATCH)).hasSize(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theReadIsTheStatementWithThreeTextParameters() {
        testBelongsTo(A);
        rule("log").resolve("pdf", learner, "as-1", registeredThrough(null), B);
        rule("log").resolve("pdf", learner, "as-1", null, B);
        rule("log").resolve("pdf", learner, "as-1", registeredThrough(""), null);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> given = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc, times(3)).queryForObject(sql.capture(), given.capture(), any(RowMapper.class));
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
        assertThat(sql).isEqualTo("WITH report AS MATERIALIZED (SELECT COALESCE("
                + " (" + ofTheTest + "aim.institute_id = :registrationInstitute AND aim.assessment_id = :assessmentId LIMIT 1),"
                + " (" + ofTheTest + "aim.institute_id = :namedInstitute AND aim.assessment_id = :assessmentId LIMIT 1),"
                + " (" + ofTheTest + "aim.assessment_id = :assessmentId LIMIT 1)) AS institute_id)"
                // Another institute of the test is looked for only when the named one was found and is not the registration's.
                + " SELECT report.institute_id, CASE WHEN report.institute_id = :namedInstitute"
                + " AND report.institute_id IS DISTINCT FROM :registrationInstitute"
                + " THEN EXISTS (SELECT 1 FROM assessment_institute_mapping aim"
                + " WHERE aim.assessment_id = :assessmentId AND aim.institute_id <> :namedInstitute)"
                + " ELSE FALSE END AS chosen_by_request FROM report");
    }

    // ---- the settings of the report, in enforce mode ----

    @Test
    void theSettingsAreThoseOfTheInstituteFoundAndEachIsReadOnceWhenAskedFor() {
        testBelongsTo(A);
        ReportOptions noAnswers = new ReportOptions(true, true, false, true);
        when(profiles.ownReportOptionsOrThrow("as-1")).thenReturn(noAnswers);
        ReportInstitute.Report report = rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B);
        verifyNoInteractions(profiles);
        for (int i = 0; i < 3; i++) {
            assertThat(report.settings().options()).isEqualTo(noAnswers);
            assertThat(report.settings().solutionsHeld()).isFalse();
            assertThat(report.settings().profile()).isNull();
        }
        verify(profiles, times(1)).solutionsHeldOrThrow("as-1");
        verify(profiles, times(1)).ownReportOptionsOrThrow("as-1");
        verify(profiles, times(1)).resolveOrThrow("as-1", A);
        verifyNoMoreInteractions(profiles);
        assertThat(lines.of(MISMATCH)).containsExactly(line(B, A, "enforce", "registration"));
    }

    @Test
    void settingsThatCannotBeReadHideEveryQuestionAndTheLineSaysSo() {
        testBelongsTo(A);
        String settingsUnknown = line(B, A, "enforce", "settings_unknown");
        List<Runnable> broken = List.of(
                () -> when(profiles.solutionsHeldOrThrow("as-1")).thenThrow(new QueryTimeoutException("timeout")),
                () -> when(profiles.ownReportOptionsOrThrow("as-1")).thenThrow(new QueryTimeoutException("timeout")),
                () -> when(profiles.resolveOrThrow("as-1", A)).thenThrow(new QueryTimeoutException("timeout")));
        for (Runnable fails : broken) {
            reset(profiles);
            fails.run();
            lines.clear();
            ReportInstitute.Report report = rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B);
            assertThat(report.institute()).isEqualTo(A);
            // Nothing is written before the settings are asked for.
            assertThat(lines.of(MISMATCH)).containsExactly(line(B, A, "enforce", "registration"));
            assertThat(report.settings().options()).isEqualTo(ReportOptions.HELD);
            assertThat(lines.atLevel(Level.WARN)).containsExactly(line(B, A, "enforce", "registration"),
                    "assessment.report-institute.mode could not be decided: QueryTimeoutException", settingsUnknown);
        }
        // The same request with settings that can be read shows what they say.
        reset(profiles);
        lines.clear();
        assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B).settings().options())
                .isEqualTo(ReportOptions.ALL);
        assertThat(lines.of(MISMATCH)).containsExactly(line(B, A, "enforce", "registration"));
    }

    @Test
    void theLineAboutTheSettingsIsWrittenOnceInTenMinutesToo() {
        testBelongsTo(A);
        when(profiles.ownReportOptionsOrThrow("as-1")).thenThrow(new QueryTimeoutException("timeout"));
        AtomicLong nanos = new AtomicLong();
        ReportInstitute rule = new ReportInstitute("enforce", jdbc, profiles, new ReportRuleLines(nanos::get));
        for (int i = 0; i < 30; i++) {
            assertThat(rule.resolve("detail", learner, "as-1", registeredThrough(A), A).settings().options())
                    .isEqualTo(ReportOptions.HELD);
        }
        assertThat(lines.of(MISMATCH)).containsExactly(line(A, A, "enforce", "settings_unknown"));
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        rule.resolve("detail", learner, "as-1", registeredThrough(A), A).settings().options();
        assertThat(lines.of(MISMATCH)).hasSize(2);
    }

    @Test
    void aReadThatFailsChangesNothingAndIsWrittenAsUnknown() {
        theReadFails();
        for (String mode : new String[] {"log", "enforce"}) {
            lines.clear();
            assertThat(rule(mode).resolve("comparison", learner, "as-1", registeredThrough(A), B).institute()).isEqualTo(B);
            assertThat(lines.atLevel(Level.WARN)).containsExactly(
                    "assessment.report-institute.mode could not be decided: QueryTimeoutException",
                    MISMATCH + " route=comparison user=u-1 assessment=as-1 named_institute=" + B
                            + " report_institute=none mode=" + mode + " reason=unknown");
        }
        // The same request with a read that works is decided.
        testBelongsTo(A);
        assertThat(rule("enforce").resolve("comparison", learner, "as-1", registeredThrough(A), B).institute()).isEqualTo(A);
    }

    @Test
    void theProfileOfAnInstituteThatIsOnlyNamedSaysNothingAboutWhatTheReportShows() {
        theReadFails();
        // Log: the report reads its settings itself, as today.
        assertThat(rule("log").resolve("detail", learner, "as-1", registeredThrough(A), B).settings()).isNull();
        // Enforce, a test with options of its own: they decide.
        ReportOptions noAnswers = new ReportOptions(true, true, false, true);
        when(profiles.ownReportOptionsOrThrow("as-1")).thenReturn(noAnswers);
        assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B).settings().options())
                .isEqualTo(noAnswers);
        // A test that follows its institute, which was not found: nothing per question.
        when(profiles.ownReportOptionsOrThrow("as-1")).thenReturn(null);
        lines.clear();
        assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B).settings().options())
                .isEqualTo(ReportOptions.HELD);
        assertThat(lines.of(MISMATCH)).containsExactly(line(B, "none", "enforce", "unknown"),
                line(B, "none", "enforce", "settings_unknown"));
        // Its pages still go around the report.
        ReportProfileService.Profile pages = new ReportProfileService.Profile("p-1", B, "Pages", null, true);
        when(profiles.resolveOrThrow("as-1", B)).thenReturn(pages);
        assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B).settings().profile())
                .isEqualTo(pages);
    }

    @Test
    void aPlatformSuperAdminKeepsTheInstituteNamedAndNothingIsRead() {
        testBelongsTo(A);
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : new String[] {"log", "enforce"}) {
                assertThat(rule(mode).resolve("detail", learner, "as-1", registeredThrough(A), B)).as(mode)
                        .isEqualTo(new ReportInstitute.Report(B, null));
            }
        }
        verifyNoInteractions(jdbc);
        assertThat(lines.of(MISMATCH)).isEmpty();
        // The same person off the allowlist is a learner.
        assertThat(rule("enforce").resolve("detail", learner, "as-1", registeredThrough(A), B).institute()).isEqualTo(A);
        assertThat(lines.of(MISMATCH)).hasSize(1);
    }

    @Test
    void aRequestWithoutACallerKeepsTheInstituteNamed() {
        testBelongsTo(A);
        assertThat(rule("enforce").resolve("detail", null, "as-1", registeredThrough(A), B))
                .isEqualTo(new ReportInstitute.Report(B, null));
        verifyNoInteractions(jdbc);
        assertThat(lines.of(MISMATCH)).isEmpty();
    }

    @Test
    void theLineIsWrittenOnceInTenMinutesForACallerTestRouteAndReason() {
        testBelongsTo(A);
        AtomicLong nanos = new AtomicLong();
        ReportInstitute rule = new ReportInstitute("enforce", jdbc, profiles, new ReportRuleLines(nanos::get));
        for (int i = 0; i < 30; i++) {
            assertThat(rule.resolve("detail", learner, "as-1", registeredThrough(A), B).institute()).isEqualTo(A);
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
            assertThat(rule.resolve("ai-pdf", learner, "as-" + i, null, B).institute()).isEqualTo(B);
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
