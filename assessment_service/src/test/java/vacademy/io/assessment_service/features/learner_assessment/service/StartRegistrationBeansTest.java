package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.core.security.TimeLimitedInternalClient;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The rule and what it is made of, as the container builds them from the property files of the service. */
class StartRegistrationBeansTest {

    private static final String PREFIX = "assessment.start-registration.";

    private final StartWorld world = new StartWorld();

    @AfterEach
    void tearDown() {
        world.close();
    }

    private ApplicationContextRunner container(String... values) {
        return new ApplicationContextRunner()
                // The environment of the machine the test runs on says nothing here.
                .withInitializer(context -> List.of(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME)
                        .forEach(context.getEnvironment().getPropertySources()::remove))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
                .withInitializer(context -> Stream.of(world.pool, mock(HmacUtils.class), mock(InternalClientUtils.class), mock(RecordInstituteChecks.class))
                        .forEach(bean -> context.getBeanFactory().registerSingleton("given " + bean.getClass().getName(), bean)))
                .withUserConfiguration(InstituteRoleLookup.class, AssessmentInstituteGuard.class, TimeLimitedInternalClient.class,
                        BatchEnrolmentLookup.class, StartRegistrationRule.class)
                // Only the files of the profiles name it.
                .withPropertyValues("auth.server.baseurl=http://localhost:8071").withPropertyValues(values);
    }

    /** Mode, whether there is a background checker, checks per caller, staff limit; the lookup's limit, free places and wait for one. */
    private static List<String> builtWith(StartRegistrationRule rule) {
        Object lookup = field(rule, "enrolments");
        return Stream.of(field(rule, "mode"), field(rule, "checker") != null, field(rule, "checksPerCaller"), field(rule, "staffLimit"),
                field(lookup, "limit"), ((Semaphore) field(lookup, "places")).availablePermits(), field(lookup, "placeWaitMs"))
                .map(String::valueOf).toList();
    }

    private static Object field(Object bean, String name) {
        return ReflectionTestUtils.getField(bean, name);
    }

    @Test
    void thePropertyFileOfTheServiceSaysLogModeAndTheLimits() {
        container().run(context -> {
            StartRegistrationRule rule = context.getBean(StartRegistrationRule.class);
            assertThat(builtWith(rule)).containsExactly("log", "true", "2", "PT2S", "PT2S", "32", "500");
            assertThat(field(context.getBean(TimeLimitedInternalClient.class), "clientName")).isEqualTo("assessment_service");
        });
        assertThat(world.connectionsInUse).hasValue(0);
    }

    @Test
    void everyKeyOfThePropertyFileReachesTheBeanItIsFor() {
        container(PREFIX + "mode=enforce", PREFIX + "checks-per-caller=3", PREFIX + "staff.limit-ms=444", PREFIX + "lookup.limit-ms=111",
                PREFIX + "lookup.max-concurrent=5", PREFIX + "lookup.place-wait-ms=222").run(context ->
                assertThat(builtWith(context.getBean(StartRegistrationRule.class)))
                        .containsExactly("enforce", "false", "3", "PT0.444S", "PT0.111S", "5", "222"));
    }

    @Test
    void theKeysOfThePropertyFileAreThoseTheBeansReadWithTheSameDefaults() throws Exception {
        Properties file = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        Map<String, String> written = new TreeMap<>();
        file.stringPropertyNames().stream().filter(key -> key.startsWith(PREFIX))
                .forEach(key -> written.put(key, new MockEnvironment().resolvePlaceholders(file.getProperty(key))));
        Map<String, String> read = Stream.of(StartRegistrationRule.class, BatchEnrolmentLookup.class)
                .flatMap(type -> Arrays.stream(type.getConstructors())).flatMap(constructor -> Arrays.stream(constructor.getParameters()))
                .map(parameter -> parameter.getAnnotation(Value.class)).filter(Objects::nonNull).map(Value::value)
                .filter(value -> value.startsWith("${" + PREFIX)).map(value -> value.substring(2, value.length() - 1).split(":"))
                .collect(Collectors.toMap(part -> part[0], part -> part[1]));
        assertThat(written).hasSize(6).isEqualTo(read);
    }

    @ParameterizedTest
    @CsvSource({"off, off, false", "Enforce, enforce, false", "log, log, true", "something-else, log, true"})
    void theSwitchIsSetByItsEnvironmentVariableAndOnlyLogModeHasThreads(String value, String mode, boolean hasThreads) {
        AtomicReference<Object> checker = new AtomicReference<>();
        container("ASSESSMENT_START_REGISTRATION_MODE=" + value).run(context -> {
            StartRegistrationRule rule = context.getBean(StartRegistrationRule.class);
            assertThat(field(rule, "mode")).isEqualTo(mode);
            assertThat(rule.isEnforced()).isEqualTo(mode.equals("enforce"));
            assertThat(world.rule(" " + value + " ").isEnforced()).isEqualTo(rule.isEnforced());
            checker.set(field(rule, "checker"));
        });
        assertThat(checker.get() != null).isEqualTo(hasThreads);
        if (hasThreads) {
            // The container is closed: the threads have ended with it.
            assertThat(((ExecutorService) field(checker.get(), "threads")).isTerminated()).isTrue();
        }
    }
}
