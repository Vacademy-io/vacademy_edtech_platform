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

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.A;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.B;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.FORBIDDEN;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.SAVED;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.SENT;
import static vacademy.io.assessment_service.features.learner_assessment.manager.AttemptRoutes.token;

/**
 * Starting an attempt and handing in an uploaded sheet, for a caller who is not the learner the
 * attempt belongs to. The column "today" is written by hand: such a caller passes with a staff
 * authority of the institute they are signed in to. Off and log mode must equal it; enforce mode
 * also asks whether the attempt is of that institute and whether they are staff there by the
 * rule of the institute guard. Log mode writes what it knows of the same two questions and asks
 * no other service for them.
 */
class AttemptStaffBranchOnRoutesTest {

    private static final String[] MODES = {"off", "log", "enforce"};
    private static final String SUPER_ADMIN = "sa-1";
    /** The calls of the role lookup that can go to auth-service or admin_core. */
    private static final List<String> ASKING = List.of("roles.activeRoles", "roles.activeRolesByInstitute",
            "roles.learnersMayCreateCourses");

    private final ListAppender<ILoggingEvent> ruleLog = new ListAppender<>();
    private final ListAppender<ILoggingEvent> managerLog = new ListAppender<>();
    private Logger ruleLogger;
    private Logger managerLogger;

    @BeforeEach
    void captureLogs() {
        ruleLogger = (Logger) LoggerFactory.getLogger(AttemptOwnerRule.class);
        ruleLog.start();
        ruleLogger.addAppender(ruleLog);
        managerLogger = (Logger) LoggerFactory.getLogger(LearnerAssessmentAttemptStatusManager.class);
        managerLog.start();
        managerLogger.addAppender(managerLog);
    }

    @AfterEach
    void releaseLogs() {
        ruleLogger.detachAppender(ruleLog);
        managerLogger.detachAppender(managerLog);
    }

    /** What one request did. */
    private record Seen(String answer, String stored, List<String> effects, int instituteReads, int roleReads,
                        List<String> lines, int blocked) {
    }

    /** The learner amy and her attempt in institute A, and the people who may call for it. */
    private static void people(AttemptRoutes routes, String attemptStatus) {
        AssessmentUserRegistration own = routes.row("reg-own", "amy", "u-own", A);
        routes.attempt("attempt-1", own, attemptStatus);
        routes.mapping(A, null);
        routes.account(A, "amy", "u-own", "STUDENT");
        routes.account(A, "bob", "u-bob", "STUDENT");
        routes.account(A, "teacher", "u-teacher", "TEACHER");
        routes.account(B, "visitor", "u-visitor", "TEACHER");
        routes.account(A, "helper", "u-helper", "STUDENT", "TEACHER");
        routes.account(A, "root", SUPER_ADMIN);
    }

    private Seen send(String operation, Consumer<AttemptRoutes> more, String mode, String token, String clientId) {
        AttemptRoutes routes = new AttemptRoutes();
        try {
            people(routes, "start-assessment".equals(operation) ? "PREVIEW" : "LIVE");
            more.accept(routes);
            routes.ownerRule(mode);
            ruleLog.list.clear();
            managerLog.list.clear();
            String answer = "start-assessment".equals(operation) ? routes.start(token, clientId, "attempt-1")
                    : routes.submitSheet(token, clientId, "attempt-1", A, "file-1");
            return new Seen(answer, AttemptRoutes.stored(routes.attempts.get("attempt-1")), routes.effects(),
                    routes.calls().getOrDefault("records.refusal", 0),
                    ASKING.stream().mapToInt(call -> routes.calls().getOrDefault(call, 0)).sum(),
                    ruleLog.list.stream().filter(event -> event.getLevel() == Level.WARN)
                            .map(ILoggingEvent::getFormattedMessage).toList(),
                    (int) managerLog.list.stream().map(ILoggingEvent::getFormattedMessage)
                            .filter(line -> line.startsWith("Blocked cross-user")).count());
        } finally {
            routes.close();
        }
    }

    // ---- the column "today", written by hand ----

    private static void assertPassed(String operation, Seen seen, String at) {
        if ("start-assessment".equals(operation)) {
            assertThat(seen.answer()).as(at).isEqualTo("200 started attempt-1");
            assertThat(seen.stored()).as(at).isEqualTo("status=LIVE attempt_data=" + SAVED
                    + " submit_data=null handed_in=false result=null set=null evaluators=null");
            assertThat(seen.effects()).as(at).containsExactly("attempts.save");
        } else {
            assertThat(seen.answer()).as(at).isEqualTo("200 Done");
            assertThat(seen.stored()).as(at).isEqualTo("status=ENDED attempt_data=" + SENT + " submit_data=" + SENT
                    + " handed_in=true result=PENDING set=null evaluators=null");
            assertThat(seen.effects()).as(at).containsExactly("attemptService.updateStudentAttempt",
                    "questionMarks.createOrUpdateQuestionWiseMarksDataForManualAssessment");
        }
    }

    private static void assertRefused(String operation, Seen seen, String at) {
        assertThat(seen.answer()).as(at).isEqualTo(FORBIDDEN);
        assertThat(seen.stored()).as(at).isEqualTo("status=" + ("start-assessment".equals(operation) ? "PREVIEW" : "LIVE")
                + " attempt_data=" + SAVED + " submit_data=null handed_in=false result=null set=null evaluators=null");
        assertThat(seen.effects()).as(at).isEmpty();
    }

    private static String line(String operation, String caller, String header, String sameInstitute, String reason,
                               String mode) {
        return "ATTEMPT_STAFF_BRANCH_USED operation=" + operation + " attempt=attempt-1 caller=" + caller
                + " header_institute=" + header + " attempt_institute=" + A + " same_institute=" + sameInstitute
                + " mode=" + mode + " reason=" + reason + " app=none";
    }

    /**
     * One caller who is not the learner, on both operations and in every mode.
     *
     * @param enforced      true = the caller passes in enforce mode
     * @param sameInstitute the word of the line, with its reason; where enforce mode has to ask for
     *                      the roles, log mode says that they are not cached
     * @param asked         how often the attempt's institute is read in log and enforce mode
     * @param roleReads     how often the roles at the institute are asked for in enforce mode
     */
    private void assertStaffCaller(Consumer<AttemptRoutes> more, String caller, String username, String clientId,
                                   boolean enforced, String sameInstitute, String reason, int asked, int roleReads) {
        for (String operation : new String[] {"start-assessment", "submitManualAssessment"}) {
            Seen off = send(operation, more, "off", token(caller, username), clientId);
            assertPassed(operation, off, "off " + operation);
            assertThat(off.lines()).as(operation).isEmpty();
            assertThat(off.instituteReads() + off.roleReads()).as(operation).isZero();

            Seen log = send(operation, more, "log", token(caller, username), clientId);
            assertPassed(operation, log, "log " + operation);
            assertThat(log.answer()).as(operation).isEqualTo(off.answer());
            assertThat(log.stored()).as(operation).isEqualTo(off.stored());
            assertThat(log.effects()).as(operation).isEqualTo(off.effects());
            assertThat(log.lines()).as(operation).containsExactly(roleReads == 0
                    ? line(operation, caller, clientId, sameInstitute, reason, "log")
                    : line(operation, caller, clientId, "unknown", "not_cached", "log"));
            assertThat(log.instituteReads()).as(operation).isEqualTo(asked);
            assertThat(log.roleReads()).as(operation).isZero();

            Seen enforce = send(operation, more, "enforce", token(caller, username), clientId);
            if (enforced) {
                assertPassed(operation, enforce, "enforce " + operation);
            } else {
                assertRefused(operation, enforce, "enforce " + operation);
            }
            assertThat(enforce.lines()).as(operation)
                    .containsExactly(line(operation, caller, clientId, sameInstitute, reason, "enforce"));
            assertThat(enforce.instituteReads()).as(operation).isEqualTo(asked);
            assertThat(enforce.roleReads()).as(operation).isEqualTo(roleReads);
            // The refusal of the rule has the rule's line; the other warning is for a caller without a staff authority.
            assertThat(off.blocked() + log.blocked() + enforce.blocked()).as(operation).isZero();
        }
    }

    @Test
    void theLearnerStartsAndHandsInTheirOwnAttemptAndNothingIsAsked() {
        for (String operation : new String[] {"start-assessment", "submitManualAssessment"}) {
            for (String mode : MODES) {
                Seen seen = send(operation, routes -> { }, mode, token("u-own", "amy"), A);
                assertPassed(operation, seen, mode + " " + operation);
                assertThat(seen.lines()).as(mode).isEmpty();
                assertThat(seen.instituteReads() + seen.roleReads()).as(mode).isZero();
            }
        }
    }

    @Test
    void anotherLearnerIsRefusedInEveryModeAndNothingIsAsked() {
        for (String operation : new String[] {"start-assessment", "submitManualAssessment"}) {
            for (String mode : MODES) {
                Seen seen = send(operation, routes -> { }, mode, token("u-bob", "bob"), A);
                assertRefused(operation, seen, mode + " " + operation);
                assertThat(seen.lines()).as(mode).isEmpty();
                assertThat(seen.instituteReads() + seen.roleReads()).as(mode).isZero();
                assertThat(seen.blocked()).as(mode).isEqualTo(1);
            }
        }
    }

    @Test
    void staffOfTheAttemptsInstituteKeepPassing() {
        assertStaffCaller(routes -> { }, "u-teacher", "teacher", A, true, "true", "staff_of_institute", 1, 0);
    }

    @Test
    void staffOfAnInstituteTheTestIsMappedToKeepPassing() {
        assertStaffCaller(routes -> routes.mapping(B, null), "u-visitor", "visitor", B, true, "true",
                "staff_of_institute", 1, 0);
    }

    @Test
    void staffOfAnotherInstituteAreRefusedInEnforceMode() {
        assertStaffCaller(routes -> { }, "u-visitor", "visitor", B, false, "false", "other_institute", 1, 0);
    }

    @Test
    void aLearnerWhoAlsoHoldsAStaffAuthorityPassesOnlyWhereTheInstituteAssignedIt() {
        // The roles at the institute name none for this caller.
        assertStaffCaller(routes -> { }, "u-helper", "helper", A, false, "false", "not_staff_of_institute", 1, 1);
        // The institute assigned the role: read once, with the setting that says what TEACHER means there.
        assertStaffCaller(routes -> when(routes.roles.activeRoles(A, "u-helper")).thenReturn(Set.of("TEACHER")),
                "u-helper", "helper", A, true, "true", "staff_of_institute", 1, 2);
    }

    @Test
    void inLogModeNobodyIsAskedForTheRolesAndTheLineSaysSo() {
        for (String operation : new String[] {"start-assessment", "submitManualAssessment"}) {
            // The institute assigned the role; log mode does not read it.
            Seen log = send(operation, routes -> when(routes.roles.activeRoles(A, "u-helper")).thenReturn(Set.of("TEACHER")),
                    "log", token("u-helper", "helper"), A);
            assertPassed(operation, log, operation);
            assertThat(log.lines()).as(operation)
                    .containsExactly(line(operation, "u-helper", A, "unknown", "not_cached", "log"));
            assertThat(log.roleReads()).as(operation).isZero();
        }
    }

    @Test
    void whenTheRolesOrTheInstituteCannotBeReadTheRequestGoesOnAsToday() {
        assertStaffCaller(routes -> when(routes.roles.activeRoles(any(), any()))
                        .thenThrow(new IllegalStateException("not reachable")),
                "u-helper", "helper", A, true, "unknown", "unknown", 1, 1);
        assertStaffCaller(routes -> doThrow(new IllegalStateException("not reachable")).when(routes.records)
                        .refusal(any(), any(), any()),
                "u-teacher", "teacher", A, true, "unknown", "unknown", 1, 0);
    }

    @Test
    void aPlatformSuperAdminKeepsPassingAndNothingIsAsked() {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(SUPER_ADMIN)).thenReturn(true);
            assertStaffCaller(routes -> { }, SUPER_ADMIN, "root", A, true, "unknown", "super_admin", 0, 0);
        }
    }

    @Test
    void atTheStartTheAccountIsComparedWithTheAttemptsRowInEveryMode() {
        // The attempt's own row carries an earlier user id of the learner who is signed in.
        Consumer<AttemptRoutes> earlierId = routes -> routes.attempts.get("attempt-1").getRegistration()
                .setUserId("u-earlier");
        for (String mode : MODES) {
            Seen seen = send("start-assessment", earlierId, mode, token("u-own", "amy"), A);
            assertRefused("start-assessment", seen, mode);
            assertThat(seen.lines()).as(mode).isEmpty();
            assertThat(seen.blocked()).as(mode).isEqualTo(1);
        }
    }
}
