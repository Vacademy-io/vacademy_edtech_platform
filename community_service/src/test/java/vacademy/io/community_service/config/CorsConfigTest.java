package vacademy.io.community_service.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;
import vacademy.io.common.core.cors.StagedCorsFilter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorsConfigTest {

    @Test
    void originCheckRunsFirstAndOnlyLogsInLogMode() {
        FilterRegistrationBean<StagedCorsFilter> registration =
                new CorsConfig().stagedCorsFilter("log", "", "", false, "http://admin-core-service:8072");

        assertTrue(registration.getOrder() < -100, "must run before the Spring Security filter chain");
        assertTrue(registration.getOrder() >= Ordered.HIGHEST_PRECEDENCE);
        assertFalse(registration.getFilter().isEnforcing());
    }

    @Test
    void enforceModeRefuses() {
        assertTrue(new CorsConfig().stagedCorsFilter("enforce", "", "", false, "http://x").getFilter().isEnforcing());
    }
}
