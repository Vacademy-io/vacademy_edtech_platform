package vacademy.io.community_service.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vacademy.io.common.core.cors.PlatformOriginPolicy;
import vacademy.io.common.core.cors.StagedCorsFilter;


@Configuration
public class CorsConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                // Echoes the request origin with credentials (the spec forbids "*" with
                // credentials). Which origins may get this far is decided by the
                // StagedCorsFilter below: platform domains, institute custom domains
                // (institute_domain_routing) and the installed apps. CORS_STRICT_MODE=enforce
                // is the default; with log it only logs the origins it would refuse.
                .allowedOriginPatterns("*")
                .allowedMethods("*")
                .allowCredentials(true) // Allow credentials with pattern matching
                .allowedHeaders("*") // Allow any headers (these are REQUEST headers)
                // RESPONSE headers are a separate list and Spring does NOT
                // wildcard it. Without this, the browser hides Server-Timing
                // from JS on cross-origin calls — silently, with no error.
                .exposedHeaders("Server-Timing");
    }

    /**
     * Origin check in front of Spring Security and MVC CORS. CORS_STRICT_MODE=log|enforce
     * (default enforce); CORS_PLATFORM_DOMAINS and CORS_APP_ORIGINS override the built-in lists;
     * CORS_ALLOW_LOCALHOST=true (local development) also allows other loopback origins.
     */
    @Bean
    public FilterRegistrationBean<StagedCorsFilter> stagedCorsFilter(
            @Value("${cors.strict-mode:${CORS_STRICT_MODE:enforce}}") String mode,
            @Value("${cors.platform-domains:${CORS_PLATFORM_DOMAINS:}}") String platformDomains,
            @Value("${cors.app-origins:${CORS_APP_ORIGINS:}}") String appOrigins,
            @Value("${cors.allow-localhost:${CORS_ALLOW_LOCALHOST:false}}") boolean allowLocalhost,
            @Value("${admin.core.service.base_url:${ADMIN_CORE_SERVICE_BASE_URL:http://admin-core-service:8072}}")
            String adminCoreBaseUrl) {
        PlatformOriginPolicy policy = new PlatformOriginPolicy(adminCoreBaseUrl, platformDomains, appOrigins,
                allowLocalhost);
        FilterRegistrationBean<StagedCorsFilter> registration =
                new FilterRegistrationBean<>(new StagedCorsFilter(policy, mode));
        registration.addUrlPatterns("/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    // In one of your @Configuration classes
    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }
}
