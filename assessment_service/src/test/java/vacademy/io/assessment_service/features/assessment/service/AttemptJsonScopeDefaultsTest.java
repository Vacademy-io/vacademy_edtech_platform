package vacademy.io.assessment_service.features.assessment.service;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentDataEnrichmentService;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionWiseMarksService;
import vacademy.io.assessment_service.features.submission_review.service.SubmissionReviewService;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real wiring of {@code assessment.attempt-json-scope.mode}: the component is built from the
 * service's own application.properties, the deployment sets the mode through
 * ASSESSMENT_ATTEMPT_JSON_SCOPE_MODE, and the services that read a saved paper are handed the component.
 */
class AttemptJsonScopeDefaultsTest {

    private static final String KEY = "assessment.attempt-json-scope.mode";
    private static final String ENVIRONMENT_NAME = "ASSESSMENT_ATTEMPT_JSON_SCOPE_MODE";

    private static Properties applicationProperties() {
        Properties declared = new Properties();
        try (InputStream in = AttemptJsonScopeDefaultsTest.class.getResourceAsStream("/application.properties")) {
            assertThat(in).as("the service's application.properties").isNotNull();
            declared.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return declared;
    }

    /**
     * A context over the service's application.properties and what a deployment sets, and nothing
     * of the machine the test runs on.
     */
    private static AnnotationConfigApplicationContext context(Map<String, Object> deployment) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("deployment", deployment));
        environment.getPropertySources().addLast(new PropertiesPropertySource("application", applicationProperties()));
        context.setEnvironment(environment);
        context.register(PropertySourcesPlaceholderConfigurer.class, AttemptJsonScope.class);
        return context;
    }

    private static String modeWith(Map<String, Object> deployment) {
        try (AnnotationConfigApplicationContext context = context(deployment)) {
            context.refresh();
            return context.getBean(AttemptJsonScope.class).mode();
        }
    }

    @Test
    @DisplayName("the line in application.properties and the key the component reads are the same")
    void theKeyIsTheKey() throws NoSuchMethodException {
        assertThat(AttemptJsonScope.PROPERTY).isEqualTo(KEY);
        assertThat(applicationProperties().getProperty(KEY)).isEqualTo("${" + ENVIRONMENT_NAME + ":log}");

        Value read = AttemptJsonScope.class.getConstructor(String.class).getParameters()[0].getAnnotation(Value.class);
        assertThat(read.value()).isEqualTo("${" + KEY + ":log}");
    }

    @Test
    @DisplayName("nothing set: log")
    void logByDefault() {
        assertThat(modeWith(Map.of())).isEqualTo("log");
    }

    @Test
    @DisplayName("the deployment sets the mode by the environment name; a value that is not a mode is read as log")
    void theDeploymentSetsTheMode() {
        assertThat(modeWith(Map.of(ENVIRONMENT_NAME, "enforce"))).isEqualTo("enforce");
        assertThat(modeWith(Map.of(ENVIRONMENT_NAME, "off"))).isEqualTo("off");
        assertThat(modeWith(Map.of(ENVIRONMENT_NAME, " Enforce "))).isEqualTo("enforce");
        assertThat(modeWith(Map.of(ENVIRONMENT_NAME, "log"))).isEqualTo("log");
        assertThat(modeWith(Map.of(ENVIRONMENT_NAME, "yes"))).isEqualTo("log");
        assertThat(modeWith(Map.of(ENVIRONMENT_NAME, ""))).isEqualTo("log");
    }

    @Test
    @DisplayName("a name that is not the environment name changes nothing")
    void anotherNameChangesNothing() {
        assertThat(modeWith(Map.of("ASSESSMENT_ATTEMPT_JSON_MODE", "enforce"))).isEqualTo("log");
    }

    @ParameterizedTest
    @ValueSource(classes = {StudentAttemptService.class, QuestionWiseMarksService.class,
            AssessmentDataEnrichmentService.class, SubmissionReviewService.class})
    @DisplayName("each service that reads a saved paper or an answer of it is handed the component the context built")
    void everyReaderGetsTheComponent(Class<?> reader) {
        assertThat(AttemptJsonScope.class.isAnnotationPresent(Component.class)).isTrue();
        assertThat(reader.isAnnotationPresent(Service.class)).isTrue();

        try (AnnotationConfigApplicationContext context = context(Map.of(ENVIRONMENT_NAME, "enforce"))) {
            // Everything else the service must be given, as stand-ins.
            for (Class<?> needed : neededBy(reader)) {
                context.getBeanFactory().registerSingleton(needed.getName(), Mockito.mock(needed));
            }
            context.register(reader);
            context.refresh();

            Object handed = ReflectionTestUtils.getField(context.getBean(reader), "attemptJsonScope");
            assertThat(handed).isSameAs(context.getBean(AttemptJsonScope.class));
            assertThat(((AttemptJsonScope) handed).mode()).isEqualTo("enforce");
        }
    }

    /** The types of the constructor's parameters and of the fields that must be set. */
    private static Set<Class<?>> neededBy(Class<?> service) {
        assertThat(service.getConstructors()).hasSize(1);
        Set<Class<?>> needed = new LinkedHashSet<>(List.of(service.getConstructors()[0].getParameterTypes()));
        for (Field field : service.getDeclaredFields()) {
            Autowired wired = field.getAnnotation(Autowired.class);
            if (wired != null && wired.required()) {
                needed.add(field.getType());
            }
            if (field.isAnnotationPresent(PersistenceContext.class)) {
                needed.add(EntityManagerFactory.class);
            }
        }
        return needed;
    }
}
