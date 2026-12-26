package vacademy.io.admin_core_service.features.workflow.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.workflow.engine.StepInstituteGuard;
import vacademy.io.admin_core_service.features.workflow.entity.Workflow;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowTrigger;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowTemplateRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowTriggerRepository;
import vacademy.io.admin_core_service.features.workflow.service.AsyncWorkflowExecutor;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowBuilderService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowContextSchemaService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowEngineService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowScheduleQueryService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowValidationService;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A webhook brings its JSON into the run context. The keys the engine steers a run with come from the
 * engine: {@code workflow.own-institute.mode} says whether a webhook's own are written down or left out.
 */
class WorkflowWebhookKeysTest {

    private final WorkflowTriggerRepository triggers = mock(WorkflowTriggerRepository.class);
    private final AsyncWorkflowExecutor runs = mock(AsyncWorkflowExecutor.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Map<String, Object> started;

    @BeforeEach
    void aWebhookStartsAWorkflow() {
        Workflow workflow = new Workflow();
        workflow.setId("wf-1");
        WorkflowTrigger trigger = new WorkflowTrigger();
        trigger.setWorkflow(workflow);
        trigger.setWebhookSecret("open");
        when(triggers.findByWebhookUrlSlugAndStatus("form-1", "ACTIVE")).thenReturn(trigger);
        doAnswer(call -> {
            started = call.getArgument(2);
            return null;
        }).when(runs).executeAsync(anyString(), anyString(), anyMap());
        logs.start();
        ((Logger) LoggerFactory.getLogger(StepInstituteGuard.class)).addAppender(logs);
    }

    @AfterEach
    void release() {
        ((Logger) LoggerFactory.getLogger(StepInstituteGuard.class)).detachAppender(logs);
    }

    private ResponseEntity<Map<String, Object>> call(String mode, String secret, Map<String, Object> payload) {
        started = null;
        logs.list.clear();
        return new WorkflowController(mock(WorkflowService.class), mock(WorkflowScheduleQueryService.class),
                mock(WorkflowBuilderService.class), mock(WorkflowValidationService.class),
                mock(WorkflowEngineService.class), mock(WorkflowTemplateRepository.class), triggers, runs,
                mock(WorkflowContextSchemaService.class), new ObjectMapper(), mock(WorkflowAccessGuard.class),
                new StepInstituteGuard(mock(RecordInstituteResolver.class), mock(WorkflowExecutionLogger.class), mode))
                .handleWebhook("form-1", secret, payload);
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static Map<String, Object> withWhatTheRouteAdds(Map<String, Object> payload) {
        Map<String, Object> context = new HashMap<>(payload);
        context.put("webhookSlug", "form-1");
        context.put("triggeredBy", "webhook");
        return context;
    }

    @Test
    void theKeysOfTheEngineAreTakenInLogModeAndLeftOutWhenEnforced() {
        Map<String, Object> own = Map.of("name", "A name", "answers", Map.of("instituteId", "inst-2"), "_id", 7);
        Map<String, Object> payload = new LinkedHashMap<>(own);
        List<String> ofTheEngine = List.of("__executed_notification_nodes", "__iteratorExecutionDetails",
                "__resumed_at_node", "__resumed_from_delay", "__skip_delay_once", "__workflowName",
                "__workflow_paused", "currentNodeId", "dryRun", "executionId", "instituteId",
                "instituteIdForWhatsapp", "workflowId");
        ofTheEngine.forEach(key -> payload.put(key, "from outside"));

        for (String mode : List.of("off", "log", "enforce")) {
            ResponseEntity<Map<String, Object>> answer = call(mode, "open", payload);

            assertEquals(202, answer.getStatusCode().value(), mode);
            assertEquals("wf-1", answer.getBody().get("workflowId"), mode);
            assertEquals(withWhatTheRouteAdds("enforce".equals(mode) ? own : payload), started, mode);
            assertEquals("off".equals(mode) ? List.of() : ofTheEngine.stream()
                    .map(key -> "WORKFLOW_WEBHOOK_KEY key=" + key + " workflowId=wf-1 mode=" + mode).toList(), lines(), mode);
        }
    }

    /** A name the engine does not have is a text of the caller: the line does not repeat it. */
    @Test
    void anyOtherKeyWithTwoUnderscoresIsOneOfThemAndNotWrittenOut() {
        Map<String, Object> payload = Map.of("__someone@example.com", 1, "__another", 2, "__dryRun", true, "a__b", 3);
        for (String mode : List.of("off", "log", "enforce")) {
            call(mode, "open", payload);
            assertEquals(withWhatTheRouteAdds("enforce".equals(mode) ? Map.of("a__b", 3) : payload), started, mode);
            assertEquals("off".equals(mode) ? List.of()
                    : List.of("WORKFLOW_WEBHOOK_KEY key=__other workflowId=wf-1 mode=" + mode), lines(), mode);
        }
    }

    @Test
    void aWebhookThatBringsNoneOfThemRunsInEveryModeWithoutALine() {
        Map<String, Object> payload = Map.of("email", "someone@example.com", "institute_id", "inst-2", "workflow", "x");
        for (String mode : List.of("off", "log", "enforce")) {
            call(mode, "open", payload);
            assertEquals(withWhatTheRouteAdds(payload), started, mode);
            call(mode, "open", null);
            assertEquals(withWhatTheRouteAdds(Map.of()), started, mode);
            assertTrue(lines().isEmpty(), mode);
        }
    }

    @Test
    void aWebhookWithoutItsSecretStartsNothingInAnyMode() {
        for (String mode : List.of("off", "log", "enforce")) {
            assertEquals(403, call(mode, "wrong", Map.of("dryRun", true)).getStatusCode().value(), mode);
            assertEquals(List.of(), lines(), mode);
        }
        verify(runs, never()).executeAsync(anyString(), anyString(), any());
        call("log", "open", Map.of("dryRun", true));
        verify(runs).executeAsync(eq("wf-1"), anyString(), any());
    }
}
