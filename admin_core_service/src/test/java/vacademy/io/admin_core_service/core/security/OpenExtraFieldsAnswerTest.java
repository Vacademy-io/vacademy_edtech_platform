package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.catalogue_blog.controller.PublicCatalogueBlogController;
import vacademy.io.admin_core_service.features.catalogue_blog.service.BlogDestinationService;
import vacademy.io.admin_core_service.features.catalogue_blog.service.CatalogueBlogService;
import vacademy.io.admin_core_service.features.certificate.controller.PublicCertificateVerificationController;
import vacademy.io.admin_core_service.features.certificate.service.CertificateVerificationService;
import vacademy.io.admin_core_service.features.leaderboard.controller.PublicLeaderboardController;
import vacademy.io.admin_core_service.features.leaderboard.service.LeaderboardService;
import vacademy.io.admin_core_service.features.suborg.registration.controller.OpenSubOrgRegistrationController;
import vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationKycService;
import vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationService;
import vacademy.io.admin_core_service.features.telephony.core.CallEventBus;
import vacademy.io.admin_core_service.features.user_subscription.controller.OpenPaymentLogController;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * {@code open.extra-fields.answer}: how the value is read, what it is when nothing is set, the
 * line written when the service starts, and that every route reading it gets the same value.
 */
class OpenExtraFieldsAnswerTest {

    private static final String STARTUP_LINE = "Fields of open answers that no page reads: open.extra-fields.answer=";

    /** The classes that read the value, each through a field named {@code extraFields}. */
    private static final List<Class<?>> READERS = List.of(
            OpenSubOrgRegistrationController.class,
            PublicCatalogueBlogController.class,
            PublicLeaderboardController.class,
            CallEventBus.class,
            PublicCertificateVerificationController.class,
            OpenPaymentLogController.class);

    private final Logger holderLog = (Logger) LoggerFactory.getLogger(OpenExtraFieldsAnswer.class);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        holderLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        holderLog.detachAppender(logs);
    }

    private static OpenExtraFieldsAnswer withValue(String value) {
        OpenExtraFieldsAnswer answer = new OpenExtraFieldsAnswer();
        answer.answer = value;
        return answer;
    }

    private List<String> infoLines() {
        return logs.list.stream()
                .filter(event -> event.getLevel() == Level.INFO)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private static Properties declared() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = OpenExtraFieldsAnswerTest.class.getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        return declared;
    }

    /**
     * The classes that read the value, started the way the service starts them: the property file
     * of the service (when {@code withPropertyFile}) under the deployment's environment.
     */
    private static AnnotationConfigApplicationContext started(boolean withPropertyFile,
                                                              Map<String, Object> environment) throws Exception {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("deployment", environment));
        if (withPropertyFile) {
            context.getEnvironment().getPropertySources()
                    .addLast(new PropertiesPropertySource("application", declared()));
        }
        // What the readers are built from; none of it is called here.
        context.getBeanFactory().registerSingleton("objectMapper", new ObjectMapper());
        context.getBeanFactory().registerSingleton("registrationService", mock(SubOrgRegistrationService.class));
        context.getBeanFactory().registerSingleton("kycService", mock(SubOrgRegistrationKycService.class));
        context.getBeanFactory().registerSingleton("blogService", mock(CatalogueBlogService.class));
        context.getBeanFactory().registerSingleton("blogDestinationService", mock(BlogDestinationService.class));
        context.getBeanFactory().registerSingleton("leaderboardService", mock(LeaderboardService.class));
        context.getBeanFactory().registerSingleton("verificationService", mock(CertificateVerificationService.class));
        context.getBeanFactory().registerSingleton("paymentLogService", mock(PaymentLogService.class));
        context.register(OpenExtraFieldsAnswer.class);
        READERS.forEach(context::register);
        context.refresh();
        return context;
    }

    private static void assertEveryReaderHas(AnnotationConfigApplicationContext context, boolean minimal) {
        OpenExtraFieldsAnswer shared = context.getBean(OpenExtraFieldsAnswer.class);
        assertEquals(minimal, shared.isMinimal());
        for (Class<?> reader : READERS) {
            assertSame(shared, ReflectionTestUtils.getField(context.getBean(reader), "extraFields"),
                    reader.getSimpleName());
        }
    }

    @Test
    @DisplayName("with no value set the answer is full")
    void fullWithNoValueSet() {
        assertFalse(new OpenExtraFieldsAnswer().isMinimal());
        assertEquals("full", new OpenExtraFieldsAnswer().answer);
    }

    @Test
    @DisplayName("only the value minimal is minimal; any other value is read as full")
    void otherValuesAreReadAsFull() {
        for (String value : Arrays.asList(null, "", " ", "full", "FULL", "min", "log", "enforce", "true")) {
            assertFalse(withValue(value).isMinimal(), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertTrue(withValue(value).isMinimal(), "value: " + value);
        }
    }

    @Test
    @DisplayName("the value is full unless the deployment sets OPEN_EXTRA_FIELDS_ANSWER")
    void fullUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = declared();
        assertEquals("${OPEN_EXTRA_FIELDS_ANSWER:full}", declared.getProperty(OpenExtraFieldsAnswer.PROPERTY));
        Value read = OpenExtraFieldsAnswer.class.getDeclaredField("answer").getAnnotation(Value.class);
        assertEquals("${open.extra-fields.answer:full}", read.value());

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("full", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("OPEN_EXTRA_FIELDS_ANSWER", "minimal");
        assertEquals("minimal", deployment.resolveRequiredPlaceholders(read.value()));
    }

    @Test
    @DisplayName("the line written at startup names the property and the value in use")
    void startupLine() {
        withValue("full").logValue();
        withValue("minimal").logValue();
        withValue(" MINIMAL ").logValue();
        // A value that is not one of the two is read as full, and the line says so.
        withValue("on").logValue();
        withValue(null).logValue();

        assertEquals(List.of(
                STARTUP_LINE + "full.",
                STARTUP_LINE + "minimal.",
                STARTUP_LINE + "minimal.",
                STARTUP_LINE + "full.",
                STARTUP_LINE + "full."), infoLines());
    }

    @Test
    @DisplayName("without the property the service starts, every reader is on full and one line is written")
    void startsWithoutTheProperty() throws Exception {
        try (AnnotationConfigApplicationContext context = started(false, Map.of())) {
            assertEveryReaderHas(context, false);
        }
        assertEquals(List.of(STARTUP_LINE + "full."), infoLines());
    }

    @Test
    @DisplayName("with the property file and nothing set by the deployment, every reader is on full")
    void fullWithThePropertyFileAlone() throws Exception {
        try (AnnotationConfigApplicationContext context = started(true, Map.of())) {
            assertEveryReaderHas(context, false);
        }
        assertEquals(List.of(STARTUP_LINE + "full."), infoLines());
    }

    @Test
    @DisplayName("OPEN_EXTRA_FIELDS_ANSWER=minimal reaches every reader, and the startup line says minimal")
    void minimalReachesEveryReader() throws Exception {
        try (AnnotationConfigApplicationContext context =
                     started(true, Map.of("OPEN_EXTRA_FIELDS_ANSWER", "minimal"))) {
            assertEveryReaderHas(context, true);
        }
        assertEquals(List.of(STARTUP_LINE + "minimal."), infoLines());
    }

    @Test
    @DisplayName("a value the deployment sets that is not minimal leaves every reader on full")
    void anotherValueLeavesEveryReaderOnFull() throws Exception {
        try (AnnotationConfigApplicationContext context =
                     started(true, Map.of("OPEN_EXTRA_FIELDS_ANSWER", "reduced"))) {
            assertEveryReaderHas(context, false);
        }
        assertEquals(List.of(STARTUP_LINE + "full."), infoLines());
    }
}
