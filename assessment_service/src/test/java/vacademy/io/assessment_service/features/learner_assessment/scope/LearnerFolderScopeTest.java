package vacademy.io.assessment_service.features.learner_assessment.scope;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentParticipantsManager;
import vacademy.io.assessment_service.features.assessment_folder.controller.AssessmentFolderController;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListRequest;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListResponse;
import vacademy.io.assessment_service.features.assessment_folder.service.AssessmentFolderAccessGuard;
import vacademy.io.assessment_service.features.assessment_folder.service.AssessmentFolderService;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerAssessmentController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.A;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.B;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.MODES;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.user;

/**
 * The learner folder list and the test count route, called as the learner app calls them. In off
 * and log mode the folder list is answered for the user ids sent; in enforce mode for the caller's
 * own id. The count route answers the same in every mode.
 */
class LearnerFolderScopeTest {

    private static final String OTHER_USER = "LEARNER_FOLDER_LIST_OTHER_USER caller=u-1 institute=" + A;
    private static final String COUNT_CALLED = "LEARNER_TEST_COUNT_CALLED caller=u-1 institute=" + A;

    private AssessmentFolderService folders;
    private AssessmentParticipantsManager participants;
    private ScopeFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ScopeFixtures.Lines(LearnerFolderScope.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    private MockMvc folderRoute(LearnerFolderScope rule) {
        folders = mock(AssessmentFolderService.class);
        when(folders.listForLearner(any(), any())).thenReturn(
                LearnerFolderListResponse.builder().folders(new ArrayList<>()).unfiledCount(3L).build());
        AssessmentFolderController controller = new AssessmentFolderController();
        ReflectionTestUtils.setField(controller, "folderService", folders);
        ReflectionTestUtils.setField(controller, "accessGuard", new AssessmentFolderAccessGuard());
        ReflectionTestUtils.setField(controller, "learnerFolderScope", rule);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private MockMvc countRoute(LearnerFolderScope rule) {
        participants = mock(AssessmentParticipantsManager.class);
        when(participants.getAssessmentCountForUserId(any(), any(), any())).thenReturn(7);
        LearnerAssessmentController controller = new LearnerAssessmentController();
        ReflectionTestUtils.setField(controller, "assessmentParticipantsManager", participants);
        ReflectionTestUtils.setField(controller, "learnerFolderScope", rule);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static LearnerFolderScope rule(String mode) {
        return new LearnerFolderScope(mode, new ScopeLines());
    }

    /** The body the learner app sends; {@code userIds} is written as given (a JSON array, or null). */
    private static String body(String userIds) {
        return "{\"batch_ids\":[\"ps-1\",\"ps-2\"],\"user_ids\":" + userIds
                + ",\"assessment_types\":[\"ASSESSMENT\"],\"nested\":true,\"parent_id\":\"folder-1\"}";
    }

    private static LearnerFolderListRequest sent(List<String> userIds) {
        return new LearnerFolderListRequest(List.of("ps-1", "ps-2"), userIds, List.of("ASSESSMENT"), true, "folder-1");
    }

    private LearnerFolderListRequest answeredFor(String mode, CustomUserDetails caller, String userIdsJson) throws Exception {
        return answeredFor(rule(mode), caller, userIdsJson);
    }

    /** Calls the folder list and returns the request the folders were read with. */
    private LearnerFolderListRequest answeredFor(LearnerFolderScope rule, CustomUserDetails caller, String userIdsJson) throws Exception {
        MockHttpServletResponse response = folderRoute(rule).perform(
                        post("/assessment-service/assessment/folder/v1/learner/list").param("instituteId", A)
                                .header("clientId", A).requestAttr("user", caller)
                                .contentType(MediaType.APPLICATION_JSON).content(body(userIdsJson)))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"unfiled_count\":3");
        ArgumentCaptor<LearnerFolderListRequest> read = ArgumentCaptor.forClass(LearnerFolderListRequest.class);
        verify(folders).listForLearner(eq(A), read.capture());
        return read.getValue();
    }

    @Test
    void aLearnerAskingForTheirOwnFoldersIsAnsweredInEveryMode() throws Exception {
        for (String mode : MODES) {
            assertThat(answeredFor(mode, user("u-1", "STUDENT"), "[\"u-1\"]")).as(mode).isEqualTo(sent(List.of("u-1")));
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** A guardian who views the app as their child holds the child's token and the child's stored details. */
    @Test
    void aGuardianWithTheChildsTokenGetsTheChildsFoldersInEveryMode() throws Exception {
        for (String mode : MODES) {
            assertThat(answeredFor(mode, user("child-1", "STUDENT"), "[\"child-1\"]")).as(mode).isEqualTo(sent(List.of("child-1")));
        }
        assertThat(lines.answering()).isEmpty();
    }

    @Test
    void staffWhoOpenTheLearnerAppGetTheirOwnFoldersInEveryMode() throws Exception {
        for (String mode : MODES) {
            for (String role : List.of("ADMIN", "TEACHER", "Exam cell")) {
                assertThat(answeredFor(mode, user("u-1", role), "[\"u-1\"]")).as(mode).isEqualTo(sent(List.of("u-1")));
            }
        }
        assertThat(lines.answering()).isEmpty();
    }

    @Test
    void aRequestNamingAnotherUser() throws Exception {
        Object[][] expected = {
                // mode       today                 user ids read          line
                {"off",     List.of("u-2"),       List.of("u-2"),        null},
                {"log",     List.of("u-2"),       List.of("u-2"),        OTHER_USER + " mode=log app=-"},
                {"enforce", List.of("u-2"),       List.of("u-1"),        OTHER_USER + " mode=enforce app=-"},
        };
        for (Object[] row : expected) {
            for (String role : List.of("STUDENT", "ADMIN")) {
                lines.clear();
                LearnerFolderListRequest read = answeredFor((String) row[0], user("u-1", role), "[\"u-2\"]");
                assertThat(read.getUserIds()).as("%s %s", row[0], role).isEqualTo(row[2]);
                if (!"enforce".equals(row[0])) {
                    assertThat(read).as("as today in %s", row[0]).isEqualTo(sent(List.of("u-2")));
                }
                assertThat(lines.answering()).as("%s %s", row[0], role).isEqualTo(row[3] == null ? List.of() : List.of(row[3]));
            }
        }
    }

    @Test
    void theCallersOwnIdNextToAnotherIsStillAnotherUser() throws Exception {
        assertThat(answeredFor("log", user("u-1", "STUDENT"), "[\"u-1\",\"u-2\"]")).isEqualTo(sent(List.of("u-1", "u-2")));
        assertThat(answeredFor("enforce", user("u-1", "STUDENT"), "[\"u-1\",\"u-2\"]")).isEqualTo(sent(List.of("u-1")));
        assertThat(lines.answering()).containsExactly(OTHER_USER + " mode=log app=-", OTHER_USER + " mode=enforce app=-");
    }

    /** No line: nobody else is named. Enforce mode still answers for the caller, as the test list does. */
    @Test
    void aRequestNamingNoUser() throws Exception {
        String[] json = {"null", "[]", "[null]", "[\"\"]", "[\" \"]"};
        List<List<String>> asSent = Arrays.asList(null, List.of(), Collections.singletonList(null), List.of(""), List.of(" "));
        for (int i = 0; i < json.length; i++) {
            assertThat(answeredFor("off", user("u-1", "STUDENT"), json[i])).as(json[i]).isEqualTo(sent(asSent.get(i)));
            assertThat(answeredFor("log", user("u-1", "STUDENT"), json[i])).as(json[i]).isEqualTo(sent(asSent.get(i)));
            assertThat(answeredFor("enforce", user("u-1", "STUDENT"), json[i])).as(json[i]).isEqualTo(sent(List.of("u-1")));
        }
        assertThat(lines.answering()).isEmpty();
    }

    @Test
    void theBatchesTypesAndFolderAreReadAsSentInEveryMode() throws Exception {
        for (String mode : MODES) {
            LearnerFolderListRequest read = answeredFor(mode, user("u-1", "STUDENT"), "[\"u-2\"]");
            assertThat(read.getBatchIds()).containsExactly("ps-1", "ps-2");
            assertThat(read.getAssessmentTypes()).containsExactly("ASSESSMENT");
            assertThat(read.getNested()).isTrue();
            assertThat(read.getParentId()).isEqualTo("folder-1");
        }
    }

    @Test
    void aPlatformSuperAdminIsAnsweredAsAskedInEveryMode() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : MODES) {
                assertThat(answeredFor(mode, user("u-1", "ADMIN"), "[\"u-2\"]")).as(mode).isEqualTo(sent(List.of("u-2")));
            }
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** The route's own refusals come first and are the same in every mode. */
    @Test
    void anotherInstituteAndACallerWithoutARoleAreRefusedByTheRouteItselfInEveryMode() throws Exception {
        for (String mode : MODES) {
            MockMvc route = folderRoute(rule(mode));
            int otherInstitute = route.perform(post("/assessment-service/assessment/folder/v1/learner/list")
                    .param("instituteId", B).header("clientId", A).requestAttr("user", user("u-1", "STUDENT"))
                    .contentType(MediaType.APPLICATION_JSON).content(body("[\"u-2\"]"))).andReturn().getResponse().getStatus();
            int noRole = route.perform(post("/assessment-service/assessment/folder/v1/learner/list")
                    .param("instituteId", A).header("clientId", A).requestAttr("user", user("u-1"))
                    .contentType(MediaType.APPLICATION_JSON).content(body("[\"u-2\"]"))).andReturn().getResponse().getStatus();
            assertThat(otherInstitute).as(mode).isEqualTo(403);
            assertThat(noRole).as(mode).isEqualTo(403);
            verifyNoInteractions(folders);
        }
        assertThat(lines.answering()).isEmpty();
    }

    @Test
    void oneLinePerCallerInTenMinutes() throws Exception {
        LearnerFolderScope logging = rule("log");
        for (String caller : List.of("u-1", "u-1", "u-1", "u-9", "u-1")) {
            folderRoute(logging).perform(post("/assessment-service/assessment/folder/v1/learner/list")
                    .param("instituteId", A).header("clientId", A).requestAttr("user", user(caller, "STUDENT"))
                    .contentType(MediaType.APPLICATION_JSON).content(body("[\"u-2\"]")));
        }
        assertThat(lines.answering()).containsExactly(OTHER_USER + " mode=log app=-",
                "LEARNER_FOLDER_LIST_OTHER_USER caller=u-9 institute=" + A + " mode=log app=-");
    }

    // ------------------------------------------------------------------ the count route

    private int count(MockMvc route, CustomUserDetails caller, String instituteId, String batches) throws Exception {
        MockHttpServletResponse response = route.perform(
                        post("/assessment-service/assessment/learner-assessment/v1/assessment-count-for-user-id")
                                .param("instituteId", instituteId).header("clientId", A).requestAttr("user", caller)
                                .contentType(MediaType.APPLICATION_JSON).content(batches))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return Integer.parseInt(response.getContentAsString());
    }

    @Test
    void theCountIsTheSameInEveryModeAndALineSaysItWasCalled() throws Exception {
        for (String mode : MODES) {
            lines.clear();
            CustomUserDetails caller = user("u-1", "STUDENT");
            assertThat(count(countRoute(rule(mode)), caller, A, "[\"ps-1\",\"ps-2\"]")).as(mode).isEqualTo(7);
            verify(participants).getAssessmentCountForUserId(caller, A, List.of("ps-1", "ps-2"));
            assertThat(lines.answering()).as(mode).isEqualTo("off".equals(mode) ? List.of()
                    : List.of(COUNT_CALLED + " batches=2 own_user=false mode=" + mode + " app=-"));
            assertThat(lines.levelsOf("LEARNER_TEST_COUNT_CALLED")).allMatch(Level.INFO::equals);
        }
    }

    /** The count's by-user part reads the entity id of the caller, which the sign-in filter leaves unset. */
    @Test
    void ownUserSaysWhetherTheCountReadsTheCallersOwnUserId() throws Exception {
        CustomUserDetails asSignedIn = user("u-1", "STUDENT");
        assertThat(asSignedIn.getId()).isNull();
        count(countRoute(rule("log")), asSignedIn, A, "[]");

        CustomUserDetails withBothIds = user("u-1", "STUDENT");
        withBothIds.setId("u-1");
        count(countRoute(rule("log")), withBothIds, A, "[\"ps-1\"]");

        assertThat(lines.answering()).containsExactly(COUNT_CALLED + " batches=0 own_user=false mode=log app=-",
                COUNT_CALLED + " batches=1 own_user=true mode=log app=-");
    }

    @Test
    void theCountLineIsWrittenOncePerCallerInTenMinutes() throws Exception {
        LearnerFolderScope logging = rule("log");
        for (String caller : List.of("u-1", "u-1", "u-2", "u-1")) {
            assertThat(count(countRoute(logging), user(caller, "STUDENT"), A, "[\"ps-1\"]")).isEqualTo(7);
        }
        assertThat(lines.answering()).containsExactly(COUNT_CALLED + " batches=1 own_user=false mode=log app=-",
                "LEARNER_TEST_COUNT_CALLED caller=u-2 institute=" + A + " batches=1 own_user=false mode=log app=-");
    }

    /** Whether installed apps still call the route is what its removal waits for. */
    @Test
    void theCountLineSaysWhichKindOfAppCalled() throws Exception {
        LearnerFolderScope logging = rule("log");
        for (String[] call : new String[][] {{"u-1", "https://localhost"}, {"u-2", "https://learn.example.com"}}) {
            countRoute(logging).perform(post("/assessment-service/assessment/learner-assessment/v1/assessment-count-for-user-id")
                    .param("instituteId", A).header("clientId", A).header("Origin", call[1])
                    .requestAttr("user", user(call[0], "STUDENT")).contentType(MediaType.APPLICATION_JSON).content("[\"ps-1\"]"));
        }
        assertThat(lines.answering()).containsExactly(COUNT_CALLED + " batches=1 own_user=false mode=log app=installed",
                "LEARNER_TEST_COUNT_CALLED caller=u-2 institute=" + A + " batches=1 own_user=false mode=log app=web");
    }

    @Test
    void theCountLineCarriesIdsAndCountsOnly() throws Exception {
        count(countRoute(rule("log")), user("u-1", "STUDENT"), "inst 1\nuser=someone@example.com", "[\"someone@example.com\"]");
        assertThat(lines.answering()).containsExactly(
                "LEARNER_TEST_COUNT_CALLED caller=u-1 institute=invalid batches=1 own_user=false mode=log app=-");
    }

    /** Without its line log mode reads the folders as sent and enforce mode still reads them for the caller. */
    @Test
    void aLineThatCannotBeWrittenDecidesNothing() throws Exception {
        Object[][] expected = {
                // mode       user ids read
                {"log",     List.of("u-2")},
                {"enforce", List.of("u-1")},
        };
        for (Object[] row : expected) {
            lines.clear();
            LearnerFolderScope rule = new LearnerFolderScope((String) row[0], ScopeFixtures.brokenLines());
            assertThat(count(countRoute(rule), user("u-1", "STUDENT"), A, "[]")).isEqualTo(7);
            assertThat(answeredFor(rule, user("u-1", "STUDENT"), "[\"u-2\"]").getUserIds()).as("%s", row[0]).isEqualTo(row[1]);
            assertThat(lines.answering()).as("%s", row[0]).containsExactly(
                    "Test count line could not be written: IllegalStateException",
                    "Folder list line could not be written: IllegalStateException");
        }
    }

    @Test
    void anErrorOfTheCheckNeverReachesTheCaller() {
        for (String mode : List.of("log", "enforce")) {
            lines.clear();
            LearnerFolderListRequest request = sent(List.of("u-2"));
            assertThatCode(() -> rule(mode).apply(ScopeFixtures.unreadableUser(), A, request)).as(mode).doesNotThrowAnyException();
            assertThat(request).as(mode).isEqualTo(sent(List.of("u-2")));
            assertThatCode(() -> rule(mode).countCalled(ScopeFixtures.unreadableUser(), A, List.of("ps-1"))).as(mode).doesNotThrowAnyException();
            assertThat(lines.answering()).as(mode).containsExactly(
                    "Folder list scope check could not be made: IllegalStateException",
                    "Test count line could not be written: IllegalStateException");
        }
    }
}
