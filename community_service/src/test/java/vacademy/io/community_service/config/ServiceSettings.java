package vacademy.io.community_service.config;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;

import java.io.IOException;
import java.util.Map;

/** Starts components with the service's own application.properties. */
public final class ServiceSettings {

    private ServiceSettings() {
    }

    /**
     * A context that is not started yet: the test registers its components and refreshes it.
     *
     * @param deployed the environment variables of the deployment; those of the machine that runs the
     *                 test are not read
     */
    public static AnnotationConfigApplicationContext context(Map<String, Object> deployed) throws IOException {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        var sources = context.getEnvironment().getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("deployment", deployed));
        sources.addLast(new ResourcePropertySource("classpath:application.properties"));
        context.registerBean(PropertySourcesPlaceholderConfigurer.class, PropertySourcesPlaceholderConfigurer::new);
        return context;
    }

    /** A context that is not started yet and has no property at all: a component takes the defaults written in its code. */
    public static AnnotationConfigApplicationContext withoutProperties() {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        var sources = context.getEnvironment().getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        context.registerBean(PropertySourcesPlaceholderConfigurer.class, PropertySourcesPlaceholderConfigurer::new);
        return context;
    }
}
