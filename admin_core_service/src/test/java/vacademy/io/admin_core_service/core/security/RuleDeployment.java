package vacademy.io.admin_core_service.core.security;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Test support for a rule and the controller it is for: Spring builds both, as in the service,
 * around the objects a test hands in. The settings are the service's property file and the
 * environment variables the test names, not those of the machine it runs on.
 */
public final class RuleDeployment implements AutoCloseable {

    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private int collaborators;

    private RuleDeployment(Map<String, Object> environment, boolean withPropertyFile) {
        MutablePropertySources sources = context.getEnvironment().getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("deployment", environment));
        if (withPropertyFile) {
            sources.addLast(new PropertiesPropertySource("application", propertyFile()));
        }
    }

    /** The service's property file under these environment variables. */
    public static RuleDeployment with(Map<String, Object> environment) {
        return new RuleDeployment(environment, true);
    }

    /**
     * The service's property file with SECURITY_READS_MODE on {@code mode} (null: not set) and every
     * line of the read rule written, so that a test reads the line of each request it sends.
     */
    public static RuleDeployment readingIn(String mode) {
        Map<String, Object> environment = new HashMap<>();
        environment.put("SECURITY_READS_SAME_LINE_MINUTES", "0");
        if (mode != null) {
            environment.put("SECURITY_READS_MODE", mode);
        }
        return new RuleDeployment(environment, true);
    }

    /** Nothing set anywhere: every property has the default its class gives it. */
    public static RuleDeployment withoutSettings() {
        return new RuleDeployment(Map.of(), false);
    }

    public static Properties propertyFile() {
        Properties declared = new Properties();
        try (InputStream in = RuleDeployment.class.getResourceAsStream("/application.properties")) {
            declared.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return declared;
    }

    /** Ready-made objects and mocks for the classes started below. */
    public RuleDeployment given(Object... beans) {
        for (Object bean : beans) {
            context.getBeanFactory().registerSingleton("collaborator" + collaborators++, bean);
        }
        return this;
    }

    /** One ready-made object under the name it is asked for by. */
    public RuleDeployment given(String name, Object bean) {
        context.getBeanFactory().registerSingleton(name, bean);
        return this;
    }

    /** Starts these classes. */
    public RuleDeployment start(Class<?>... classes) {
        context.register(classes);
        context.refresh();
        return this;
    }

    public <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    /** The routes of a started controller, with the service's answers for errors. */
    public MockMvc routes(Class<?> controller) {
        return MockMvcBuilders.standaloneSetup(context.getBean(controller))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Override
    public void close() {
        context.close();
    }
}
