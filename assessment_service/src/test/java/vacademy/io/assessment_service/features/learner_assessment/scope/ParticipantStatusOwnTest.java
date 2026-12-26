package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.open_registration.controller.GetPageDetailsController;
import vacademy.io.assessment_service.features.open_registration.dto.ParticipantPublicResponseDto;
import vacademy.io.assessment_service.features.open_registration.manager.AssessmentPublicPageManager;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.A;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.B;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.MODES;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.user;

/**
 * The participant status route, called as the registration page calls it. In off and log mode the
 * status of the user id named is answered; in enforce mode a caller who names another id is
 * answered about their own, unless they are staff of the test's institute or a platform super
 * admin. When the staff question cannot be answered they are answered about their own as well.
 */
class ParticipantStatusOwnTest {

    private static final String TEST = "test-1";
    private static final String CALLER = "PARTICIPANT_STATUS_OTHER_USER caller=u-1 assessment=";
    private static final String LINE = CALLER + TEST;

    private final InstituteRoleLookup lookup = mock(InstituteRoleLookup.class);
    private final ScopeReads reads = mock(ScopeReads.class);
    private AssessmentPublicPageManager manager;
    private ScopeFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ScopeFixtures.Lines(ParticipantStatusOwn.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    /** The rule in one mode, with nothing remembered about earlier lines. */
    private ParticipantStatusOwn rule(String mode) {
        return new ParticipantStatusOwn(mode, new StaffOfInstitute(lookup), reads, new ScopeLines());
    }

    private MockMvc route(String mode) {
        return route(rule(mode));
    }

    private MockMvc route(ParticipantStatusOwn rule) {
        manager = mock(AssessmentPublicPageManager.class);
        when(manager.getParticipantStatus(anyString(), anyString(), any(), any())).thenReturn(ResponseEntity.ok(
                ParticipantPublicResponseDto.builder().remainingAttempts(2).isAlreadyRegistered(true).build()));
        return route(rule, manager);
    }

    private static MockMvc route(ParticipantStatusOwn rule, AssessmentPublicPageManager answering) {
        GetPageDetailsController controller = new GetPageDetailsController();
        ReflectionTestUtils.setField(controller, "assessmentPublicPageManager", answering);
        ReflectionTestUtils.setField(controller, "participantStatusOwn", rule);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** What the registration page sends: its own ids, and the batches it knows. */
    private static MockHttpServletRequestBuilder request(CustomUserDetails caller, String clientId, String named) {
        return request(caller, clientId, TEST, named);
    }

    private static MockHttpServletRequestBuilder request(CustomUserDetails caller, String clientId, String test, String named) {
        MockHttpServletRequestBuilder request = get("/assessment-service/open-registrations/v1/participant-status")
                .param("assessmentId", test).param("instituteId", A).param("userId", named).param("psIds", "ps-1,ps-2");
        if (caller != null) {
            request.requestAttr("user", caller);
        }
        if (clientId != null) {
            request.header("clientId", clientId);
        }
        return request;
    }

    /** Calls the route and says about which user id the status was read. Every other argument is as sent. */
    private String answeredAbout(MockMvc route, CustomUserDetails caller, String clientId, String named) throws Exception {
        return answeredAbout(route, caller, clientId, TEST, named);
    }

    private String answeredAbout(MockMvc route, CustomUserDetails caller, String clientId, String test, String named) throws Exception {
        MockHttpServletResponse response = route.perform(request(caller, clientId, test, named)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"remaining_attempts\":2", "\"is_already_registered\":true");
        ArgumentCaptor<String> about = ArgumentCaptor.forClass(String.class);
        verify(manager).getParticipantStatus(eq(test), eq(A), about.capture(), eq("ps-1,ps-2"));
        return about.getValue();
    }

    @Test
    void aLearnerAskingAboutThemselvesIsAnsweredInEveryMode() throws Exception {
        for (String mode : MODES) {
            assertThat(answeredAbout(route(mode), user("u-1", "STUDENT"), A, "u-1")).as(mode).isEqualTo("u-1");
        }
        assertThat(lines.answering()).isEmpty();
        verifyNoInteractions(lookup, reads);
    }

    /** A guardian who views the app as their child holds the child's token: the caller is the child. */
    @Test
    void aGuardianWithTheChildsTokenIsAnsweredAboutTheChildInEveryMode() throws Exception {
        for (String mode : MODES) {
            assertThat(answeredAbout(route(mode), user("child-1", "STUDENT"), A, "child-1")).as(mode).isEqualTo("child-1");
        }
        assertThat(lines.answering()).isEmpty();
        verifyNoInteractions(lookup, reads);
    }

    @Test
    void staffAskingAboutThemselvesAreAnsweredInEveryMode() throws Exception {
        for (String mode : MODES) {
            assertThat(answeredAbout(route(mode), user("u-1", "ADMIN"), A, "u-1")).as(mode).isEqualTo("u-1");
        }
        assertThat(lines.answering()).isEmpty();
        verifyNoInteractions(lookup, reads);
    }

    /** mode, the user id answered about, the line written. */
    @Test
    void aLearnerNamingAnotherUser() throws Exception {
        String[][] expected = {
                // mode       today   answered about   line
                {"off",     "u-2",  "u-2",           null},
                {"log",     "u-2",  "u-2",           LINE + " caller_is_staff=false mode=log app=-"},
                {"enforce", "u-2",  "u-1",           LINE + " caller_is_staff=false mode=enforce app=-"},
        };
        for (String[] row : expected) {
            lines.clear();
            String about = answeredAbout(route(row[0]), user("u-1", "STUDENT"), A, "u-2");
            assertThat(about).as(row[0]).isEqualTo(row[2]);
            if (!"enforce".equals(row[0])) {
                assertThat(about).as("as today in %s", row[0]).isEqualTo(row[1]);
            }
            assertThat(lines.answering()).as(row[0]).isEqualTo(row[3] == null ? List.of() : List.of(row[3]));
        }
        // A learner's roles are read from the token: no role lookup and no database read.
        verifyNoInteractions(lookup, reads);
    }

    /** A registration with this many attempts allowed; {@code attempts} are the statuses of those taken. */
    private static AssessmentUserRegistration registration(int allowed, String... attempts) {
        Assessment test = new Assessment();
        test.setId(TEST);
        test.setReattemptCount(allowed);
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setAssessment(test);
        registration.setReattemptCount(allowed);
        for (String status : attempts) {
            StudentAttempt attempt = new StudentAttempt();
            attempt.setId("att-" + registration.getStudentAttempts().size());
            attempt.setStatus(status);
            registration.getStudentAttempts().add(attempt);
        }
        return registration;
    }

    /** The answer as the manager makes it: u-1 has not started and has 3 attempts, u-2 is in the 1st of 5. */
    @Test
    void theStatusItselfIsThatOfThePersonAnsweredAbout() throws Exception {
        AssessmentUserRegistrationRepository registrations = mock(AssessmentUserRegistrationRepository.class);
        when(registrations.findTopByUserIdAndAssessmentId("u-1", TEST)).thenReturn(Optional.of(registration(3)));
        when(registrations.findTopByUserIdAndAssessmentId("u-2", TEST)).thenReturn(Optional.of(registration(5, "LIVE")));
        AssessmentPublicPageManager answering = new AssessmentPublicPageManager();
        ReflectionTestUtils.setField(answering, "assessmentUserRegistrationRepository", registrations);

        String own = "{\"remaining_attempts\":3,\"is_already_registered\":true,\"last_attempt_status\":null,\"error_message\":null}";
        String other = "{\"remaining_attempts\":4,\"is_already_registered\":true,\"last_attempt_status\":\"LIVE\",\"error_message\":null}";
        String[][] expected = {
                // mode       named   as sent   answered
                {"off",     "u-1",  own,      own},
                {"log",     "u-1",  own,      own},
                {"enforce", "u-1",  own,      own},
                {"off",     "u-2",  other,    other},
                {"log",     "u-2",  other,    other},
                {"enforce", "u-2",  other,    own},
        };
        for (String[] row : expected) {
            MockMvc route = route(new ParticipantStatusOwn(row[0], new StaffOfInstitute(lookup), reads, new ScopeLines()), answering);
            String answer = route.perform(request(user("u-1", "STUDENT"), A, row[1])).andReturn().getResponse().getContentAsString();
            assertThat(answer).as("%s about %s", row[0], row[1]).isEqualTo(row[3]);
            if (!"enforce".equals(row[0])) {
                assertThat(answer).as("as sent in %s", row[0]).isEqualTo(row[2]);
            }
        }
    }

    @Test
    void staffOfTheTestsInstituteAreAnsweredAboutTheLearnerInEveryMode() throws Exception {
        when(reads.testIsOfInstitute(TEST, A)).thenReturn(true);
        for (String mode : MODES) {
            lines.clear();
            assertThat(answeredAbout(route(mode), user("u-1", "TEACHER"), A, "learner-9")).as(mode).isEqualTo("learner-9");
            assertThat(lines.answering()).as(mode).isEqualTo("off".equals(mode) ? List.of()
                    : List.of(LINE + " caller_is_staff=true mode=" + mode + " app=-"));
        }
        verify(reads, times(2)).testIsOfInstitute(TEST, A);
        verifyNoInteractions(lookup);
    }

    @Test
    void staffOfAnotherInstituteAreAnsweredAboutThemselvesWhenEnforced() throws Exception {
        when(reads.testIsOfInstitute(TEST, B)).thenReturn(false);
        String[][] expected = {
                {"off",     "learner-9", null},
                {"log",     "learner-9", LINE + " caller_is_staff=false mode=log app=-"},
                {"enforce", "u-1",       LINE + " caller_is_staff=false mode=enforce app=-"},
        };
        for (String[] row : expected) {
            lines.clear();
            assertThat(answeredAbout(route(row[0]), user("u-1", "ADMIN"), B, "learner-9")).as(row[0]).isEqualTo(row[1]);
            assertThat(lines.answering()).as(row[0]).isEqualTo(row[2] == null ? List.of() : List.of(row[2]));
        }
    }

    @Test
    void aLearnerWithAnAssignedStaffRoleIsStaff() throws Exception {
        when(lookup.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT", "EVALUATOR"));
        when(reads.testIsOfInstitute(TEST, A)).thenReturn(true);

        assertThat(answeredAbout(route("enforce"), user("u-1", "STUDENT", "EVALUATOR"), A, "learner-9")).isEqualTo("learner-9");
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=true mode=enforce app=-");
    }

    /** What the caller u-1 is answered in each mode while it cannot be told whether they are staff. */
    private void assertAnsweredWhileTheStaffQuestionIsNot(CustomUserDetails caller) throws Exception {
        String[][] expected = {
                // mode       as sent       answered about   line
                {"off",     "learner-9",  "learner-9",     null},
                {"log",     "learner-9",  "learner-9",     LINE + " caller_is_staff=unknown mode=log app=-"},
                {"enforce", "learner-9",  "u-1",           LINE + " caller_is_staff=unknown mode=enforce app=-"},
        };
        for (String[] row : expected) {
            lines.clear();
            String about = answeredAbout(route(row[0]), caller, A, row[1]);
            assertThat(about).as(row[0]).isEqualTo(row[2]);
            if (!"enforce".equals(row[0])) {
                assertThat(about).as("as sent in %s", row[0]).isEqualTo(row[1]);
            }
            assertThat(lines.answering()).as(row[0]).isEqualTo(row[3] == null ? List.of() : List.of(row[3]));
        }
    }

    @Test
    void whenTheCallersRolesCannotBeRead() throws Exception {
        when(lookup.activeRoles(A, "u-1")).thenThrow(new IllegalStateException("no answer"));
        assertAnsweredWhileTheStaffQuestionIsNot(user("u-1", "STUDENT", "EVALUATOR"));
        verify(lookup, times(2)).activeRoles(A, "u-1");
        verify(reads, never()).testIsOfInstitute(anyString(), anyString());
    }

    @Test
    void whenTheTestsInstituteCannotBeRead() throws Exception {
        when(reads.testIsOfInstitute(TEST, A)).thenThrow(new IllegalStateException("no connection"));
        assertAnsweredWhileTheStaffQuestionIsNot(user("u-1", "ADMIN"));
        verify(reads, times(2)).testIsOfInstitute(TEST, A);
    }

    @Test
    void whenTheListOfPlatformSuperAdminsCannotBeRead() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenThrow(new IllegalStateException("broken"));
            assertAnsweredWhileTheStaffQuestionIsNot(user("u-1", "ADMIN"));
        }
        verifyNoInteractions(lookup, reads);
    }

    /** The question is asked for every request: an answer given before neither decides the next one nor hides its line. */
    @Test
    void whenEnforcedAQuestionThatFailsAfterAnAnswerHasItsOwnLine() throws Exception {
        when(lookup.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT")).thenThrow(new IllegalStateException("no answer"));
        ParticipantStatusOwn enforcing = rule("enforce");
        CustomUserDetails caller = user("u-1", "STUDENT", "EVALUATOR");

        assertThat(answeredAbout(route(enforcing), caller, A, "u-2")).isEqualTo("u-1");
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=false mode=enforce app=-");

        assertThat(answeredAbout(route(enforcing), caller, A, "u-2")).isEqualTo("u-1");
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=false mode=enforce app=-",
                LINE + " caller_is_staff=unknown mode=enforce app=-");

        // Asked again, unanswered again: the line is not repeated within the ten minutes.
        assertThat(answeredAbout(route(enforcing), caller, A, "u-3")).isEqualTo("u-1");
        assertThat(lines.answering()).hasSize(2);
        verify(lookup, times(3)).activeRoles(A, "u-1");
    }

    /** Staff who were answered about a learner are answered about themselves while the question has no answer. */
    @Test
    void whenEnforcedStaffAreAnsweredAboutTheLearnerOnlyWhileTheQuestionIsAnswered() throws Exception {
        when(reads.testIsOfInstitute(TEST, A)).thenReturn(true).thenThrow(new IllegalStateException("no connection")).thenReturn(true);
        ParticipantStatusOwn enforcing = rule("enforce");

        assertThat(answeredAbout(route(enforcing), user("u-1", "ADMIN"), A, "learner-9")).isEqualTo("learner-9");
        assertThat(answeredAbout(route(enforcing), user("u-1", "ADMIN"), A, "learner-9")).isEqualTo("u-1");
        assertThat(answeredAbout(route(enforcing), user("u-1", "ADMIN"), A, "learner-9")).isEqualTo("learner-9");
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=true mode=enforce app=-",
                LINE + " caller_is_staff=unknown mode=enforce app=-");
    }

    /** The same lookup in the other two modes: log mode asks once, for its one line, and off mode never. */
    @Test
    void inLogModeTheQuestionIsAskedOnceAndInOffModeNever() throws Exception {
        for (String mode : List.of("off", "log")) {
            InstituteRoleLookup once = mock(InstituteRoleLookup.class);
            when(once.activeRoles(A, "u-1")).thenReturn(Set.of("STUDENT")).thenThrow(new IllegalStateException("no answer"));
            ParticipantStatusOwn rule = new ParticipantStatusOwn(mode, new StaffOfInstitute(once), reads, new ScopeLines());
            lines.clear();
            for (int i = 0; i < 3; i++) {
                assertThat(answeredAbout(route(rule), user("u-1", "STUDENT", "EVALUATOR"), A, "u-2")).as(mode).isEqualTo("u-2");
            }
            assertThat(lines.answering()).as(mode).isEqualTo("off".equals(mode) ? List.of()
                    : List.of(LINE + " caller_is_staff=false mode=log app=-"));
            verify(once, times("off".equals(mode) ? 0 : 1)).activeRoles(A, "u-1");
        }
    }

    /** The first test is of the caller's institute, the other two are not: no line hides another test's. */
    @Test
    void eachTestAskedAboutHasItsOwnLine() throws Exception {
        when(reads.testIsOfInstitute("test-1", A)).thenReturn(true);
        when(reads.testIsOfInstitute("test-2", A)).thenReturn(false);
        when(reads.testIsOfInstitute("test-3", A)).thenReturn(false);
        String[][] expected = {
                // mode       answered about, for test-1, test-2 and test-3
                {"off",     "learner-9",  "learner-9",  "learner-9"},
                {"log",     "learner-9",  "learner-9",  "learner-9"},
                {"enforce", "learner-9",  "u-1",        "u-1"},
        };
        for (String[] row : expected) {
            lines.clear();
            ParticipantStatusOwn rule = rule(row[0]);
            for (int round = 0; round < 2; round++) {
                for (int test = 1; test <= 3; test++) {
                    assertThat(answeredAbout(route(rule), user("u-1", "ADMIN"), A, "test-" + test, "learner-9"))
                            .as("%s, test-%d", row[0], test).isEqualTo(row[test]);
                }
            }
            String end = " mode=" + row[0] + " app=-";
            assertThat(lines.answering()).as(row[0]).isEqualTo("off".equals(row[0]) ? List.of()
                    : List.of(CALLER + "test-1 caller_is_staff=true" + end, CALLER + "test-2 caller_is_staff=false" + end,
                            CALLER + "test-3 caller_is_staff=false" + end));
        }
    }

    /** They count as staff of every institute: the line says so, and nothing is read for it. */
    @Test
    void aPlatformSuperAdminIsAnsweredAsAskedInEveryMode() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : MODES) {
                lines.clear();
                assertThat(answeredAbout(route(mode), user("u-1"), null, "learner-9")).as(mode).isEqualTo("learner-9");
                assertThat(lines.answering()).as(mode).isEqualTo("off".equals(mode) ? List.of()
                        : List.of(LINE + " caller_is_staff=true mode=" + mode + " app=-"));
            }
        }
        verifyNoInteractions(lookup, reads);
    }

    /** An account of the allowlist whose token names another user id is not one: it is asked about like anyone. */
    @Test
    void anAccountOfTheAllowlistWithAnotherTokenIsNotASuperAdmin() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            util.when(() -> SuperAdminAuthUtil.requireSuperAdmin(any())).thenThrow(new IllegalStateException("refused"));
            assertThat(answeredAbout(route("enforce"), user("u-1", "STUDENT"), A, "learner-9")).isEqualTo("u-1");
        }
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=false mode=enforce app=-");
    }

    /** The app word of the line comes from the request's own Origin header. */
    @Test
    void theLineSaysWhichKindOfAppAsked() throws Exception {
        String[][] origins = {
                {"https://localhost", "installed"}, {"capacitor://localhost", "installed"}, {"https://learn.example.com", "web"}};
        for (String[] origin : origins) {
            lines.clear();
            route("log").perform(request(user("u-1", "STUDENT"), A, "u-2").header("Origin", origin[0]));
            assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=false mode=log app=" + origin[1]);
        }
    }

    @Test
    void withoutAnInstituteHeaderNobodyIsStaff() throws Exception {
        assertThat(answeredAbout(route("log"), user("u-1", "ADMIN"), null, "learner-9")).isEqualTo("learner-9");
        assertThat(answeredAbout(route("enforce"), user("u-1", "ADMIN"), null, "learner-9")).isEqualTo("u-1");
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=false mode=log app=-",
                LINE + " caller_is_staff=false mode=enforce app=-");
        verifyNoInteractions(reads);
    }

    @Test
    void aRequestWithoutACallerIsAnsweredAsSent() throws Exception {
        for (String mode : MODES) {
            lines.clear();
            assertThat(answeredAbout(route(mode), null, A, "learner-9")).as(mode).isEqualTo("learner-9");
            assertThat(lines.answering()).as(mode).isEqualTo("off".equals(mode) ? List.of()
                    : List.of("PARTICIPANT_STATUS_OTHER_USER caller=- assessment=" + TEST + " caller_is_staff=unknown mode=" + mode + " app=-"));
        }
    }

    @Test
    void anEmptyUserIdIsNotTheCallers() throws Exception {
        assertThat(answeredAbout(route("log"), user("u-1", "STUDENT"), A, "")).isEqualTo("");
        assertThat(answeredAbout(route("enforce"), user("u-1", "STUDENT"), A, "")).isEqualTo("u-1");
        assertThat(lines.answering()).hasSize(2);
    }

    @Test
    void oneLinePerCallerAndTestInTenMinutesAndInLogModeOneStaffQuestion() throws Exception {
        when(reads.testIsOfInstitute(TEST, A)).thenReturn(true);
        ParticipantStatusOwn logging = rule("log");
        for (int i = 0; i < 5; i++) {
            assertThat(answeredAbout(route(logging), user("u-1", "ADMIN"), A, "learner-" + i)).isEqualTo("learner-" + i);
        }
        assertThat(answeredAbout(route(logging), user("u-2", "STUDENT"), A, "learner-9")).isEqualTo("learner-9");
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=true mode=log app=-",
                "PARTICIPANT_STATUS_OTHER_USER caller=u-2 assessment=" + TEST + " caller_is_staff=false mode=log app=-");
        verify(reads, times(1)).testIsOfInstitute(TEST, A);
    }

    @Test
    void whenEnforcedEveryRequestIsDecidedWhateverWasWritten() throws Exception {
        ParticipantStatusOwn enforcing = rule("enforce");
        for (int i = 0; i < 3; i++) {
            assertThat(answeredAbout(route(enforcing), user("u-1", "STUDENT"), A, "learner-" + i)).isEqualTo("u-1");
        }
        assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=false mode=enforce app=-");
    }

    @Test
    void theLineCarriesIdsOnly() throws Exception {
        MockHttpServletRequestBuilder request = get("/assessment-service/open-registrations/v1/participant-status")
                .param("assessmentId", "x y\nPARTICIPANT user=someone@example.com").param("instituteId", A)
                .param("userId", "someone@example.com").requestAttr("user", user("u-1", "STUDENT")).header("clientId", A);
        route("log").perform(request);
        assertThat(lines.answering()).containsExactly(
                "PARTICIPANT_STATUS_OTHER_USER caller=u-1 assessment=invalid caller_is_staff=false mode=log app=-");
    }

    @Test
    void anUnknownModeIsLog() throws Exception {
        for (String mode : new String[] {"", "enforced", "on", null}) {
            lines.clear();
            assertThat(answeredAbout(route(mode), user("u-1", "STUDENT"), A, "u-2")).isEqualTo("u-2");
            assertThat(lines.answering()).containsExactly(LINE + " caller_is_staff=false mode=log app=-");
        }
    }

    /** Without its line log mode answers as sent and enforce mode still answers about the caller. */
    @Test
    void aLineThatCannotBeWrittenDecidesNothing() throws Exception {
        String[][] expected = {
                // mode       answered about
                {"log",     "u-2"},
                {"enforce", "u-1"},
        };
        for (String[] row : expected) {
            ParticipantStatusOwn rule = new ParticipantStatusOwn(row[0], new StaffOfInstitute(lookup), reads, ScopeFixtures.brokenLines());
            assertThat(answeredAbout(route(rule), user("u-1", "STUDENT"), A, "u-2")).as(row[0]).isEqualTo(row[1]);
        }
        assertThat(lines.answering()).containsExactly("Participant status line could not be written: IllegalStateException",
                "Participant status line could not be written: IllegalStateException");
    }

    @Test
    void anErrorOfTheCheckNeverReachesTheCaller() throws Exception {
        for (String mode : List.of("log", "enforce")) {
            assertThat(answeredAbout(route(mode), ScopeFixtures.unreadableUser(), A, "u-2")).as(mode).isEqualTo("u-2");
        }
        assertThat(lines.answering()).containsExactly("Participant status check could not be made: IllegalStateException",
                "Participant status check could not be made: IllegalStateException");
    }

    @Test
    void whenTheCheckFailsForAKnownCallerEnforceAnswersAboutTheirOwn() throws Exception {
        String[][] expected = {{"off", "u-2"}, {"log", "u-2"}, {"enforce", "u-1"}};
        for (String[] row : expected) {
            lines.clear();
            MockMvc route = route(row[0]);
            try (MockedStatic<ScopeLines> unwritable = mockStatic(ScopeLines.class)) {
                unwritable.when(() -> ScopeLines.safe(any())).thenThrow(new IllegalStateException("no line"));
                assertThat(answeredAbout(route, user("u-1", "STUDENT"), A, "u-2")).as(row[0]).isEqualTo(row[1]);
            }
            assertThat(lines.answering()).as(row[0]).isEqualTo("off".equals(row[0]) ? List.of()
                    : List.of("Participant status check could not be made: IllegalStateException"));
        }
    }
}
