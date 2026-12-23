package vacademy.io.admin_core_service.core.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.security.PersonReadRoutes.Answer;
import vacademy.io.admin_core_service.features.elective.service.Electives;
import vacademy.io.admin_core_service.features.module.controller.LearnerModuleDetailController;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.module.service.LearnerModuleDetailsService;
import vacademy.io.admin_core_service.features.subject.controller.LearnerSubjectDetailsController;
import vacademy.io.admin_core_service.features.subject.repository.SubjectRepository;
import vacademy.io.admin_core_service.features.subject.service.LearnerSubjectService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.student.Subject;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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
 * A learner's progress read by user id, through the subjects route and the modules route, for each
 * value of security.reads.mode: who is answered, what a request costs in lookups and which line is
 * written. Spring wires the controllers, their services, the rule and {@link ReadTestsLearnerProgress}
 * as in the service; the stored progress, the institutes of the records and the parent links come
 * from the test.
 */
class LearnerProgressReadsTest {

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String BATCH = "batch-1";
    private static final String SUBJECT = "subject-1";

    /** The learner whose progress is asked for, and the share of the module they have done. */
    private static final String LEARNER_ID = "learner-1";
    private static final String THEIR_PROGRESS = "\"percentage_completed\":41.5";
    private static final Map<String, Double> DONE = Map.of(LEARNER_ID, 41.5, "learner-2", 62.5);

    /** One of the two routes: its name in the rule's line, how a request names the learner, what it looks up. */
    private enum Route {
        SUBJECTS("learnerProgress.subjects", LearnerSubjectDetailsController.class),
        MODULES("learnerProgress.modules", LearnerModuleDetailController.class);

        private final String ruleName;
        private final Class<?> controller;

        Route(String ruleName, Class<?> controller) {
            this.ruleName = ruleName;
            this.controller = controller;
        }

        /** The request for {@code userId}'s progress in {@code batch}; a null {@code userId} is left out. */
        MockHttpServletRequestBuilder of(String userId, String batch) {
            MockHttpServletRequestBuilder request = this == SUBJECTS
                    ? get("/admin-core-service/subject/learner/v1/subjects")
                    : get("/admin-core-service/learner/module-detail/v1/get-modules-with-chapters").param("subjectId", SUBJECT);
            request.param("packageSessionId", batch);
            return userId == null ? request : request.param("userId", userId);
        }

        MockHttpServletRequestBuilder of(String userId) {
            return of(userId, BATCH);
        }
    }

    private static final SignedInCaller LEARNER = SignedInCaller.of(LEARNER_ID).with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller PARENT = SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE);

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    /** Those who work in the learner's institute, which is also the batch's. */
    private static final List<SignedInCaller> STAFF = List.of(ADMIN,
            SignedInCaller.of("staff-2").with(HERE, "TEACHER").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "BRANCH HEAD").selecting(HERE),
            SignedInCaller.of("staff-4").with(HERE, "STUDENT", "COUNSELLOR").selecting(HERE),
            ADMIN.with(ELSEWHERE, "TEACHER"));

    private static final SignedInCaller CLASSMATE = SignedInCaller.of("learner-2").with(HERE, "STUDENT").selecting(HERE);
    /** A learner of the same institute whose account also carries TEACHER. */
    private static final SignedInCaller LEARNER_WITH_TEACHER =
            SignedInCaller.of("learner-3").with(HERE, "STUDENT", "TEACHER").selecting(HERE);
    /** Neither the learner, nor a parent of the learner, nor staff of the institute the request is made in. */
    private static final List<SignedInCaller> OTHERS = List.of(CLASSMATE, LEARNER_WITH_TEACHER,
            SignedInCaller.of("parent-2").with(HERE, "PARENT").selecting(HERE),
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            ADMIN.with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            ADMIN.selecting(null));

    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final Collaborators collaborators = Collaborators.of(LearnerSubjectDetailsController.class,
            LearnerModuleDetailController.class, LearnerSubjectService.class, LearnerModuleDetailsService.class,
            ReadTestsLearnerProgress.class).with(ObjectMapper.class, new ObjectMapper());
    private final SubjectRepository subjects = collaborators.get(SubjectRepository.class);
    private final Electives electives = collaborators.get(Electives.class);
    private final ModuleChapterMappingRepository progress = collaborators.get(ModuleChapterMappingRepository.class);
    private final RecordInstituteResolver records = collaborators.get(RecordInstituteResolver.class);
    private final GuardianLinkCacheService parentLinks = collaborators.get(GuardianLinkCacheService.class);
    private final PersonReadRoutes routes = new PersonReadRoutes(validator, collaborators,
            LearnerSubjectDetailsController.class, LearnerModuleDetailController.class, LearnerSubjectService.class,
            LearnerModuleDetailsService.class, ReadTestsLearnerProgress.class);

    @BeforeEach
    void setUp() {
        Subject subject = new Subject();
        subject.setId(SUBJECT);
        subject.setSubjectName("Algebra");
        when(subjects.findDistinctSubjectsByPackageSessionId(anyString())).thenReturn(List.of(subject));
        when(progress.getModuleChapterProgress(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> "[{\"module\":{\"id\":\"module-1\"},\"percentage_completed\":"
                        + DONE.getOrDefault(call.<String>getArgument(2), 0.0) + ",\"module_order\":1,\"chapters\":[]}]");

        when(records.ofPerson(LEARNER_ID)).thenReturn(List.of(HERE));
        when(records.ofPackageSessions(List.of(BATCH))).thenReturn(List.of(HERE));
        when(parentLinks.childrenOf("parent-1")).thenReturn(List.of(child(LEARNER_ID), child("learner-8")));
        when(parentLinks.childrenOf("parent-2")).thenReturn(List.of(child("learner-9")));
    }

    @AfterEach
    void tearDown() {
        routes.close();
    }

    private static UserDTO child(String userId) {
        UserDTO child = new UserDTO();
        child.setId(userId);
        return child;
    }

    private Answer send(String mode, SignedInCaller caller, Route route, MockHttpServletRequestBuilder request)
            throws Exception {
        return routes.send(mode, caller, route.controller, request);
    }

    /** Whose progress the services read for the last request. */
    private void verifyProgressReadOf(String userId) {
        verify(progress).getModuleChapterProgress(eq(SUBJECT), eq(BATCH), eq(userId), any(), any(), any(), any(), any(), any());
    }

    private void assertAnsweredTheirProgress(Answer answer, String what) {
        assertEquals(200, answer.status(), what + " " + answer.body());
        assertTrue(answer.body().contains(THEIR_PROGRESS), what + " " + answer.body());
        verifyProgressReadOf(LEARNER_ID);
    }

    /** The answer of the rule in enforce mode: 403, and nothing was read for it. */
    private void assertRefused(Answer answer, String what) {
        assertEquals(403, answer.status(), what + " " + answer.body());
        assertFalse(answer.body().contains("percentage_completed"), what);
        assertFalse(answer.body().contains("Algebra"), what);
        verifyNoInteractions(subjects, electives, progress);
    }

    // ── the learner ────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a learner reads their own progress in every mode, named by id or not named: nothing is looked up, no line")
    void ownProgress() throws Exception {
        for (String mode : MODES) {
            for (Route route : Route.values()) {
                for (String named : new String[]{LEARNER_ID, "", null}) {
                    if (named == null && route == Route.MODULES) {
                        continue; // this route does not answer without the parameter
                    }
                    String what = mode + " " + route + " userId=" + named;
                    assertAnsweredTheirProgress(send(mode, LEARNER, route, route.of(named)), what);
                    verifyNoInteractions(records, parentLinks);
                    assertEquals(List.of(), routes.lines(), what);
                }
            }
        }
    }

    @Test
    @DisplayName("a request that names nobody is for the caller's own progress, whoever calls")
    void nobodyNamedIsTheCallersOwn() throws Exception {
        for (String mode : MODES) {
            for (Route route : Route.values()) {
                Answer answer = send(mode, CLASSMATE, route, route.of(""));
                assertEquals(200, answer.status(), mode + " " + route);
                assertTrue(answer.body().contains("\"percentage_completed\":62.5"), mode + " " + route + " " + answer.body());
                verifyProgressReadOf(CLASSMATE.userId());
                verifyNoInteractions(records, parentLinks);
                assertEquals(List.of(), routes.lines(), mode + " " + route);
            }
        }
    }

    // ── a parent ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a parent linked to the learner reads the progress in every mode without a line; the link is looked up once, and not while the switch is off")
    void aLinkedParent() throws Exception {
        for (Route route : Route.values()) {
            assertAnsweredTheirProgress(send("off", PARENT, route, route.of(LEARNER_ID)), "off " + route);
            verifyNoInteractions(records, parentLinks);
            assertEquals(List.of(), routes.lines());
            for (String mode : CHECKING) {
                assertAnsweredTheirProgress(send(mode, PARENT, route, route.of(LEARNER_ID)), mode + " " + route);
                verify(parentLinks, times(1)).childrenOf(PARENT.userId());
                verifyNoInteractions(records);
                assertEquals(List.of(), routes.lines(), mode + " " + route);
            }
        }
    }

    // ── staff ──────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("subjects: staff of an institute the learner is on record in read the progress in every mode, for one lookup of the learner's institutes")
    void staffOfTheLearnersInstituteReadTheSubjects() throws Exception {
        for (SignedInCaller caller : STAFF) {
            assertAnsweredTheirProgress(send("off", caller, Route.SUBJECTS, Route.SUBJECTS.of(LEARNER_ID)), "off " + caller);
            verifyNoInteractions(records, parentLinks);
            assertEquals(List.of(), routes.lines(), caller.toString());
            for (String mode : CHECKING) {
                String what = mode + " " + caller;
                assertAnsweredTheirProgress(send(mode, caller, Route.SUBJECTS, Route.SUBJECTS.of(LEARNER_ID)), what);
                verify(records, times(1)).ofPerson(LEARNER_ID);
                verifyNoInteractions(parentLinks);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("modules: staff of the institute of the batch read the progress in every mode, for one lookup of the batch's institutes")
    void staffOfTheBatchsInstituteReadTheModules() throws Exception {
        for (SignedInCaller caller : STAFF) {
            assertAnsweredTheirProgress(send("off", caller, Route.MODULES, Route.MODULES.of(LEARNER_ID)), "off " + caller);
            verifyNoInteractions(records, parentLinks);
            assertEquals(List.of(), routes.lines(), caller.toString());
            for (String mode : CHECKING) {
                String what = mode + " " + caller;
                assertAnsweredTheirProgress(send(mode, caller, Route.MODULES, Route.MODULES.of(LEARNER_ID)), what);
                verify(records, times(1)).ofPackageSessions(List.of(BATCH));
                verify(records, times(0)).ofPerson(any());
                verifyNoInteractions(parentLinks);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("subjects: for an id that is on record nowhere, staff of the institute in use are answered and a learner is not")
    void someoneOnRecordNowhere() throws Exception {
        when(records.ofPerson("row-77")).thenReturn(List.of());
        for (String mode : CHECKING) {
            assertEquals(200, send(mode, ADMIN, Route.SUBJECTS, Route.SUBJECTS.of("row-77")).status(), mode);
            verify(records, times(1)).ofPerson("row-77");
            assertEquals(List.of(), routes.lines(), mode);
        }
        assertEquals(403, send("enforce", CLASSMATE, Route.SUBJECTS, Route.SUBJECTS.of("row-77")).status());
        assertEquals(List.of(refusal(Route.SUBJECTS.ruleName, "not_own", CLASSMATE, "enforce")), routes.lines());
    }

    @Test
    @DisplayName("subjects: staff of an institute the learner is not on record in are not answered in enforce mode")
    void staffOfAnotherInstituteThanTheLearners() throws Exception {
        when(records.ofPerson(LEARNER_ID)).thenReturn(List.of(ELSEWHERE));
        assertAnsweredTheirProgress(send("log", ADMIN, Route.SUBJECTS, Route.SUBJECTS.of(LEARNER_ID)), "log");
        assertEquals(List.of(refusal(Route.SUBJECTS.ruleName, "not_own", ADMIN, "log")), routes.lines());

        assertRefused(send("enforce", ADMIN, Route.SUBJECTS, Route.SUBJECTS.of(LEARNER_ID)), "enforce");
        assertEquals(List.of(refusal(Route.SUBJECTS.ruleName, "not_own", ADMIN, "enforce")), routes.lines());
    }

    @Test
    @DisplayName("modules: staff are answered for a batch of their institute only; with no batch named nothing is looked up")
    void theBatchOfTheModules() throws Exception {
        when(records.ofPackageSessions(List.of("batch-2"))).thenReturn(List.of(ELSEWHERE));
        when(records.ofPackageSessions(List.of("batch-9"))).thenReturn(List.of());
        for (String batch : new String[]{"batch-2", "batch-9"}) {
            assertEquals(200, send("log", ADMIN, Route.MODULES, Route.MODULES.of(LEARNER_ID, batch)).status(), batch);
            assertEquals(List.of(refusal(Route.MODULES.ruleName, "not_own", ADMIN, "log")), routes.lines(), batch);
            assertRefused(send("enforce", ADMIN, Route.MODULES, Route.MODULES.of(LEARNER_ID, batch)), batch);
            assertEquals(List.of(refusal(Route.MODULES.ruleName, "not_own", ADMIN, "enforce")), routes.lines(), batch);
        }
        for (String mode : MODES) {
            assertEquals(200, send(mode, ADMIN, Route.MODULES, Route.MODULES.of(LEARNER_ID, "")).status(), mode);
            verifyNoInteractions(records, parentLinks);
            assertEquals(List.of(), routes.lines(), mode);
        }
    }

    @Test
    @DisplayName("a platform super admin reads anyone's progress in every mode, whatever institute is selected, and nothing is looked up")
    void aPlatformSuperAdmin() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            for (String mode : MODES) {
                for (Route route : Route.values()) {
                    for (String selected : new String[]{null, HERE, ELSEWHERE}) {
                        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(selected);
                        String what = mode + " " + route + " " + platform;
                        assertAnsweredTheirProgress(send(mode, platform, route, route.of(LEARNER_ID)), what);
                        verifyNoInteractions(records, parentLinks);
                        assertEquals(List.of(), routes.lines(), what);
                    }
                }
            }
        }
    }

    // ── anyone else ────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("off: anyone who names a learner is answered, and nothing is looked up")
    void offAnswersWhoeverNamesALearner() throws Exception {
        for (Route route : Route.values()) {
            for (SignedInCaller caller : OTHERS) {
                String what = route + " " + caller;
                assertAnsweredTheirProgress(send("off", caller, route, route.of(LEARNER_ID)), what);
                verifyNoInteractions(records, parentLinks);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("log: the same answer as with the switch off, and one line")
    void logAnswersAsOffAndWritesTheLine() throws Exception {
        for (Route route : Route.values()) {
            for (SignedInCaller caller : OTHERS) {
                String what = route + " " + caller;
                Answer whenOff = send("off", caller, route, route.of(LEARNER_ID));
                Answer logged = send("log", caller, route, route.of(LEARNER_ID));
                assertEquals(whenOff, logged, what);
                assertAnsweredTheirProgress(logged, what);
                assertEquals(List.of(refusal(route.ruleName, "not_own", caller, "log")), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("a service where the switch is not set answers as in log mode")
    void theSwitchIsLogUnlessItIsSet() throws Exception {
        for (Route route : Route.values()) {
            assertAnsweredTheirProgress(send(null, CLASSMATE, route, route.of(LEARNER_ID)), route.toString());
            assertEquals(List.of(refusal(route.ruleName, "not_own", CLASSMATE, "log")), routes.lines(), route.toString());
        }
    }

    @Test
    @DisplayName("enforce: 403 for anyone else who names a learner, one line, and nothing of the progress is read")
    void enforceRefusesAnyoneElse() throws Exception {
        for (Route route : Route.values()) {
            for (SignedInCaller caller : OTHERS) {
                String what = route + " " + caller;
                assertRefused(send("enforce", caller, route, route.of(LEARNER_ID)), what);
                assertEquals(List.of(refusal(route.ruleName, "not_own", caller, "enforce")), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("an account with a learner role and TEACHER is staff where the institute does not let learners make courses")
    void aTeacherWhoIsAlsoEnrolled() throws Exception {
        validator.learnersCreateCourses(false);
        for (Route route : Route.values()) {
            for (String mode : MODES) {
                String what = mode + " " + route;
                assertAnsweredTheirProgress(send(mode, LEARNER_WITH_TEACHER, route, route.of(LEARNER_ID)), what);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("enforce: someone who is not staff costs no lookup of the learner's or the batch's institutes")
    void noRecordLookupForThoseWhoAreNotStaff() throws Exception {
        for (Route route : Route.values()) {
            for (SignedInCaller caller : List.of(CLASSMATE, LEARNER_WITH_TEACHER)) {
                send("enforce", caller, route, route.of(LEARNER_ID));
                verifyNoInteractions(records, parentLinks);
            }
        }
    }

    // ── a lookup that fails ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("when the institutes or the parent link cannot be looked up nobody is refused: the progress is answered and the line says so")
    void aLookupThatFailsRefusesNobody() throws Exception {
        when(records.ofPerson(any())).thenThrow(new QueryTimeoutException("the lookup took too long"));
        when(records.ofPackageSessions(any())).thenThrow(new QueryTimeoutException("the lookup took too long"));
        when(parentLinks.childrenOf(any())).thenThrow(new VacademyException("Failed to get children of parent"));
        for (String mode : CHECKING) {
            for (Route route : Route.values()) {
                String what = mode + " " + route;
                assertAnsweredTheirProgress(send(mode, ADMIN, route, route.of(LEARNER_ID)), what);
                assertEquals(List.of("WARN READ_NOT_CHECKED route=" + route.ruleName + " reason=not_own user=staff-1 institute="
                        + HERE + " error=QueryTimeoutException mode=" + mode), routes.lines(), what);

                assertAnsweredTheirProgress(send(mode, PARENT, route, route.of(LEARNER_ID)), what);
                assertEquals(List.of("WARN READ_NOT_CHECKED route=" + route.ruleName + " reason=not_own user=parent-1 institute="
                        + HERE + " error=VacademyException mode=" + mode), routes.lines(), what);
            }
        }
    }
}
