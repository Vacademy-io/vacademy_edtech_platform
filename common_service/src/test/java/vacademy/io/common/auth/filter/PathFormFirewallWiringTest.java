package vacademy.io.common.auth.filter;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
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
import vacademy.io.common.auth.config.SharedConfigurationReference;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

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

    /** A context whose environment variables are exactly the given ones. */
    private static AnnotationConfigApplicationContext serviceLikeContext(Map<String, Object> environmentVariables) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        environmentVariables));
        context.register(ServiceLikeConfiguration.class);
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
    void withoutTheVariableTheRuleOnlyLogs() throws Exception {
        try (AnnotationConfigApplicationContext context = serviceLikeContext(Map.of())) {
            assertArrayEquals(new String[] { "pathFormFirewall" }, context.getBeanNamesForType(HttpFirewall.class));
            assertFalse(context.getBean(PathFormFirewall.class).isEnforcing());

            Filter securityFilter = context.getBean("springSecurityFilterChain", Filter.class);
            assertEquals(400, errorSentFor(securityFilter, "/admin-core-service/v1/items/5;x=1"));
        }
    }
}
