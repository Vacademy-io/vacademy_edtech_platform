package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.ReflectionUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.features.assessment.controller.AssessmentQuestionsController;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentLinkQuestionsManager;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.assessment_service.features.assessment.service.bulk_entry_services.QuestionAssessmentSectionMappingService;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionListFixtures.Stored;
import vacademy.io.assessment_service.features.question_core.entity.Option;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.rich_text.entity.AssessmentRichTextData;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vacademy.io.assessment_service.features.learner_assessment.service.QuestionListFixtures.at;
import static vacademy.io.assessment_service.features.learner_assessment.service.QuestionListFixtures.bearer;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.user;

/**
 * GET questions-of-sections as it leaves the service, for every kind of caller and each value of
 * assessment.result-before-end.mode, over the real route, institute check and list. Every caller
 * who gets a list today gets the same one with off and log. With enforce, the learner view of a
 * test the caller has not started has empty sections.
 */
class QuestionListRouteTest {

    private static final String PATH = "/assessment-service/assessment/add-questions/create/v1/questions-of-sections";
    private static final String[] MODES = {"off", "log", "enforce"};
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String A = "aaaaaaaa-0000-4000-8000-000000000001";
    private static final String B = "bbbbbbbb-0000-4000-8000-000000000002";

    /** Belongs to {@link #A}: s-1 with q-1 and q-2, s-2 with q-3, and s-3 without a question. */
    private static final String CLOSED = "as-1";
    /** Belongs to {@link #A} too and is open to everyone: s-4 with q-4. */
    private static final String PUBLIC = "as-2";

    private final Stored stored = new Stored().belongs(CLOSED, A).belongs(PUBLIC, A);
    private final Set<String> registered = new HashSet<>();
    private String playMode = "EXAM";
    private String guardMode = "enforce";
    private ReportOptions shown = ReportOptions.ALL;
    private ReportRuleFixtures.Lines lines;

    private QuestionAssessmentSectionMappingService questions;
    private ReportProfileService profiles;
    private RecordInstituteChecks checks;
    private InstituteRoleLookup roles;

    @BeforeEach
    void captureLines() {
        lines = new ReportRuleFixtures.Lines(ResultBeforeEnd.class, QuestionsBeforeStart.class);
        registered.add("sitting|" + CLOSED);
        registered.add("waiting|" + CLOSED);
        stored.attempt("sitting", CLOSED);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    // ---- the service ----

    private List<QuestionAssessmentSectionMapping> paper() {
        Section one = section("s-1", CLOSED);
        Section two = section("s-2", CLOSED);
        Section open = section("s-4", PUBLIC);
        return List.of(question("q-1", one), question("q-2", one), question("q-3", two), question("q-4", open));
    }

    private Section section(String id, String test) {
        Assessment assessment = ReportRuleFixtures.assessment(test, playMode, "AUTO_AFTER_SUBMISSION", null);
        Section section = new Section();
        section.setId(id);
        section.setAssessment(assessment);
        return section;
    }

    private static QuestionAssessmentSectionMapping question(String id, Section section) {
        Question question = new Question();
        question.setId(id);
        question.setQuestionType("MCQS");
        question.setAutoEvaluationJson("{\"type\":\"MCQS\",\"data\":{\"correctOptionIds\":[\"" + id + "-o1\"]}}");
        question.setTextData(text("the text of " + id));
        question.setExplanationTextData(text("the explanation of " + id));
        Option option = new Option();
        option.setId(id + "-o1");
        option.setQuestion(question);
        option.setText(text("an option of " + id));
        question.setOptions(List.of(option));
        QuestionAssessmentSectionMapping mapping = new QuestionAssessmentSectionMapping();
        mapping.setQuestion(question);
        mapping.setSection(section);
        mapping.setMarkingJson("{\"data\":{\"totalMark\":4}}");
        mapping.setQuestionOrder(1);
        return mapping;
    }

    private static AssessmentRichTextData text(String content) {
        return new AssessmentRichTextData(null, "HTML", content);
    }

    /** The list with the rule in this mode. A list without the rule is built as it is. */
    private AssessmentLinkQuestionsManager list(String mode) {
        questions = mock(QuestionAssessmentSectionMappingService.class);
        when(questions.getQuestionAssessmentSectionMappingBySectionIds(anyList())).thenAnswer(call -> paper().stream()
                .filter(mapping -> ((List<?>) call.getArgument(0)).contains(mapping.getSection().getId())).toList());
        profiles = mock(ReportProfileService.class);
        when(profiles.reportOptions(anyString())).thenReturn(shown);
        when(profiles.reportOptions(anyString(), anyString())).thenReturn(shown);
        checks = mock(RecordInstituteChecks.class);
        when(checks.participantRefusal(anyString(), nullable(String.class), anyList())).thenAnswer(call -> {
            String test = (String) ((List<?>) call.getArgument(2)).get(0);
            String institute = call.getArgument(1);
            return PUBLIC.equals(test) || registered.contains(call.getArgument(0) + "|" + test)
                    || institute != null && stored.belongsTo(test, institute) ? null : "not_a_participant";
        });
        when(checks.refusal(anyString(), anyString(), any())).thenAnswer(call -> {
            AssessmentInstituteGuard.Claim claim = call.getArgument(2);
            return claim.assessments().stream().allMatch(test -> stored.belongsTo(test, call.getArgument(0)))
                    ? null : "assessment_not_in_institute";
        });
        AssessmentLinkQuestionsManager list = new AssessmentLinkQuestionsManager();
        ReflectionTestUtils.setField(list, "questionAssessmentSectionMappingService", questions);
        ReflectionTestUtils.setField(list, "reportProfileService", profiles);
        ReflectionTestUtils.setField(list, "recordInstituteChecks", checks);
        if (ReflectionUtils.findField(AssessmentLinkQuestionsManager.class, "questionsBeforeStart") != null) {
            ReflectionTestUtils.setField(list, "questionsBeforeStart",
                    new QuestionsBeforeStart(new ResultBeforeEnd(mode), stored.jdbc));
        }
        // What else the list is given does nothing here.
        ReflectionUtils.doWithFields(AssessmentLinkQuestionsManager.class, field -> {
            if (ReflectionTestUtils.getField(list, field.getName()) == null) {
                ReflectionTestUtils.setField(list, field.getName(), mock(field.getType()));
            }
        }, field -> field.isAnnotationPresent(Autowired.class));
        return list;
    }

    private MockHttpServletResponse asked(String mode, String path, CustomUserDetails user, String clientId,
                                          String authorization, String test, String sections) throws Exception {
        AssessmentQuestionsController routes = new AssessmentQuestionsController();
        ReflectionTestUtils.setField(routes, "assessmentLinkQuestionsManager", list(mode));
        roles = mock(InstituteRoleLookup.class);
        when(roles.activeRoles(A, "enrolled-teacher")).thenReturn(Set.of("STUDENT", "TEACHER"));
        when(roles.learnersMayCreateCourses(A)).thenReturn(true);
        when(roles.activeRoles(A, "enrolled-evaluator")).thenReturn(Set.of("STUDENT", "EVALUATOR"));
        when(roles.activeRoles(A, "not-looked-up")).thenThrow(new IllegalStateException("no answer"));
        ReflectionTestUtils.setField(routes, "instituteGuard", new AssessmentInstituteGuard(guardMode, roles, checks));
        MockHttpServletRequestBuilder request = get(path).requestAttr("user", user)
                .param("assessmentId", test).param("sectionIds", sections);
        if (clientId != null) {
            request.header("clientId", clientId);
        }
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return MockMvcBuilders.standaloneSetup(routes).build().perform(request).andReturn().getResponse();
    }

    /** The sections of an answer with their questions, for example {@code s-1[q-1 q-2] s-2[]}; + marks the staff view. */
    private static String told(String body) throws Exception {
        Map<String, String> sections = new TreeMap<>();
        JsonNode answer = JSON.readTree(body);
        answer.fieldNames().forEachRemaining(section -> {
            List<String> listed = new ArrayList<>();
            answer.get(section).forEach(question -> listed.add(question.get("question_id").asText()
                    + (question.get("explanation").isNull() ? "" : "+")));
            sections.put(section, section + listed.toString().replace(",", ""));
        });
        return String.join(" ", sections.values());
    }

    private List<String> written() {
        return lines.of("RESULT_BEFORE_END");
    }

    // ---- who asks ----

    private static final String BOTH = "s-1[q-1 q-2] s-2[q-3]";
    private static final String BOTH_AS_STAFF = "s-1[q-1+ q-2+] s-2[q-3+]";
    private static final String EMPTIED = "s-1[] s-2[]";

    /**
     * One caller. {@code today} is the answer without the rule, written by hand; {@code enforced} the
     * answer in enforce mode. {@code reads}: how often the rule reads in log and in enforce mode.
     */
    private record Caller(String what, CustomUserDetails user, String clientId, String authorization, String test,
                          String sections, String today, String enforced, int reads) {

        /** A line is written exactly where enforce mode would answer something else. */
        boolean line() {
            return !today.equals(enforced);
        }
    }

    private static List<Caller> callers() {
        CustomUserDetails sitting = user("sitting", "STUDENT");
        CustomUserDetails waiting = user("waiting", "STUDENT");
        CustomUserDetails visitor = user("visitor");
        String student = bearer("anyone", at(A, "STUDENT"));
        String admin = bearer("anyone", at(A, "ADMIN"));
        return List.of(
                new Caller("learner with an attempt", sitting, A, student, CLOSED, "s-1,s-2", BOTH, BOTH, 1),
                new Caller("learner with an attempt, no institute", sitting, null, student, CLOSED, "s-1,s-2", BOTH, BOTH, 1),
                new Caller("learner with an attempt, an empty institute", sitting, "", student, CLOSED, "s-1,s-2", BOTH, BOTH, 1),
                new Caller("guardian with the child's token", sitting, A, student, CLOSED, "s-1", "s-1[q-1 q-2]", "s-1[q-1 q-2]", 1),
                new Caller("a section without questions", sitting, A, student, CLOSED, "s-3", "", "", 0),

                new Caller("registered, not started", waiting, A, student, CLOSED, "s-1,s-2", BOTH, EMPTIED, 1),
                new Caller("registered, not started, no institute", waiting, null, student, CLOSED, "s-1,s-2", BOTH, EMPTIED, 1),
                new Caller("registered, not started, one section", waiting, A, student, CLOSED, "s-2", "s-2[q-3]", "s-2[]", 1),
                new Caller("registered, not started, a section without questions", waiting, A, student, CLOSED, "s-1,s-3",
                        "s-1[q-1 q-2]", "s-1[]", 1),
                new Caller("learner of the institute, not registered", user("member", "STUDENT"), A, student, CLOSED, "s-1,s-2",
                        BOTH, EMPTIED, 1),
                new Caller("reader of a public test", visitor, null, bearer("visitor"), PUBLIC, "s-4", "s-4[q-4]", "s-4[]", 1),
                new Caller("reader of a public test at another institute", user("reader", "STUDENT"), B,
                        bearer("reader", at(B, "STUDENT")), PUBLIC, "s-4", "s-4[q-4]", "s-4[]", 1),
                new Caller("store staff of the institute", user("cashier", "COMMERCE_POS_CASHIER"), A,
                        bearer("cashier", at(A, "COMMERCE_POS_CASHIER")), CLOSED, "s-1,s-2", BOTH, EMPTIED, 1),
                new Caller("learner whom sign-up made a teacher too", user("enrolled-teacher", "STUDENT", "TEACHER"), A,
                        bearer("enrolled-teacher", at(A, "STUDENT"), at(A, "TEACHER")), CLOSED, "s-1,s-2", BOTH, EMPTIED, 1),

                new Caller("neither registered nor of the institute", user("stranger", "STUDENT"), B,
                        bearer("stranger", at(B, "STUDENT")), CLOSED, "s-1,s-2", "", "", 0),

                new Caller("admin", user("admin", "ADMIN"), A, admin, CLOSED, "s-1,s-2", BOTH_AS_STAFF, BOTH_AS_STAFF, 0),
                new Caller("evaluator", user("evaluator", "EVALUATOR"), A, bearer("evaluator", at(A, "EVALUATOR")), CLOSED,
                        "s-1,s-2", BOTH_AS_STAFF, BOTH_AS_STAFF, 0),
                new Caller("admin who is enrolled too", user("both", "STUDENT", "ADMIN"), A,
                        bearer("both", at(A, "STUDENT"), at(A, "ADMIN")), CLOSED, "s-1,s-2", BOTH_AS_STAFF, BOTH_AS_STAFF, 0),
                new Caller("evaluator who is enrolled too", user("enrolled-evaluator", "STUDENT", "EVALUATOR"), A,
                        bearer("enrolled-evaluator", at(A, "STUDENT"), at(A, "EVALUATOR")), CLOSED, "s-1,s-2",
                        BOTH_AS_STAFF, BOTH_AS_STAFF, 0),
                new Caller("admin of another institute", user("other-admin", "ADMIN"), B, bearer("other-admin", at(B, "ADMIN")),
                        CLOSED, "s-1,s-2", "", "", 0),
                new Caller("admin of another institute, a public test", user("other-admin", "ADMIN"), B,
                        bearer("other-admin", at(B, "ADMIN")), PUBLIC, "s-4", "s-4[q-4]", "s-4[]", 1),

                // The institute check cannot look up the roles, and such staff get the learner view.
                new Caller("evaluator who is enrolled too, roles not found out", user("not-looked-up", "STUDENT", "EVALUATOR"), A,
                        bearer("not-looked-up", at(A, "STUDENT"), at(A, "EVALUATOR")), CLOSED, "s-1,s-2", BOTH, BOTH, 1),

                // Without an institute in the request the service knows no role, and staff get the learner view.
                new Caller("admin without an institute, a public test", user("admin"), null, admin, PUBLIC, "s-4",
                        "s-4[q-4]", "s-4[q-4]", 1),
                new Caller("admin with a placeholder for the institute, a public test", user("admin"), "null", admin, PUBLIC, "s-4",
                        "s-4[q-4]", "s-4[q-4]", 1),
                new Caller("admin without an institute, registered", user("waiting"), null, admin, CLOSED, "s-1,s-2",
                        BOTH, BOTH, 1),
                new Caller("admin of another one without an institute, a public test", user("other-admin"), null,
                        bearer("other-admin", at(B, "ADMIN")), PUBLIC, "s-4", "s-4[q-4]", "s-4[]", 1));
    }

    @Test
    void everyCallerGetsTodaysListInLogModeAndOnlyEnforceEmptiesTheSectionsOfATestNotStarted() throws Exception {
        for (Caller caller : callers()) {
            String[] bodies = new String[MODES.length];
            for (int i = 0; i < MODES.length; i++) {
                String mode = MODES[i];
                String what = mode + ": " + caller.what();
                lines.clear();
                stored.reads.clear();
                MockHttpServletResponse answer = asked(mode, PATH, caller.user(), caller.clientId(), caller.authorization(),
                        caller.test(), caller.sections());
                assertThat(answer.getStatus()).as(what).isEqualTo(200);
                bodies[i] = answer.getContentAsString();
                assertThat(told(bodies[i])).as(what).isEqualTo("enforce".equals(mode) ? caller.enforced() : caller.today());
                assertThat(written()).as(what).hasSize(!"off".equals(mode) && caller.line() ? 1 : 0).allSatisfy(line ->
                        assertThat(line).startsWith("RESULT_BEFORE_END route=questions-of-sections user=")
                                .contains(" assessment=" + caller.test() + " attempt=- ")
                                .endsWith(" play_mode=EXAM mode=" + mode + " reason=no_attempt"));
                assertThat(stored.reads).as(what).hasSize("off".equals(mode) ? 0 : caller.reads());
            }
            // To the last character: the answer of log mode, and of enforce mode where the rule leaves it alone.
            assertThat(bodies[1]).as(caller.what()).isEqualTo(bodies[0]);
            if (!caller.line()) {
                assertThat(bodies[2]).as(caller.what()).isEqualTo(bodies[0]);
            }
        }
    }

    @Test
    void anEmptiedSectionIsAnEmptyList() throws Exception {
        MockHttpServletResponse answer = asked("enforce", PATH, user("waiting", "STUDENT"), A,
                bearer("waiting", at(A, "STUDENT")), CLOSED, "s-1");
        assertThat(answer.getStatus()).isEqualTo(200);
        assertThat(answer.getContentAsString()).isEqualTo("{\"s-1\":[]}");
    }

    @Test
    void everyPlayModeFollowsTheRule() throws Exception {
        String token = bearer("waiting", at(A, "STUDENT"));
        for (String mode : new String[] {"EXAM", "MOCK", "PRACTICE", "SURVEY", "MANUAL_UPLOAD_EXAM"}) {
            playMode = mode;
            lines.clear();
            assertThat(told(asked("off", PATH, user("waiting", "STUDENT"), A, token, CLOSED, "s-1,s-2").getContentAsString()))
                    .as(mode).isEqualTo(BOTH);
            assertThat(told(asked("log", PATH, user("waiting", "STUDENT"), A, token, CLOSED, "s-1,s-2").getContentAsString()))
                    .as(mode).isEqualTo(BOTH);
            assertThat(told(asked("enforce", PATH, user("waiting", "STUDENT"), A, token, CLOSED, "s-1,s-2").getContentAsString()))
                    .as(mode).isEqualTo(EMPTIED);
            assertThat(told(asked("enforce", PATH, user("sitting", "STUDENT"), A, token, CLOSED, "s-1,s-2").getContentAsString()))
                    .as(mode).isEqualTo(BOTH);
            assertThat(written()).as(mode).hasSize(2)
                    .allSatisfy(line -> assertThat(line).contains(" play_mode=" + mode + " "));
        }
    }

    @Test
    void theSectionsOfTwoTestsAreDecidedTestByTestWithOneRead() throws Exception {
        String token = bearer("sitting", at(A, "STUDENT"));
        String[] expected = {BOTH + " s-4[q-4]", BOTH + " s-4[q-4]", BOTH + " s-4[]"};
        for (int i = 0; i < MODES.length; i++) {
            lines.clear();
            stored.reads.clear();
            // The test the request names plays no part.
            for (String named : new String[] {CLOSED, PUBLIC, "another"}) {
                assertThat(told(asked(MODES[i], PATH, user("sitting", "STUDENT"), A, token, named, "s-1,s-2,s-4")
                        .getContentAsString())).as(MODES[i]).isEqualTo(expected[i]);
            }
            assertThat(stored.reads).as(MODES[i]).hasSize(i == 0 ? 0 : 3);
            assertThat(written()).as(MODES[i]).hasSize(i == 0 ? 0 : 3)
                    .allSatisfy(line -> assertThat(line).contains(" assessment=" + PUBLIC + " "));
        }
    }

    @Test
    void aPlatformSuperAdminIsNotAsked() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("super")).thenReturn(true);
            for (String mode : MODES) {
                for (String institute : new String[] {null, A, B}) {
                    assertThat(told(asked(mode, PATH, user("super"), institute, bearer("super"), PUBLIC, "s-4")
                            .getContentAsString())).as(mode + " " + institute).isEqualTo("s-4[q-4]");
                }
            }
        }
        assertThat(stored.reads).isEmpty();
        assertThat(written()).isEmpty();
        // The same person off the allowlist reads a public test like anyone else.
        assertThat(told(asked("enforce", PATH, user("super"), null, bearer("super"), PUBLIC, "s-4").getContentAsString()))
                .isEqualTo("s-4[]");
    }

    @Test
    void whereTheInstituteCheckOnlyLogsStaffOfAnotherInstituteKeepTheStaffView() throws Exception {
        guardMode = "log";
        for (String mode : MODES) {
            assertThat(told(asked(mode, PATH, user("other-admin", "ADMIN"), B, bearer("other-admin", at(B, "ADMIN")), CLOSED,
                    "s-1,s-2").getContentAsString())).as(mode).isEqualTo(BOTH_AS_STAFF);
        }
        assertThat(stored.reads).isEmpty();
        assertThat(written()).isEmpty();
    }

    @Test
    void aListTheReportSettingsHideIsNotLookedAt() throws Exception {
        shown = new ReportOptions(false, true, true, true);
        for (String mode : MODES) {
            assertThat(asked(mode, PATH, user("waiting", "STUDENT"), A, bearer("waiting", at(A, "STUDENT")), CLOSED, "s-1,s-2")
                    .getContentAsString()).as(mode).isEqualTo("{}");
        }
        assertThat(stored.reads).isEmpty();
        assertThat(written()).isEmpty();
        // The same list is looked at when the settings show it.
        shown = ReportOptions.ALL;
        assertThat(asked("enforce", PATH, user("waiting", "STUDENT"), A, bearer("waiting", at(A, "STUDENT")), CLOSED, "s-1")
                .getContentAsString()).isEqualTo("{\"s-1\":[]}");
        assertThat(stored.reads).hasSize(1);
    }

    @Test
    void aReadThatFailsLeavesTodaysAnswer() throws Exception {
        stored.fails = new IllegalStateException("no connection");
        for (String mode : MODES) {
            lines.clear();
            MockHttpServletResponse answer = asked(mode, PATH, user("waiting", "STUDENT"), A,
                    bearer("waiting", at(A, "STUDENT")), CLOSED, "s-1,s-2");
            assertThat(answer.getStatus()).as(mode).isEqualTo(200);
            assertThat(told(answer.getContentAsString())).as(mode).isEqualTo(BOTH);
            assertThat(written()).as(mode).hasSize("off".equals(mode) ? 0 : 1)
                    .allSatisfy(line -> assertThat(line).endsWith(" mode=" + mode + " reason=unknown"));
        }
    }

    @Test
    void aListBuiltWithoutTheRuleAnswersInFull() {
        AssessmentLinkQuestionsManager list = list("enforce");
        CustomUserDetails waiting = user("waiting", "STUDENT");
        assertThat(list.getQuestionsOfSectionForCaller(waiting, CLOSED, "s-1", A).get("s-1")).isEmpty();
        ReflectionTestUtils.setField(list, "questionsBeforeStart", null);
        assertThat(list.getQuestionsOfSectionForCaller(waiting, CLOSED, "s-1", A).get("s-1")).hasSize(2);
        assertThat(stored.reads).hasSize(1);
    }

    /** What the route asked of its other collaborators; the rule adds nothing to it. */
    private List<String> asks() {
        return Arrays.stream(new Object[] {questions, profiles, checks, roles})
                .flatMap(mock -> Mockito.mockingDetails(mock).getInvocations().stream())
                .map(Invocation::toString).toList();
    }

    @Test
    void theRouteAsksItsCollaboratorsForTheSameInEveryMode() throws Exception {
        for (Caller caller : callers()) {
            List<List<String>> perMode = new ArrayList<>();
            for (String mode : MODES) {
                asked(mode, PATH, caller.user(), caller.clientId(), caller.authorization(), caller.test(), caller.sections());
                perMode.add(asks());
            }
            assertThat(perMode.get(0)).as(caller.what()).isNotEmpty();
            assertThat(perMode.get(1)).as(caller.what()).isEqualTo(perMode.get(0));
            assertThat(perMode.get(2)).as(caller.what()).isEqualTo(perMode.get(0));
        }
    }

    @Test
    void theFullListAndTheServicesOwnCallersAreNotAsked() throws Exception {
        for (String mode : MODES) {
            assertThat(JSON.readTree(asked(mode, PATH + "/full", user("waiting", "STUDENT"), A, null, CLOSED, "s-1,s-2")
                    .getContentAsString()).at("/s-1")).as(mode).hasSize(2);
            assertThat(list(mode).getQuestionsOfSection(user("waiting", "STUDENT"), CLOSED, "s-1,s-2").get("s-1"))
                    .as(mode).hasSize(2);
        }
        assertThat(stored.reads).isEmpty();
        assertThat(written()).isEmpty();
        // The same caller is asked for on the learner's route.
        asked("log", PATH, user("waiting", "STUDENT"), A, null, CLOSED, "s-1,s-2");
        assertThat(stored.reads).hasSize(1);
        assertThat(written()).hasSize(1);
    }
}
