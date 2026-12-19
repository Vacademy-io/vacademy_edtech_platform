package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;

/**
 * The open learner institute-details routes return a learner's institute view (batches and
 * sessions) for any {@code userId}. The learner app always calls them signed in, for the
 * signed-in learner. Staged by {@link OpenRouteGuard}: an anonymous caller, or one asking
 * about another user, is logged and, when enforcing, refused.
 *
 * <p>An interceptor rather than a check in the controller: those handlers are
 * {@code @Cacheable}, so a cache hit would skip a check placed inside them.
 */
@Configuration
public class LearnerDetailsRouteGuard implements WebMvcConfigurer, HandlerInterceptor {

    static final String[] ROUTES = {
            "/admin-core-service/learner/v1/details/**",
            "/admin-core-service/learner/v1/details-without-batches/**",
    };

    private final OpenRouteGuard guard;

    public LearnerDetailsRouteGuard(OpenRouteGuard guard) {
        this.guard = guard;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(ROUTES);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = pattern != null ? pattern.toString().replace("/admin-core-service", "") : "/learner/v1/details";
        String institute = instituteOf(request);
        String userId = request.getParameter("userId");

        Object attr = request.getAttribute("user");
        CustomUserDetails caller = attr instanceof CustomUserDetails details ? details : guard.signedInUser();
        if (caller == null) {
            if (guard.isInternalClient(request)) {
                return true;
            }
            guard.refuseOrLog(route, "anonymous", institute);
            return true;
        }
        if (userId != null && !userId.equals(caller.getUserId())) {
            guard.refuseOrLog(route, "other_user", institute);
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static String instituteOf(HttpServletRequest request) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (vars instanceof Map<?, ?> map && map.get("instituteId") != null) {
            return String.valueOf(map.get("instituteId"));
        }
        String ids = request.getParameter("instituteIds");
        if (ids != null && !ids.contains(",")) {
            return ids;
        }
        return request.getParameter("instituteId");
    }
}
