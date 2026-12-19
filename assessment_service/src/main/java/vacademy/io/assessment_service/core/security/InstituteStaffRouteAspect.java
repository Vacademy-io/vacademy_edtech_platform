package vacademy.io.assessment_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Runs {@link AssessmentInstituteGuard} before every {@link InstituteStaffRoute} method. */
@Aspect
@Component
public class InstituteStaffRouteAspect {

    private static final ParameterNameDiscoverer NAMES = new DefaultParameterNameDiscoverer();
    private static final SpelExpressionParser PARSER = new SpelExpressionParser();
    private static final Map<String, Expression> PARSED = new ConcurrentHashMap<>();

    private final AssessmentInstituteGuard guard;

    public InstituteStaffRouteAspect(AssessmentInstituteGuard guard) {
        this.guard = guard;
    }

    @Around("@annotation(route)")
    public Object check(ProceedingJoinPoint call, InstituteStaffRoute route) throws Throwable {
        if (guard.isOn()) {
            Method method = ((MethodSignature) call.getSignature()).getMethod();
            CustomUserDetails user = null;
            for (Object arg : call.getArgs()) {
                if (arg instanceof CustomUserDetails u) {
                    user = u;
                }
            }
            HttpServletRequest request =
                    RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes s ? s.getRequest() : null;
            guard.check(routeName(request, method), user, request == null ? null : request.getHeader("clientId"),
                    () -> claimOf(route, method, call.getTarget(), call.getArgs()));
        }
        return call.proceed();
    }

    /** The mapping pattern, never the URL: ids in the path stay out of the log. */
    private static String routeName(HttpServletRequest request, Method method) {
        Object pattern = request == null ? null : request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern == null ? method.getDeclaringClass().getSimpleName() + "." + method.getName()
                : request.getMethod() + pattern;
    }

    static AssessmentInstituteGuard.Claim claimOf(InstituteStaffRoute r, Method method, Object target, Object[] args) {
        MethodBasedEvaluationContext context = new MethodBasedEvaluationContext(target, method, args, NAMES);
        return new AssessmentInstituteGuard.Claim(r.openToParticipants(),
                ids(r.institutes(), context), ids(r.assessments(), context), ids(r.sections(), context),
                ids(r.attempts(), context), ids(r.registrations(), context), ids(r.reattemptRequests(), context),
                ids(r.exportJobs(), context), ids(r.papersRead(), context), ids(r.papersChanged(), context),
                ids(r.questionsUsed(), context), ids(r.questionsChanged(), context));
    }

    private static List<String> ids(String[] expressions, MethodBasedEvaluationContext context) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String expression : expressions) {
            collect(PARSED.computeIfAbsent(expression, PARSER::parseExpression).getValue(context), out);
        }
        return new ArrayList<>(out);
    }

    private static void collect(Object value, Collection<String> out) {
        if (value instanceof Iterable<?> many) {
            many.forEach(v -> collect(v, out));
        } else if (value != null) {
            for (String id : value.toString().split(",")) {
                if (!id.isBlank()) {
                    out.add(id.trim());
                }
            }
        }
    }
}
