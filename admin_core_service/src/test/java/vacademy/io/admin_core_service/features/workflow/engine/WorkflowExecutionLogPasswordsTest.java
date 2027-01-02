package vacademy.io.admin_core_service.features.workflow.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.notification.dto.NotificationDTO;
import vacademy.io.admin_core_service.features.notification.dto.WhatsappRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.workflow.dto.WorkflowExecutionLogDTO;
import vacademy.io.admin_core_service.features.workflow.dto.execution_log.IteratorExecutionDetails;
import vacademy.io.admin_core_service.features.workflow.engine.action.DataProcessorStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.engine.action.IteratorProcessorStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpHelperUtils;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowExecutionLog;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowExecutionLogRepository;
import vacademy.io.admin_core_service.features.workflow.service.NotificationRateLimitService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.spel.WorkflowDateFunctions;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Steps of an automation run with its real log, for people whose password stands in the run's data. No entry
 * shows a password, whether the step succeeds, fails or leaves somebody out. The rest of an entry, and the
 * data the run itself goes on with, are as they are without the mask.
 */
class WorkflowExecutionLogPasswordsTest {

    private static final String PASSWORD = "Sunny#4821";
    private static final String MASK = "[REDACTED]";

    /** The mapper the service runs with: Spring Boot's own. */
    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final SpelEvaluator spel = new SpelEvaluator(mock(WorkflowDateFunctions.class));
    private final WorkflowExecutionLogRepository rows = mock(WorkflowExecutionLogRepository.class);
    private final WorkflowExecutionLogger executionLog = new WorkflowExecutionLogger(rows, null, mapper);
    private final NotificationService notifications = mock(NotificationService.class);
    private final NotificationRateLimitService limits = mock(NotificationRateLimitService.class);
    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final QueryNodeHandler.QueryService queries = mock(QueryNodeHandler.QueryService.class);

    /** What each save stored: first what a step starts with, then what it ends with. */
    private final List<String> saved = new ArrayList<>();
    private WorkflowExecutionLog row;

    @BeforeEach
    void keepTheRow() {
        when(rows.save(any())).thenAnswer(save -> {
            row = save.getArgument(0);
            row.setId("log-1");
            saved.add(row.getDetailsJson());
            return row;
        });
        when(rows.findById("log-1")).thenAnswer(find -> Optional.of(row));
        when(limits.checkAndIncrement(anyString(), anyString(), anyInt())).thenReturn(true);
    }

    @Test
    void aStepThatSucceeds() throws Exception {
        Map<String, Object> context = context();
        when(queries.execute(eq("newLogins"), anyMap())).thenReturn(fields(
                "logins", List.of(fields("user_name", "ravi", "user_password", PASSWORD))));

        Map<String, Object> changes = new QueryNodeHandler(mapper, spel, queries, executionLog, instituteRule())
                .handle(context, "{\"prebuiltKey\": \"newLogins\"}", Map.of(), 0);

        assertNoPassword(ExecutionLogStatus.SUCCESS);
        assertEquals(masked(Map.of("inputContext", executionLog.sanitizeContext(context))), saved.get(0));
        assertEquals("Asha Verma", entry(0).at("/inputContext/user/full_name").asText());
        assertEquals(MASK, entry(0).at("/inputContext/user/password").asText());
        assertEquals(MASK, entry(0).at("/inputContext/teachers/0/password").asText());
        assertEquals(entry(0).get("inputContext"), entry(1).get("inputContext"));
        assertEquals("{\"logins\":[{\"user_name\":\"ravi\",\"user_password\":\"[REDACTED]\"}]}",
                entry(1).get("outputContext").toString());

        // The run goes on with the password.
        assertTrue(changes.toString().contains("user_password=" + PASSWORD));
        assertEquals(context().get("students"), context.get("students"));
        assertEquals(context().get("user"), context.get("user"));
    }

    @Test
    void aWhatsAppStepThatLeavesOneOutAndFailsForTheOther() throws Exception {
        doThrow(new IllegalStateException("provider not reachable")).when(notifications)
                .sendWhatsappViaUnified(anyList(), eq("inst-1"), any());

        new SendWhatsAppNodeHandler(mapper, spel, notifications, templates, executionLog, limits,
                mock(InstituteRepository.class), instituteRule())
                .handle(context(), "{\"on\": \"#ctx['students']\", \"forEach\": {\"eval\": \"#ctx['item']\"},"
                        + "\"templateName\": \"login_details\","
                        + "\"templateVars\": {\"1\": \"full_name\", \"2\": \"username\", \"3\": \"password\"}}", Map.of(), 0);

        assertNoPassword(ExecutionLogStatus.PARTIAL_SUCCESS);
        JsonNode leftOut = entry(1).get("failedMessages").get(0);
        assertEquals("SKIPPED", leftOut.get("failureReason").asText());
        assertEquals("{\"1\":\"Mira Das\",\"2\":\"mira\",\"3\":\"[REDACTED]\"}", leftOut.get("templateVars").toString());
        assertEquals("{\"userId\":\"u-3\",\"full_name\":\"Mira Das\",\"username\":\"mira\",\"password\":\"[REDACTED]\"}",
                leftOut.get("itemData").toString());
        JsonNode failed = entry(1).get("failedMessages").get(1);
        assertEquals("FAILED", failed.get("failureReason").asText());
        assertEquals("Ravi Rao", failed.at("/itemData/full_name").asText());
        assertEquals(MASK, failed.at("/itemData/password").asText());

        // The message itself carries it.
        ArgumentCaptor<List<WhatsappRequest>> sent = ArgumentCaptor.captor();
        verify(notifications).sendWhatsappViaUnified(sent.capture(), eq("inst-1"), any());
        assertEquals(PASSWORD, sent.getValue().get(0).getUserDetails().get(0).get("919000000001").get("3"));
    }

    @Test
    void aWhatsAppStepWhoseValuesStandInAList() throws Exception {
        doThrow(new IllegalStateException("provider not reachable")).when(notifications)
                .sendWhatsappViaUnified(anyList(), eq("inst-1"), any());
        Map<String, Object> context = context();
        context.put("students", List.of(fields("userId", "u-2", "full_name", "Ravi Rao", "password", PASSWORD,
                "mobile_number", "919000000001", "params", List.of("Ravi Rao", PASSWORD))));

        new SendWhatsAppNodeHandler(mapper, spel, notifications, templates, executionLog, limits,
                mock(InstituteRepository.class), instituteRule())
                .handle(context, "{\"on\": \"#ctx['students']\", \"forEach\": {\"eval\": \"#ctx['item']\"},"
                        + "\"templateName\": \"login_details\"}", Map.of(), 0);

        assertNoPassword(ExecutionLogStatus.FAILED);
        assertEquals("[\"Ravi Rao\",\"[REDACTED]\"]", entry(0).at("/inputContext/students/0/params").toString());
        JsonNode failed = entry(1).get("failedMessages").get(0);
        assertEquals("FAILED", failed.get("failureReason").asText());
        assertEquals("[\"Ravi Rao\",\"[REDACTED]\"]", failed.at("/itemData/params").toString());
        assertEquals("Ravi Rao", failed.at("/itemData/full_name").asText());
        assertEquals(MASK, failed.at("/itemData/password").asText());

        // The message itself carries it.
        ArgumentCaptor<List<WhatsappRequest>> sent = ArgumentCaptor.captor();
        verify(notifications).sendWhatsappViaUnified(sent.capture(), eq("inst-1"), any());
        assertEquals(PASSWORD, sent.getValue().get(0).getUserDetails().get(0).get("919000000001").get("2"));
    }

    @Test
    void anEmailStepThatLeavesOneOutAndFailsForTheOther() throws Exception {
        Template template = new Template();
        template.setSubject("Your login");
        template.setContent("<p>{{full_name}}, password: {{password}}</p>");
        when(templates.findByInstituteIdAndNameAndType("inst-1", "login_details", "EMAIL")).thenReturn(Optional.of(template));
        doThrow(new IllegalStateException("mail server not reachable")).when(notifications)
                .sendEmailToUsersMultipleViaUnified(anyList(), eq("inst-1"));

        new SendEmailNodeHandler(mapper, spel, notifications, templates, executionLog, limits, instituteRule())
                .handle(context(), "{\"on\": \"#ctx['students']\", \"forEach\": {\"eval\": \"#ctx['item']\"},"
                        + "\"templateName\": \"login_details\"}", Map.of(), 0);

        assertNoPassword(ExecutionLogStatus.FAILED);
        JsonNode leftOut = entry(1).get("failedEmails").get(0);
        assertEquals("SKIPPED", leftOut.get("failureReason").asText());
        assertEquals("Mira Das", leftOut.at("/itemData/full_name").asText());
        assertEquals(MASK, leftOut.at("/itemData/password").asText());
        JsonNode failed = entry(1).get("failedEmails").get(1);
        assertEquals("FAILED", failed.get("failureReason").asText());
        assertEquals("ravi@example.com", failed.get("recipientEmail").asText());
        assertEquals(MASK, failed.at("/itemData/password").asText());

        ArgumentCaptor<List<NotificationDTO>> sent = ArgumentCaptor.captor();
        verify(notifications).sendEmailToUsersMultipleViaUnified(sent.capture(), eq("inst-1"));
        assertEquals(PASSWORD, sent.getValue().get(0).getUsers().get(0).getPlaceholders().get("password"));
    }

    @Test
    void aLoopThatFails() throws Exception {
        when(queries.execute(anyString(), anyMap())).thenThrow(new IllegalStateException("no such batch"));
        DataProcessorStrategyRegistry strategies = mock(DataProcessorStrategyRegistry.class);
        when(strategies.getStrategy("ITERATOR")).thenReturn(new IteratorProcessorStrategy(mapper, spel, queries, null, instituteRule()));

        new ActionNodeHandler(mapper, strategies, executionLog).handle(context(), "{\"dataProcessor\": \"ITERATOR\", \"config\":"
                + "{\"on\": \"#ctx['students']\", \"forEach\": {\"operation\": \"QUERY\", \"prebuiltKey\": \"addToBatch\"}}}",
                Map.of(), 0);

        assertNoPassword(ExecutionLogStatus.FAILED);
        JsonNode failed = entry(1).get("failedItems").get(0);
        assertEquals("Ravi Rao", failed.at("/itemData/full_name").asText());
        assertEquals(MASK, failed.at("/itemData/password").asText());
        assertEquals("Asha Verma", failed.at("/contextAtFailure/user/full_name").asText());
        assertEquals(MASK, failed.at("/contextAtFailure/user/password").asText());
        assertEquals(MASK, failed.at("/contextAtFailure/students/1/password").asText());
        assertEquals(MASK, failed.at("/contextAtFailure/teachers/0/password").asText());
        assertEquals("Error in operation QUERY: no such batch", failed.get("errorMessage").asText());
    }

    @Test
    void aWebRequestWhoseAnswerHoldsAPassword() throws Exception {
        Map<String, Object> changes = webRequest("");

        assertNoPassword(ExecutionLogStatus.SUCCESS);
        assertEquals("{id=7, username=asha21, password=[REDACTED]}", entry(1).get("responseBody").asText());
        assertEquals("{\"id\":7,\"username\":\"asha21\",\"password\":\"[REDACTED]\"}",
                entry(1).at("/outputContext/answer/body").toString());
        assertTrue(changes.toString().contains("password=" + PASSWORD), "the next step gets the answer as it came");
    }

    @Test
    void aWebRequestThatFailsOnWhatWasAnswered() throws Exception {
        Map<String, Object> changes = webRequest(", \"failWhen\": \"#ctx['answer']['body']['id'] == 7\"");

        assertNoPassword(ExecutionLogStatus.FAILED);
        assertEquals("Response matched failWhen: {id=7, username=asha21, password=[REDACTED]}", row.getErrorMessage());
        assertEquals(row.getErrorMessage(), changes.get("error"));
    }

    @Test
    void aWebRequestThatIsLeftOut() throws Exception {
        webRequest(", \"condition\": \"#ctx['user']['password'] == null\"");

        assertNoPassword(ExecutionLogStatus.SKIPPED);
        assertEquals("Asha Verma", entry(1).at("/inputContext/user/full_name").asText());
        assertEquals("skipped", entry(1).at("/outputContext/answer/status").asText());
    }

    @Test
    void progressOfARunningStep() throws Exception {
        String logId = executionLog.startNodeExecution("run-1", "step-1", "QUERY", context());

        executionLog.updateNodeExecutionProgress(logId, fields("done", 3, "last", fields("name", "Ravi", "password", PASSWORD)));

        assertNoPassword(ExecutionLogStatus.RUNNING);
        assertEquals("{\"done\":3,\"last\":{\"name\":\"Ravi\",\"password\":\"[REDACTED]\"}}", entry(1).get("progress").toString());
        assertEquals(entry(0).get("inputContext"), entry(1).get("inputContext"));
    }

    @Test
    void aPasswordThatIsBytes() throws Exception {
        Map<String, Object> context = context();
        context.put("device", fields("id", "d-1", "password", new byte[] {83, 117, 110}));

        String logId = executionLog.startNodeExecution("run-1", "step-1", "QUERY", context);
        executionLog.completeNodeExecution(logId, Map.of(), fields("found", context.get("device"), "user", context.get("user")));

        assertEquals("log-1", logId);
        assertNoPassword(ExecutionLogStatus.SUCCESS);
        // The entry is what the mapper writes, with the mask in place of each password.
        assertEquals(masked(Map.of("inputContext", executionLog.sanitizeContext(context))).replace("\"U3Vu\"", "\"[REDACTED]\""),
                saved.get(0));
        assertEquals("{\"id\":\"d-1\",\"password\":\"[REDACTED]\"}", entry(0).at("/inputContext/device").toString());
        assertEquals("{\"found\":{\"id\":\"d-1\",\"password\":\"[REDACTED]\"},"
                + "\"user\":{\"id\":\"u-1\",\"full_name\":\"Asha Verma\",\"password\":\"[REDACTED]\"}}", saved.get(1));
    }

    @Test
    void theLimitsOfAnEntryStay() throws Exception {
        Map<String, Object> many = new LinkedHashMap<>();
        IntStream.range(0, 130).forEach(i -> many.put("k" + i, fields("password", PASSWORD)));
        Map<String, Object> context = fields("note", "x".repeat(6000), "token", "t-1", "count", 7, "many", many,
                "students", IntStream.range(0, 150).mapToObj(i -> fields("n", i, "password", PASSWORD)).toList());

        executionLog.startNodeExecution("run-1", "step-1", "QUERY", context);

        assertEquals(masked(Map.of("inputContext", executionLog.sanitizeContext(context))), saved.get(0));
        JsonNode input = entry(0).get("inputContext");
        assertTrue(input.get("note").asText().endsWith("... [truncated 1000 chars]"));
        assertEquals(MASK, input.get("token").asText());
        assertEquals(101, input.get("students").size());
        assertEquals("[... 50 more items]", input.get("students").get(100).asText());
        assertEquals("{\"n\":99,\"password\":\"[REDACTED]\"}", input.get("students").get(99).toString());
        assertEquals("30 more entries", input.get("many").get("_truncated").asText());

        // 50,000 characters in all.
        IntStream.range(0, 20).forEach(i -> context.put("page" + i, "y".repeat(4900)));
        executionLog.startNodeExecution("run-1", "step-1", "QUERY", context);

        assertEquals(masked(Map.of("inputContext", executionLog.sanitizeContext(context))), saved.get(1));
        assertTrue(entry(1).at("/inputContext/_truncated").asBoolean());
        assertTrue(saved.get(1).length() < 60_000);
    }

    @Test
    void anEntryStoredWithAPasswordIsShownWithTheMask() throws Exception {
        String details = mapper.writeValueAsString(Map.of("inputContext", fields("user", fields("name", "Asha", "password", PASSWORD))));
        WorkflowExecutionLog stored = WorkflowExecutionLog.builder().id("log-0").detailsJson(details)
                .status(ExecutionLogStatus.SUCCESS).build();
        when(rows.findByWorkflowExecutionIdOrderByCreatedAtAsc("run-1")).thenReturn(List.of(stored));
        when(rows.findByWorkflowExecutionIdAndNodeTemplateId("run-1", "step-1")).thenReturn(List.of(stored));
        when(rows.findByNodeTemplateId("step-1")).thenReturn(List.of(stored));
        when(rows.findByTimeRange(any(), any(), any())).thenReturn(new PageImpl<>(List.of(stored)));

        List<WorkflowExecutionLogDTO> shown = Stream.of(executionLog.getLogsByExecutionId("run-1"),
                executionLog.getLogsByExecutionIdAndNodeId("run-1", "step-1"), executionLog.getLogsByNodeTemplateId("step-1"),
                executionLog.getLogsByTimeRange(Instant.EPOCH, Instant.now(), PageRequest.of(0, 10)).getContent())
                .flatMap(List::stream).toList();

        assertEquals(4, shown.size());
        for (WorkflowExecutionLogDTO entry : shown) {
            assertEquals("{\"inputContext\":{\"user\":{\"name\":\"Asha\",\"password\":\"[REDACTED]\"}}}", entry.getDetails().toString());
        }
        assertEquals(details, stored.getDetailsJson());
        verify(rows, never()).save(any());
    }

    @Test
    void dataThatHoldsItselfDoesNotStopTheRun() throws Exception {
        Map<String, Object> item = fields("name", "Asha");
        item.put("all", fields("item", item));
        Map<String, Object> context = context();
        context.put("loop", item);

        String logId = executionLog.startNodeExecution("run-1", "step-1", "QUERY", context);

        assertEquals("[Circular: LinkedHashMap]", entry(0).at("/inputContext/loop").asText());
        assertEquals("inst-1", entry(0).at("/inputContext/instituteId").asText());

        // Details that cannot be written leave those of the start.
        executionLog.completeNodeExecution(logId, ExecutionLogStatus.SUCCESS,
                IteratorExecutionDetails.FailedItem.builder().itemData(item).build(), null);

        assertNoPassword(ExecutionLogStatus.SUCCESS);
        assertEquals(saved.get(0), saved.get(1));
    }

    /** One learner whom the run is about, two learners of a list (the second cannot be reached) and a teacher. */
    private static Map<String, Object> context() {
        UserDTO teacher = new UserDTO();
        teacher.setId("u-9");
        teacher.setFullName("Tara Roy");
        teacher.setPassword(PASSWORD);
        return fields("executionId", "run-1", "currentNodeId", "step-1", "instituteId", "inst-1",
                "user", fields("id", "u-1", "full_name", "Asha Verma", "password", PASSWORD),
                "teachers", List.of(teacher),
                "students", List.of(
                        fields("userId", "u-2", "full_name", "Ravi Rao", "username", "ravi", "password", PASSWORD,
                                "mobile_number", "919000000001", "email", "ravi@example.com"),
                        fields("userId", "u-3", "full_name", "Mira Das", "username", "mira", "password", PASSWORD)));
    }

    private Map<String, Object> webRequest(String moreConfig) {
        HttpRequestStrategy strategy = mock(HttpRequestStrategy.class);
        when(strategy.execute(anyMap(), any())).thenReturn(fields("statusCode", 200, "body",
                fields("id", 7, "username", "asha21", "password", PASSWORD)));
        HttpRequestStrategyRegistry strategies = mock(HttpRequestStrategyRegistry.class);
        when(strategies.getStrategy("EXTERNAL")).thenReturn(strategy);
        return new HttpRequestNodeHandler(mapper, new HttpHelperUtils(spel, mapper), strategies, executionLog)
                .handle(context(), "{\"resultKey\": \"'answer'\", \"config\": {\"requestType\": \"EXTERNAL\", \"method\": \"POST\","
                        + "\"url\": \"'https://lms.example.com/x'\"" + moreConfig + "}}", Map.of(), 0);
    }

    private void assertNoPassword(ExecutionLogStatus status) {
        assertEquals(status, row.getStatus());
        assertEquals(2, saved.size());
        for (String entry : saved) {
            assertFalse(entry.contains(PASSWORD), entry);
            assertTrue(entry.contains(MASK), entry);
        }
        assertFalse(String.valueOf(row.getErrorMessage()).contains(PASSWORD));
    }

    private JsonNode entry(int save) throws Exception {
        return mapper.readTree(saved.get(save));
    }

    /** The text of {@code details} as the mapper writes it, with the mask in place of the password. */
    private String masked(Object details) throws Exception {
        String text = mapper.writeValueAsString(details);
        assertTrue(text.contains(PASSWORD));
        return text.replace(PASSWORD, MASK);
    }

    private static Map<String, Object> fields(Object... namesAndValues) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) fields.put((String) namesAndValues[i], namesAndValues[i + 1]);
        return fields;
    }

    /** The rule for the institute a step acts for, at its default; these tests name no workflow run. */
    private static StepInstituteGuard instituteRule() {
        return new StepInstituteGuard(mock(RecordInstituteResolver.class), mock(WorkflowExecutionLogger.class), "log");
    }
}
