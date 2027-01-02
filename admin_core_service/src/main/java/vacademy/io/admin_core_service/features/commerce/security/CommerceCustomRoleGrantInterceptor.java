package vacademy.io.admin_core_service.features.commerce.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * Swaps the request's {@code user} for the granted copy on shop requests (see
 * {@link CommerceCustomRoleGrant}). Runs after the JWT filter has set the attribute and before
 * the controller reads it, so every {@code @RequestAttribute("user")} downstream sees it.
 */
@Component
public class CommerceCustomRoleGrantInterceptor implements HandlerInterceptor {

    private final CommerceCustomRoleGrant grant;

    public CommerceCustomRoleGrantInterceptor(CommerceCustomRoleGrant grant) {
        this.grant = grant;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Object attribute = request.getAttribute("user");
        if (attribute instanceof CustomUserDetails user) {
            // Same institute source as CommerceAccessGuard: the clientId header.
            CustomUserDetails effective = grant.resolve(user, request.getHeader("clientId"));
            if (effective != user) {
                request.setAttribute("user", effective);
            }
        }
        return true;
    }

    @Configuration
    public static class Registration implements WebMvcConfigurer {
        private final CommerceCustomRoleGrantInterceptor interceptor;

        public Registration(CommerceCustomRoleGrantInterceptor interceptor) {
            this.interceptor = interceptor;
        }

        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            // Signed-in shop screens and the capability read the admin app draws the rail from.
            // The public storefront (/open/commerce) is deliberately not listed.
            registry.addInterceptor(interceptor).addPathPatterns(
                    "/admin-core-service/commerce/**",
                    "/admin-core-service/capabilities/v1/me");
        }
    }
}
