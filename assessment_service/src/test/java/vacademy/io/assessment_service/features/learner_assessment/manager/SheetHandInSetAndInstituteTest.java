package vacademy.io.assessment_service.features.learner_assessment.manager;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptOwnerRule;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.A;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.B;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.EVERY_MAPPING;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.SENT;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.token;

/**
 * Handing in an uploaded sheet: the set the request names and the institute whose mapping of the
 * test assigns the evaluators. The column "today" is written by hand: any set found by the id is
 * linked, and the institute the request names decides. Off and log mode must equal it. Enforce
 * mode links a set of the test only and takes the mapping of the registration's institute first,
 * then the named institute's, then the test's own.
 */
class SheetHandInSetAndInstituteTest {

    private static final String[] MODES = {"off", "log", "enforce"};
    private static final String DONE = "200 Done";
    private static final String NO_MAPPING =
            "VacademyException: Failed to Submit: Failed To Convert: Institute Mapping not Found";
    private static final String C = "cccccccc-0000-4000-8000-00000000000c";
    private static final List<String> EFFECTS = List.of("attemptService.updateStudentAttempt",
            "questionMarks.createOrUpdateQuestionWiseMarksDataForManualAssessment");
    private static final String SET_LINE = "MANUAL_SUBMIT_SET_NOT_OF_TEST attempt=attempt-1 mode=<mode> app=none";
    private static final String INSTITUTE_LINE =
            "MANUAL_SUBMIT_INSTITUTE_DIFFERS attempt=attempt-1 mode=<mode> app=none";

    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void captureLines() {
        logger = (Logger) LoggerFactory.getLogger(AttemptOwnerRule.class);
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void releaseLines() {
        logger.detachAppender(log);
    }

    /** What one request did. */
    private record Seen(String answer, String stored, List<String> effects, List<String> mappingReads,
                        Map<String, Integer> otherCalls, List<String> lines) {
    }

    /** The learner's running attempt, registered under one institute, and the institutes the test is mapped to. */
    private static Consumer<AttemptRoutes> sheetOf(String registrationInstitute, String... mappedTo) {
        return routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", registrationInstitute);
            routes.attempt("attempt-1", own, "LIVE");
            for (String institute : mappedTo) {
                routes.mapping(institute, null);
            }
            routes.account(A, "amy", "u-own", "STUDENT");
            routes.account(A, "teacher", "u-teacher", "TEACHER");
        };
    }

    private Seen send(Consumer<AttemptRoutes> world, String mode, String token, String institute, String setId) {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            world.accept(routes);
            routes.ownerRule(mode);
            log.list.clear();
            String answer = routes.submitSheet(token, A, "attempt-1", institute, setId);
            Map<String, Integer> others = new TreeMap<>(routes.calls());
            others.keySet().removeIf(call -> call.startsWith("mappings."));
            return new Seen(answer, AttemptRoutes.stored(routes.attempts.get("attempt-1")), routes.effects(),
                    routes.mappingReads(), others,
                    log.list.stream().filter(event -> event.getLevel() == Level.WARN)
                            .map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            routes.close();
        }
    }

    private static String handedIn(String set) {
        return "status=ENDED attempt_data=" + SENT + " submit_data=" + SENT + " handed_in=true result=PENDING set="
                + set + " evaluators=null";
    }

    private static List<String> lines(String mode, String line) {
        return line == null || "off".equals(mode) ? List.of() : List.of(line.replace("<mode>", mode));
    }

    // ---- the set ----

    @Test
    void anIdThatNamesNoSetIsIgnoredInEveryMode() {
        // The app sends the id of the uploaded file in this place.
        for (String mode : MODES) {
            Seen seen = send(sheetOf(A, A), mode, token("u-own", "amy"), A, "file-1");
            assertThat(seen.answer()).as(mode).isEqualTo(DONE);
            assertThat(seen.stored()).as(mode).isEqualTo(handedIn(null));
            assertThat(seen.effects()).as(mode).isEqualTo(EFFECTS);
            assertThat(seen.otherCalls()).as(mode).containsEntry("sets.findById", 1);
            assertThat(seen.lines()).as(mode).isEmpty();
        }
    }

    @Test
    void aSetOfTheTestIsLinkedInEveryMode() {
        Consumer<AttemptRoutes> world = sheetOf(A, A).andThen(routes -> routes.set("set-1", routes.assessment));
        for (String mode : MODES) {
            Seen seen = send(world, mode, token("u-own", "amy"), A, "set-1");
            assertThat(seen.answer()).as(mode).isEqualTo(DONE);
            assertThat(seen.stored()).as(mode).isEqualTo(handedIn("set-1"));
            assertThat(seen.effects()).as(mode).isEqualTo(EFFECTS);
            assertThat(seen.lines()).as(mode).isEmpty();
        }
    }

    @Test
    void aSetOfAnotherTestIsNotLinkedInEnforceMode() {
        Consumer<AttemptRoutes> world = sheetOf(A, A).andThen(routes -> {
            Assessment another = new Assessment();
            another.setId("test-2");
            routes.set("set-x", another);
        });
        Seen off = send(world, "off", token("u-own", "amy"), A, "set-x");
        for (String mode : MODES) {
            Seen seen = send(world, mode, token("u-own", "amy"), A, "set-x");
            // The sheet is handed in either way; only the link to the set differs.
            assertThat(seen.answer()).as(mode).isEqualTo(DONE);
            assertThat(seen.stored()).as(mode).isEqualTo(handedIn("enforce".equals(mode) ? null : "set-x"));
            assertThat(seen.effects()).as(mode).isEqualTo(EFFECTS);
            assertThat(seen.otherCalls()).as(mode).isEqualTo(off.otherCalls());
            assertThat(seen.mappingReads()).as(mode).isEqualTo(off.mappingReads());
            assertThat(seen.lines()).as(mode).isEqualTo(lines(mode, SET_LINE));
        }
    }

    // ---- the institute ----

    /**
     * One hand-in in the three modes. The mapping of the named institute is read first in every
     * mode.
     *
     * @param today    the answer of off and log mode
     * @param enforced the answer of enforce mode
     * @param added    what log and enforce mode read after it: an institute's mapping, every mapping
     *                 of the test, or null for nothing
     * @param line     whether the line of this rule is written
     */
    private void assertInstitute(Consumer<AttemptRoutes> world, String named, String today, String enforced,
                                 String added, boolean line) {
        Seen off = send(world, "off", token("u-own", "amy"), named, "file-1");
        assertThat(off.answer()).isEqualTo(today);
        assertThat(off.effects()).isEqualTo(DONE.equals(today) ? EFFECTS : List.of());
        assertThat(off.mappingReads()).containsExactly(named);
        assertThat(off.lines()).isEmpty();
        List<String> reads = added == null ? List.of(named) : List.of(named, added);

        Seen log = send(world, "log", token("u-own", "amy"), named, "file-1");
        assertThat(log.answer()).isEqualTo(off.answer());
        assertThat(log.stored()).isEqualTo(off.stored());
        assertThat(log.effects()).isEqualTo(off.effects());
        assertThat(log.otherCalls()).isEqualTo(off.otherCalls());
        assertThat(log.mappingReads()).isEqualTo(reads);
        assertThat(log.lines()).isEqualTo(lines("log", line ? INSTITUTE_LINE : null));

        Seen enforce = send(world, "enforce", token("u-own", "amy"), named, "file-1");
        assertThat(enforce.answer()).isEqualTo(enforced);
        assertThat(enforce.effects()).isEqualTo(DONE.equals(enforced) ? EFFECTS : List.of());
        if (DONE.equals(enforced)) {
            assertThat(enforce.stored()).isEqualTo(handedIn(null));
        }
        if (enforced.equals(today)) {
            assertThat(enforce.otherCalls()).isEqualTo(off.otherCalls());
        }
        assertThat(enforce.mappingReads()).isEqualTo(reads);
        assertThat(enforce.lines()).isEqualTo(lines("enforce", line ? INSTITUTE_LINE : null));
    }

    /** The test's mapping to this institute holds a setting that cannot be read: a hand-in that uses it fails. */
    private static Consumer<AttemptRoutes> unreadable(String institute) {
        return routes -> routes.mapping(institute, "not a setting");
    }

    private static void assertUsesTheUnreadableSetting(Seen seen) {
        assertThat(seen.answer()).startsWith("VacademyException: Failed to Submit: Failed To Convert: Unrecognized token");
        assertThat(seen.effects()).isEmpty();
    }

    @Test
    void theInstituteOfTheRequestDecidesWhereItIsTheRegistrations() {
        assertInstitute(sheetOf(A, A), A, DONE, DONE, null, false);
        assertInstitute(sheetOf(A, A, B), A, DONE, DONE, null, false);
        assertInstitute(sheetOf(A, B, A), A, DONE, DONE, null, false);
        assertInstitute(sheetOf(A), A, NO_MAPPING, NO_MAPPING, EVERY_MAPPING, false);
    }

    @Test
    void whereTheTestIsMappedToTheRegistrationsInstituteThatMappingDecidesInEnforceMode() {
        // The request names another institute the test is mapped to.
        assertInstitute(sheetOf(A, A, B), B, DONE, DONE, A, true);
        // The request names an institute the test is not mapped to.
        assertInstitute(sheetOf(A, A), B, NO_MAPPING, DONE, EVERY_MAPPING, true);
        assertInstitute(sheetOf(A, A), "no-such-institute", NO_MAPPING, DONE, EVERY_MAPPING, true);
        assertInstitute(sheetOf(A, A), "", NO_MAPPING, DONE, EVERY_MAPPING, true);
    }

    @Test
    void theSettingThatAssignsTheEvaluatorsIsTheOneOfTheMappingThatDecides() {
        // Two mappings, and only the named institute's setting cannot be read.
        for (String mode : MODES) {
            Seen named = send(sheetOf(A, A).andThen(unreadable(B)), mode, token("u-own", "amy"), B, "file-1");
            if ("enforce".equals(mode)) {
                assertThat(named.answer()).isEqualTo(DONE);
                assertThat(named.stored()).isEqualTo(handedIn(null));
            } else {
                assertUsesTheUnreadableSetting(named);
            }
        }
        // The other way round: only the setting of the registration's institute cannot be read.
        for (String mode : MODES) {
            Seen registered = send(sheetOf(A, B).andThen(unreadable(A)), mode, token("u-own", "amy"), B, "file-1");
            if ("enforce".equals(mode)) {
                assertUsesTheUnreadableSetting(registered);
            } else {
                assertThat(registered.answer()).isEqualTo(DONE);
                assertThat(registered.stored()).isEqualTo(handedIn(null));
            }
        }
    }

    @Test
    void whereTheTestIsNotMappedToItTheTestsOwnMappingDecidesInEnforceMode() {
        // The named institute's mapping is one of the test's: it stays.
        assertInstitute(sheetOf(A, B), B, DONE, DONE, A, false);
        assertInstitute(sheetOf(A, C, B), B, DONE, DONE, A, false);
        // The test has another mapping only.
        assertInstitute(sheetOf(A, C), B, NO_MAPPING, DONE, EVERY_MAPPING, true);
        assertInstitute(sheetOf(A, C), A, NO_MAPPING, DONE, EVERY_MAPPING, true);
        // It has none: the hand-in ends as it does without the rule.
        assertInstitute(sheetOf(A), B, NO_MAPPING, NO_MAPPING, EVERY_MAPPING, false);
    }

    @Test
    void aRegistrationWithoutAnInstituteKeepsHandingInInEveryMode() {
        for (String none : new String[] {null, "", "  "}) {
            assertInstitute(sheetOf(none, A), A, DONE, DONE, null, false);
            assertInstitute(sheetOf(none, B, A), A, DONE, DONE, null, false);
            assertInstitute(sheetOf(none, A), B, NO_MAPPING, DONE, EVERY_MAPPING, true);
            assertInstitute(sheetOf(none), A, NO_MAPPING, NO_MAPPING, EVERY_MAPPING, false);
        }
    }

    @Test
    void aSheetHandedInAgainIsAnsweredWithoutReadingOrWritingInEveryMode() {
        Consumer<AttemptRoutes> world = sheetOf(A, A, B)
                .andThen(routes -> routes.attempts.get("attempt-1").setStatus("ENDED"));
        for (String mode : MODES) {
            Seen seen = send(world, mode, token("u-own", "amy"), B, "file-1");
            assertThat(seen.answer()).as(mode).isEqualTo("200 Already submitted");
            assertThat(seen.effects()).as(mode).isEmpty();
            assertThat(seen.mappingReads()).as(mode).isEmpty();
            assertThat(seen.lines()).as(mode).isEmpty();
        }
    }

    @Test
    void aHandInReadsAMappingOnceMoreAtMostAndNothingElse() {
        Seen same = send(sheetOf(A, A, B), "log", token("u-own", "amy"), A, "file-1");
        Seen differs = send(sheetOf(A, A, B), "log", token("u-own", "amy"), B, "file-1");
        // Everything but the mapping is read as often; the mapping once more, and only where the two differ.
        assertThat(differs.otherCalls()).isEqualTo(same.otherCalls());
        assertThat(same.mappingReads()).hasSize(1);
        assertThat(differs.mappingReads()).hasSize(2);
        assertThat(same.otherCalls()).doesNotContainKeys("records.refusal", "roles.activeRoles");

        // A caller who hands in for the learner by a staff authority is asked about the institute as well.
        Seen staff = send(sheetOf(A, A, B), "log", token("u-teacher", "teacher"), B, "file-1");
        assertThat(staff.answer()).isEqualTo(DONE);
        assertThat(staff.otherCalls()).containsEntry("records.refusal", 1);
        assertThat(staff.mappingReads()).hasSize(2);
        assertThat(staff.lines()).hasSize(2);
        assertThat(staff.lines().get(0)).startsWith("ATTEMPT_STAFF_BRANCH_USED operation=submitManualAssessment");
        assertThat(staff.lines().get(1)).isEqualTo(INSTITUTE_LINE.replace("<mode>", "log"));
    }
}
