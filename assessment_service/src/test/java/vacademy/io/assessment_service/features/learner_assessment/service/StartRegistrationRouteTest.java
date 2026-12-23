package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.features.learner_assessment.service.StartCase.Earlier;
import vacademy.io.assessment_service.features.learner_assessment.service.StartCase.Expected;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.A;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.CALLER;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.TEST;

/** The route that opens a test, from the controller to the stored rows, in each mode of the rule. */
class StartRegistrationRouteTest {

    static Stream<StartCase> cases() {
        return StartCase.all().stream();
    }

    @ParameterizedTest
    @MethodSource("cases")
    void off(StartCase c) throws Exception {
        run(c, "off");
    }

    /** admin_core and auth-service answer nothing before the requests are answered: a request that waited for them would leave other lines. */
    @ParameterizedTest
    @MethodSource("cases")
    void log(StartCase c) throws Exception {
        run(c, "log");
    }

    @ParameterizedTest
    @MethodSource("cases")
    void enforce(StartCase c) throws Exception {
        run(c, "enforce");
    }

    private static void run(StartCase c, String mode) throws Exception {
        try (StartWorld world = new StartWorld(); MockedStatic<SuperAdminAuthUtil> admins = Mockito.mockStatic(SuperAdminAuthUtil.class)) {
            admins.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(CALLER)).thenReturn(c.superAdmin);
            world.listen(StartRegistrationRule.class, StartRegistrationChecker.class);
            c.applyTo(world);
            CountDownLatch answered = new CountDownLatch(mode.equals("log") ? 1 : 0);
            world.gate = answered;
            List<StartWorld.Answer> answers = c.send(world.route(mode));
            answered.countDown();

            Expected expected = c.expected(mode);
            assertThat(answers.get(0).text()).startsWith(expected.answer());
            assertThat(world.stored(TEST).stream().filter(row -> !row.contains("username=" + StartWorld.STORED_BEFORE)))
                    .containsExactlyElementsOf(expected.stored() == null ? List.of()
                            : List.of(expected.stored() + " username=" + c.bodyUsername + " attempts=1"));
            assertThat(world.lines()).containsExactlyElementsOf(c.lines(mode));
            assertThat(world.lookups).containsExactlyElementsOf(c.asked(mode));
            if (c.asked(mode).isEmpty()) {
                assertThat(world.staffQuestions).hasValue(0);
            }
            if (c.earlier == Earlier.NONE || c.earlier == Earlier.ANSWERED) {
                assertThat(answers.get(answers.size() - 1).statements()).containsExactlyElementsOf(statements(c, mode, expected));
            }
            if (c.earlier == Earlier.NONE && mode.equals("enforce")) {
                // The request holds no connection while another service is asked.
                assertThat(world.connectionsInUseDuringACall).hasValue(0);
            }
            if (c.earlier == Earlier.STORED_AFTER_THIS_ONE) {
                assertThat(answers.get(1).text()).isEqualTo(Expected.DUPLICATE);
            } else if (c.earlier == Earlier.STORED_BEFORE_THIS_ONE) {
                assertThat(answers.get(1).text()).startsWith("200");
            }
            // The secret is read for the calls to admin_core, by the request only in enforce mode.
            assertThat(world.askedOutsideARequest).containsOnly(mode.equals("log") && world.secretReads.get() > 0 ? new String[] {"select secret"} : new String[0]);
        }
    }

    /** What a request asks the exam database, in order. With the switch off and in log mode the rule adds nothing. */
    private static List<String> statements(StartCase c, String mode, Expected expected) {
        List<String> all = new ArrayList<>();
        if (mode.equals("enforce") && c.batchIds != null && !c.batchIds.isBlank()) {
            all.add("select batches without a registration, 2 s");
            if (!c.asked(mode).isEmpty() || c.name.startsWith("the service has no secret")) {
                all.add("select secret");
            }
        }
        all.addAll(List.of("begin", "select test"));
        boolean created = expected.stored() != null || expected.answer().equals(Expected.DUPLICATE);
        boolean outsideTheWindow = c.opens != null || c.closes != null;
        if (!expected.answer().endsWith("Assessment not found")) {
            all.add("select registration");
        }
        if (created || outsideTheWindow && !mode.equals("enforce")) {
            all.add("insert registration");
        }
        if (created || expected.answer().equals("200")) {
            all.addAll(List.of("insert attempt", "select questions", "commit"));
        }
        if (!expected.answer().equals("200")) {
            all.add("rollback");
        }
        return all;
    }

    // ---- as an HTTP request ----------------------------------------------------------------------

    private static MockMvc http(StartWorld world) {
        return MockMvcBuilders.standaloneSetup(world.controller()).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static MockHttpServletRequestBuilder start() {
        return post("/assessment-service/assessment/learner/assessment-start-preview")
                .requestAttr("user", StartWorld.user(CALLER, CALLER, "ADMIN"))
                .param("assessment_id", TEST).param("batch_ids", "b-1").param("instituteId", A)
                .contentType(MediaType.APPLICATION_JSON).content("{\"user_id\":\"u-1\",\"username\":\"u-1\"}");
    }

    @Test
    void theInstituteHeaderDecidesWhetherStaffAreStaffAndMayBeMissing() throws Exception {
        try (StartWorld world = new StartWorld()) {
            MockMvc http = http(world.assigned(TEST, "b-1", A).route("enforce"));
            http.perform(start()).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.ex").value("You are not enrolled in a batch this assessment is assigned to"));
            http.perform(start().header("clientId", "inst-b")).andExpect(status().isForbidden());
            assertThat(world.stored(TEST)).isEmpty();
            http.perform(start().header("clientId", A)).andExpect(status().isOk());
            assertThat(world.stored(TEST)).hasSize(1);
        }
    }

    @Test
    void oneCheckTooManyIsAnswered429() throws Exception {
        try (StartWorld world = new StartWorld()) {
            world.checksPerCaller = 0;
            http(world.assigned(TEST, "b-1", A).route("enforce")).perform(start()).andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.ex").value("The test could not be opened just now. Please try again in a moment."));
            assertThat(world.stored(TEST)).isEmpty();
            assertThat(world.lookups).isEmpty();
        }
    }

    @Test
    void aFailingExamDatabaseFailsTheStartAndRegistersNobody() throws Exception {
        for (String failing : List.of("select batches without a registration, 2 s", "select secret")) {
            try (StartWorld world = new StartWorld()) {
                world.listen(StartRegistrationRule.class).assigned(TEST, "b-1", A).before = statement -> {
                    if (statement.equals(failing)) {
                        throw new java.sql.SQLException("no answer in time");
                    }
                };
                http(world.route("enforce")).perform(start()).andExpect(status().isNetworkAuthenticationRequired());
                assertThat(world.stored(TEST)).as(failing).isEmpty();
                assertThat(world.lookups).isEmpty();
                assertThat(world.lines()).isEmpty();
            }
        }
    }
}
