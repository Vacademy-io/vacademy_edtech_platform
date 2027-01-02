package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.util.PathMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Arrays;

/**
 * Areas of the API that only the admin app uses: leads, coupons and invoices. Every route in
 * them, including ones added later, needs a staff caller
 * ({@link InstituteAccessValidator#requireStaffPrincipal}). That the caller is staff of the
 * institute the request names ({@code instituteId}, else {@code clientId}) is the staged part,
 * decided by {@code security.institute-guards.enforce}. Routes keep their own, stricter checks.
 *
 * <p>The public counterparts live under {@code /open/} and are not listed here. An area with a
 * route learners call needs that route in {@link #ALSO_FOR_LEARNERS}.
 */
@Configuration
public class StaffOnlyRoutes implements WebMvcConfigurer, HandlerInterceptor {

    static final String[] AREAS = {
            "/admin-core-service/v1/audience/**",
            "/admin-core-service/v1/lead-followup/**",
            "/admin-core-service/v1/lead-lookup/**",
            "/admin-core-service/v1/lead-sla-config/**",
            "/admin-core-service/v1/lead-status/**",
            "/admin-core-service/v1/lead-tier/**",
            "/admin-core-service/v1/coupon/**",
            "/admin-core-service/coupon/v1/update-status",
            "/admin-core-service/v1/invoices/**",
            "/admin-core-service/live-sessions/provider/config",
    };

    static final String[] ALSO_FOR_LEARNERS = {
            "/admin-core-service/v1/invoices/*/initiate-payment",
    };

    /** Whether only staff get through to this path. */
    static boolean covers(PathMatcher paths, String path) {
        return Arrays.stream(AREAS).anyMatch(area -> paths.match(area, path))
                && Arrays.stream(ALSO_FOR_LEARNERS).noneMatch(route -> paths.match(route, path));
    }

    private final InstituteAccessValidator validator;

    public StaffOnlyRoutes(InstituteAccessValidator validator) {
        this.validator = validator;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(AREAS).excludePathPatterns(ALSO_FOR_LEARNERS);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        Object user = request.getAttribute("user");
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = request.getMethod() + ":" + (pattern != null ? pattern : "staff-only-area");
        String institute = request.getParameter("instituteId");
        if (!StringUtils.hasText(institute)) {
            institute = request.getHeader("clientId");
        }
        CustomUserDetails caller = user instanceof CustomUserDetails details ? details : null;
        if (StringUtils.hasText(institute)) {
            validator.guardStaffOfInstitute(route, caller, institute);
        } else {
            validator.requireStaffPrincipal(route, caller);
        }
        return true;
    }
}
