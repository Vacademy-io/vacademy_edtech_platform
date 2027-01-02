package vacademy.io.common.auth.filter;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Primary;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.core.type.filter.TypeFilter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import vacademy.io.common.auth.config.SharedConfigurationReference;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A service gets the path form rule without code of its own: it imports the shared
 * configuration, whose component scan finds the firewall, and Spring Security takes the one
 * firewall bean it finds for the security filter of the service.
 */
class PathFormFirewallWiringTest {

    private static final String SHARED_SCAN = "vacademy.io.*";

    /** Narrows the shared scan to the one class, so that no other shared bean is built here. */
    static class EverythingButThePathFormFirewall implements TypeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
            return !PathFormFirewall.class.getName().equals(reader.getClassMetadata().getClassName());
        }
    }

    /** What every service has: web security switched on, a filter chain of its own, the shared scan. */
    @Configuration
    @EnableWebSecurity
    @ComponentScan(basePackages = SHARED_SCAN, excludeFilters = @ComponentScan.Filter(type = FilterType.CUSTOM,
            classes = EverythingButThePathFormFirewall.class))
    static class ServiceLikeConfiguration {
        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(authz -> authz.anyRequest().authenticated());
            return http.build();
        }
    }

    /** The routes of a service: Spring MVC's handler mapping and a controller. */
    @Configuration
    static class RoutesOfTheService {
        @Bean
        RequestMappingHandlerMapping requestMappingHandlerMapping() {
            return new RequestMappingHandlerMapping();
        }

        @Bean
        ItemController itemController() {
            return new ItemController();
        }
    }

    @RestController
    static class ItemController {
        @GetMapping("/admin-core-service/v1/items/{id}")
        String item() {
            return "";
        }

        @GetMapping("/admin-core-service/v1/learners/by-name/{name}/notes")
        String notes() {
            return "";
        }
    }

    /** A service with firewall settings of its own: the rule around its own firewall, as the primary bean. */
    @Configuration
    static class FirewallSettingsOfTheService {
        @Bean
        @Primary
        PathFormFirewall firewallOfTheService() {
            StrictHttpFirewall ownSettings = new StrictHttpFirewall();
            ownSettings.setAllowSemicolon(true);
            return new PathFormFirewall("enforce", ownSettings);
        }
    }

    /** A context whose environment variables are exactly the given ones. */
    private static AnnotationConfigApplicationContext serviceLikeContext(Map<String, Object> environmentVariables,
            Class<?>... alsoRegistered) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        environmentVariables));
        context.register(ServiceLikeConfiguration.class);
        if (alsoRegistered.length > 0) {
            context.register(alsoRegistered);
        }
        context.refresh();
        return context;
    }

    /** Sends a GET through the security filter; the status it answers with, or 0 when the request went on. */
    private static int errorSentFor(Filter securityFilter, String path) throws Exception {
        int[] errorSent = { 0 };
        HttpServletResponse response = new HttpServletResponseWrapper(new FakeResponse().proxy()) {
            @Override
            public void sendError(int status) {
                errorSent[0] = status;
            }
        };
        RecordingChain chain = new RecordingChain();
        securityFilter.doFilter(new FakeRequest("GET", path).proxy(), response, chain);
        assertEquals(errorSent[0] == 0, chain.called, path);
        return errorSent[0];
    }

    @Test
    void theSharedConfigurationScansThePackagesTheFirewallIsIn() {
        ComponentScan scan = AnnotatedElementUtils.findMergedAnnotation(SharedConfigurationReference.class,
                ComponentScan.class);
        assertArrayEquals(new String[] { SHARED_SCAN }, scan.basePackages());
    }

    @Test
    void theSecurityFilterOfAServiceUsesTheScannedFirewall() throws Exception {
        try (AnnotationConfigApplicationContext context =
                     serviceLikeContext(Map.of("SECURITY_PATH_FORM_MODE", "enforce"))) {
            assertArrayEquals(new String[] { "pathFormFirewall" }, context.getBeanNamesForType(HttpFirewall.class));
            assertTrue(context.getBean(PathFormFirewall.class).isEnforcing());

            Filter securityFilter = context.getBean("springSecurityFilterChain", Filter.class);
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/items/%35"));
            assertEquals(400, errorSentFor(securityFilter, "/%61dmin-core-service/v1/items/5"));
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/ite%6ds/5"));
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/ite%6Ds/5"));
            // and what the default firewall refuses by itself
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/items/5;x=1"));
        }
    }

    @Test
    void theLineOfAServiceHoldsOnlyTheWordsOfItsOwnRoutes() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(PathFormFirewall.class);
        Level levelBefore = logger.getLevel();
        logger.setLevel(Level.INFO);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (AnnotationConfigApplicationContext context =
                     serviceLikeContext(Map.of("SECURITY_PATH_FORM_MODE", "enforce"), RoutesOfTheService.class)) {
            Filter securityFilter = context.getBean("springSecurityFilterChain", Filter.class);
            // a name where the route has a variable
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/learners/by-name/j%6Fhn.smith/notes"));
            // route words, written as they were sent, and an id
            assertEquals(400, errorSentFor(securityFilter, "/%61dmin-core-service/v1/ite%6Ds/%35"));
            // a word where the route has a variable, and a route word after it
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/learners/by-name/notes%2Dx/n%6Ftes"));
            // words that are in no route of this service
            assertEquals(400, errorSentFor(securityFilter, "/media-service/v1/file%73/abc"));
            // an escaped dot: the rule is read before the default firewall, which refuses it too
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/items/a%2Eb"));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(levelBefore);
        }

        assertEquals(List.of(
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=enforce method=GET path=/admin-core-service/v1/learners/by-name/{id}/notes",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=enforce method=GET path=/%61dmin-core-service/v1/ite%6Ds/{id}",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=enforce method=GET path=/admin-core-service/v1/learners/by-name/{id}/n%6Ftes",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=enforce method=GET path=/{id}/v1/{id}/{id}",
                "PATH_FORM_ESCAPED_PLAIN_CHAR mode=enforce method=GET path=/admin-core-service/v1/items/{id}"),
                appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                        .filter(line -> line.startsWith(PathFormFirewall.MARKER)).toList());
    }

    @Test
    void aServiceWithFirewallSettingsOfItsOwnKeepsTheRuleInItsPrimaryFirewall() throws Exception {
        try (AnnotationConfigApplicationContext context =
                     serviceLikeContext(Map.of(), FirewallSettingsOfTheService.class)) {
            // the scanned one, which only logs here, and the one of the service
            assertEquals(2, context.getBeanNamesForType(HttpFirewall.class).length);
            assertFalse(context.getBean("pathFormFirewall", PathFormFirewall.class).isEnforcing());

            Filter securityFilter = context.getBean("springSecurityFilterChain", Filter.class);
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/items/%35"));
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/items/%35;x=1"));
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service//v1/items/5"));
        }
    }

    @Test
    void withoutTheVariableTheRuleOnlyLogs() throws Exception {
        try (AnnotationConfigApplicationContext context = serviceLikeContext(Map.of())) {
            assertArrayEquals(new String[] { "pathFormFirewall" }, context.getBeanNamesForType(HttpFirewall.class));
            assertFalse(context.getBean(PathFormFirewall.class).isEnforcing());

            Filter securityFilter = context.getBean("springSecurityFilterChain", Filter.class);
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/items/5;x=1"));
        }
    }
}
