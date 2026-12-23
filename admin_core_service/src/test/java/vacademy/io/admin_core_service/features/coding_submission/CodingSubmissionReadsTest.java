package vacademy.io.admin_core_service.features.coding_submission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.PersonReadRoutes;
import vacademy.io.admin_core_service.core.security.PersonReadRoutes.Answer;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.coding_submission.controller.CodingSubmissionController;
import vacademy.io.admin_core_service.features.coding_submission.entity.CodingSubmission;
import vacademy.io.admin_core_service.features.coding_submission.repository.CodingSubmissionRepository;
import vacademy.io.admin_core_service.features.coding_submission.service.CodingSubmissionService;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AuthoringAnswerAccess;
import vacademy.io.admin_core_service.features.learner_quiz.repository.LearnerQuizAttemptRepository;
import vacademy.io.admin_core_service.features.learner_quiz.repository.LearnerQuizAttemptRepository.CourseOwnerRow;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
 * The coding submissions of a slide, as a list and one by id, for each value of security.reads.mode:
 * who reads every learner's rows with the hidden tests, who reads only their own, how many lookups a
 * request costs and which line is written. Spring wires the controller, the service, the rule and
 * the test of who keeps answers on a slide as in the service; the rows come from the test.
 */
class CodingSubmissionReadsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTE = "/admin-core-service/coding/submissions";
    private static final String LIST = "coding.submissions";
    private static final String ONE = "coding.submissionById";

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String SLIDE = "slide-1";

    /** What only the hidden test of a row carries. */
    private static final String HIDDEN_EXPECTED = "hidden-expected-output";
    private static final String HIDDEN_PRINTED = "hidden-printed-output";
    private static final String RESULTS = "[{\"id\":\"t1\",\"visible\":true,\"passed\":true,\"expected\":\"4\",\"stdout\":\"4\"},"
            + "{\"id\":\"t2\",\"visible\":false,\"passed\":false,\"expected\":\"" + HIDDEN_EXPECTED + "\",\"stdout\":\""
            + HIDDEN_PRINTED + "\",\"stderr\":\"" + HIDDEN_PRINTED + "\"}]";

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller TEACHER = SignedInCaller.of("staff-2").with(HERE, "TEACHER").selecting(HERE);
    /** Made the course that holds the slide, in an institute where learners make courses. */
    private static final SignedInCaller COURSE_CREATOR =
            SignedInCaller.of("author-1").with(HERE, "STUDENT", "TEACHER").selecting(HERE);
    private static final List<SignedInCaller> READ_EVERY_ROW = List.of(ADMIN, TEACHER, COURSE_CREATOR,
            ADMIN.with(ELSEWHERE, "ADMIN"));

    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    /** ADMIN or TEACHER by name where the request is made, which is not where the slide's course is. */
    private static final List<SignedInCaller> PRIVILEGED_ELSEWHERE = List.of(
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "TEACHER").selecting(ELSEWHERE),
            ADMIN.with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE));
    /** A learner of the slide's institute whose account also carries TEACHER; made no course with the slide. */
    private static final SignedInCaller LEARNER_WITH_TEACHER =
            SignedInCaller.of("learner-2").with(HERE, "STUDENT", "TEACHER").selecting(HERE);
    /** Wrote the row sub-3 as a learner here, and is a teacher in the institute the request is made in. */
    private static final SignedInCaller TEACHER_ELSEWHERE_WITH_A_ROW =
            SignedInCaller.of("learner-3").with(HERE, "STUDENT").with(ELSEWHERE, "TEACHER").selecting(ELSEWHERE);

    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final Collaborators collaborators = Collaborators.of(CodingSubmissionController.class,
            CodingSubmissionService.class, AuthoringAnswerAccess.class);
    private final CodingSubmissionRepository rows = collaborators.get(CodingSubmissionRepository.class);
    private final LearnerQuizAttemptRepository courses = collaborators.get(LearnerQuizAttemptRepository.class);
    private final PersonReadRoutes routes = new PersonReadRoutes(validator, collaborators,
            CodingSubmissionController.class, CodingSubmissionService.class, AuthoringAnswerAccess.class);

    @BeforeEach
    void setUp() {
        CourseOwnerRow course = mock(CourseOwnerRow.class);
        when(course.getInstituteId()).thenReturn(HERE);
        when(course.getCreatedByUserId()).thenReturn(COURSE_CREATOR.userId());
        when(courses.findOwnersOfSlide(SLIDE)).thenReturn(List.of(course));

        when(rows.findBySlideIdOrderBySubmittedAtDesc(eq(SLIDE), any()))
                .thenAnswer(call -> page(stored(), call.getArgument(1)));
        when(rows.findBySlideIdAndLearnerIdOrderBySubmittedAtDesc(eq(SLIDE), any(), any()))
                .thenAnswer(call -> page(stored().stream()
                        .filter(row -> row.getLearnerId().equals(call.getArgument(1))).toList(), call.getArgument(2)));
        when(rows.findById(any())).thenAnswer(call -> stored().stream()
                .filter(row -> row.getId().equals(call.getArgument(0))).findFirst());
    }

    @AfterEach
    void tearDown() {
        routes.close();
    }

    /** The rows of the slide as stored, read anew for every request: one of each of three learners. */
    private static List<CodingSubmission> stored() {
        List<CodingSubmission> stored = new ArrayList<>();
        for (String[] row : new String[][]{{"sub-1", "learner-1"}, {"sub-2", "learner-2"}, {"sub-3", "learner-3"}}) {
            stored.add(CodingSubmission.builder().id(row[0]).slideId(SLIDE).learnerId(row[1]).language("python")
                    .sourceCode("print(4) # written by " + row[1]).verdict("PARTIAL").passedCount(1).totalCount(2)
                    .score(5d).maxPoints(10d).testcaseResultsJson(RESULTS).totalTimeMs(12).peakMemoryKb(900)
                    .submittedAt(new Date(1_700_000_000_000L)).build());
        }
        return stored;
    }

    private static PageImpl<CodingSubmission> page(List<CodingSubmission> content, Pageable pageable) {
        return new PageImpl<>(content, pageable, content.size());
    }

    private static MockHttpServletRequestBuilder list() {
        return get(ROUTE).param("slideId", SLIDE);
    }

    private static MockHttpServletRequestBuilder one(String id) {
        return get(ROUTE + "/" + id);
    }

    private Answer send(String mode, SignedInCaller caller, MockHttpServletRequestBuilder request) throws Exception {
        return routes.send(mode, caller, CodingSubmissionController.class, request);
    }

    /** The ids of the rows a list answer carries. */
    private static List<String> ids(Answer answer) throws Exception {
        assertEquals(200, answer.status(), answer.body());
        List<String> ids = new ArrayList<>();
        JSON.readTree(answer.body()).get("content").forEach(row -> ids.add(row.get("id").asText()));
        return ids;
    }

    /** The hidden test of a row answer, as the answer carries it. */
    private static JsonNode hiddenTest(Answer answer) throws Exception {
        assertEquals(200, answer.status(), answer.body());
        return JSON.readTree(JSON.readTree(answer.body()).get("testcaseResultsJson").asText()).get(1);
    }

    private static void assertCarriesTheHiddenTest(Answer answer, String what) throws Exception {
        assertEquals(HIDDEN_EXPECTED, hiddenTest(answer).get("expected").asText(), what);
        assertEquals(HIDDEN_PRINTED, hiddenTest(answer).get("stdout").asText(), what);
    }

    private static void assertCarriesNoHiddenTest(Answer answer, String what) {
        assertFalse(answer.body().contains(HIDDEN_EXPECTED), what);
        assertFalse(answer.body().contains(HIDDEN_PRINTED), what);
    }

    // ── those who read every row ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the slide's institute and the creator of its course read every learner's rows, in every mode, without a line")
    void staffOfTheSlidesInstituteAndTheCourseCreatorReadEveryRow() throws Exception {
        for (String mode : MODES) {
            for (SignedInCaller caller : READ_EVERY_ROW) {
                String what = mode + " " + caller;
                assertEquals(List.of("sub-1", "sub-2", "sub-3"), ids(send(mode, caller, list())), what);
                assertEquals(List.of(), routes.lines(), what);
                assertEquals(List.of("sub-2"), ids(send(mode, caller, list().param("learnerId", "learner-2"))), what);
                assertEquals(List.of(), routes.lines(), what);

                Answer row = send(mode, caller, one("sub-2"));
                assertCarriesTheHiddenTest(row, what);
                assertEquals("learner-2", JSON.readTree(row.body()).get("learnerId").asText(), what);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("a request of someone who reads every row costs one lookup of the slide's courses, and none while the switch is off")
    void oneLookupForThoseWhoReadEveryRow() throws Exception {
        unasked("off", ADMIN, list());
        unasked("off", ADMIN, one("sub-2"));
        for (String mode : CHECKING) {
            send(mode, ADMIN, list());
            verify(courses, times(1)).findOwnersOfSlide(SLIDE);
            send(mode, ADMIN, one("sub-2"));
            verify(courses, times(1)).findOwnersOfSlide(SLIDE);
        }
    }

    @Test
    @DisplayName("a platform super admin reads every row in every mode, whatever institute is selected, and nothing is looked up")
    void aPlatformSuperAdminReadsEveryRow() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            for (String mode : MODES) {
                for (String selected : new String[]{null, HERE, ELSEWHERE}) {
                    SignedInCaller platform = SignedInCaller.of("platform-1").selecting(selected);
                    String what = mode + " " + platform;
                    assertEquals(List.of("sub-1", "sub-2", "sub-3"), ids(unasked(mode, platform, list())), what);
                    assertCarriesTheHiddenTest(unasked(mode, platform, one("sub-2")), what);
                }
            }
        }
    }

    // ── a learner ──────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a learner reads their own rows in every mode, with the hidden test cut, and the rule is not asked")
    void aLearnerReadsTheirOwnRows() throws Exception {
        for (String mode : MODES) {
            assertEquals(List.of("sub-1"), ids(unasked(mode, LEARNER, list())), mode);
            verify(rows, never()).findBySlideIdOrderBySubmittedAtDesc(any(), any());
            // Naming another learner changes nothing.
            assertEquals(List.of("sub-1"), ids(unasked(mode, LEARNER, list().param("learnerId", "learner-2"))), mode);
            verify(rows, never()).findBySlideIdAndLearnerIdOrderBySubmittedAtDesc(any(), eq("learner-2"), any());

            Answer own = unasked(mode, LEARNER, one("sub-1"));
            assertEquals(200, own.status(), mode);
            assertTrue(own.body().contains("written by learner-1"), mode);
            assertCarriesNoHiddenTest(own, mode);
            assertTrue(hiddenTest(own).has("passed"), mode);

            Answer ofAnother = unasked(mode, LEARNER, one("sub-2"));
            assertEquals(403, ofAnother.status(), mode);
            assertFalse(ofAnother.body().contains("written by learner-2"), mode);
        }
    }

    /** A request for which the rule is not asked: nothing is looked up and no line is written. */
    private Answer unasked(String mode, SignedInCaller caller, MockHttpServletRequestBuilder request) throws Exception {
        Answer answer = send(mode, caller, request);
        verifyNoInteractions(courses);
        assertEquals(List.of(), routes.lines(), mode + " " + caller);
        return answer;
    }

    // ── ADMIN or TEACHER by name, not for this slide ───────────────────────────────────────

    @Test
    @DisplayName("off: ADMIN or TEACHER by name reads every learner's rows whatever the slide's institute, and the slide's courses are not looked up")
    void offAnswersEveryRowByRoleName() throws Exception {
        for (SignedInCaller caller : PRIVILEGED_ELSEWHERE) {
            assertEquals(List.of("sub-1", "sub-2", "sub-3"), ids(unasked("off", caller, list())), caller.toString());
            assertEquals(List.of("sub-2"), ids(unasked("off", caller, list().param("learnerId", "learner-2"))), caller.toString());
            assertCarriesTheHiddenTest(unasked("off", caller, one("sub-2")), caller.toString());
        }
    }

    @Test
    @DisplayName("log: the same answers as with the switch off, and one line for each request")
    void logAnswersAsOffAndWritesTheLine() throws Exception {
        for (SignedInCaller caller : PRIVILEGED_ELSEWHERE) {
            Answer whenOff = send("off", caller, list());
            assertEquals(whenOff, send("log", caller, list()), caller.toString());
            assertEquals(List.of(refusal(LIST, "not_staff", caller, "log")), routes.lines());
            verify(courses, times(1)).findOwnersOfSlide(SLIDE);

            whenOff = send("off", caller, one("sub-2"));
            assertEquals(whenOff, send("log", caller, one("sub-2")), caller.toString());
            assertEquals(List.of(refusal(ONE, "not_staff", caller, "log")), routes.lines());
            verify(courses, times(1)).findOwnersOfSlide(SLIDE);
        }
    }

    @Test
    @DisplayName("a service where the switch is not set answers as in log mode")
    void theSwitchIsLogUnlessItIsSet() throws Exception {
        SignedInCaller caller = PRIVILEGED_ELSEWHERE.get(0);
        assertEquals(send("off", caller, list()), send(null, caller, list()));
        assertEquals(List.of(refusal(LIST, "not_staff", caller, "log")), routes.lines());
    }

    @Test
    @DisplayName("enforce: ADMIN or TEACHER of another institute reads only their own rows, which are none, and no hidden test")
    void enforceLeavesTheOwnRows() throws Exception {
        for (SignedInCaller caller : PRIVILEGED_ELSEWHERE) {
            Answer listed = send("enforce", caller, list());
            assertEquals(List.of(), ids(listed), caller.toString());
            assertFalse(listed.body().contains("learner-"), caller.toString());
            verify(rows, never()).findBySlideIdOrderBySubmittedAtDesc(any(), any());
            verify(rows).findBySlideIdAndLearnerIdOrderBySubmittedAtDesc(eq(SLIDE), eq(caller.userId()), any());
            assertEquals(List.of(refusal(LIST, "not_staff", caller, "enforce")), routes.lines());

            // Naming a learner does not bring that learner's rows.
            assertEquals(List.of(), ids(send("enforce", caller, list().param("learnerId", "learner-2"))), caller.toString());
            verify(rows, never()).findBySlideIdAndLearnerIdOrderBySubmittedAtDesc(any(), eq("learner-2"), any());
            assertEquals(List.of(refusal(LIST, "not_staff", caller, "enforce")), routes.lines());

            Answer row = send("enforce", caller, one("sub-2"));
            assertEquals(403, row.status(), caller.toString());
            assertFalse(row.body().contains("written by"), caller.toString());
            assertCarriesNoHiddenTest(row, caller.toString());
            assertEquals(List.of(refusal(ONE, "not_staff", caller, "enforce")), routes.lines());
        }
    }

    @Test
    @DisplayName("enforce: a teacher of another institute still reads the row they wrote as a learner, with the hidden test cut")
    void enforceKeepsTheOwnRow() throws Exception {
        SignedInCaller caller = TEACHER_ELSEWHERE_WITH_A_ROW;
        assertCarriesTheHiddenTest(send("log", caller, one("sub-3")), "log");

        assertEquals(List.of("sub-3"), ids(send("enforce", caller, list())));
        Answer own = send("enforce", caller, one("sub-3"));
        assertEquals(200, own.status());
        assertTrue(own.body().contains("written by learner-3"));
        assertCarriesNoHiddenTest(own, "enforce");
        assertEquals(List.of(refusal(ONE, "not_staff", caller, "enforce")), routes.lines());
    }

    @Test
    @DisplayName("a learner whose account also carries TEACHER reads every row in off and log, and only their own in enforce")
    void aLearnerWhoAlsoCarriesTeacher() throws Exception {
        SignedInCaller caller = LEARNER_WITH_TEACHER;
        assertEquals(List.of("sub-1", "sub-2", "sub-3"), ids(send("off", caller, list())));
        assertEquals(List.of(), routes.lines());
        assertEquals(List.of("sub-1", "sub-2", "sub-3"), ids(send("log", caller, list())));
        assertEquals(List.of(refusal(LIST, "not_staff", caller, "log")), routes.lines());
        assertCarriesTheHiddenTest(send("log", caller, one("sub-1")), "log");

        assertEquals(List.of("sub-2"), ids(send("enforce", caller, list())));
        assertEquals(List.of(refusal(LIST, "not_staff", caller, "enforce")), routes.lines());
        assertEquals(403, send("enforce", caller, one("sub-1")).status());
        Answer own = send("enforce", caller, one("sub-2"));
        assertEquals(200, own.status());
        assertCarriesNoHiddenTest(own, "enforce");
    }

    // ── a lookup that fails ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("when the slide's courses cannot be looked up nobody is refused: every row is answered and the line says so")
    void aLookupThatFailsRefusesNobody() throws Exception {
        when(courses.findOwnersOfSlide(SLIDE)).thenThrow(new QueryTimeoutException("the lookup of slide-1 took too long"));
        for (String mode : CHECKING) {
            for (SignedInCaller caller : List.of(ADMIN, PRIVILEGED_ELSEWHERE.get(0))) {
                String what = mode + " " + caller;
                assertEquals(List.of("sub-1", "sub-2", "sub-3"), ids(send(mode, caller, list())), what);
                assertEquals(List.of("WARN READ_NOT_CHECKED route=" + LIST + " reason=not_staff user=" + caller.userId()
                        + " institute=" + caller.selected() + " error=QueryTimeoutException mode=" + mode), routes.lines(), what);
                assertCarriesTheHiddenTest(send(mode, caller, one("sub-2")), what);
                assertEquals(1, routes.lines().size(), what);
                assertTrue(routes.lines().get(0).startsWith("WARN READ_NOT_CHECKED route=" + ONE + " "), what);
            }
        }
    }

    @Test
    @DisplayName("a row that does not exist is answered 404 in every mode, before anyone is looked at")
    void aRowThatDoesNotExist() throws Exception {
        when(rows.findById("sub-9")).thenReturn(Optional.empty());
        for (String mode : MODES) {
            assertEquals(404, unasked(mode, PRIVILEGED_ELSEWHERE.get(0), one("sub-9")).status(), mode);
        }
    }
}
