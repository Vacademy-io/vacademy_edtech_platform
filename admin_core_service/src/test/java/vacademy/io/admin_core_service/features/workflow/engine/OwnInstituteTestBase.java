package vacademy.io.admin_core_service.features.workflow.engine;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.spel.WorkflowDateFunctions;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Workflow wf-1 of institute inst-1 runs on the thread of the test. A record whose id starts with
 * {@code other-} belongs to another institute; no other record does.
 */
abstract class OwnInstituteTestBase {

    static final String OWN = "inst-1";
    static final String OTHER = "inst-2";
    static final List<String> MODES = List.of("off", "log", "enforce");

    static final String OTHER_INSTITUTE = "This step was refused: its instituteId is another institute than the one "
            + "this workflow belongs to.";

    /** Reads settings as the service does: a key a step does not know is no error. */
    final ObjectMapper json = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    final SpelEvaluator spel = new SpelEvaluator(mock(WorkflowDateFunctions.class));
    final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    final WorkflowExecutionLogger runLog = mock(WorkflowExecutionLogger.class);

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void startTheRun() {
        logger = (Logger) LoggerFactory.getLogger(StepInstituteGuard.class);
        logger.setLevel(Level.INFO);
        logs.start();
        logger.addAppender(logs);
        when(records.ofOtherInstitutes(any(), anyCollection(), eq(OWN))).thenAnswer(call -> {
            Collection<String> ids = call.getArgument(1);
            return ids.stream().filter(id -> id.startsWith("other-")).collect(Collectors.toSet());
        });
        when(runLog.startNodeExecution(anyString(), anyString(), any(NodeType.class), anyMap())).thenReturn("log-1");
        WorkflowRun.set(new WorkflowRun("wf-1", OWN));
    }

    @AfterEach
    void endTheRun() {
        WorkflowRun.set(null);
        logger.detachAppender(logs);
        logger.setLevel(null);
    }

    StepInstituteGuard guard(String mode) {
        return new StepInstituteGuard(records, runLog, mode);
    }

    /** A run context as the engine hands it to a step, naming {@code instituteId}. */
    static Map<String, Object> context(String instituteId) {
        Map<String, Object> context = new HashMap<>();
        context.put("workflowId", "wf-1");
        context.put("instituteId", instituteId);
        context.put("executionId", "exec-1");
        context.put("currentNodeId", "node-1");
        return context;
    }

    List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** The next assertion sees only what comes after this. */
    void startAgain() {
        logs.list.clear();
        clearInvocations(records, runLog);
    }

    /** What the log says of a step in {@code mode}: nothing when off. */
    void assertLine(String mode, String step, String what, String param) {
        assertEquals("off".equals(mode) ? List.of() : List.of(line(mode, step, what, param)), lines(), mode);
    }

    static String line(String mode, String step, String what, String param) {
        return "WORKFLOW_OTHER_INSTITUTE step=" + step + " what=" + what + " param=" + param
                + " workflowId=wf-1 instituteId=inst-1 mode=" + mode;
    }

    static String otherRecord(String param) {
        return "This step was refused: its " + param + " names a record of another institute than the one "
                + "this workflow belongs to.";
    }

    /** The run log says that the step failed, and why. */
    void assertFailedInTheRunLog(String sentence) {
        verify(runLog).completeNodeExecution(eq("log-1"), eq(ExecutionLogStatus.FAILED), any(), eq(sentence));
    }
}
