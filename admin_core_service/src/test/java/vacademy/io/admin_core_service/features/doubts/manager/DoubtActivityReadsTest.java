package vacademy.io.admin_core_service.features.doubts.manager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.PersonReadRoutes;
import vacademy.io.admin_core_service.core.security.PersonReadRoutes.Answer;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.doubts.controller.DoubtsController;
import vacademy.io.admin_core_service.features.doubts.dtos.DoubtActivityDto;
import vacademy.io.admin_core_service.features.doubts.entity.DoubtAssignee;
import vacademy.io.admin_core_service.features.doubts.entity.Doubts;
import vacademy.io.admin_core_service.features.doubts.repository.DoubtsAssigneeRepository;
import vacademy.io.admin_core_service.features.doubts.service.DoubtService;
import vacademy.io.admin_core_service.features.faculty.entity.FacultySubjectPackageSessionMapping;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.CHECKING;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.MODES;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.allowlist;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.refusal;

/**
 * The activity trail of a doubt, for each value of security.reads.mode: who is answered, how often
 * the doubt and its assignees are looked up and which line is written. Spring wires the controller,
 * the manager and the rule as in the service around the real institute check; the doubts, their
 * assignees, the faculty of the batch and the trail come from the test.
 */
class DoubtActivityReadsTest {

    private static final String RULE = "doubt.activity";
    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String BATCH = "batch-1";

    /** Raised by learner-1 in a batch of HERE; teacher-1 is assigned to it. */
    private static final String DOUBT = "doubt-1";
    /** What staff-1 answered in the thread of that doubt. */
    private static final String REPLY = "reply-1";
    /** Raised by platform-1. */
    private static final String OWN_OF_PLATFORM = "doubt-3";
    /** What only the trail carries. */
    private static final String REMARK = "an internal remark";

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    /** Staff of the doubt's institute. */
    private static final List<SignedInCaller> STAFF = List.of(ADMIN,
            SignedInCaller.of("staff-2").with(HERE, "TEACHER").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "EVALUATOR").selecting(HERE),
            SignedInCaller.of("staff-4").with(HERE, "BRANCH HEAD").selecting(HERE));
    /** Assigned to the doubt, and not staff of its institute by the institute check. */
    private static final List<SignedInCaller> ASSIGNED = List.of(
            SignedInCaller.of("teacher-1").with(ELSEWHERE, "TEACHER").selecting(ELSEWHERE),
            SignedInCaller.of("teacher-1").with(HERE, "STUDENT", "TEACHER").selecting(HERE));
    /** Teaches the doubt's batch; the account carries a learner role too. */
    private static final SignedInCaller FACULTY =
            SignedInCaller.of("faculty-1").with(HERE, "STUDENT", "TEACHER").selecting(HERE);

    /** The learner who raised the doubt, as the two gates of the route let them through. */
    private static final List<SignedInCaller> AUTHOR = List.of(
            SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(null),
            SignedInCaller.of("learner-1").with(HERE, "STUDENT").with(ELSEWHERE, "PARENT").selecting(ELSEWHERE),
            SignedInCaller.of("learner-1").with(HERE, "STUDENT", "TEACHER").selecting(HERE));

    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final Collaborators collaborators = Collaborators.of(DoubtsController.class, DoubtsManager.class);
    private final DoubtService doubts = collaborators.get(DoubtService.class);
    private final DoubtsAssigneeRepository assignees = collaborators.get(DoubtsAssigneeRepository.class);
    private final FacultySubjectPackageSessionMappingRepository faculty =
            collaborators.get(FacultySubjectPackageSessionMappingRepository.class);
    private final PersonReadRoutes routes = new PersonReadRoutes(validator, collaborators,
            DoubtsController.class, DoubtsManager.class);

    @BeforeEach
    void setUp() {
        when(doubts.getDoubtById(any())).thenReturn(Optional.empty());
        when(doubts.getDoubtById(DOUBT)).thenAnswer(call -> Optional.of(doubt(DOUBT, "learner-1", null)));
        when(doubts.getDoubtById(REPLY)).thenAnswer(call -> Optional.of(doubt(REPLY, "staff-1", DOUBT)));
        when(doubts.getDoubtById(OWN_OF_PLATFORM)).thenAnswer(call -> Optional.of(doubt(OWN_OF_PLATFORM, "platform-1", null)));
        when(doubts.getActivity(any())).thenAnswer(call -> List.of(DoubtActivityDto.builder().id("activity-1")
                .doubtId(call.getArgument(0)).action("STATUS_CHANGED").actorUserId("staff-1").remark(REMARK).build()));

        when(assignees.findByDoubtIdAndStatusNotIn(any(), anyList())).thenReturn(List.of());
        when(assignees.findByDoubtIdAndStatusNotIn(eq(DOUBT), anyList())).thenReturn(List.of(
                DoubtAssignee.builder().id("row-1").source("USER").sourceId("teacher-1").status("ACTIVE").build()));

        FacultySubjectPackageSessionMapping teaches = new FacultySubjectPackageSessionMapping();
        teaches.setUserId(FACULTY.userId());
        teaches.setPackageSessionId(BATCH);
        teaches.setStatus("ACTIVE");
        when(faculty.findByUserId(any())).thenReturn(List.of());
        when(faculty.findByUserId(FACULTY.userId())).thenReturn(List.of(teaches));
    }

    @AfterEach
    void tearDown() {
        routes.close();
    }

    private static Doubts doubt(String id, String raisedBy, String parentId) {
        return Doubts.builder().id(id).userId(raisedBy).parentId(parentId).source("SLIDE").sourceId("slide-1").type("DOUBT")
                .instituteId(HERE).packageSessionId(BATCH).status("ACTIVE").htmlText("a question")
                .parentLevel(parentId == null ? 0 : 1).build();
    }

    private Answer send(String mode, SignedInCaller caller, String doubtId) throws Exception {
        return routes.send(mode, caller, DoubtsController.class,
                get("/admin-core-service/institute/v1/doubts/" + doubtId + "/activity"));
    }

    private void assertAnsweredTheTrail(Answer answer, String what) {
        assertEquals(200, answer.status(), what + " " + answer.body());
        assertTrue(answer.body().contains("\"remark\":\"" + REMARK + "\""), what + " " + answer.body());
    }

    /** The answer of the rule in enforce mode: 403, and the trail was not read. */
    private void assertRefused(Answer answer, String what) {
        assertEquals(403, answer.status(), what + " " + answer.body());
        assertFalse(answer.body().contains(REMARK), what);
        verify(doubts, never()).getActivity(any());
    }

    // ── those who work the doubt ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the doubt's institute read the trail in every mode without a line, and the rule costs them no lookup")
    void staffOfTheDoubtsInstitute() throws Exception {
        for (String mode : MODES) {
            for (SignedInCaller caller : STAFF) {
                String what = mode + " " + caller;
                assertAnsweredTheTrail(send(mode, caller, DOUBT), what);
                verify(doubts, times(1)).getDoubtById(DOUBT);
                verifyNoInteractions(assignees, faculty);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("the teacher assigned to the doubt reads the trail in every mode without a line; the rule looks the assignees up once more")
    void theAssignedTeacher() throws Exception {
        for (SignedInCaller caller : ASSIGNED) {
            assertAnsweredTheTrail(send("off", caller, DOUBT), "off " + caller);
            verify(assignees, times(1)).findByDoubtIdAndStatusNotIn(eq(DOUBT), anyList());
            assertEquals(List.of(), routes.lines(), caller.toString());
            for (String mode : CHECKING) {
                String what = mode + " " + caller;
                assertAnsweredTheTrail(send(mode, caller, DOUBT), what);
                verify(assignees, times(2)).findByDoubtIdAndStatusNotIn(eq(DOUBT), anyList());
                verifyNoInteractions(faculty);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("faculty of the doubt's batch read the trail in every mode without a line")
    void facultyOfTheBatch() throws Exception {
        for (String mode : MODES) {
            assertAnsweredTheTrail(send(mode, FACULTY, DOUBT), mode);
            verify(faculty, times("off".equals(mode) ? 1 : 2)).findByUserId(FACULTY.userId());
            assertEquals(List.of(), routes.lines(), mode);
        }
    }

    @Test
    @DisplayName("a platform super admin who raised a doubt reads its trail in every mode without a line")
    void aPlatformSuperAdmin() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            for (String mode : MODES) {
                for (String selected : new String[]{null, HERE, ELSEWHERE}) {
                    SignedInCaller platform = SignedInCaller.of("platform-1").selecting(selected);
                    assertAnsweredTheTrail(send(mode, platform, OWN_OF_PLATFORM), mode + " " + platform);
                    verify(doubts, times(1)).getDoubtById(OWN_OF_PLATFORM);
                    assertEquals(List.of(), routes.lines(), mode + " " + platform);
                }
            }
        }
    }

    // ── the one who raised it ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("off: the learner who raised the doubt is answered the trail where the two gates let them through")
    void offAnswersTheOneWhoRaisedIt() throws Exception {
        for (SignedInCaller caller : AUTHOR) {
            assertAnsweredTheTrail(send("off", caller, DOUBT), caller.toString());
            verify(doubts, times(1)).getDoubtById(DOUBT);
            verifyNoInteractions(assignees, faculty);
            assertEquals(List.of(), routes.lines(), caller.toString());
        }
    }

    @Test
    @DisplayName("log: the same answer as with the switch off, and one line")
    void logAnswersAsOffAndWritesTheLine() throws Exception {
        for (SignedInCaller caller : AUTHOR) {
            Answer whenOff = send("off", caller, DOUBT);
            Answer logged = send("log", caller, DOUBT);
            assertEquals(whenOff, logged, caller.toString());
            assertAnsweredTheTrail(logged, caller.toString());
            verifyNoInteractions(assignees, faculty);
            assertEquals(List.of(refusal(RULE, "not_staff", caller, "log")), routes.lines(), caller.toString());
        }
    }

    @Test
    @DisplayName("a service where the switch is not set answers as in log mode")
    void theSwitchIsLogUnlessItIsSet() throws Exception {
        SignedInCaller caller = AUTHOR.get(0);
        assertAnsweredTheTrail(send(null, caller, DOUBT), "not set");
        assertEquals(List.of(refusal(RULE, "not_staff", caller, "log")), routes.lines());
    }

    @Test
    @DisplayName("enforce: 403 for the learner who raised the doubt, one line, and the trail is not read")
    void enforceRefusesTheOneWhoRaisedIt() throws Exception {
        for (SignedInCaller caller : AUTHOR) {
            assertRefused(send("enforce", caller, DOUBT), caller.toString());
            assertEquals(List.of(refusal(RULE, "not_staff", caller, "enforce")), routes.lines(), caller.toString());
        }
    }

    @Test
    @DisplayName("the learner who raised the thread and asks for the trail of a reply in it: answered in off and log, 403 in enforce")
    void theRaiserOfTheThreadAsksForAReply() throws Exception {
        SignedInCaller caller = AUTHOR.get(0);
        assertAnsweredTheTrail(send("off", caller, REPLY), "off");
        assertEquals(List.of(), routes.lines());
        assertAnsweredTheTrail(send("log", caller, REPLY), "log");
        assertEquals(List.of(refusal(RULE, "not_staff", caller, "log")), routes.lines());
        assertRefused(send("enforce", caller, REPLY), "enforce");
        assertEquals(List.of(refusal(RULE, "not_staff", caller, "enforce")), routes.lines());

        // Staff of the institute read the trail of the reply as of the doubt.
        assertAnsweredTheTrail(send("enforce", ADMIN, REPLY), "enforce staff");
        assertEquals(List.of(), routes.lines());
    }

    // ── those the two gates refuse ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("whoever the two gates of the route refuse is refused in every mode alike, without a line")
    void theGatesOfTheRoute() throws Exception {
        SignedInCaller anotherLearner = SignedInCaller.of("learner-2").with(HERE, "STUDENT").selecting(HERE);
        SignedInCaller staffElsewhere = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        SignedInCaller theLearnerInTheirApp = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
        for (SignedInCaller caller : List.of(anotherLearner, staffElsewhere, theLearnerInTheirApp)) {
            Answer whenOff = send("off", caller, DOUBT);
            assertNotEquals(200, whenOff.status(), caller.toString());
            assertFalse(whenOff.body().contains(REMARK), caller.toString());
            for (String mode : CHECKING) {
                Answer answer = send(mode, caller, DOUBT);
                assertEquals(whenOff.status(), answer.status(), mode + " " + caller);
                assertFalse(answer.body().contains(REMARK), mode + " " + caller);
                verify(doubts, never()).getActivity(any());
                assertEquals(List.of(), routes.lines(), mode + " " + caller);
            }
        }
        for (String mode : MODES) {
            assertEquals(404, send(mode, ADMIN, "doubt-9").status(), mode);
            assertEquals(List.of(), routes.lines(), mode);
        }
    }

    // ── a lookup that fails ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("when the assignees cannot be looked up for the rule nobody is refused: the trail is answered and the line says so")
    void aLookupThatFailsRefusesNobody() throws Exception {
        SignedInCaller caller = ASSIGNED.get(0);
        for (String mode : CHECKING) {
            // The gate of the route reads the assignees first, the rule after it.
            doReturn(List.of(DoubtAssignee.builder().id("row-1").source("USER").sourceId("teacher-1").status("ACTIVE").build()))
                    .doThrow(new QueryTimeoutException("the lookup took too long"))
                    .when(assignees).findByDoubtIdAndStatusNotIn(eq(DOUBT), anyList());
            assertAnsweredTheTrail(send(mode, caller, DOUBT), mode);
            assertEquals(List.of("WARN READ_NOT_CHECKED route=" + RULE + " reason=not_staff user=teacher-1 institute="
                    + ELSEWHERE + " error=QueryTimeoutException mode=" + mode), routes.lines(), mode);
        }
    }
}
