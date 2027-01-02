package vacademy.io.admin_core_service.features.learner.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.projection.SpelAwareProxyProjectionFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import vacademy.io.admin_core_service.features.institute_learner.dto.batch_enrollment.EnrolmentsOfUserRequest;
import vacademy.io.admin_core_service.features.institute_learner.dto.batch_enrollment.UserEnrolmentDto;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.common.auth.filter.InternalAuthFilter;
import vacademy.io.common.auth.service.ClientAuthenticationService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code POST /admin-core-service/internal/learner/v1/enrolments-of-user}: the enrolment rows
 * of one learner in the named batches at an institute, every status, as stored.
 */
class InternalLearnerDetailControllerEnrolmentsOfUserTest {

    private static final String ROUTE = "/admin-core-service/internal/learner/v1/enrolments-of-user";

    private final StudentSessionInstituteGroupMappingRepository repository =
            mock(StudentSessionInstituteGroupMappingRepository.class);
    private final InternalLearnerDetailController controller = new InternalLearnerDetailController();
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "studentSessionRepository", repository);
    }

    /** A row as Spring Data hands it over: a proxy of the projection interface. */
    private static UserEnrolmentDto row(String packageSessionId, String status) {
        Map<String, Object> columns = new java.util.HashMap<>();
        columns.put("packageSessionId", packageSessionId);
        columns.put("status", status);
        return new SpelAwareProxyProjectionFactory().createProjection(UserEnrolmentDto.class, columns);
    }

    private static List<String> batches(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "batch-" + i).toList();
    }

    @Test
    @DisplayName("the rows of the learner in the named batches are answered as the repository returns them")
    void answersTheRowsOfTheLearner() {
        List<UserEnrolmentDto> rows = List.of(row("batch-1", "ACTIVE"), row("batch-2", "TERMINATED"));
        when(repository.findEnrolmentsOfUser("user-1", List.of("batch-1", "batch-2"), "inst-1")).thenReturn(rows);

        ResponseEntity<List<UserEnrolmentDto>> answer = controller.getEnrolmentsOfUser(
                new EnrolmentsOfUserRequest("user-1", "inst-1", List.of("batch-1", "batch-2")));

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getBody()).isSameAs(rows);
        verify(repository).findEnrolmentsOfUser("user-1", List.of("batch-1", "batch-2"), "inst-1");
    }

    static Stream<EnrolmentsOfUserRequest> requestsThatNameNothing() {
        List<String> onlyBlanks = new ArrayList<>(Arrays.asList(" ", "", null));
        return Stream.of(
                new EnrolmentsOfUserRequest(null, "inst-1", List.of("batch-1")),
                new EnrolmentsOfUserRequest("  ", "inst-1", List.of("batch-1")),
                new EnrolmentsOfUserRequest("user-1", null, List.of("batch-1")),
                new EnrolmentsOfUserRequest("user-1", " ", List.of("batch-1")),
                new EnrolmentsOfUserRequest("user-1", "inst-1", null),
                new EnrolmentsOfUserRequest("user-1", "inst-1", List.of()),
                new EnrolmentsOfUserRequest("user-1", "inst-1", onlyBlanks),
                new EnrolmentsOfUserRequest());
    }

    @ParameterizedTest
    @MethodSource("requestsThatNameNothing")
    @DisplayName("no learner, no institute or no batch: 200 with an empty list, and nothing is read")
    void aRequestThatNamesNothingHasNoRows(EnrolmentsOfUserRequest request) {
        ResponseEntity<List<UserEnrolmentDto>> answer = controller.getEnrolmentsOfUser(request);

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getBody()).isEmpty();
        verify(repository, never()).findEnrolmentsOfUser(any(), any(), any());
    }

    @Test
    @DisplayName("a missing request object has no rows either")
    void aMissingRequestHasNoRows() {
        ResponseEntity<List<UserEnrolmentDto>> answer = controller.getEnrolmentsOfUser(null);

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getBody()).isEmpty();
        verify(repository, never()).findEnrolmentsOfUser(any(), any(), any());
    }

    @Test
    @DisplayName("200 batches are read")
    void twoHundredBatchesAreRead() {
        List<UserEnrolmentDto> rows = List.of(row("batch-200", "ACTIVE"));
        when(repository.findEnrolmentsOfUser("user-1", batches(200), "inst-1")).thenReturn(rows);

        ResponseEntity<List<UserEnrolmentDto>> answer = controller.getEnrolmentsOfUser(
                new EnrolmentsOfUserRequest("user-1", "inst-1", batches(200)));

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getBody()).isSameAs(rows);
    }

    @Test
    @DisplayName("201 batches are a bad request, and nothing is read")
    void moreThanTwoHundredBatchesAreABadRequest() {
        ResponseEntity<List<UserEnrolmentDto>> answer = controller.getEnrolmentsOfUser(
                new EnrolmentsOfUserRequest("user-1", "inst-1", batches(201)));

        assertThat(answer.getStatusCode().value()).isEqualTo(400);
        assertThat(answer.getBody()).isNull();
        verify(repository, never()).findEnrolmentsOfUser(any(), any(), any());
    }

    @Test
    @DisplayName("the ceiling counts the ids as sent: 201 ids are a bad request even when some repeat")
    void theCeilingCountsTheIdsAsSent() {
        List<String> ids = new ArrayList<>(batches(200));
        ids.add("batch-1");

        assertThat(controller.getEnrolmentsOfUser(new EnrolmentsOfUserRequest("user-1", "inst-1", ids))
                .getStatusCode().value()).isEqualTo(400);
        verify(repository, never()).findEnrolmentsOfUser(any(), any(), any());
    }

    @Test
    @DisplayName("blank and repeated batch ids are left out of the read, the order of the others is kept")
    void blankAndRepeatedBatchIdsAreLeftOut() {
        List<String> ids = new ArrayList<>(Arrays.asList("batch-2", " ", null, "batch-1", "batch-2", ""));
        when(repository.findEnrolmentsOfUser(any(), any(), any())).thenReturn(List.of());

        controller.getEnrolmentsOfUser(new EnrolmentsOfUserRequest("user-1", "inst-1", ids));

        verify(repository).findEnrolmentsOfUser("user-1", List.of("batch-2", "batch-1"), "inst-1");
    }

    @Test
    @DisplayName("the ids are read as sent: nothing is trimmed or changed in case")
    void idsAreReadAsSent() {
        when(repository.findEnrolmentsOfUser(any(), any(), any())).thenReturn(List.of());

        controller.getEnrolmentsOfUser(new EnrolmentsOfUserRequest(" User-1", "Inst-1 ", List.of(" Batch-1 ")));

        verify(repository).findEnrolmentsOfUser(" User-1", List.of(" Batch-1 "), "Inst-1 ");
    }

    @Test
    @DisplayName("an item of the answer is {package_session_id, status} with the status text as stored")
    void theAnswerIsSnakeCase() throws Exception {
        when(repository.findEnrolmentsOfUser(any(), any(), any()))
                .thenReturn(List.of(row("batch-1", "Active"), row("batch-1", null)));

        ResponseEntity<List<UserEnrolmentDto>> answer = controller.getEnrolmentsOfUser(
                new EnrolmentsOfUserRequest("user-1", "inst-1", List.of("batch-1")));
        JsonNode json = mapper.readTree(mapper.writeValueAsString(answer.getBody()));

        assertThat(json.isArray()).isTrue();
        assertThat(json).hasSize(2);
        assertThat(fieldNames(json.get(0))).containsExactly("package_session_id", "status");
        assertThat(json.get(0).get("package_session_id").asText()).isEqualTo("batch-1");
        assertThat(json.get(0).get("status").asText()).isEqualTo("Active");
        assertThat(fieldNames(json.get(1))).containsExactly("package_session_id", "status");
        assertThat(json.get(1).get("status").isNull()).isTrue();
    }

    @Test
    @DisplayName("the request is read from {user_id, institute_id, package_session_ids}")
    void theRequestIsSnakeCase() throws Exception {
        EnrolmentsOfUserRequest request = mapper.readValue(
                "{\"user_id\":\"user-1\",\"institute_id\":\"inst-1\",\"package_session_ids\":[\"batch-1\",\"batch-2\"]}",
                EnrolmentsOfUserRequest.class);

        assertThat(request.getUserId()).isEqualTo("user-1");
        assertThat(request.getInstituteId()).isEqualTo("inst-1");
        assertThat(request.getPackageSessionIds()).containsExactly("batch-1", "batch-2");
    }

    @Test
    @DisplayName("the route is POST enrolments-of-user under the controller's internal base path")
    void theRouteIsUnderTheInternalBasePath() throws Exception {
        RequestMapping base = InternalLearnerDetailController.class.getAnnotation(RequestMapping.class);
        PostMapping route = InternalLearnerDetailController.class
                .getDeclaredMethod("getEnrolmentsOfUser", EnrolmentsOfUserRequest.class)
                .getAnnotation(PostMapping.class);

        assertThat(base.value()).containsExactly("/admin-core-service/internal/learner/v1");
        assertThat(route.value()).containsExactly("/enrolments-of-user");
        assertThat(base.value()[0] + route.value()[0]).isEqualTo(ROUTE);
    }

    @Test
    @DisplayName("the shared filter for internal paths answers 401 on this route without the calling service's headers")
    void theRouteIsAnsweredOnlyWithTheServiceHeaders() throws Exception {
        ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
        when(clients.validateClient("assessment_service", "signature-of-the-service")).thenReturn(true);
        InternalAuthFilter filter = new InternalAuthFilter();
        ReflectionTestUtils.setField(filter, "clientAuthenticationService", clients);

        MockHttpServletResponse refused = new MockHttpServletResponse();
        FilterChain notReached = mock(FilterChain.class);
        filter.doFilter(new MockHttpServletRequest("POST", ROUTE), refused, notReached);

        assertThat(refused.getStatus()).isEqualTo(401);
        verify(notReached, never()).doFilter(any(), any());

        MockHttpServletRequest signed = new MockHttpServletRequest("POST", ROUTE);
        signed.addHeader("clientName", "assessment_service");
        signed.addHeader("Signature", "signature-of-the-service");
        MockHttpServletResponse passed = new MockHttpServletResponse();
        FilterChain reached = mock(FilterChain.class);
        try {
            filter.doFilter(signed, passed, reached);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }

        assertThat(passed.getStatus()).isEqualTo(200);
        verify(reached).doFilter(signed, passed);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        for (Iterator<String> it = node.fieldNames(); it.hasNext(); ) {
            names.add(it.next());
        }
        return names;
    }
}
