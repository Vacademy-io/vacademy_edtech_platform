package vacademy.io.admin_core_service.features.workflow.engine;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.workflow.dto.HttpRequestNodeConfigDTO;
import vacademy.io.admin_core_service.features.workflow.engine.action.IteratorProcessorStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpHelperUtils;
import vacademy.io.admin_core_service.features.workflow.engine.http.InternalHttpRequestStrategy;
import vacademy.io.admin_core_service.features.workflow.service.NotificationRateLimitService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.spel.WorkflowDateFunctions;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The steps that send messages say in their log lines whom an item is about, by id, and what its fields are
 * called. What the fields hold is not printed: it can be a password.
 */
class SendStepLogLinesTest {

    private static final String PASSWORD = "Sunny#4821";
    private static final String EACH_ITEM = "{\"on\": \"#ctx['students']\", \"forEach\": {\"eval\": \"#ctx['item']\"}";

    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();
    private final SpelEvaluator spel = new SpelEvaluator(mock(WorkflowDateFunctions.class));
    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final List<Logger> loggers = Stream.of(SendWhatsAppNodeHandler.class, SendEmailNodeHandler.class,
            CombotNodeHandler.class, SpelEvaluator.class, IteratorProcessorStrategy.class, SendPushNotificationNodeHandler.class,
            InternalHttpRequestStrategy.class).map(type -> (Logger) LoggerFactory.getLogger(type)).toList();

    @BeforeEach
    void listen() {
        lines.start();
        loggers.forEach(logger -> {
            logger.addAppender(lines);
            logger.setLevel(Level.DEBUG);
        });
    }

    @AfterEach
    void stopListening() {
        loggers.forEach(logger -> {
            logger.detachAppender(lines);
            logger.setLevel(null);
        });
    }

    @Test
    void aWhatsAppRequestThatCannotBeBuilt() {
        Template template = new Template();
        template.setName("login_details");
        template.setDynamicParameters("{\"city\": \"\"}");
        when(templates.findByInstituteIdAndNameAndType("inst-1", "login_details", "WHATSAPP")).thenReturn(Optional.of(template));

        whatsApp(EACH_ITEM + ", \"templateName\": \"login_details\"}", student());

        assertLine("Failed to build WhatsApp request for item id=u-2, fields=[userId, full_name, password, mobile_number, email]:"
                + " Missing required template variable 'city' for template: login_details, user: u-2");
    }

    @Test
    void aWhatsAppItemThatCannotBeRead() {
        whatsApp("{\"on\": \"#ctx['students']\", \"forEach\": {\"eval\": \"#ctx['item'].message\"}}", student());

        assertLine("Error processing forEach operation for item: id=u-2, fields=[userId, full_name, password, mobile_number, email]");
    }

    @Test
    void aCombotMessageThatCannotBeBuilt() {
        Map<String, Object> student = student();
        student.put("userId", 7);

        combot(student);

        assertLine("Failed to build Combot message for item: id=7, fields=[userId, full_name, password, mobile_number, email]");
    }

    @Test
    void aCombotMessageWithoutATemplate() {
        combot(student());

        assertLine("Skipping message: Missing required fields."
                + " Data: id=u-2, fields=[userId, full_name, password, mobile_number, email]");
    }

    @Test
    void anEmailThatIsJustText() {
        email("{\"on\": \"#ctx['students']\", \"forEach\":"
                + "{\"eval\": \"{'<p>Password: ' + #ctx['item']['password'] + '</p>'}\"}}", Map.of());

        assertLine("Email data is not a map: String");
    }

    @Test
    void emailDataThatCannotBeWalkedThrough() {
        List<Object> mails = new ArrayList<>(List.of(student())) {
            private boolean walked;

            @Override
            public Iterator<Object> iterator() {
                if (walked) return super.iterator();
                walked = true;
                throw new ConcurrentModificationException();
            }
        };

        email("{\"on\": \"#ctx['students']\", \"forEach\": {\"eval\": \"#ctx['mails']\"}}", Map.of("mails", mails));

        assertLine("Error processing email data: ");
    }

    @Test
    void theItemsOfAnIterator() {
        String fields = "fields=[userId, full_name, password, mobile_number, email]";

        forEach(Map.of("operation", "SPEL_EVALUATOR", "eval", "login", "compute", "#ctx['item']['password']"), student());
        assertLine("Processed item in iterator: id=u-2, fields=[userId, full_name, password, mobile_number, email, login]"
                + " with result keys: [login, status]");
        assertLine("SPEL_EVALUATOR computed 'login' and stored a value: String");

        forEach(Map.of("operation", "OBJECT_PARSER", "eval", "#ctx['item']"), student());
        assertLine("Starting in-place parsing for item: id=u-2, " + fields);

        forEach(Map.of("operation", "SEND_WHATSAPP", "on", "#ctx['item']"), student());
        assertLine("No 'templateName' found in template: id=u-2, " + fields);

        forEach(Map.of("operation", "SEND_WHATSAPP", "on", "#ctx['item']['password']"), student());
        assertLine("Template data is not a Map, skipping: String");
    }

    @Test
    void aPushNotification() {
        Map<String, Object> changes = new SendPushNotificationNodeHandler(mapper, spel).handle(context(student()),
                "{\"title\": \"#ctx['students'][0]['full_name']\", \"body\": \"#ctx['students'][0]['password']\","
                        + "\"recipientTokenExpression\": \"{'t-1'}\", \"data\": {\"login\": \"" + PASSWORD + "\"}}", Map.of(), 0);

        assertLine("SEND_PUSH_NOTIFICATION: title length=8, body length=10, tokens=1, data fields=[login]");
        assertEquals("dispatched", changes.get("status"));
        assertEquals(PASSWORD, changes.get("body"));
    }

    @Test
    void theBodyOfAnInternalRequest() throws Exception {
        InternalHttpRequestStrategy strategy = new InternalHttpRequestStrategy(new HttpHelperUtils(spel, mapper),
                mock(InternalClientUtils.class));
        ReflectionTestUtils.setField(strategy, "ownClientName", "admin_core_service");
        ReflectionTestUtils.setField(strategy, "authServerBaseUrl", "http://auth-service:8071");
        ReflectionTestUtils.setField(strategy, "extraAllowedOrigins", "");
        WorkflowRun.set(new WorkflowRun("wf-1", "inst-1"));
        try {
            strategy.execute(new LinkedHashMap<>(), mapper.readValue("{\"requestType\": \"INTERNAL\", \"method\": \"POST\", \"url\":"
                    + "\"http://auth-service:8071/auth-service/internal/user/get-users-of-roles-of-institute?instituteId=inst-1\","
                    + "\"authentication\": {\"clientName\": \"admin_core_service\"},"
                    + "\"body\": {\"id\": \"u-2\", \"password\": \"" + PASSWORD + "\"}}", HttpRequestNodeConfigDTO.RequestConfig.class));
        } finally {
            WorkflowRun.set(null);
        }

        assertLine("Request body: id=u-2, fields=[password, id], " + "{password=Sunny#4821, id=u-2}".length() + " characters as text");
    }

    private void forEach(Map<String, Object> operation, Map<String, Object> student) {
        new IteratorProcessorStrategy(mapper, spel, mock(QueryNodeHandler.QueryService.class), mock(HttpRequestNodeHandler.class),
                instituteRule())
                .execute(context(student), Map.of("on", "#ctx['students']", "forEach", operation), Map.of());
    }

    private void whatsApp(String config, Map<String, Object> student) {
        new SendWhatsAppNodeHandler(mapper, spel, mock(NotificationService.class), templates,
                mock(WorkflowExecutionLogger.class), mock(NotificationRateLimitService.class), mock(InstituteRepository.class),
                instituteRule())
                .handle(context(student), config, Map.of(), 0);
    }

    private void combot(Map<String, Object> student) {
        new CombotNodeHandler(mapper, spel, mock(HmacUtils.class), instituteRule()).handle(context(student), EACH_ITEM + "}", Map.of(), 0);
    }

    private void email(String config, Map<String, Object> more) {
        Map<String, Object> context = context(student());
        context.putAll(more);
        new SendEmailNodeHandler(mapper, spel, mock(NotificationService.class), templates,
                mock(WorkflowExecutionLogger.class), mock(NotificationRateLimitService.class), instituteRule())
                .handle(context, config, Map.of(), 0);
    }

    private static Map<String, Object> context(Map<String, Object> student) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("instituteId", "inst-1");
        context.put("students", List.of(student));
        return context;
    }

    private static Map<String, Object> student() {
        Map<String, Object> student = new LinkedHashMap<>();
        student.put("userId", "u-2");
        student.put("full_name", "Ravi Rao");
        student.put("password", PASSWORD);
        student.put("mobile_number", "919000000001");
        student.put("email", "ravi@example.com");
        return student;
    }

    /** The line is there, and no line nor the error printed with it shows what a field holds. */
    private void assertLine(String expected) {
        List<String> all = lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertTrue(all.contains(expected), String.join("\n", all));
        for (ILoggingEvent line : lines.list) {
            String printed = line.getFormattedMessage() + "\n" + ThrowableProxyUtil.asString(line.getThrowableProxy());
            for (String value : List.of(PASSWORD, "Ravi Rao", "919000000001", "ravi@example.com")) {
                assertFalse(printed.contains(value), printed);
            }
        }
    }

    /** The rule for the institute a step acts for, at its default; these tests name no workflow run. */
    private static StepInstituteGuard instituteRule() {
        return new StepInstituteGuard(mock(RecordInstituteResolver.class), mock(WorkflowExecutionLogger.class), "log");
    }
}
