package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.invocation.Invocation;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.StudentReportFilter;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportDto;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;
import vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportService;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.A;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.B;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.MODES;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.user;

/**
 * The learner report list, called as each version of the learner app calls it, down to the query
 * parameters the list is read with. In off and log mode the parameters are those of the request;
 * in enforce mode the status is ENDED and the release statuses are those the app asks for. A
 * request of the app is read with the same parameters in every mode.
 */
class LearnerReportListFilterTest {

    private static final String LINE = "REPORT_LIST_FILTER_OUTSIDE_APP user=u-1 institute_named=" + A + " header_institute=" + A;

    /** What the list is read with: the query, and its parameters in the order the query takes them. */
    private record Read(String query, List<Object> parameters, int page, int size) {
    }

    private StudentAttemptRepository attempts;
    private ScopeFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ScopeFixtures.Lines(LearnerReportListFilter.class);
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    private static LearnerReportListFilter rule(String mode) {
        return new LearnerReportListFilter(mode, new ScopeLines());
    }

    private MockMvc route(LearnerReportListFilter rule) {
        attempts = mock(StudentAttemptRepository.class);
        when(attempts.findAssessmentForUserWithFilter(anyBoolean(), anyString(), anyString(), any(), any(), any(),
                anyBoolean(), anyList(), anyBoolean(), any(Pageable.class))).thenAnswer(LearnerReportListFilterTest::noRows);
        when(attempts.findAssessmentForUserWithFilterAndSearch(anyBoolean(), anyString(), anyString(), anyString(), any(),
                any(), any(), anyBoolean(), anyList(), anyBoolean(), any(Pageable.class))).thenAnswer(LearnerReportListFilterTest::noRows);
        LearnerReportService service = new LearnerReportService();
        ReflectionTestUtils.setField(service, "studentAttemptRepository", attempts);
        LearnerReportController controller = new LearnerReportController();
        ReflectionTestUtils.setField(controller, "learnerReportService", service);
        ReflectionTestUtils.setField(controller, "learnerReportListFilter", rule);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** An empty page of the size asked for, as the repository returns one. */
    private static Page<StudentReportDto> noRows(InvocationOnMock call) {
        Object[] arguments = call.getArguments();
        return new PageImpl<>(new ArrayList<>(), (Pageable) arguments[arguments.length - 1], 0);
    }

    private static MockHttpServletRequestBuilder request(CustomUserDetails caller, String clientId, String instituteId,
                                                         String body, int pageNo, int pageSize) {
        MockHttpServletRequestBuilder request = post("/assessment-service/assessment/learner/report/list")
                .param("studentId", "u-1").param("instituteId", instituteId)
                .param("pageNo", String.valueOf(pageNo)).param("pageSize", String.valueOf(pageSize))
                .requestAttr("user", caller).contentType(MediaType.APPLICATION_JSON).content(body);
        if (clientId != null) {
            request.header("clientId", clientId);
        }
        return request;
    }

    /** Calls the route and returns what the list was read with. */
    private Read read(LearnerReportListFilter rule, CustomUserDetails caller, String clientId, String instituteId,
                      String body, int pageNo, int pageSize) throws Exception {
        MockHttpServletResponse response = route(rule).perform(request(caller, clientId, instituteId, body, pageNo, pageSize))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        List<Invocation> calls = new ArrayList<>(mockingDetails(attempts).getInvocations());
        assertThat(calls).hasSize(1);
        Object[] arguments = calls.get(0).getArguments();
        Pageable pageable = (Pageable) arguments[arguments.length - 1];
        return new Read(calls.get(0).getMethod().getName(),
                Arrays.asList(Arrays.copyOf(arguments, arguments.length - 1)), pageable.getPageNumber(), pageable.getPageSize());
    }

    private Read read(String mode, String body) throws Exception {
        return read(rule(mode), user("u-1", "STUDENT"), A, A, body, 0, 10);
    }

    /** Today's parameters of the list query for a request without a name. */
    private static Read today(List<String> status, List<String> release, List<String> types, boolean oldestFirst,
                              int pageNo, int pageSize) {
        return new Read("findAssessmentForUserWithFilter",
                Arrays.asList(true, "u-1", A, status, release, types, false, List.of(""), oldestFirst), pageNo, pageSize);
    }

    private static String body(String status, String release) {
        return "{\"name\":\"\"" + (status == null ? "" : ",\"status\":" + status)
                + (release == null ? "" : ",\"release_result_status\":" + release)
                + ",\"assessment_type\":[\"ASSESSMENT\"],\"sort_columns\":{}}";
    }

    // ------------------------------------------------------------------ the requests of the app

    /**
     * Every body a version of the learner app has sent to this route, with the page it asks for:
     * the reports screen (released only; then released and pending; then with the oldest-first
     * sort), the best-score read and the instant-result read.
     */
    @Test
    void everyRequestOfTheAppIsReadWithTheSameParametersInEveryMode() throws Exception {
        Object[][] app = {
                // body, pageNo, pageSize, today's parameters
                {"{\"name\":\"\",\"status\":[\"ENDED\"],\"release_result_status\":[\"RELEASED\"],\"assessment_type\":[\"ASSESSMENT\"],\"sort_columns\":{}}",
                        0, 10, today(List.of("ENDED"), List.of("RELEASED"), List.of("ASSESSMENT"), false, 0, 10)},
                {"{\"name\":\"\",\"status\":[\"ENDED\"],\"release_result_status\":[\"RELEASED\"],\"assessment_type\":[\"HOMEWORK\"],\"sort_columns\":{}}",
                        2, 10, today(List.of("ENDED"), List.of("RELEASED"), List.of("HOMEWORK"), false, 2, 10)},
                {"{\"name\":\"\",\"status\":[\"ENDED\"],\"release_result_status\":[\"RELEASED\",\"PENDING\"],\"assessment_type\":[\"ASSESSMENT\"],\"sort_columns\":{}}",
                        0, 10, today(List.of("ENDED"), List.of("RELEASED", "PENDING"), List.of("ASSESSMENT"), false, 0, 10)},
                {"{\"name\":\"\",\"status\":[\"ENDED\"],\"release_result_status\":[\"RELEASED\",\"PENDING\"],\"assessment_type\":[\"HOMEWORK\"],\"sort_columns\":{\"attempt_date\":\"ASC\"}}",
                        1, 10, today(List.of("ENDED"), List.of("RELEASED", "PENDING"), List.of("HOMEWORK"), true, 1, 10)},
                {"{\"name\":\"\",\"status\":[\"ENDED\"],\"release_result_status\":[\"RELEASED\"],\"assessment_type\":[\"ASSESSMENT\",\"HOMEWORK\"],\"sort_columns\":{}}",
                        0, 50, today(List.of("ENDED"), List.of("RELEASED"), List.of("ASSESSMENT", "HOMEWORK"), false, 0, 50)},
                {"{\"name\":\"\",\"status\":[\"ENDED\"],\"release_result_status\":[\"RELEASED\"],\"assessment_type\":[\"ASSESSMENT\",\"HOMEWORK\"],\"sort_columns\":{}}",
                        0, 200, today(List.of("ENDED"), List.of("RELEASED"), List.of("ASSESSMENT", "HOMEWORK"), false, 0, 200)},
        };
        for (Object[] row : app) {
            for (String mode : MODES) {
                for (CustomUserDetails caller : List.of(user("u-1", "STUDENT"), user("u-1", "ADMIN"))) {
                    Read read = read(rule(mode), caller, A, A, (String) row[0], (int) row[1], (int) row[2]);
                    assertThat(read).as("%s in %s", row[0], mode).isEqualTo(row[3]);
                }
            }
        }
        assertThat(lines.answering()).isEmpty();
    }

    /** A guardian who views the app as their child holds the child's token: the list is the child's. */
    @Test
    void aGuardianWithTheChildsTokenReadsTheChildsListInEveryMode() throws Exception {
        for (String mode : MODES) {
            Read read = read(rule(mode), user("child-1", "STUDENT"), A, A, body("[\"ENDED\"]", "[\"RELEASED\",\"PENDING\"]"), 0, 10);
            assertThat(read.parameters()).as(mode).isEqualTo(
                    Arrays.asList(true, "child-1", A, List.of("ENDED"), List.of("RELEASED", "PENDING"), List.of("ASSESSMENT"), false, List.of(""), false));
        }
        assertThat(lines.answering()).isEmpty();
    }

    // ------------------------------------------------------------------ other requests

    /** status sent, release sent, today's status, today's release, enforced release, the words in the line. */
    @Test
    void aFilterTheAppDoesNotSend() throws Exception {
        List<String> none = null;
        Object[][] expected = {
                {"[\"ENDED\",\"PENDING\"]", "[]", List.of("ENDED", "PENDING"), List.of(), List.of("RELEASED", "PENDING"),
                        "status=ENDED,PENDING release_status=empty"},
                {"[\"PENDING\"]", "[\"RELEASED\"]", List.of("PENDING"), List.of("RELEASED"), List.of("RELEASED"),
                        "status=PENDING release_status=RELEASED"},
                {"[\"LIVE\",\"PREVIEW\"]", "[\"RELEASED\",\"PENDING\"]", List.of("LIVE", "PREVIEW"), List.of("RELEASED", "PENDING"),
                        List.of("RELEASED", "PENDING"), "status=LIVE,PREVIEW release_status=PENDING,RELEASED"},
                {"[\"ENDED\"]", "[]", List.of("ENDED"), List.of(), List.of("RELEASED", "PENDING"),
                        "status=ENDED release_status=empty"},
                {"[\"ENDED\"]", "[null]", List.of("ENDED"), Collections.singletonList(none), List.of("RELEASED", "PENDING"),
                        "status=ENDED release_status=empty"},
                {"[\"ENDED\"]", "[\"\"]", List.of("ENDED"), List.of(""), List.of("RELEASED", "PENDING"),
                        "status=ENDED release_status=empty"},
                {"[\"ENDED\"]", null, List.of("ENDED"), List.of("RELEASED"), List.of("RELEASED", "PENDING"),
                        "status=ENDED release_status=missing"},
                {"[\"ENDED\"]", "[\"PENDING\"]", List.of("ENDED"), List.of("PENDING"), List.of("PENDING"),
                        "status=ENDED release_status=PENDING"},
                {"[\"ENDED\"]", "[\"PENDING\",\"RELEASED\",\"WITHHELD\"]", List.of("ENDED"), List.of("PENDING", "RELEASED", "WITHHELD"),
                        List.of("RELEASED", "PENDING"), "status=ENDED release_status=PENDING,RELEASED,other"},
                {"[\"ENDED\"]", "[\"WITHHELD\",\"released\"]", List.of("ENDED"), List.of("WITHHELD", "released"),
                        List.of("__none__"), "status=ENDED release_status=other"},
                {null, "[\"RELEASED\"]", List.of("ENDED"), List.of("RELEASED"), List.of("RELEASED"),
                        "status=missing release_status=RELEASED"},
                {"[]", "[\"RELEASED\"]", List.of(), List.of("RELEASED"), List.of("RELEASED"),
                        "status=empty release_status=RELEASED"},
                {null, null, List.of("ENDED"), List.of("RELEASED"), List.of("RELEASED", "PENDING"),
                        "status=missing release_status=missing"},
        };
        for (Object[] row : expected) {
            String body = body((String) row[0], (String) row[1]);
            Read asToday = today(typed(row[2]), typed(row[3]), List.of("ASSESSMENT"), false, 0, 10);
            Read enforced = today(List.of("ENDED"), typed(row[4]), List.of("ASSESSMENT"), false, 0, 10);

            lines.clear();
            assertThat(read("off", body)).as("off %s", body).isEqualTo(asToday);
            assertThat(lines.answering()).as("off %s", body).isEmpty();

            assertThat(read("log", body)).as("log %s", body).isEqualTo(asToday);
            assertThat(lines.answering()).as("log %s", body).containsExactly(LINE + " " + row[5] + " mode=log app=-");

            lines.clear();
            assertThat(read("enforce", body)).as("enforce %s", body).isEqualTo(enforced);
            assertThat(lines.answering()).as("enforce %s", body).containsExactly(LINE + " " + row[5] + " mode=enforce app=-");
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> typed(Object list) {
        return (List<String>) list;
    }

    @Test
    void aListIsNeverReadEmptyWhenEnforced() throws Exception {
        for (String release : new String[] {"[]", "[null]", "[\"\"]", "[\" \",null]", null}) {
            Read read = read("enforce", body("[]", release));
            assertThat(typed(read.parameters().get(3))).as("status for %s", release).containsExactly("ENDED");
            assertThat(typed(read.parameters().get(4))).as("release for %s", release).containsExactly("RELEASED", "PENDING");
        }
    }

    @Test
    void theSearchByNameIsReadWithTheSameFilter() throws Exception {
        String body = "{\"name\":\"algebra\",\"status\":[\"ENDED\",\"PENDING\"],\"release_result_status\":[],\"assessment_type\":[\"ASSESSMENT\"]}";
        Read logged = read("log", body);
        Read enforced = read("enforce", body);
        assertThat(logged).isEqualTo(new Read("findAssessmentForUserWithFilterAndSearch", Arrays.asList(true, "algebra", "u-1", A,
                List.of("ENDED", "PENDING"), List.of(), List.of("ASSESSMENT"), false, List.of(""), false), 0, 10));
        assertThat(read("off", body)).isEqualTo(logged);
        assertThat(enforced).isEqualTo(new Read("findAssessmentForUserWithFilterAndSearch", Arrays.asList(true, "algebra", "u-1", A,
                List.of("ENDED"), List.of("RELEASED", "PENDING"), List.of("ASSESSMENT"), false, List.of(""), false), 0, 10));
    }

    @Test
    void anInstituteThatIsNotTheOneSignedInToIsWrittenAndReadAsSent() throws Exception {
        String app = body("[\"ENDED\"]", "[\"RELEASED\"]");
        for (String mode : MODES) {
            lines.clear();
            Read read = read(rule(mode), user("u-1", "STUDENT"), A, B, app, 0, 10);
            assertThat(read.parameters()).as(mode).isEqualTo(
                    Arrays.asList(true, "u-1", B, List.of("ENDED"), List.of("RELEASED"), List.of("ASSESSMENT"), false, List.of(""), false));
            assertThat(lines.answering()).as(mode).isEqualTo("off".equals(mode) ? List.of() : List.of(
                    "REPORT_LIST_FILTER_OUTSIDE_APP user=u-1 institute_named=" + B + " header_institute=" + A
                            + " status=ENDED release_status=RELEASED mode=" + mode + " app=-"));
        }
    }

    @Test
    void aRequestWithoutAnInstituteHeaderIsWrittenAndReadAsSent() throws Exception {
        String app = body("[\"ENDED\"]", "[\"RELEASED\"]");
        for (String clientId : new String[] {null, "", " "}) {
            lines.clear();
            Read read = read(rule("enforce"), user("u-1", "STUDENT"), clientId, A, app, 0, 10);
            assertThat(read).isEqualTo(today(List.of("ENDED"), List.of("RELEASED"), List.of("ASSESSMENT"), false, 0, 10));
            assertThat(lines.answering()).containsExactly("REPORT_LIST_FILTER_OUTSIDE_APP user=u-1 institute_named=" + A
                    + " header_institute=- status=ENDED release_status=RELEASED mode=enforce app=-");
        }
    }

    @Test
    void aPlatformSuperAdminIsAnsweredAsAskedInEveryMode() throws Exception {
        String body = body("[\"ENDED\",\"PENDING\"]", "[]");
        try (MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class)) {
            util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("u-1")).thenReturn(true);
            for (String mode : MODES) {
                assertThat(read(rule(mode), user("u-1"), null, B, body, 0, 10).parameters()).as(mode).isEqualTo(
                        Arrays.asList(true, "u-1", B, List.of("ENDED", "PENDING"), List.of(), List.of("ASSESSMENT"), false, List.of(""), false));
            }
        }
        assertThat(lines.answering()).isEmpty();
    }

    @Test
    void oneLinePerCallerAndKindOfFilterInTenMinutes() throws Exception {
        LearnerReportListFilter logging = rule("log");
        String outside = body("[\"ENDED\",\"PENDING\"]", "[]");
        for (int i = 0; i < 4; i++) {
            read(logging, user("u-1", "STUDENT"), A, A, outside, i, 10);
        }
        read(logging, user("u-1", "STUDENT"), A, A, body("[\"LIVE\"]", "[]"), 0, 10);
        read(logging, user("u-2", "STUDENT"), A, A, outside, 0, 10);
        read(logging, user("u-1", "STUDENT"), A, A, outside, 0, 10);
        assertThat(lines.answering()).containsExactly(
                LINE + " status=ENDED,PENDING release_status=empty mode=log app=-",
                LINE + " status=LIVE release_status=empty mode=log app=-",
                "REPORT_LIST_FILTER_OUTSIDE_APP user=u-2 institute_named=" + A + " header_institute=" + A
                        + " status=ENDED,PENDING release_status=empty mode=log app=-");
    }

    @Test
    void theLineCarriesFixedWordsAndIdsOnly() throws Exception {
        String body = body("[\"someone@example.com\",\"ENDED\",\"x y\"]", "[\"RELEASED\\nuser=u-2\",\"Some Name\"]");
        read(rule("log"), user("u-1", "STUDENT"), "inst 1", "someone@example.com", body, 0, 10);
        assertThat(lines.answering()).containsExactly("REPORT_LIST_FILTER_OUTSIDE_APP user=u-1 institute_named=invalid"
                + " header_institute=invalid status=ENDED,other release_status=other mode=log app=-");
    }

    @Test
    void anUnknownModeIsLog() throws Exception {
        String body = body("[\"ENDED\",\"PENDING\"]", "[]");
        for (String mode : new String[] {"", "enforced", "on", null}) {
            lines.clear();
            assertThat(read(mode, body)).isEqualTo(today(List.of("ENDED", "PENDING"), List.of(), List.of("ASSESSMENT"), false, 0, 10));
            assertThat(lines.answering()).containsExactly(LINE + " status=ENDED,PENDING release_status=empty mode=log app=-");
        }
    }

    /** Without its line log mode reads the list as sent and enforce mode still reads it with the app's filter. */
    @Test
    void aLineThatCannotBeWrittenDecidesNothing() throws Exception {
        String body = body("[\"ENDED\",\"PENDING\"]", "[]");
        Read logged = read(new LearnerReportListFilter("log", ScopeFixtures.brokenLines()), user("u-1", "STUDENT"), A, A, body, 0, 10);
        Read enforced = read(new LearnerReportListFilter("enforce", ScopeFixtures.brokenLines()), user("u-1", "STUDENT"), A, A, body, 0, 10);
        assertThat(logged).isEqualTo(today(List.of("ENDED", "PENDING"), List.of(), List.of("ASSESSMENT"), false, 0, 10));
        assertThat(enforced).isEqualTo(today(List.of("ENDED"), List.of("RELEASED", "PENDING"), List.of("ASSESSMENT"), false, 0, 10));
        assertThat(lines.answering()).containsExactly("Report list line could not be written: IllegalStateException",
                "Report list line could not be written: IllegalStateException");
    }

    @Test
    void anErrorOfTheCheckNeverReachesTheCaller() {
        StudentReportFilter broken = new StudentReportFilter() {
            @Override
            public List<String> getStatus() {
                throw new IllegalStateException("broken");
            }
        };
        for (String mode : List.of("log", "enforce")) {
            assertThatCode(() -> rule(mode).apply(user("u-1", "STUDENT"), A, A, broken)).as(mode).doesNotThrowAnyException();
            assertThatCode(() -> rule(mode).apply(user("u-1", "STUDENT"), A, A, null)).as(mode).doesNotThrowAnyException();
        }
        assertThat(lines.answering()).containsExactly("Report list filter check could not be made: IllegalStateException",
                "Report list filter check could not be made: IllegalStateException");
    }
}
