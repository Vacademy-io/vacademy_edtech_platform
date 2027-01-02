package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.InstituteStaffRouteAspect;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.features.assessment.controller.AdminReattemptRequestController;
import vacademy.io.assessment_service.features.assessment.controller.LearnerReattemptRequestController;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.request.ProvideReattemptRequestDto;
import vacademy.io.assessment_service.features.assessment.dto.reattempt.CreateReattemptRequestDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentReattemptRequest;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentParticipantsManager;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentReattemptRequestManager;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentReattemptRequestRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.learner_assessment.scope.ScopeReads.RequestFacts;
import vacademy.io.assessment_service.features.learner_assessment.scope.ScopeReads.ReviewFacts;
import vacademy.io.assessment_service.features.notification.service.LearnerRequestStaffNotifier;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.A;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.B;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.MODES;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.user;

/**
 * The request for another attempt or more time and its review, called as the two apps call them,
 * down to the row that is stored, the automation that is published and the staff notice that is
 * queued. In off and log mode both routes go on as sent; in enforce mode a caller who is not
 * registered for the test, a test that does not exist and a reviewer of another institute are
 * refused, and nothing follows a refusal.
 */
class ReattemptRequestParticipantTest {

    private static final String TEST = "test-1";
    private static final String LEARNER = "u-1";
    private static final String NOT_PARTICIPANT = "REATTEMPT_REQUEST_NOT_PARTICIPANT user=u-1 assessment=" + TEST;
    private static final String OTHER_INSTITUTE = "REATTEMPT_REVIEW_OTHER_INSTITUTE reviewer=staff-1 request=req-1";

    private final ScopeReads reads = mock(ScopeReads.class);

    private AssessmentReattemptRequestRepository requests;
    private AssessmentUserRegistrationRepository registrations;
    private AssessmentWorkflowEventPublisher events;
    private StudentAttemptRepository attempts;
    private AssessmentParticipantsManager participants;
    private LearnerRequestStaffNotifier staffNotifier;
    private ScopeFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ScopeFixtures.Lines(ReattemptRequestParticipant.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    private ReattemptRequestParticipant rule(String mode) {
        return new ReattemptRequestParticipant(mode, reads, new ScopeLines());
    }

    /** The manager as it runs, over repositories that remember what was asked of them. */
    private AssessmentReattemptRequestManager manager() {
        AssessmentReattemptRequestManager manager = new AssessmentReattemptRequestManager();
        requests = mock(AssessmentReattemptRequestRepository.class);
        registrations = mock(AssessmentUserRegistrationRepository.class);
        events = mock(AssessmentWorkflowEventPublisher.class);
        attempts = mock(StudentAttemptRepository.class);
        participants = mock(AssessmentParticipantsManager.class);
        staffNotifier = mock(LearnerRequestStaffNotifier.class);
        ReflectionTestUtils.setField(manager, "reattemptRequestRepository", requests);
        ReflectionTestUtils.setField(manager, "assessmentUserRegistrationRepository", registrations);
        ReflectionTestUtils.setField(manager, "assessmentRepository", mock(AssessmentRepository.class));
        ReflectionTestUtils.setField(manager, "assessmentWorkflowEventPublisher", events);
        ReflectionTestUtils.setField(manager, "assessmentParticipantsManager", participants);
        ReflectionTestUtils.setField(manager, "studentAttemptRepository", attempts);
        ReflectionTestUtils.setField(manager, "questionMappingRepository", mock(QuestionAssessmentSectionMappingRepository.class));
        ReflectionTestUtils.setField(manager, "staffNotifier", staffNotifier);
        when(requests.save(any(AssessmentReattemptRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        return manager;
    }

    private MockMvc requestRoute(ReattemptRequestParticipant rule) {
        LearnerReattemptRequestController controller = new LearnerReattemptRequestController();
        ReflectionTestUtils.setField(controller, "reattemptRequestManager", manager());
        ReflectionTestUtils.setField(controller, "reattemptRequestParticipant", rule);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private MockMvc reviewRoute(ReattemptRequestParticipant rule) {
        AdminReattemptRequestController controller = new AdminReattemptRequestController();
        ReflectionTestUtils.setField(controller, "reattemptRequestManager", manager());
        ReflectionTestUtils.setField(controller, "reattemptRequestParticipant", rule);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** The body of the learner app's request dialog. */
    private static String body(String assessmentId, String instituteId, String attemptId) {
        return "{\"assessment_id\":\"" + assessmentId + "\",\"institute_id\":\"" + instituteId
                + "\",\"request_type\":\"TIME_INCREASE\",\"reason\":\"Power cut\",\"attempt_id\":"
                + (attemptId == null ? "null" : "\"" + attemptId + "\"") + ",\"question_id\":null}";
    }

    private static AssessmentUserRegistration registration(String instituteId) {
        Assessment assessment = new Assessment();
        assessment.setId(TEST);
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setId("reg-1");
        registration.setUserId(LEARNER);
        registration.setInstituteId(instituteId);
        registration.setAssessment(assessment);
        return registration;
    }

    /** Sends the request; {@code registered} is the caller's registration for the test, or null. */
    private MockHttpServletResponse send(String mode, CustomUserDetails caller, String body,
                                         AssessmentUserRegistration registered) throws Exception {
        return send(rule(mode), caller, body, registered);
    }

    /** The same through a rule that remembers the lines it wrote before. */
    private MockHttpServletResponse send(ReattemptRequestParticipant rule, CustomUserDetails caller, String body,
                                         AssessmentUserRegistration registered) throws Exception {
        MockMvc route = requestRoute(rule);
        when(registrations.findTopByUserIdAndAssessmentId(LEARNER, TEST)).thenReturn(Optional.ofNullable(registered));
        return route.perform(post("/assessment-service/learner/reattempt-request/v1").header("clientId", A)
                .requestAttr("user", caller).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    /** The request was stored with this institute and attempt, the automation was published and staff were told. */
    private void assertStoredAndSent(String instituteId, String attemptId) {
        ArgumentCaptor<AssessmentReattemptRequest> stored = ArgumentCaptor.forClass(AssessmentReattemptRequest.class);
        verify(requests).save(stored.capture());
        assertThat(stored.getValue().getAssessmentId()).isEqualTo(TEST);
        assertThat(stored.getValue().getUserId()).isEqualTo(LEARNER);
        assertThat(stored.getValue().getInstituteId()).isEqualTo(instituteId);
        assertThat(stored.getValue().getAttemptId()).isEqualTo(attemptId);
        assertThat(stored.getValue().getStatus()).isEqualTo("PENDING");
        verify(events).publishReattemptRequested(eq(stored.getValue()), any(), any());
        ArgumentCaptor<LearnerRequestStaffNotifier.NewRequest> notice =
                ArgumentCaptor.forClass(LearnerRequestStaffNotifier.NewRequest.class);
        verify(staffNotifier).notifyStaffAsync(notice.capture());
        assertThat(notice.getValue().instituteId()).isEqualTo(instituteId);
        assertThat(notice.getValue().learnerUserId()).isEqualTo(LEARNER);
    }

    private void assertNothingStoredOrSent() {
        verify(requests, never()).save(any());
        verify(events, never()).publishReattemptRequested(any(), any(), any());
        verify(staffNotifier, never()).notifyStaffAsync(any());
    }

    /** The lines of one row of a table, with the mode put in. */
    private static List<String> linesOf(Object templates, String mode) {
        return ((List<?>) templates).stream().map(line -> String.format((String) line, mode)).toList();
    }

    // ------------------------------------------------------------------ the request

    @Test
    void aRegisteredLearnerInTheLiveTestIsStoredAndSentInEveryMode() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-1")).thenReturn(new RequestFacts(true, true, A, null, LEARNER, TEST));
        for (String mode : MODES) {
            MockHttpServletResponse response = send(mode, user(LEARNER, "STUDENT"), body(TEST, A, "att-1"), registration(A));
            assertThat(response.getStatus()).as(mode).isEqualTo(200);
            assertThat(response.getContentAsString()).contains("\"status\":\"PENDING\"", "\"institute_id\":\"" + A + "\"");
            assertStoredAndSent(A, "att-1");
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** A guardian who views the app as their child holds the child's token: the request is the child's. */
    @Test
    void aGuardianWithTheChildsTokenFilesTheChildsRequestInEveryMode() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(true, true, A, null, null, null));
        for (String mode : MODES) {
            assertThat(send(mode, user(LEARNER, "STUDENT"), body(TEST, A, null), registration(A)).getStatus()).as(mode).isEqualTo(200);
            assertStoredAndSent(A, null);
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** A registered learner's request is stored under the registration's institute, whatever the body names. */
    @Test
    void aRegisteredLearnerNamingAnotherInstituteIsStoredUnderTheRegistrationsInEveryMode() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-1")).thenReturn(new RequestFacts(true, true, A, null, LEARNER, TEST));
        for (String mode : MODES) {
            assertThat(send(mode, user(LEARNER, "STUDENT"), body(TEST, B, "att-1"), registration(A)).getStatus()).as(mode).isEqualTo(200);
            assertStoredAndSent(A, "att-1");
        }
        assertThat(lines.answering()).isEmpty();
    }

    @Test
    void aCallerWhoIsNotRegisteredForTheTest() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-1")).thenReturn(new RequestFacts(true, false, null, null, "u-2", TEST));
        String line = NOT_PARTICIPANT + " institute_named=" + B + " attempt_named=other test_exists=true mode=%s registered=false app=-";

        // off: stored under the institute of the body, with the attempt id of the body, and sent on.
        assertThat(send("off", user(LEARNER, "STUDENT"), body(TEST, B, "att-1"), null).getStatus()).isEqualTo(200);
        assertStoredAndSent(B, "att-1");
        assertThat(lines.answering()).isEmpty();

        // log: the same, and the line.
        assertThat(send("log", user(LEARNER, "STUDENT"), body(TEST, B, "att-1"), null).getStatus()).isEqualTo(200);
        assertStoredAndSent(B, "att-1");
        assertThat(lines.answering()).containsExactly(String.format(line, "log"));

        // enforce: refused as the route refuses other input, and nothing follows.
        lines.clear();
        MockHttpServletResponse refused = send("enforce", user(LEARNER, "STUDENT"), body(TEST, B, "att-1"), null);
        assertThat(refused.getStatus()).isEqualTo(510);
        assertThat(refused.getContentAsString()).contains("You are not registered for this assessment");
        assertNothingStoredOrSent();
        assertThat(lines.answering()).containsExactly(String.format(line, "enforce"));
    }

    @Test
    void aTestThatDoesNotExist() throws Exception {
        when(reads.requestFacts(LEARNER, "made-up", null)).thenReturn(new RequestFacts(false, false, null, null, null, null));
        String line = "REATTEMPT_REQUEST_NOT_PARTICIPANT user=u-1 assessment=made-up institute_named=" + A
                + " attempt_named=none test_exists=false mode=%s registered=false app=-";

        for (String mode : List.of("off", "log")) {
            MockMvc route = requestRoute(rule(mode));
            MockHttpServletResponse stored = route.perform(post("/assessment-service/learner/reattempt-request/v1")
                    .requestAttr("user", user(LEARNER, "STUDENT")).contentType(MediaType.APPLICATION_JSON)
                    .content(body("made-up", A, null))).andReturn().getResponse();
            assertThat(stored.getStatus()).as(mode).isEqualTo(200);
            ArgumentCaptor<AssessmentReattemptRequest> row = ArgumentCaptor.forClass(AssessmentReattemptRequest.class);
            verify(requests).save(row.capture());
            assertThat(row.getValue().getAssessmentId()).isEqualTo("made-up");
            assertThat(row.getValue().getInstituteId()).isEqualTo(A);
            verify(events).publishReattemptRequested(eq(row.getValue()), any(), any());
            verify(staffNotifier).notifyStaffAsync(any());
        }
        assertThat(lines.answering()).containsExactly(String.format(line, "log"));

        lines.clear();
        MockHttpServletResponse refused = requestRoute(rule("enforce")).perform(post("/assessment-service/learner/reattempt-request/v1")
                .requestAttr("user", user(LEARNER, "STUDENT")).contentType(MediaType.APPLICATION_JSON)
                .content(body("made-up", A, null))).andReturn().getResponse();
        assertThat(refused.getStatus()).isEqualTo(510);
        assertThat(refused.getContentAsString()).contains("Assessment not found");
        assertNothingStoredOrSent();
        assertThat(lines.answering()).containsExactly(String.format(line, "enforce"));
    }

    /** A registration row whose test is gone is refused like any test that does not exist, with its line. */
    @Test
    void aRegistrationWhoseTestDoesNotExist() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(false, true, A, null, null, null));
        String line = NOT_PARTICIPANT + " institute_named=" + A + " attempt_named=none test_exists=false mode=%s registered=true app=-";

        assertThat(send("log", user(LEARNER, "STUDENT"), body(TEST, A, null), registration(A)).getStatus()).isEqualTo(200);
        assertStoredAndSent(A, null);

        MockHttpServletResponse refused = send("enforce", user(LEARNER, "STUDENT"), body(TEST, A, null), registration(A));
        assertThat(refused.getStatus()).isEqualTo(510);
        assertThat(refused.getContentAsString()).contains("Assessment not found");
        assertNothingStoredOrSent();
        assertThat(lines.answering()).containsExactly(String.format(line, "log"), String.format(line, "enforce"));
    }

    @Test
    void anotherPersonsAttemptId() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-2")).thenReturn(new RequestFacts(true, true, A, null, "u-2", TEST));
        String line = NOT_PARTICIPANT + " institute_named=" + A + " attempt_named=other test_exists=true mode=%s registered=true app=-";
        Object[][] expected = {
                // mode       today's attempt id   attempt id stored   line
                {"off",     "att-2",             "att-2",            null},
                {"log",     "att-2",             "att-2",            String.format(line, "log")},
                {"enforce", "att-2",             null,               String.format(line, "enforce")},
        };
        for (Object[] row : expected) {
            lines.clear();
            assertThat(send((String) row[0], user(LEARNER, "STUDENT"), body(TEST, A, "att-2"), registration(A)).getStatus()).isEqualTo(200);
            assertStoredAndSent(A, (String) row[2]);
            assertThat(lines.answering()).as("%s", row[0]).isEqualTo(row[3] == null ? List.of() : List.of(row[3]));
        }
    }

    /**
     * An attempt is the caller's when it is registered under the user id they have now. One they made
     * under an earlier user id reads like any other person's, and so does their registration.
     */
    @Test
    void theCallersOwnAttemptThatIsRegisteredUnderAnEarlierUserId() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-0")).thenReturn(new RequestFacts(true, false, null, null, "u-1-before", TEST));
        String line = NOT_PARTICIPANT + " institute_named=" + A + " attempt_named=other test_exists=true mode=%s registered=false app=-";

        for (String mode : List.of("off", "log")) {
            assertThat(send(mode, user(LEARNER, "STUDENT"), body(TEST, A, "att-0"), null).getStatus()).as(mode).isEqualTo(200);
            assertStoredAndSent(A, "att-0");
        }
        assertThat(lines.answering()).containsExactly(String.format(line, "log"));

        lines.clear();
        assertThat(send("enforce", user(LEARNER, "STUDENT"), body(TEST, A, "att-0"), null).getStatus()).isEqualTo(510);
        assertNothingStoredOrSent();
        assertThat(lines.answering()).containsExactly(String.format(line, "enforce"));
    }

    @Test
    void anAttemptIdThatMatchesNoAttemptAndTheCallersAttemptOfAnotherTest() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-none")).thenReturn(new RequestFacts(true, true, A, null, null, null));
        when(reads.requestFacts(LEARNER, TEST, "att-elsewhere")).thenReturn(new RequestFacts(true, true, A, null, LEARNER, "test-2"));

        assertThat(send("log", user(LEARNER, "STUDENT"), body(TEST, A, "att-none"), registration(A)).getStatus()).isEqualTo(200);
        assertStoredAndSent(A, "att-none");
        assertThat(send("enforce", user(LEARNER, "STUDENT"), body(TEST, A, "att-none"), registration(A)).getStatus()).isEqualTo(200);
        assertStoredAndSent(A, null);

        assertThat(send("log", user(LEARNER, "STUDENT"), body(TEST, A, "att-elsewhere"), registration(A)).getStatus()).isEqualTo(200);
        assertStoredAndSent(A, "att-elsewhere");
        assertThat(send("enforce", user(LEARNER, "STUDENT"), body(TEST, A, "att-elsewhere"), registration(A)).getStatus()).isEqualTo(200);
        assertStoredAndSent(A, null);

        String start = NOT_PARTICIPANT + " institute_named=" + A;
        assertThat(lines.answering()).containsExactly(
                start + " attempt_named=other test_exists=true mode=log registered=true app=-",
                start + " attempt_named=other test_exists=true mode=enforce registered=true app=-",
                start + " attempt_named=own test_exists=true mode=log registered=true app=-",
                start + " attempt_named=own test_exists=true mode=enforce registered=true app=-");
    }

    /**
     * Text that is no id names no attempt: it is not asked about, so what can be read about the test
     * and the registration still is.
     */
    @Test
    void anAttemptIdThatIsNoId() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(true, true, A, null, null, null));
        String line = NOT_PARTICIPANT + " institute_named=" + A + " attempt_named=other test_exists=true mode=%s registered=true app=-";
        for (String[] text : new String[][] {{"att\\u0000-1", "att\0-1"}, {"att 1", "att 1"}, {"a".repeat(65), "a".repeat(65)}}) {
            lines.clear();
            assertThat(send("log", user(LEARNER, "STUDENT"), body(TEST, A, text[0]), registration(A)).getStatus()).isEqualTo(200);
            assertStoredAndSent(A, text[1]);
            assertThat(send("enforce", user(LEARNER, "STUDENT"), body(TEST, A, text[0]), registration(A)).getStatus()).isEqualTo(200);
            assertStoredAndSent(A, null);
            assertThat(lines.answering()).containsExactly(String.format(line, "log"), String.format(line, "enforce"));
        }
        verify(reads, times(6)).requestFacts(LEARNER, TEST, null);
        verifyNoMoreInteractions(reads);
    }

    @Test
    void aCallerWhoIsNotRegisteredAndAnAttemptIdThatIsNoId() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(true, false, null, null, null, null));

        assertThat(send("log", user(LEARNER, "STUDENT"), body(TEST, B, "att\\u0000-1"), null).getStatus()).isEqualTo(200);
        assertStoredAndSent(B, "att\0-1");
        assertThat(send("enforce", user(LEARNER, "STUDENT"), body(TEST, B, "att\\u0000-1"), null).getStatus()).isEqualTo(510);
        assertNothingStoredOrSent();
    }

    /** A blank attempt id names none: no line, and enforce mode stores none. */
    @Test
    void aBlankAttemptId() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(true, true, A, null, null, null));
        String[][] expected = {
                // mode       as sent   stored
                {"off",     "",       ""},
                {"log",     "",       ""},
                {"enforce", "",       null},
        };
        for (String[] row : expected) {
            assertThat(send(row[0], user(LEARNER, "STUDENT"), body(TEST, A, row[1]), registration(A)).getStatus()).as(row[0]).isEqualTo(200);
            assertStoredAndSent(A, row[2]);
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** A problem report is stored and staff are told; no automation runs for one. */
    @Test
    void aProblemReport() throws Exception {
        String report = "{\"assessment_id\":\"" + TEST + "\",\"institute_id\":\"" + B + "\",\"request_type\":\"PROBLEM_REPORT\","
                + "\"reason\":\"The figure is missing\",\"attempt_id\":\"att-1\",\"question_id\":\"q-1\"}";
        Object[][] expected = {
                // registered   mode       stored under
                {true,          "off",     A},
                {true,          "log",     A},
                {true,          "enforce", A},
                {false,         "off",     B},
                {false,         "log",     B},
                {false,         "enforce", null},
        };
        for (Object[] row : expected) {
            boolean registered = (Boolean) row[0];
            when(reads.requestFacts(LEARNER, TEST, "att-1")).thenReturn(registered
                    ? new RequestFacts(true, true, A, null, LEARNER, TEST) : new RequestFacts(true, false, null, null, null, null));
            lines.clear();
            int status = send((String) row[1], user(LEARNER, "STUDENT"), report, registered ? registration(A) : null).getStatus();

            String what = "registered " + registered + ", " + row[1];
            verify(events, never()).publishReattemptRequested(any(), any(), any());
            if (row[2] == null) {
                assertThat(status).as(what).isEqualTo(510);
                assertNothingStoredOrSent();
            } else {
                assertThat(status).as(what).isEqualTo(200);
                ArgumentCaptor<AssessmentReattemptRequest> stored = ArgumentCaptor.forClass(AssessmentReattemptRequest.class);
                verify(requests).save(stored.capture());
                assertThat(stored.getValue().getRequestType()).isEqualTo("PROBLEM_REPORT");
                assertThat(stored.getValue().getInstituteId()).as(what).isEqualTo(row[2]);
                assertThat(stored.getValue().getAttemptId()).as(what).isEqualTo("att-1");
                verify(staffNotifier).notifyStaffAsync(any());
            }
            assertThat(lines.answering()).as(what).hasSize(registered || "off".equals(row[1]) ? 0 : 1);
        }
    }

    /** The line says when an installed app sent the request: its builds stay in use for a long time. */
    @Test
    void theLineSaysWhichKindOfAppSentTheRequest() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-1")).thenReturn(new RequestFacts(true, false, null, null, LEARNER, "test-2"));
        requestRoute(rule("log")).perform(post("/assessment-service/learner/reattempt-request/v1").header("Origin", "https://localhost")
                .requestAttr("user", user(LEARNER, "STUDENT")).contentType(MediaType.APPLICATION_JSON).content(body(TEST, A, "att-1")));
        assertThat(lines.answering()).containsExactly(NOT_PARTICIPANT + " institute_named=" + A
                + " attempt_named=own test_exists=true mode=log registered=false app=installed");
    }

    /** The app names the test it last opened: a learner's own attempt can arrive with another test's id. */
    @Test
    void theCallersOwnAttemptSentWithATestTheyAreNotRegisteredFor() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-1")).thenReturn(new RequestFacts(true, false, null, null, LEARNER, "test-2"));

        assertThat(send("log", user(LEARNER, "STUDENT"), body(TEST, A, "att-1"), null).getStatus()).isEqualTo(200);
        assertStoredAndSent(A, "att-1");
        assertThat(send("enforce", user(LEARNER, "STUDENT"), body(TEST, A, "att-1"), null).getStatus()).isEqualTo(510);
        assertNothingStoredOrSent();
        assertThat(lines.answering()).containsExactly(
                NOT_PARTICIPANT + " institute_named=" + A + " attempt_named=own test_exists=true mode=log registered=false app=-",
                NOT_PARTICIPANT + " institute_named=" + A + " attempt_named=own test_exists=true mode=enforce registered=false app=-");
    }

    /**
     * A registration may carry no institute (the column allows it). The institute of the body is
     * never the one stored in enforce mode: it is the one institute the test is mapped to.
     */
    @Test
    void aRegistrationThatCarriesNoInstitute() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(true, true, null, A, null, null));
        String line = NOT_PARTICIPANT + " institute_named=" + B + " attempt_named=none test_exists=true mode=%s registered=no_institute app=-";
        Object[][] expected = {
                // mode       named   as sent   stored under   line
                {"off",     B,      B,        B,             null},
                {"log",     B,      B,        B,             String.format(line, "log")},
                {"enforce", B,      B,        A,             String.format(line, "enforce")},
                // The app of the test's own institute names that one: nothing differs, no line.
                {"off",     A,      A,        A,             null},
                {"log",     A,      A,        A,             null},
                {"enforce", A,      A,        A,             null},
        };
        for (Object[] row : expected) {
            lines.clear();
            assertThat(send((String) row[0], user(LEARNER, "STUDENT"), body(TEST, (String) row[1], null), registration(null)).getStatus())
                    .as("%s %s", row[0], row[1]).isEqualTo(200);
            assertStoredAndSent((String) row[3], null);
            if (!"enforce".equals(row[0])) {
                assertThat(row[3]).as("as sent in %s", row[0]).isEqualTo(row[2]);
            }
            assertThat(lines.answering()).as("%s %s", row[0], row[1]).isEqualTo(row[4] == null ? List.of() : List.of(row[4]));
        }
    }

    /** Neither the registration nor the test's mapping names one institute: the route has none to file under. */
    @Test
    void aRegistrationWithoutAnInstituteForATestOfNoneOrSeveral() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(true, true, null, null, null, null));
        String line = NOT_PARTICIPANT + " institute_named=" + B + " attempt_named=none test_exists=true mode=%s registered=no_institute app=-";

        for (String mode : List.of("off", "log")) {
            assertThat(send(mode, user(LEARNER, "STUDENT"), body(TEST, B, null), registration(null)).getStatus()).isEqualTo(200);
            assertStoredAndSent(B, null);
        }
        assertThat(lines.answering()).containsExactly(String.format(line, "log"));

        lines.clear();
        MockHttpServletResponse refused = send("enforce", user(LEARNER, "STUDENT"), body(TEST, B, null), registration(null));
        assertThat(refused.getStatus()).isEqualTo(510);
        assertThat(refused.getContentAsString()).contains("Could not resolve the institute for this assessment");
        assertNothingStoredOrSent();
        assertThat(lines.answering()).containsExactly(String.format(line, "enforce"));
    }

    /** Without an institute in the body either, off and log mode answer as the route does; no line. */
    @Test
    void aRegistrationWithoutAnInstituteAndABodyWithoutOne() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, null)).thenReturn(new RequestFacts(true, true, null, A, null, null));
        String body = "{\"assessment_id\":\"" + TEST + "\",\"request_type\":\"REATTEMPT\",\"reason\":\"Power cut\"}";
        for (String mode : List.of("off", "log")) {
            MockHttpServletResponse refused = send(mode, user(LEARNER, "STUDENT"), body, registration(null));
            assertThat(refused.getStatus()).as(mode).isEqualTo(510);
            assertThat(refused.getContentAsString()).contains("Could not resolve the institute for this assessment");
            assertNothingStoredOrSent();
        }
        assertThat(send("enforce", user(LEARNER, "STUDENT"), body, registration(null)).getStatus()).isEqualTo(200);
        assertStoredAndSent(A, null);
        assertThat(lines.answering()).isEmpty();
    }

    @Test
    void whenTheQuestionCannotBeAnsweredTheRequestGoesOnAsSent() throws Exception {
        when(reads.requestFacts(anyString(), anyString(), any())).thenThrow(new IllegalStateException("no connection"));
        for (String mode : List.of("log", "enforce")) {
            lines.clear();
            assertThat(send(mode, user(LEARNER, "STUDENT"), body(TEST, B, "att-2"), null).getStatus()).as(mode).isEqualTo(200);
            assertStoredAndSent(B, "att-2");
            assertThat(send(mode, user(LEARNER, "STUDENT"), body(TEST, B, null), null).getStatus()).as(mode).isEqualTo(200);
            assertStoredAndSent(B, null);
            assertThat(lines.answering()).containsExactly(
                    NOT_PARTICIPANT + " institute_named=" + B + " attempt_named=unknown test_exists=unknown mode=" + mode
                            + " registered=unknown reason=unknown app=-",
                    NOT_PARTICIPANT + " institute_named=" + B + " attempt_named=none test_exists=unknown mode=" + mode
                            + " registered=unknown reason=unknown app=-");
        }
    }

    /** The read fails after it answered, and answers after it failed: each of the two has its own line. */
    @Test
    void aRequestQuestionThatIsAnsweredOnlyOnce() throws Exception {
        RequestFacts notRegistered = new RequestFacts(true, false, null, null, "u-2", TEST);
        IllegalStateException failed = new IllegalStateException("no connection");
        String start = NOT_PARTICIPANT + " institute_named=" + B;
        String refused = start + " attempt_named=other test_exists=true mode=%s registered=false app=-";
        String unanswered = start + " attempt_named=unknown test_exists=unknown mode=%s registered=unknown reason=unknown app=-";
        Object[][] expected = {
                // the read             mode       statuses     lines
                {"answers, fails",    "off",     200, 200,    List.of()},
                {"answers, fails",    "log",     200, 200,    List.of(refused, unanswered)},
                {"answers, fails",    "enforce", 510, 200,    List.of(refused, unanswered)},
                {"fails, answers",    "off",     200, 200,    List.of()},
                {"fails, answers",    "log",     200, 200,    List.of(unanswered, refused)},
                {"fails, answers",    "enforce", 200, 510,    List.of(unanswered, refused)},
        };
        for (Object[] row : expected) {
            String what = row[0] + ", " + row[1];
            lines.clear();
            if ("answers, fails".equals(row[0])) {
                doReturn(notRegistered).doThrow(failed).when(reads).requestFacts(LEARNER, TEST, "att-2");
            } else {
                doThrow(failed).doReturn(notRegistered).when(reads).requestFacts(LEARNER, TEST, "att-2");
            }
            ReattemptRequestParticipant rule = rule((String) row[1]);
            for (int i = 2; i < 4; i++) {
                assertThat(send(rule, user(LEARNER, "STUDENT"), body(TEST, B, "att-2"), null).getStatus()).as(what).isEqualTo(row[i]);
                if ((int) row[i] == 200) {
                    assertStoredAndSent(B, "att-2");
                } else {
                    assertNothingStoredOrSent();
                }
            }
            assertThat(lines.answering()).as(what).isEqualTo(linesOf(row[4], (String) row[1]));
        }
    }

    /** Without their lines log mode lets both routes go on as sent and enforce mode still refuses. */
    @Test
    void aLineThatCannotBeWrittenDecidesNothing() throws Exception {
        when(reads.requestFacts(LEARNER, TEST, "att-2")).thenReturn(new RequestFacts(true, false, null, null, "u-2", TEST));
        when(reads.reviewFacts("req-1", B)).thenReturn(new ReviewFacts(false, false));
        Object[][] expected = {
                // mode       status of both routes
                {"log",     200},
                {"enforce", 510},
        };
        for (Object[] row : expected) {
            lines.clear();
            MockMvc request = requestRoute(new ReattemptRequestParticipant((String) row[0], reads, ScopeFixtures.brokenLines()));
            assertThat(request.perform(post("/assessment-service/learner/reattempt-request/v1")
                    .requestAttr("user", user(LEARNER, "STUDENT")).contentType(MediaType.APPLICATION_JSON)
                    .content(body(TEST, B, "att-2"))).andReturn().getResponse().getStatus()).as("%s", row[0]).isEqualTo(row[1]);
            if ("log".equals(row[0])) {
                assertStoredAndSent(B, "att-2");
            } else {
                assertNothingStoredOrSent();
            }

            MockMvc review = reviewRoute(new ReattemptRequestParticipant((String) row[0], reads, ScopeFixtures.brokenLines()));
            when(requests.findByIdForUpdate("req-1")).thenReturn(Optional.of(pending("PROBLEM_REPORT", B)));
            assertThat(review.perform(post("/assessment-service/admin/reattempt-request/v1/req-1/review").param("instituteId", B)
                    .requestAttr("user", user("staff-1", "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"RESOLVED\"}")).andReturn().getResponse().getStatus()).as("%s", row[0]).isEqualTo(row[1]);
            verify(requests, "log".equals(row[0]) ? times(1) : never()).save(any());

            assertThat(lines.answering()).as("%s", row[0]).containsExactly("Request line could not be written: IllegalStateException",
                    "Review line could not be written: IllegalStateException");
        }
    }

    /** An error inside the check itself: both routes go on as sent, and a line says that the check was not made. */
    @Test
    void anErrorOfTheCheckNeverReachesTheCaller() {
        for (String mode : List.of("log", "enforce")) {
            lines.clear();
            CreateReattemptRequestDto body = new CreateReattemptRequestDto();
            body.setAssessmentId(TEST);
            body.setInstituteId(B);
            body.setAttemptId("att-2");
            assertThatCode(() -> rule(mode).beforeRequest(ScopeFixtures.unreadableUser(), body)).as(mode).doesNotThrowAnyException();
            assertThat(body.getInstituteId()).as(mode).isEqualTo(B);
            assertThat(body.getAttemptId()).as(mode).isEqualTo("att-2");
            assertThatCode(() -> rule(mode).beforeReview(ScopeFixtures.unreadableUser(), "req-1", B)).as(mode).doesNotThrowAnyException();
            assertThat(lines.answering()).as(mode).containsExactly("Request check could not be made: IllegalStateException",
                    "Review check could not be made: IllegalStateException");
        }
        verifyNoInteractions(reads);
    }

    @Test
    void aPlatformSuperAdminFilesAsSentInEveryMode() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(LEARNER)).thenReturn(true);
            for (String mode : MODES) {
                assertThat(send(mode, user(LEARNER), body(TEST, B, "att-2"), null).getStatus()).as(mode).isEqualTo(200);
                assertStoredAndSent(B, "att-2");
            }
        }
        assertThat(lines.answering()).isEmpty();
        verifyNoInteractions(reads);
    }

    /** What the route refuses by itself is refused the same way in every mode, with nothing read for it. */
    @Test
    void aRequestWithoutATestIsRefusedByTheRouteItself() throws Exception {
        for (String mode : MODES) {
            MockHttpServletResponse refused = send(mode, user(LEARNER, "STUDENT"),
                    "{\"institute_id\":\"" + A + "\",\"reason\":\"Power cut\"}", null);
            assertThat(refused.getStatus()).as(mode).isEqualTo(510);
            assertThat(refused.getContentAsString()).contains("assessment_id is required");
        }
        assertThat(lines.answering()).isEmpty();
        verifyNoInteractions(reads);
    }

    @Test
    void oneLinePerCallerTestAndReasonInTenMinutes() throws Exception {
        when(reads.requestFacts(eq(LEARNER), anyString(), any())).thenReturn(new RequestFacts(true, false, null, null, null, null));
        ReattemptRequestParticipant logging = rule("log");
        for (String test : List.of("test-1", "test-2", "test-1", "test-2")) {
            requestRoute(logging).perform(post("/assessment-service/learner/reattempt-request/v1")
                    .requestAttr("user", user(LEARNER, "STUDENT")).contentType(MediaType.APPLICATION_JSON)
                    .content(body(test, A, null)));
        }
        String end = " institute_named=" + A + " attempt_named=none test_exists=true mode=log registered=false app=-";
        assertThat(lines.answering()).containsExactly("REATTEMPT_REQUEST_NOT_PARTICIPANT user=u-1 assessment=test-1" + end,
                "REATTEMPT_REQUEST_NOT_PARTICIPANT user=u-1 assessment=test-2" + end);
    }

    @Test
    void oneLinePerCallerForIdsThatAreNoTest() throws Exception {
        when(reads.requestFacts(eq(LEARNER), anyString(), any())).thenReturn(new RequestFacts(false, false, null, null, null, null));
        ReattemptRequestParticipant logging = rule("log");
        for (String test : List.of("made-up-1", "made-up-2", "made-up-3")) {
            requestRoute(logging).perform(post("/assessment-service/learner/reattempt-request/v1")
                    .requestAttr("user", user(LEARNER, "STUDENT")).contentType(MediaType.APPLICATION_JSON)
                    .content(body(test, A, null)));
        }
        assertThat(lines.answering()).containsExactly("REATTEMPT_REQUEST_NOT_PARTICIPANT user=u-1 assessment=made-up-1"
                + " institute_named=" + A + " attempt_named=none test_exists=false mode=log registered=false app=-");
    }

    @Test
    void theRequestLineCarriesIdsAndFixedWordsOnly() throws Exception {
        when(reads.requestFacts(eq(LEARNER), anyString(), any())).thenReturn(new RequestFacts(false, false, null, null, null, null));
        requestRoute(rule("log")).perform(post("/assessment-service/learner/reattempt-request/v1")
                .requestAttr("user", user(LEARNER, "STUDENT")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assessment_id\":\"x y user=u-9\",\"institute_id\":\"someone@example.com\","
                        + "\"reason\":\"My phone number is 5550100\",\"attempt_id\":\"att 1\"}"));
        assertThat(lines.answering()).containsExactly("REATTEMPT_REQUEST_NOT_PARTICIPANT user=u-1 assessment=invalid"
                + " institute_named=invalid attempt_named=other test_exists=false mode=log registered=false app=-");
    }

    // ------------------------------------------------------------------ the review

    private static AssessmentReattemptRequest pending(String type, String instituteId) {
        return AssessmentReattemptRequest.builder().id("req-1").assessmentId(TEST).instituteId(instituteId)
                .userId(LEARNER).requestType(type).reason("please").status("PENDING").build();
    }

    private static StudentAttempt attempt(String id, String userId) {
        AssessmentUserRegistration registration = registration(A);
        registration.setId("reg-" + userId);
        registration.setUserId(userId);
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId(id);
        attempt.setRegistration(registration);
        attempt.setStatus("LIVE");
        attempt.setMaxTime(60);
        return attempt;
    }

    /** The admin inbox approves the request with id req-1, as staff of {@code instituteId}. */
    private MockHttpServletResponse approve(String mode, CustomUserDetails reviewer, String instituteId,
                                            AssessmentReattemptRequest request, String body) throws Exception {
        return approve(rule(mode), reviewer, instituteId, request, body);
    }

    /** The same through a rule that remembers the lines it wrote before. */
    private MockHttpServletResponse approve(ReattemptRequestParticipant rule, CustomUserDetails reviewer, String instituteId,
                                            AssessmentReattemptRequest request, String body) throws Exception {
        MockMvc route = reviewRoute(rule);
        when(requests.findByIdForUpdate("req-1")).thenReturn(Optional.ofNullable(request));
        StudentAttempt own = attempt("att-own", LEARNER);
        when(registrations.findTopByUserIdAndAssessmentId(LEARNER, TEST)).thenReturn(Optional.of(own.getRegistration()));
        when(attempts.findTopByRegistrationOrderByCreatedAtDesc(own.getRegistration())).thenReturn(Optional.of(own));
        when(attempts.findByIdWithRegistration("att-stranger")).thenReturn(Optional.of(attempt("att-stranger", "u-2")));
        when(attempts.addMinutesToLiveAttempt("att-own", 15, "LIVE")).thenReturn(1);
        return route.perform(post("/assessment-service/admin/reattempt-request/v1/req-1/review").param("instituteId", instituteId)
                .header("clientId", instituteId).requestAttr("user", reviewer)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private static final String MORE_TIME = "{\"status\":\"APPROVED\",\"granted_minutes\":15,\"review_note\":\"ok\"}";
    private static final String ANOTHER_ATTEMPT = "{\"status\":\"APPROVED\",\"granted_count\":2}";

    @Test
    void staffOfTheTestsInstituteReviewInEveryMode() throws Exception {
        when(reads.reviewFacts("req-1", A)).thenReturn(new ReviewFacts(true, true));
        for (String mode : MODES) {
            MockHttpServletResponse response = approve(mode, user("staff-1", "ADMIN"), A, pending("TIME_INCREASE", A), MORE_TIME);
            assertThat(response.getStatus()).as(mode).isEqualTo(200);
            assertThat(response.getContentAsString()).contains("\"status\":\"APPROVED\"", "\"granted_minutes\":15");
            verify(attempts).addMinutesToLiveAttempt("att-own", 15, "LIVE");
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** The test belongs to the parent institute; the learner is registered in the reviewer's own. */
    @Test
    void staffOfTheInstituteTheRequesterIsRegisteredInReviewInEveryMode() throws Exception {
        when(reads.reviewFacts("req-1", A)).thenReturn(new ReviewFacts(false, true));
        for (String mode : MODES) {
            assertThat(approve(mode, user("staff-1", "TEACHER"), A, pending("REATTEMPT", A), ANOTHER_ATTEMPT).getStatus())
                    .as(mode).isEqualTo(200);
            verify(participants).provideReattempt(any(), eq(TEST), eq(A), eq(new ProvideReattemptRequestDto(List.of("reg-u-1"), 2)));
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** A request filed before the learner was registered, under an institute the test is mapped to. */
    @Test
    void staffOfTheTestsInstituteReviewARequestOfALearnerWithoutARegistrationThere() throws Exception {
        when(reads.reviewFacts("req-1", A)).thenReturn(new ReviewFacts(true, false));
        for (String mode : MODES) {
            assertThat(approve(mode, user("staff-1", "ADMIN"), A, pending("TIME_INCREASE", A), MORE_TIME).getStatus())
                    .as(mode).isEqualTo(200);
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** The request was filed under institute B; neither the test nor the requester's registration is B's. */
    @Test
    void staffOfAnotherInstitute() throws Exception {
        when(reads.reviewFacts("req-1", B)).thenReturn(new ReviewFacts(false, false));
        String line = OTHER_INSTITUTE + " reviewer_institute=" + B + " mode=%s app=-";

        // off: reviewed, and the minutes go to the requester's live attempt.
        assertThat(approve("off", user("staff-1", "ADMIN"), B, pending("TIME_INCREASE", B), MORE_TIME).getStatus()).isEqualTo(200);
        verify(attempts).addMinutesToLiveAttempt("att-own", 15, "LIVE");
        verify(requests).save(any());
        assertThat(lines.answering()).isEmpty();

        // log: the same, and the line.
        AssessmentReattemptRequest request = pending("TIME_INCREASE", B);
        MockHttpServletResponse logged = approve("log", user("staff-1", "ADMIN"), B, request, MORE_TIME);
        assertThat(logged.getStatus()).isEqualTo(200);
        assertThat(logged.getContentAsString()).contains("\"status\":\"APPROVED\"", "\"granted_minutes\":15");
        verify(attempts).addMinutesToLiveAttempt("att-own", 15, "LIVE");
        verify(requests).save(request);
        assertThat(request.getStatus()).isEqualTo("APPROVED");
        assertThat(lines.answering()).containsExactly(String.format(line, "log"));

        // enforce: answered as a request the reviewer cannot see, and nothing is granted or stored.
        lines.clear();
        AssessmentReattemptRequest untouched = pending("TIME_INCREASE", B);
        MockHttpServletResponse refused = approve("enforce", user("staff-1", "ADMIN"), B, untouched, MORE_TIME);
        assertThat(refused.getStatus()).isEqualTo(510);
        assertThat(refused.getContentAsString()).contains("Request not found");
        verify(attempts, never()).addMinutesToLiveAttempt(anyString(), anyInt(), anyString());
        verify(participants, never()).provideReattempt(any(), anyString(), anyString(), any());
        verify(requests, never()).save(any());
        verify(requests, never()).findByIdForUpdate(anyString());
        assertThat(untouched.getStatus()).isEqualTo("PENDING");
        assertThat(lines.answering()).containsExactly(String.format(line, "enforce"));
    }

    @Test
    void staffOfAnotherInstituteCannotGrantAnotherAttemptWhenEnforced() throws Exception {
        when(reads.reviewFacts("req-1", B)).thenReturn(new ReviewFacts(false, false));

        assertThat(approve("log", user("staff-1", "ADMIN"), B, pending("REATTEMPT", B), ANOTHER_ATTEMPT).getStatus()).isEqualTo(200);
        verify(participants).provideReattempt(any(), eq(TEST), eq(B), eq(new ProvideReattemptRequestDto(List.of("reg-u-1"), 2)));

        assertThat(approve("enforce", user("staff-1", "ADMIN"), B, pending("REATTEMPT", B), ANOTHER_ATTEMPT).getStatus()).isEqualTo(510);
        verify(participants, never()).provideReattempt(any(), anyString(), anyString(), any());
    }

    @Test
    void whenTheReviewQuestionCannotBeAnsweredTheReviewGoesOnAsSent() throws Exception {
        when(reads.reviewFacts(anyString(), anyString())).thenThrow(new IllegalStateException("no connection"));
        for (String mode : List.of("log", "enforce")) {
            lines.clear();
            assertThat(approve(mode, user("staff-1", "ADMIN"), B, pending("TIME_INCREASE", B), MORE_TIME).getStatus()).as(mode).isEqualTo(200);
            verify(attempts).addMinutesToLiveAttempt("att-own", 15, "LIVE");
            assertThat(lines.answering()).containsExactly(OTHER_INSTITUTE + " reviewer_institute=" + B + " mode=" + mode + " reason=unknown app=-");
        }
    }

    /**
     * The same reviewer decides the same request three times. The read fails after it answered, or
     * answers after it failed: the review that goes on without an answer has its own line whatever
     * was written before, and so has the one that is refused. The third time repeats the second and
     * writes nothing new.
     */
    @Test
    void aReviewQuestionThatIsAnsweredOnlyOnce() throws Exception {
        ReviewFacts ofNeither = new ReviewFacts(false, false);
        IllegalStateException failed = new IllegalStateException("no connection");
        String refused = OTHER_INSTITUTE + " reviewer_institute=" + B + " mode=%s app=-";
        String unanswered = OTHER_INSTITUTE + " reviewer_institute=" + B + " mode=%s reason=unknown app=-";
        Object[][] expected = {
                // the read             mode       statuses          lines
                {"answers, fails",    "off",     200, 200, 200,    List.of()},
                {"answers, fails",    "log",     200, 200, 200,    List.of(refused, unanswered)},
                {"answers, fails",    "enforce", 510, 200, 200,    List.of(refused, unanswered)},
                {"fails, answers",    "off",     200, 200, 200,    List.of()},
                {"fails, answers",    "log",     200, 200, 200,    List.of(unanswered, refused)},
                {"fails, answers",    "enforce", 200, 510, 510,    List.of(unanswered, refused)},
        };
        for (Object[] row : expected) {
            String what = row[0] + ", " + row[1];
            lines.clear();
            if ("answers, fails".equals(row[0])) {
                doReturn(ofNeither).doThrow(failed).when(reads).reviewFacts("req-1", B);
            } else {
                doThrow(failed).doReturn(ofNeither).when(reads).reviewFacts("req-1", B);
            }
            ReattemptRequestParticipant rule = rule((String) row[1]);
            for (int i = 2; i < 5; i++) {
                AssessmentReattemptRequest request = pending("TIME_INCREASE", B);
                MockHttpServletResponse response = approve(rule, user("staff-1", "ADMIN"), B, request, MORE_TIME);
                assertThat(response.getStatus()).as(what).isEqualTo(row[i]);
                boolean goesOn = (int) row[i] == 200;
                assertThat(request.getStatus()).as(what).isEqualTo(goesOn ? "APPROVED" : "PENDING");
                verify(attempts, times(goesOn ? 1 : 0)).addMinutesToLiveAttempt("att-own", 15, "LIVE");
            }
            assertThat(lines.answering()).as(what).isEqualTo(linesOf(row[5], (String) row[1]));
        }
    }

    @Test
    void aRequestThatDoesNotExistIsAnsweredByTheRouteItselfInEveryMode() throws Exception {
        when(reads.reviewFacts("req-1", A)).thenReturn(null);
        for (String mode : MODES) {
            MockHttpServletResponse response = approve(mode, user("staff-1", "ADMIN"), A, null, MORE_TIME);
            assertThat(response.getStatus()).as(mode).isEqualTo(510);
            assertThat(response.getContentAsString()).contains("Request not found");
            verify(requests).findByIdForUpdate("req-1");
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** The request is another institute's: the route answers that there is none, and the rule adds nothing. */
    @Test
    void aRequestFiledUnderAnotherInstituteThanTheOneNamed() throws Exception {
        when(reads.reviewFacts("req-1", B)).thenReturn(null);
        for (String mode : MODES) {
            AssessmentReattemptRequest request = pending("TIME_INCREASE", A);
            MockHttpServletResponse response = approve(mode, user("staff-1", "ADMIN"), B, request, MORE_TIME);
            assertThat(response.getStatus()).as(mode).isEqualTo(510);
            assertThat(response.getContentAsString()).contains("Request not found");
            verify(requests).findByIdForUpdate("req-1");
            verify(requests, never()).save(any());
            assertThat(request.getStatus()).isEqualTo("PENDING");
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** The review route behind the check of staff routes, as it runs. */
    private int reviewBehindTheStaffCheck(String mode, String role, String header, String named,
                                          AssessmentReattemptRequest request) throws Exception {
        AdminReattemptRequestController target = new AdminReattemptRequestController();
        ReflectionTestUtils.setField(target, "reattemptRequestManager", manager());
        ReflectionTestUtils.setField(target, "reattemptRequestParticipant", rule(mode));
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(new InstituteStaffRouteAspect(new AssessmentInstituteGuard("enforce",
                mock(InstituteRoleLookup.class), mock(RecordInstituteChecks.class))));
        AdminReattemptRequestController controller = factory.getProxy();
        MockMvc route = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        when(requests.findByIdForUpdate("req-1")).thenReturn(Optional.of(request));
        return route.perform(post("/assessment-service/admin/reattempt-request/v1/req-1/review").param("instituteId", named)
                .header("clientId", header).requestAttr("user", user("staff-1", role)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"REJECTED\"}")).andReturn().getResponse().getStatus();
    }

    /**
     * The institute the rule compares with is the one the reviewer works in: a request that names
     * another institute, and a caller who is not staff, are refused before the rule is asked.
     */
    @Test
    void theReviewersInstituteIsTheOneTheStaffCheckLetThrough() throws Exception {
        when(reads.reviewFacts("req-1", A)).thenReturn(new ReviewFacts(true, true));
        when(reads.reviewFacts("req-1", B)).thenReturn(new ReviewFacts(false, false));
        Object[][] expected = {
                // role       header   named   filed under   off   log   enforce
                {"ADMIN",   A,       A,      A,            200,  200,  200},
                {"ADMIN",   B,       B,      B,            200,  200,  510},
                {"ADMIN",   B,       A,      A,            403,  403,  403},
                {"STUDENT", A,       A,      A,            403,  403,  403},
        };
        for (Object[] row : expected) {
            for (int m = 0; m < MODES.size(); m++) {
                clearInvocations(reads);
                AssessmentReattemptRequest request = pending("TIME_INCREASE", (String) row[3]);
                int status = reviewBehindTheStaffCheck(MODES.get(m), (String) row[0], (String) row[1], (String) row[2], request);

                String what = row[0] + " of " + row[1] + " naming " + row[2] + ", " + MODES.get(m);
                assertThat(status).as(what).isEqualTo(row[4 + m]);
                assertThat(request.getStatus()).as(what).isEqualTo(status == 200 ? "REJECTED" : "PENDING");
                verify(reads, times(status != 403 && m > 0 ? 1 : 0)).reviewFacts(anyString(), anyString());
            }
        }
    }

    @Test
    void aPlatformSuperAdminReviewsAsSentInEveryMode() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("staff-1")).thenReturn(true);
            for (String mode : MODES) {
                assertThat(approve(mode, user("staff-1"), B, pending("TIME_INCREASE", B), MORE_TIME).getStatus()).as(mode).isEqualTo(200);
                verify(attempts).addMinutesToLiveAttempt("att-own", 15, "LIVE");
            }
        }
        assertThat(lines.answering()).isEmpty();
        verifyNoInteractions(reads);
    }

    /** What a grant touches is the requester's own attempt of the test, whatever attempt id the request carries. */
    @Test
    void aGrantOfMoreTimeGoesToTheRequestersOwnAttemptInEveryMode() throws Exception {
        when(reads.reviewFacts("req-1", A)).thenReturn(new ReviewFacts(true, true));
        for (String mode : MODES) {
            AssessmentReattemptRequest request = pending("TIME_INCREASE", A);
            request.setAttemptId("att-stranger");
            assertThat(approve(mode, user("staff-1", "ADMIN"), A, request, MORE_TIME).getStatus()).as(mode).isEqualTo(200);
            verify(attempts, never()).addMinutesToLiveAttempt(eq("att-stranger"), anyInt(), anyString());
            verify(attempts).addMinutesToLiveAttempt("att-own", 15, "LIVE");
            assertThat(request.getAttemptId()).isEqualTo("att-own");
        }
    }

    @Test
    void oneReviewLinePerReviewerAndRequestInTenMinutes() throws Exception {
        when(reads.reviewFacts("req-1", B)).thenReturn(new ReviewFacts(false, false));
        ReattemptRequestParticipant logging = rule("log");
        for (int i = 0; i < 3; i++) {
            MockMvc route = reviewRoute(logging);
            when(requests.findByIdForUpdate("req-1")).thenReturn(Optional.of(pending("PROBLEM_REPORT", B)));
            route.perform(post("/assessment-service/admin/reattempt-request/v1/req-1/review").param("instituteId", B)
                    .requestAttr("user", user("staff-1", "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"RESOLVED\"}"));
        }
        assertThat(lines.answering()).containsExactly(OTHER_INSTITUTE + " reviewer_institute=" + B + " mode=log app=-");
    }
}
