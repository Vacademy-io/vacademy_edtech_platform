package vacademy.io.assessment_service.features.assessment.service.aireport;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportSettingsRows.Read;
import vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The report settings of a request that has to know they were read: what {@link ReportProfileService}
 * says as long as they can be read, nothing per question when they cannot, each read once.
 */
class ReportSettingsTest {

    private static final String HIDES_ANSWERS = "{\"report_options\": {\"show_correct_answer\": false}}";
    private static final ReportOptions NO_ANSWERS = new ReportOptions(true, true, false, true);

    private final ReportSettingsRows rows = new ReportSettingsRows();
    private final ReportProfileService profiles = new ReportProfileService(rows.jdbc);
    private final List<RuntimeException> unread = new ArrayList<>();

    private ReportSettings settings(String institute, boolean instituteFound) {
        return new ReportSettings(profiles, "as-1", institute, instituteFound, unread::add);
    }

    private ReportSettings settings() {
        return settings("inst-a", true);
    }

    /** A new reader of the same rows, which has kept nothing. */
    private ReportProfileService anotherReader() {
        return new ReportProfileService(rows.jdbc);
    }

    // ---- everything can be read ----

    private record Stored(String what, boolean held, String own, String linked, String institute, ReportOptions shown) {
    }

    @Test
    void theyAreWhatTheReportProfileServiceSaysAsLongAsTheyCanBeRead() {
        rows.profile("p-default", "inst-a", HIDES_ANSWERS, true)
                .profile("p-linked", "inst-a", "{\"report_options\": {\"question_wise\": \"HIDE\"}}", false)
                .profile("p-other", "inst-b", "{\"report_options\": {\"show_explanation\": false}}", false);
        List<Stored> table = List.of(
                new Stored("the default profile", false, null, null, "inst-a", NO_ANSWERS),
                new Stored("an institute without a profile", false, null, null, "inst-b", ReportOptions.ALL),
                new Stored("a linked profile", false, null, "p-linked", "inst-a", new ReportOptions(false, true, true, true)),
                new Stored("a profile of another institute", false, null, "p-other", "inst-a", ReportOptions.ALL),
                new Stored("no profile for this test", false, null, ReportProfileService.NONE, "inst-a", ReportOptions.ALL),
                new Stored("options of its own", false, "{\"show_explanation\": false}", "p-linked", "inst-a",
                        new ReportOptions(true, true, true, false)),
                new Stored("own options without a switch", false, "{\"ai_report\": false}", null, "inst-a", NO_ANSWERS),
                new Stored("held", true, "{\"show_explanation\": true}", "p-linked", "inst-a", ReportOptions.HELD));
        for (Stored s : table) {
            rows.held = s.held();
            rows.ownOptions = s.own();
            rows.linked = s.linked();
            assertThat(settings(s.institute(), true).options()).as(s.what()).isEqualTo(s.shown())
                    .isEqualTo(profiles.reportOptions("as-1", s.institute()));
            assertThat(settings(s.institute(), true).solutionsHeld()).as(s.what()).isEqualTo(s.held())
                    .isEqualTo(profiles.solutionsHeld("as-1"));
            assertThat(settings(s.institute(), true).profile()).as(s.what())
                    .isEqualTo(profiles.resolve("as-1", s.institute()));
        }
        assertThat(unread).isEmpty();
    }

    @Test
    void eachIsReadOnceAndOnlyWhenItDecides() {
        rows.profile("p-default", "inst-a", HIDES_ANSWERS, true);
        ReportSettings settings = settings();
        assertThat(rows.takeReads()).isEmpty();
        for (int i = 0; i < 3; i++) {
            assertThat(settings.options()).isEqualTo(NO_ANSWERS);
            assertThat(settings.solutionsHeld()).isFalse();
            assertThat(settings.profile()).isNotNull();
        }
        assertThat(rows.takeReads()).containsExactly(Read.HOLD, Read.OWN_OPTIONS, Read.LINK, Read.DEFAULT_PROFILE,
                Read.PROFILE_VERSION, Read.PROFILE);
        // The parsed profile is kept: another request reads its version only.
        settings().options();
        assertThat(rows.takeReads()).doesNotContain(Read.PROFILE);

        // Options of the test's own, or held solutions: the profile is not read for what is shown.
        rows.ownOptions = "{\"show_correct_answer\": true}";
        assertThat(settings().options()).isEqualTo(ReportOptions.ALL);
        assertThat(rows.takeReads()).containsExactly(Read.HOLD, Read.OWN_OPTIONS);
        rows.held = true;
        assertThat(settings().options()).isEqualTo(ReportOptions.HELD);
        assertThat(rows.takeReads()).containsExactly(Read.HOLD);
        assertThat(unread).isEmpty();
    }

    // ---- a read fails ----

    @Test
    void whatCannotBeReadHidesEveryQuestion() {
        rows.profile("p-default", "inst-a", "{}", true);
        for (Read read : Read.values()) {
            rows.fails = read;
            unread.clear();
            ReportSettings settings = new ReportSettings(anotherReader(), "as-1", "inst-a", true, unread::add);
            for (int i = 0; i < 3; i++) {
                assertThat(settings.options()).as("without " + read).isEqualTo(ReportOptions.HELD);
            }
            // The flashcards wait only when the hold itself is not known.
            assertThat(settings.solutionsHeld()).as("without " + read).isEqualTo(read == Read.HOLD);
            assertThat(unread).as("without " + read).hasSize(1).first().isInstanceOf(QueryTimeoutException.class);
            // The report keeps its pages when they do not depend on what failed.
            boolean ofTheProfile = read != Read.HOLD && read != Read.OWN_OPTIONS;
            assertThat(settings.profile() == null).as("without " + read).isEqualTo(ofTheProfile);
            assertThat(unread).as("without " + read).hasSize(1);
        }
        // With every read the same test shows everything.
        rows.fails = null;
        unread.clear();
        assertThat(settings().options()).isEqualTo(ReportOptions.ALL);
        assertThat(unread).isEmpty();
    }

    @Test
    void whatIsStoredButCannotBeParsedHidesEveryQuestion() {
        rows.ownOptions = "{\"show_correct_answer\"";
        assertThat(settings().options()).isEqualTo(ReportOptions.HELD);
        assertThat(unread).hasSize(1);
        rows.ownOptions = null;
        rows.profile("p-default", "inst-a", "not json", true);
        assertThat(settings().options()).isEqualTo(ReportOptions.HELD);
        assertThat(unread).hasSize(2);
        rows.profile("p-default", "inst-a", HIDES_ANSWERS, true);
        assertThat(settings().options()).isEqualTo(NO_ANSWERS);
        assertThat(unread).hasSize(2);
    }

    @Test
    void aFailureThatDecidesNothingHidesNothing() {
        // The solutions are held, or the test has options of its own: the profile's reads play no part.
        rows.fails = Read.LINK;
        rows.ownOptions = "{\"show_correct_answer\": false}";
        ReportSettings settings = settings();
        assertThat(settings.profile()).isNull();
        assertThat(settings.options()).isEqualTo(NO_ANSWERS);
        rows.held = true;
        assertThat(settings().options()).isEqualTo(ReportOptions.HELD);
        assertThat(unread).isEmpty();
        // Without them the same failure hides.
        rows.held = false;
        rows.ownOptions = null;
        assertThat(settings().options()).isEqualTo(ReportOptions.HELD);
        assertThat(unread).hasSize(1);
    }

    @Test
    void aProfileReadFirstForItsPagesCountsAsUnreadForTheOptionsToo() {
        rows.profile("p-default", "inst-a", "{}", true);
        rows.fails = Read.DEFAULT_PROFILE;
        ReportSettings settings = settings();
        // The download asks for the pages first.
        assertThat(settings.profile()).isNull();
        assertThat(unread).isEmpty();
        assertThat(settings.options()).isEqualTo(ReportOptions.HELD);
        assertThat(unread).hasSize(1);
        assertThat(rows.takeReads()).containsExactly(Read.LINK, Read.DEFAULT_PROFILE, Read.HOLD, Read.OWN_OPTIONS);
    }

    @Test
    void anInstituteThatIsOnlyAGuessGivesPagesButNoOptions() {
        rows.profile("p-default", "inst-a", "{\"before\": [{\"type\": \"TEMPLATE\"}]}", true);
        ReportSettings guess = settings("inst-a", false);
        assertThat(guess.profile().hasPages()).isTrue();
        assertThat(guess.options()).isEqualTo(ReportOptions.HELD);
        assertThat(unread).hasSize(1);
        // The same institute, found: its profile hides nothing.
        assertThat(settings("inst-a", true).options()).isEqualTo(ReportOptions.ALL);
        // Options of the test's own do not depend on the institute.
        rows.ownOptions = "{\"show_correct_answer\": false}";
        assertThat(settings("inst-a", false).options()).isEqualTo(NO_ANSWERS);
        assertThat(unread).hasSize(1);
    }

    // ---- the readers every other caller uses ----

    @Test
    void theOtherReadersStillShowEverythingWhenAReadFails() {
        rows.profile("p-default", "inst-a", HIDES_ANSWERS, true);
        for (Read read : Read.values()) {
            rows.fails = read;
            ReportProfileService reader = anotherReader();
            // Without the hold or the test's own options the profile still speaks; without the profile nothing hides.
            ReportOptions shown = read == Read.HOLD || read == Read.OWN_OPTIONS ? NO_ANSWERS : ReportOptions.ALL;
            assertThat(reader.reportOptions("as-1", "inst-a")).as("without " + read).isEqualTo(shown);
            assertThat(reader.hideQuestionWise("as-1", "inst-a")).as("without " + read).isFalse();
            assertThat(reader.solutionsHeld("as-1")).as("without " + read).isFalse();
            assertThat(reader.resolve("as-1", "inst-a") == null).as("without " + read)
                    .isEqualTo(read != Read.HOLD && read != Read.OWN_OPTIONS);
        }
        rows.fails = null;
        rows.profile("p-default", "inst-a", "not json", true);
        try (ReportRuleFixtures.Lines lines = new ReportRuleFixtures.Lines(ReportProfileService.class)) {
            assertThat(anotherReader().resolve("as-1", "inst-a")).isNull();
            assertThat(anotherReader().get("p-default", "inst-a")).isNull();
            // The line names the profile, however it was asked for.
            assertThat(lines.all()).hasSize(2).allSatisfy(line ->
                    assertThat(line).startsWith("[report-profile] profile p-default has unreadable config: "));
        }
        rows.ownOptions = "not json";
        assertThat(anotherReader().reportOptions("as-1", "inst-a")).isEqualTo(ReportOptions.ALL);
        // A profile asked for by its id says when it cannot be read; its parsing does not.
        rows.fails = Read.PROFILE_VERSION;
        assertThatThrownBy(() -> anotherReader().get("p-default", "inst-a")).isInstanceOf(QueryTimeoutException.class);
        // No test: nothing is read.
        rows.takeReads();
        assertThat(anotherReader().solutionsHeld(null)).isFalse();
        assertThat(rows.takeReads()).isEmpty();
    }
}
