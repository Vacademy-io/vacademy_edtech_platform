package vacademy.io.admin_core_service.features.workflow.engine;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.workflow.engine.action.IteratorProcessorStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.ExternalHttpRequestStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpHelperUtils;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.engine.http.InternalHttpRequestStrategy;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowExecution;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowExecutionLog;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowExecutionLogRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowExecutionRepository;
import vacademy.io.admin_core_service.features.workflow.service.IdempotencyService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.spel.WorkflowDateFunctions;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

/**
 * A web request that is answered with 400 or 500: the text of that error quotes the answer. The automation
 * log and the log lines show the text with the mask in place of a password, and the run itself goes on with
 * the text as it is. The strategies, the step and its log are the real ones; the answer comes from a stand-in.
 */
class WebRequestErrorTextTest {

    private static final String PASSWORD = "Sunny#4821";
    private static final String ANSWER = "{\"id\":7,\"username\":\"asha21\",\"password\":\"" + PASSWORD + "\",\"reason\":\"taken\"}";
    private static final String PLAIN = "{\"id\":7,\"username\":\"asha21\",\"reason\":\"taken\"}";

    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();
    private final SpelEvaluator spel = new SpelEvaluator(mock(WorkflowDateFunctions.class));
    private final HttpHelperUtils helper = new HttpHelperUtils(spel, mapper);
    private final WorkflowExecutionLogRepository rows = mock(WorkflowExecutionLogRepository.class);
    private final WorkflowExecutionLogger executionLog = new WorkflowExecutionLogger(rows, null, mapper);
    private final List<String> saved = new ArrayList<>();
    private WorkflowExecutionLog row;

    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger("vacademy.io");
    private final Level level = logger.getLevel();

    @BeforeEach
    void setUp() {
        when(rows.save(any())).thenAnswer(save -> {
            row = save.getArgument(0);
            row.setId("log-1");
            saved.add(row.getDetailsJson());
            return row;
        });
        when(rows.findById("log-1")).thenAnswer(find -> Optional.of(row));
        lines.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(lines);
        WorkflowRun.set(new WorkflowRun("wf-1", "inst-1"));
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(lines);
        logger.setLevel(level);
        WorkflowRun.set(null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXTERNAL", "INTERNAL"})
    void a400ThatQuotesAPassword(String type) throws Exception {
        Map<String, Object> changes = step(type, HttpStatus.BAD_REQUEST, ANSWER).handle(context(), config(type), Map.of(), 0);

        // The run has the text of the error as it is.
        Map<?, ?> answer = (Map<?, ?>) changes.get("answer");
        assertEquals("400 Bad Request: \"" + ANSWER + "\"", answer.get("message"));
        assertEquals("HttpClientError", answer.get("error"));
        assertEquals(400, answer.get("statusCode"));
        assertEquals(mapper.readValue(ANSWER, Map.class), answer.get("responseBody"));
        assertEquals("HttpClientError", changes.get("error"));

        assertEquals(ExecutionLogStatus.FAILED, row.getStatus());
        assertEquals("HttpClientError", row.getErrorMessage());
        JsonNode logged = mapper.readTree(saved.get(1)).at("/outputContext/answer");
        assertEquals("400 Bad Request: \"" + masked(ANSWER) + "\"", logged.get("message").asText());
        assertEquals(mapper.readTree(masked(ANSWER)), logged.get("responseBody"));
        assertNoPassword("400 Bad Request: \"" + masked(ANSWER) + "\"");

        // The entry of the step after it starts with what this one found.
        executionLog.startNodeExecution("run-1", "step-2", "QUERY", changes);
        assertTrue(saved.get(2).contains("400 Bad Request"));
        assertFalse(saved.get(2).contains(PASSWORD), saved.get(2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXTERNAL", "INTERNAL"})
    void a500ThatQuotesAPassword(String type) throws Exception {
        Map<String, Object> changes = step(type, HttpStatus.INTERNAL_SERVER_ERROR, ANSWER)
                .handle(context(), config(type), Map.of(), 0);

        String failed = (type.equals("EXTERNAL") ? "External" : "Internal")
                + "HttpRequestStrategy failed: 500 Internal Server Error: \"" + ANSWER + "\"";
        assertEquals(Map.of("error", failed), changes.get("answer"));
        assertEquals(failed, changes.get("error"));

        assertEquals(ExecutionLogStatus.FAILED, row.getStatus());
        assertEquals(masked(failed), row.getErrorMessage());
        JsonNode logged = mapper.readTree(saved.get(1)).get("outputContext");
        assertEquals(masked(failed), logged.at("/answer/error").asText());
        assertEquals(masked(failed), logged.get("error").asText());
        assertNoPassword("500 Internal Server Error: \"" + masked(ANSWER) + "\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXTERNAL", "INTERNAL"})
    void anErrorWithoutAPasswordIsLoggedAsItIs(String type) throws Exception {
        Map<String, Object> changes = step(type, HttpStatus.INTERNAL_SERVER_ERROR, PLAIN)
                .handle(context(), config(type), Map.of(), 0);

        String failed = String.valueOf(changes.get("error"));
        assertTrue(failed.endsWith("HttpRequestStrategy failed: 500 Internal Server Error: \"" + PLAIN + "\""), failed);
        assertEquals(failed, row.getErrorMessage());
        assertEquals(mapper.valueToTree(executionLog.sanitizeContext(changes)), mapper.readTree(saved.get(1)).get("outputContext"));
        assertTrue(lines.list.stream().anyMatch(line -> line.getThrowableProxy() != null && line.getThrowableProxy()
                .getClassName().equals("org.springframework.web.client.HttpServerErrorException$InternalServerError")));

        saved.clear();
        changes = step(type, HttpStatus.BAD_REQUEST, PLAIN).handle(context(), config(type), Map.of(), 0);

        assertEquals("400 Bad Request: \"" + PLAIN + "\"", ((Map<?, ?>) changes.get("answer")).get("message"));
        assertEquals(mapper.valueToTree(executionLog.sanitizeContext(changes)), mapper.readTree(saved.get(1)).get("outputContext"));
        assertTrue(lines.list.stream().anyMatch(line -> line.getThrowableProxy() != null && line.getThrowableProxy()
                .getClassName().equals("org.springframework.web.client.HttpClientErrorException$BadRequest")));
    }

    @Test
    void aRequestForEachItemOfAList() throws Exception {
        Map<String, Object> request = mapper.readValue(config("EXTERNAL"), Map.class);
        Map<String, Object> changes = new IteratorProcessorStrategy(mapper, spel, mock(QueryNodeHandler.QueryService.class),
                step("EXTERNAL", HttpStatus.INTERNAL_SERVER_ERROR, ANSWER), instituteRule())
                .execute(new HashMap<>(Map.of("students", List.of(Map.of("userId", "u-2")))),
                        Map.of("on", "#ctx['students']", "forEach", Map.of("operation", "HTTP_REQUEST", "params", request)),
                        Map.of());

        assertTrue(String.valueOf(changes.get("iterator_error")).contains(PASSWORD));
        assertTrue(lines.list.stream().anyMatch(line -> line.getFormattedMessage().equals("Error executing Iterator processor")));
        assertNoLineWithThePassword();
    }

    @Test
    void theErrorOfARun() {
        WorkflowExecutionRepository runs = mock(WorkflowExecutionRepository.class);
        WorkflowExecution run = new WorkflowExecution();
        when(runs.findByIdempotencyKey("key-1")).thenReturn(Optional.of(run));
        IdempotencyService service = new IdempotencyService(runs, null, null, null);

        service.markAsFailed("key-1", "500 Internal Server Error: \"" + ANSWER + "\"");
        assertEquals("500 Internal Server Error: \"" + masked(ANSWER) + "\"", run.getErrorMessage());

        service.markAsFailed("key-1", "500 Internal Server Error: \"" + PLAIN + "\"");
        assertEquals("500 Internal Server Error: \"" + PLAIN + "\"", run.getErrorMessage());
    }

    private HttpRequestNodeHandler step(String type, HttpStatus status, String answer) {
        HttpRequestStrategy strategy;
        RestTemplate web;
        if (type.equals("EXTERNAL")) {
            strategy = new ExternalHttpRequestStrategy(helper);
            web = (RestTemplate) ReflectionTestUtils.getField(strategy, "restTemplate");
        } else {
            InternalClientUtils client = new InternalClientUtils();
            HmacUtils signatures = mock(HmacUtils.class);
            when(signatures.retrieveSecretKeyFromDatabase(anyString())).thenReturn("signature");
            ReflectionTestUtils.setField(client, "hmacUtils", signatures);
            web = (RestTemplate) ReflectionTestUtils.getField(client, "restTemplate");
            strategy = new InternalHttpRequestStrategy(helper, client);
            ReflectionTestUtils.setField(strategy, "ownClientName", "admin_core_service");
            ReflectionTestUtils.setField(strategy, "authServerBaseUrl", "http://auth-service:8071");
            ReflectionTestUtils.setField(strategy, "extraAllowedOrigins", "");
        }
        MockRestServiceServer.bindTo(web).build().expect(anything())
                .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(answer));
        HttpRequestStrategyRegistry strategies = mock(HttpRequestStrategyRegistry.class);
        when(strategies.getStrategy(type)).thenReturn(strategy);
        return new HttpRequestNodeHandler(mapper, helper, strategies, executionLog);
    }

    private static Map<String, Object> context() {
        return new HashMap<>(Map.of("executionId", "run-1", "currentNodeId", "step-1"));
    }

    private static String config(String type) {
        String address = type.equals("EXTERNAL") ? "'https://93.184.216.34/users'"
                : "http://auth-service:8071/auth-service/internal/user/get-users-of-roles-of-institute?instituteId=inst-1";
        return "{\"resultKey\": \"'answer'\", \"config\": {\"requestType\": \"" + type + "\", \"method\": \"POST\", \"url\": \""
                + address + "\", \"body\": {\"name\": \"Asha Verma\", \"password\": \"" + PASSWORD + "\"},"
                + "\"authentication\": {\"clientName\": \"admin_core_service\"}}}";
    }

    private static String masked(String text) {
        return text.replace(PASSWORD, "[REDACTED]");
    }

    /** One line quotes the answer with the mask, and nothing that was stored or printed has the password. */
    private void assertNoPassword(String quoted) {
        assertTrue(printed().anyMatch(line -> line.contains(quoted)));
        assertNoLineWithThePassword();
        for (String entry : saved) assertFalse(entry.contains(PASSWORD), entry);
    }

    private void assertNoLineWithThePassword() {
        assertEquals(List.of(), printed().filter(line -> line.contains(PASSWORD)).toList());
    }

    private Stream<String> printed() {
        return lines.list.stream().map(line -> line.getFormattedMessage() + "\n"
                + (line.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(line.getThrowableProxy())));
    }

    /** The rule for the institute a step acts for, at its default; these tests name no workflow run. */
    private static StepInstituteGuard instituteRule() {
        return new StepInstituteGuard(mock(RecordInstituteResolver.class), mock(WorkflowExecutionLogger.class), "log");
    }
}
