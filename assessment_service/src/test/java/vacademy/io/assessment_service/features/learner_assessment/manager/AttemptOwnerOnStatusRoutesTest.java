package vacademy.io.assessment_service.features.learner_assessment.manager;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptOwnerRule;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.A;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.B;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.FORBIDDEN;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.SAVED;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.SENT;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.token;

/**
 * Saving, handing in and reopening an attempt, from the filter to the last write. Each case is
 * one set of registration rows and one token, sent to the three routes in every mode. The
 * column "today" is written by hand: the answer of a request whose caller is the newest row
 * with the token's username. Off and log mode must equal it; enforce mode goes by the token and
 * the attempt's own row.
 */
class AttemptOwnerOnStatusRoutesTest {

    private static final String[] ROUTES = {"update", "submit", "restart"};
    private static final String SUPER_ADMIN = "sa-1";
    private static final String UNTOUCHED = "status=LIVE attempt_data=" + SAVED
            + " submit_data=null handed_in=false result=null set=null evaluators=null";
    /** What a refused request reached: the filter's row lookup, token and activity note, and the attempt it asked for. */
    private static final Map<String, Integer> REFUSED_CALLS = Map.of(
            "registrations.findTopByUserNameAndInstituteId", 1, "token.read", 6, "activity.logUserActivity", 1,
            "activity.createOrUpdateSession", 1, "attempts.findById", 1);

    private ListAppender<ILoggingEvent> ruleLog;
    private ListAppender<ILoggingEvent> managerLog;
    private Logger ruleLogger;
    private Logger managerLogger;

    @BeforeEach
    void captureLogs() {
        ruleLogger = (Logger) LoggerFactory.getLogger(AttemptOwnerRule.class);
        ruleLog = new ListAppender<>();
        ruleLog.start();
        ruleLogger.addAppender(ruleLog);
        managerLogger = (Logger) LoggerFactory.getLogger(LearnerAssessmentAttemptStatusManager.class);
        managerLog = new ListAppender<>();
        managerLog.start();
        managerLogger.addAppender(managerLog);
    }

    @AfterEach
    void releaseLogs() {
        ruleLogger.detachAppender(ruleLog);
        managerLogger.detachAppender(managerLog);
    }

    /** What one request did. */
    private record Seen(String answer, String stored, List<String> effects, Map<String, Integer> calls,
                        List<String> lines, List<String> blocked) {
    }

    /** One request in a world built for it: the rows, the mode, the token and the institute header. */
    private Seen send(Consumer<AttemptRoutes> rows, String mode, String nameOnOwnRow, String route, String token,
                      String clientId) {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            rows.accept(routes);
            routes.ownerRule(mode, nameOnOwnRow);
            ruleLog.list.clear();
            managerLog.list.clear();
            String answer = switch (route) {
                case "update" -> routes.update(token, clientId, "attempt-1");
                case "submit" -> routes.submit(token, clientId, "attempt-1");
                default -> routes.restart(token, clientId, "attempt-1");
            };
            return new Seen(answer, AttemptRoutes.stored(routes.attempts.get("attempt-1")), routes.effects(),
                    routes.calls(),
                    ruleLog.list.stream().filter(event -> event.getLevel() == Level.WARN)
                            .map(ILoggingEvent::getFormattedMessage).toList(),
                    managerLog.list.stream().map(ILoggingEvent::getFormattedMessage)
                            .filter(line -> line.startsWith("Blocked cross-user")).toList());
        } finally {
            routes.close();
        }
    }

    // ---- the column "today", written by hand ----

    private static String answerOfAPass(String route) {
        return switch (route) {
            case "update" -> "200 saved max_time_minutes=60 announcements=[] duration=[] control=[]";
            case "submit" -> "200 Done";
            // The answers stored for the attempt are read back to the caller.
            default -> "200 reopened attempt_data=" + SAVED;
        };
    }

    private static String storedAfterAPass(String route) {
        return switch (route) {
            case "update" -> "status=LIVE attempt_data=" + SENT
                    + " submit_data=null handed_in=false result=null set=null evaluators=null";
            case "submit" -> "status=ENDED attempt_data=" + SENT + " submit_data=" + SENT
                    + " handed_in=true result=PENDING set=null evaluators=null";
            default -> UNTOUCHED;
        };
    }

    private static List<String> effectsOfAPass(String route) {
        return switch (route) {
            case "update" -> List.of("attemptService.saveRunningAttempt",
                    "attemptService.updateStudentAttemptWithTotalAfterMarksCalculationAsync");
            case "submit" -> List.of("attemptService.updateStudentAttempt", "events.publishAssessmentEnd",
                    "attemptService.updateStudentAttemptResultAfterMarksCalculationAsync",
                    "attemptService.keepOnlyToRead", "analytics.sendAssessmentDataForAnalysisAsync",
                    "aiEvaluation.enqueueIfEnabled");
            default -> List.of("restart.getNewDurationForAssessment");
        };
    }

    private static void assertPassed(Seen seen, String route, String at) {
        assertThat(seen.answer()).as(at).isEqualTo(answerOfAPass(route));
        assertThat(seen.stored()).as(at).isEqualTo(storedAfterAPass(route));
        assertThat(seen.effects()).as(at).isEqualTo(effectsOfAPass(route));
    }

    /** Refused as a caller of another learner's attempt is: nothing read back, stored, marked or queued. */
    private static void assertRefused(Seen seen, String at) {
        assertThat(seen.answer()).as(at).isEqualTo(FORBIDDEN);
        assertThat(seen.stored()).as(at).isEqualTo(UNTOUCHED);
        assertThat(seen.effects()).as(at).isEmpty();
        assertThat(seen.calls()).as(at).isEqualTo(REFUSED_CALLS);
    }

    private static String line(String route, String fields, String header, String mode) {
        return "ATTEMPT_IDENTITY_MISMATCH route=" + route + " attempt=attempt-1 " + fields + " header_institute="
                + header + " attempt_institute=" + A + " mode=" + mode + " app=none";
    }

    /** The lines of one request: the mismatch, and the pass of a caller who is not the owner. */
    private static List<String> lines(String route, String fields, String staffCaller, String header, String mode) {
        List<String> lines = new ArrayList<>();
        if (fields != null) {
            lines.add(line(route, fields, header, mode));
        }
        if (staffCaller != null) {
            lines.add("ATTEMPT_STAFF_BRANCH_USED operation=" + ("update".equals(route) ? "status-update" : route)
                    + " attempt=attempt-1 caller=" + staffCaller + " header_institute=" + header
                    + " attempt_institute=" + A + " same_institute=unknown mode=" + mode
                    + " reason=super_admin app=none");
        }
        return lines;
    }

    private void assertCase(Consumer<AttemptRoutes> rows, String token, String clientId, boolean today,
                            boolean enforced, boolean enforcedNameRefuse, String fields) {
        assertCase(rows, token, clientId, today, enforced, enforcedNameRefuse, fields, null, null);
    }

    /**
     * One case on the three routes, in every mode.
     *
     * @param today              true = the request passes by the row found for the token's username
     * @param enforced           true = it passes in enforce mode
     * @param enforcedNameRefuse true = it passes in enforce mode with name-on-own-row=refuse
     * @param fields             the fields of the line between the attempt and the institutes; null = no line
     * @param staffToday         who passes today without being the owner, by the row found; null = nobody
     * @param staffEnforced      who passes in enforce mode without being the owner; null = nobody
     */
    private void assertCase(Consumer<AttemptRoutes> rows, String token, String clientId, boolean today,
                            boolean enforced, boolean enforcedNameRefuse, String fields, String staffToday,
                            String staffEnforced) {
        for (String route : ROUTES) {
            // Off and log mode answer and store exactly what the column "today" says.
            for (String name : new String[] {"allow", "refuse"}) {
                Seen off = send(rows, "off", name, route, token, clientId);
                Seen log = send(rows, "log", name, route, token, clientId);
                if (today) {
                    assertPassed(off, route, "off " + route);
                    assertPassed(log, route, "log " + route);
                } else {
                    assertRefused(off, "off " + route);
                    assertRefused(log, "log " + route);
                }
                assertThat(log.answer()).as(route).isEqualTo(off.answer());
                assertThat(log.stored()).as(route).isEqualTo(off.stored());
                assertThat(log.effects()).as(route).isEqualTo(off.effects());
                assertThat(log.calls()).as(route).isEqualTo(off.calls());
                assertThat(log.blocked()).as(route).isEqualTo(off.blocked()).hasSize(today ? 0 : 1);
                assertThat(off.lines()).as("off " + route).isEmpty();
                assertThat(log.lines()).as("log " + route)
                        .isEqualTo(lines(route, fields, staffToday, clientId, "log"));
            }

            Seen enforce = send(rows, "enforce", "allow", route, token, clientId);
            if (enforced) {
                assertPassed(enforce, route, "enforce " + route);
            } else {
                assertRefused(enforce, "enforce " + route);
            }
            assertThat(enforce.lines()).as("enforce " + route)
                    .isEqualTo(lines(route, fields, staffEnforced, clientId, "enforce"));

            Seen nameRefused = send(rows, "enforce", "refuse", route, token, clientId);
            if (enforcedNameRefuse) {
                assertPassed(nameRefused, route, "enforce, name refused " + route);
            } else {
                assertRefused(nameRefused, "enforce, name refused " + route);
            }
            assertThat(nameRefused.lines()).as("enforce, name refused " + route)
                    .isEqualTo(lines(route, fields, staffEnforced, clientId, "enforce"));
        }
    }

    // ---- the cases ----

    @Test
    void theLearnerSavesHandsInAndReopensTheirOwnAttemptInEveryMode() {
        assertCase(routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            routes.attempt("attempt-1", own, "LIVE");
        }, token("u-own", "amy"), A, true, true, true, null);
    }

    @Test
    void aGuardianWhoViewsTheAppAsTheirChildPassesAsTheChild() {
        // The app holds a token issued for the child: the child's user id and username.
        assertCase(routes -> {
            routes.row("reg-guardian", "guardian", "u-guardian", A);
            AssessmentUserRegistration child = routes.row("reg-child", "child", "u-child", A);
            routes.attempt("attempt-1", child, "LIVE");
        }, token("u-child", "child"), A, true, true, true, null);
    }

    @Test
    void aNewerRowWithTheCallersNameDoesNotDecideInEnforceMode() {
        assertCase(routes -> {
            AssessmentUserRegistration bob = routes.row("reg-bob", "bob", "u-bob", A);
            routes.attempt("attempt-1", bob, "LIVE");
            routes.row("reg-cara", "cara", "u-cara", A);
            routes.row("reg-newer", "cara", "u-bob", A);
        }, token("u-cara", "cara"), A, true, false, false,
                "basis=neither today=pass token_user=u-cara registration_user=u-bob row_user=u-bob"
                        + " own_row=false");
    }

    @Test
    void theUserIdOfTheRowFoundGivesNoStaffPassInEnforceMode() {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(SUPER_ADMIN)).thenReturn(true);
            assertCase(routes -> {
                AssessmentUserRegistration bob = routes.row("reg-bob", "bob", "u-bob", A);
                routes.attempt("attempt-1", bob, "LIVE");
                routes.row("reg-newer", "cara", SUPER_ADMIN, A);
            }, token("u-cara", "cara"), A, true, false, false,
                    "basis=neither today=pass token_user=u-cara registration_user=u-bob row_user=sa-1"
                            + " own_row=false", SUPER_ADMIN, null);
        }
    }

    @Test
    void aPlatformSuperAdminByTheTokenKeepsPassing() {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(SUPER_ADMIN)).thenReturn(true);
            assertCase(routes -> {
                AssessmentUserRegistration learner = routes.row("reg-bob", "bob", "u-bob", A);
                routes.attempt("attempt-1", learner, "LIVE");
                routes.row("reg-root", "root", SUPER_ADMIN, A);
            }, token(SUPER_ADMIN, "root"), A, true, true, true,
                    "basis=neither today=pass token_user=sa-1 registration_user=u-bob row_user=sa-1"
                            + " own_row=false", SUPER_ADMIN, SUPER_ADMIN);
        }
    }

    @Test
    void aLearnerWhoseOwnRowCarriesAnEarlierIdPassesByTheNameUntilThatIsRefused() {
        assertCase(routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-earlier", A);
            routes.attempt("attempt-1", own, "LIVE");
        }, token("u-now", "amy"), A, true, true, false,
                "basis=name_own_row today=pass token_user=u-now registration_user=u-earlier row_user=u-earlier"
                        + " own_row=true");
    }

    @Test
    void aTokenWithoutAUserIdPassesByTheNameOnTheOwnRow() {
        assertCase(routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            routes.attempt("attempt-1", own, "LIVE");
        }, token(null, "amy"), A, true, true, false,
                "basis=name_own_row today=pass token_user=none registration_user=u-own row_user=u-own own_row=true");
    }

    @Test
    void aLearnerWhoseOwnRowCarriesAnotherNamePassesByTheId() {
        for (String odd : new String[] {"ROLL-17", "", " ", null}) {
            assertCase(routes -> {
                AssessmentUserRegistration own = routes.row("reg-own", odd, "u-own", A);
                routes.attempt("attempt-1", own, "LIVE");
                // The row the request is found by: another registration of the same learner.
                routes.row("reg-other", "amy", "u-own", A);
            }, token("u-own", "amy"), A, true, true, true, null);
        }
    }

    @Test
    void aLearnerWhoseNameIsOnNoRowOfTheInstituteIsTurnedAwayByTheFilterInEveryMode() {
        Consumer<AttemptRoutes> rows = routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "ROLL-17", "u-own", A);
            routes.attempt("attempt-1", own, "LIVE");
            routes.row("reg-other", "Amy", "u-own", A);
            routes.row("reg-elsewhere", "amy", "u-own", B);
        };
        for (String route : ROUTES) {
            for (String mode : new String[] {"off", "log", "enforce"}) {
                for (String clientId : new String[] {A, null, ""}) {
                    Seen seen = send(rows, mode, "refuse", route, token("u-own", "amy"), clientId);
                    String at = mode + " " + route + " " + clientId;
                    assertThat(seen.answer()).as(at).isEqualTo("filter: InvalidTokenException: Invalid Token");
                    assertThat(seen.stored()).as(at).isEqualTo(UNTOUCHED);
                    assertThat(seen.effects()).as(at).isEmpty();
                    assertThat(seen.lines()).as(at).isEmpty();
                    // The request ends in the filter: three readings of the token, one row lookup.
                    assertThat(seen.calls()).as(at).isEqualTo(
                            Map.of("registrations.findTopByUserNameAndInstituteId", 1, "token.read", 3));
                }
            }
        }
    }

    @Test
    void aLearnerWhoseNewestRowCarriesAnotherIdIsLetInByEnforceMode() {
        assertCase(routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            routes.attempt("attempt-1", own, "LIVE");
            routes.row("reg-newer", "amy", "u-foreign", A);
        }, token("u-own", "amy"), A, false, true, true,
                "basis=id today=refuse token_user=u-own registration_user=u-own row_user=u-foreign own_row=false");
    }

    @Test
    void anotherLearnersAttemptIsRefusedInEveryMode() {
        assertCase(routes -> {
            AssessmentUserRegistration bob = routes.row("reg-bob", "bob", "u-bob", A);
            routes.attempt("attempt-1", bob, "LIVE");
            routes.row("reg-cara", "cara", "u-cara", A);
        }, token("u-cara", "cara"), A, false, false, false,
                "basis=neither today=refuse token_user=u-cara registration_user=u-bob row_user=u-cara"
                        + " own_row=false");
    }

    @Test
    void aLearnerSignedInToAnotherInstituteIsJudgedByTheRowFoundThereUntilEnforceMode() {
        // The same learner is registered there too, under the same id: the id decides in every mode.
        assertCase(routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            routes.attempt("attempt-1", own, "LIVE");
            routes.row("reg-there", "amy", "u-own", B);
        }, token("u-own", "amy"), B, true, true, true, null);

        // Somebody else carries the name there: the request is refused until the token decides.
        assertCase(routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
            routes.attempt("attempt-1", own, "LIVE");
            routes.row("reg-there", "amy", "u-somebody", B);
        }, token("u-own", "amy"), B, false, true, true,
                "basis=id today=refuse token_user=u-own registration_user=u-own row_user=u-somebody own_row=false");

        // The other way round: the name there belongs to the caller, the attempt to somebody of the same name.
        assertCase(routes -> {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-somebody", A);
            routes.attempt("attempt-1", own, "LIVE");
            routes.row("reg-there", "amy", "u-caller", B);
        }, token("u-caller", "amy"), B, false, true, false,
                "basis=name_own_row today=refuse token_user=u-caller registration_user=u-somebody row_user=u-caller"
                        + " own_row=false");
    }

    @Test
    void theRefusalOfARowThatDoesNotPassIsLoggedAsItIsWithoutTheRule() {
        Consumer<AttemptRoutes> rows = routes -> {
            AssessmentUserRegistration bob = routes.row("reg-bob", "bob", "u-bob", A);
            routes.attempt("attempt-1", bob, "LIVE");
            routes.row("reg-cara", "cara", "u-cara", A);
        };
        for (String mode : new String[] {"off", "log", "enforce"}) {
            assertThat(send(rows, mode, "allow", "update", token("u-cara", "cara"), A).blocked()).as(mode)
                    .containsExactly("Blocked cross-user attempt access during status-update: attemptId=attempt-1,"
                            + " ownerUserId=u-bob, callerUserId=u-cara");
        }
        // A request refused by the rule alone has the rule's own line, written once per ten minutes.
        Consumer<AttemptRoutes> newer = routes -> {
            AssessmentUserRegistration bob = routes.row("reg-bob", "bob", "u-bob", A);
            routes.attempt("attempt-1", bob, "LIVE");
            routes.row("reg-newer", "cara", "u-bob", A);
        };
        Seen refused = send(newer, "enforce", "allow", "update", token("u-cara", "cara"), A);
        assertThat(refused.answer()).isEqualTo(FORBIDDEN);
        assertThat(refused.blocked()).isEmpty();
        assertThat(refused.lines()).hasSize(1);
    }

    @Test
    void manySavesOfOneAttemptWriteOneLine() {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-earlier", A);
            routes.attempt("attempt-1", own, "LIVE");
            routes.ownerRule("log");
            ruleLog.list.clear();
            for (int save = 0; save < 40; save++) {
                assertThat(routes.update(token("u-now", "amy"), A, "attempt-1")).startsWith("200 saved");
            }
            assertThat(ruleLog.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(line("update",
                    "basis=name_own_row today=pass token_user=u-now registration_user=u-earlier row_user=u-earlier"
                            + " own_row=true", A, "log"));
        } finally {
            routes.close();
        }
    }
}
