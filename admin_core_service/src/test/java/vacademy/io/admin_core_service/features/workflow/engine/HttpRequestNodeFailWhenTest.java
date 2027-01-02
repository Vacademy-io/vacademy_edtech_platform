package vacademy.io.admin_core_service.features.workflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpHelperUtils;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.spel.WorkflowDateFunctions;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An HTTP node's failWhen is checked against the response: Moodle answers every web-service
 * call with HTTP 200 and puts {exception, errorcode, message, debuginfo} in the body, and such a
 * call must fail the node instead of logging SUCCESS. A node without failWhen, or with one that
 * cannot be evaluated, behaves as before.
 */
class HttpRequestNodeFailWhenTest {

    private static final String FAIL_WHEN = "#ctx['moodleCreateResponse'] != null and #ctx['moodleCreateResponse']['body'] != null"
            + " and #ctx['moodleCreateResponse']['body'].toString().contains('exception')";

    private final ObjectMapper json = new ObjectMapper();
    private final SpelEvaluator spel = new SpelEvaluator(mock(WorkflowDateFunctions.class));
    private final HttpRequestStrategyRegistry registry = mock(HttpRequestStrategyRegistry.class);
    private final HttpRequestStrategy strategy = mock(HttpRequestStrategy.class);
    private final WorkflowExecutionLogger executionLogger = mock(WorkflowExecutionLogger.class);
    private HttpRequestNodeHandler handler;

    @BeforeEach
    void setUp() {
        handler = new HttpRequestNodeHandler(json, new HttpHelperUtils(spel, json), registry, executionLogger);
        when(registry.getStrategy("EXTERNAL")).thenReturn(strategy);
        when(executionLogger.startNodeExecution(eq("exec-1"), eq("nt_create"), eq(NodeType.HTTP_REQUEST), anyMap()))
                .thenReturn("log-1");
    }

    private static Map<String, Object> context() {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("executionId", "exec-1");
        ctx.put("currentNodeId", "nt_create");
        return ctx;
    }

    private static String config(String failWhen) {
        String fw = failWhen == null ? "" : ", \"failWhen\": \"" + failWhen.replace("\"", "\\\"") + "\"";
        return "{\"config\": {\"requestType\": \"EXTERNAL\", \"method\": \"POST\", \"url\": \"'https://lms.example.com/x'\""
                + fw + "}, \"resultKey\": \"'moodleCreateResponse'\"}";
    }

    private void respondWith(Object body) {
        Map<String, Object> response = new HashMap<>();
        response.put("statusCode", 200);
        response.put("body", body);
        when(strategy.execute(anyMap(), any())).thenReturn(response);
    }

    private static Map<String, Object> moodleError() {
        return Map.of("exception", "invalid_parameter_exception", "errorcode", "invalidparameter",
                "message", "Invalid parameter value detected",
                "debuginfo", "Invalid password: you must provide a password, or set createpassword.");
    }

    @Test
    void aMoodleExceptionInA200FailsTheNodeWithMoodlesOwnReason() {
        respondWith(moodleError());

        Map<String, Object> changes = handler.handle(context(), config(FAIL_WHEN), Map.of(), 0);

        assertTrue(changes.containsKey("moodleCreateResponse"), "the response is still handed to later nodes");
        assertTrue(String.valueOf(changes.get("error")).contains("you must provide a password"));
        verify(executionLogger).completeNodeExecution(eq("log-1"), eq(ExecutionLogStatus.FAILED), any(),
                contains("Invalid password: you must provide a password"));
    }

    @Test
    void aSuccessfulMoodleAnswerStaysASuccess() {
        respondWith(List.of(Map.of("id", 9344, "username", "sandsbbg")));

        Map<String, Object> changes = handler.handle(context(), config(FAIL_WHEN), Map.of(), 0);

        assertFalse(changes.containsKey("error"));
        verify(executionLogger).completeNodeExecution(eq("log-1"), eq(ExecutionLogStatus.SUCCESS), any(), isNull());
    }

    @Test
    void withoutFailWhenAnErrorBodyIsAsBefore() {
        respondWith(moodleError());

        Map<String, Object> changes = handler.handle(context(), config(null), Map.of(), 0);

        assertFalse(changes.containsKey("error"));
        verify(executionLogger).completeNodeExecution(eq("log-1"), eq(ExecutionLogStatus.SUCCESS), any(), isNull());
    }

    @Test
    void aFailWhenThatCannotBeEvaluatedDoesNotFailTheNode() {
        respondWith(moodleError());

        Map<String, Object> changes = handler.handle(context(), config("#ctx['moodleCreateResponse'] ++ )("), Map.of(), 0);

        assertFalse(changes.containsKey("error"));
        verify(executionLogger).completeNodeExecution(eq("log-1"), eq(ExecutionLogStatus.SUCCESS), any(), isNull());
    }

    @Test
    void describeBodyPrefersTheApisOwnErrorText() {
        assertEquals("Invalid password: you must provide a password, or set createpassword.",
                HttpRequestNodeHandler.describeBody(moodleError()));
        assertEquals("[]", HttpRequestNodeHandler.describeBody(List.of()));
    }
}
