package vacademy.io.admin_core_service.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpMethod;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A signed-in caller may name only an institute they belong to, on every route: in the path, the
 * query or the body ({@code instituteId}). Routes keep their own, stricter checks; this one is
 * here for a route that has none, including ones added later.
 *
 * <p>Membership is {@link InstituteAccessValidator#requireInstituteMemberOrSuperAdmin}, from the
 * principal alone. When that does not say so (the learner app calls some routes without
 * {@code clientId}; a person may work in two institutes), their own role rows decide: one
 * auth-service call, kept for five minutes. An unreadable answer is not a membership. Open, public and service-to-service routes are left out, and so is
 * a request without a signed-in user.
 *
 * <p>{@code security.named-institute.mode}: {@code log} writes
 * {@code NAMED_INSTITUTE_WOULD_REFUSE}, once per caller and route in ten minutes; {@code enforce}
 * (default) answers 403; {@code off} does nothing.
 */
@ControllerAdvice
public class NamedInstituteGuard extends RequestBodyAdviceAdapter implements HandlerInterceptor, WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(NamedInstituteGuard.class);
    private static final Set<String> NAMES = Set.of("instituteId", "institute_id", "instituteIds", "institute_ids");
    private static final int MAX_ITEMS = 200;
    /** A branch opened by staff of its parent institute: the route checks that link itself. */
    private static final Set<String> CHECKED_BY_ROUTE =
            Set.of("/admin-core-service/institute/v1/details-non-batches/{instituteId}");

    private final InstituteAccessValidator validator;
    private final ObjectProvider<AuthService> authService;
    private final String mode;
    private final Cache<String, Set<String>> memberships = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5)).maximumSize(50_000).build();
    private final Map<Class<?>, Optional<Method>> readers = new ConcurrentHashMap<>();
    private final Map<Class<?>, Optional<Method>> listReaders = new ConcurrentHashMap<>();
    private final Cache<String, Boolean> logged = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10)).maximumSize(20_000).build();

    public NamedInstituteGuard(InstituteAccessValidator validator, ObjectProvider<AuthService> authService,
                               @Value("${security.named-institute.mode:enforce}") String mode) {
        this.validator = validator;
        this.authService = authService;
        this.mode = mode == null ? "enforce" : mode.trim().toLowerCase(java.util.Locale.ROOT);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/admin-core-service/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!applies(request)) {
            return true;
        }
        Set<String> named = new LinkedHashSet<>();
        NAMES.forEach(name -> {
            String[] values = request.getParameterValues(name);
            if (values != null) {
                named.addAll(java.util.Arrays.asList(values));
            }
        });
        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> path) {
            NAMES.forEach(name -> add(named, path.get(name)));
        }
        check(request, named, "address");
        return true;
    }

    @Override
    public boolean supports(MethodParameter parameter, Type targetType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        return !"off".equals(mode);
    }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage input, MethodParameter parameter, Type targetType,
                                Class<? extends HttpMessageConverter<?>> converterType) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && applies(attributes.getRequest())) {
            Set<String> named = new LinkedHashSet<>();
            if (body instanceof Collection<?> items) {
                items.stream().limit(MAX_ITEMS).forEach(item -> read(named, item));
            } else {
                read(named, body);
            }
            check(attributes.getRequest(), named, "body");
        }
        return body;
    }

    private boolean applies(HttpServletRequest request) {
        if ("off".equals(mode) || HttpMethod.OPTIONS.matches(request.getMethod())
                || !(request.getAttribute("user") instanceof CustomUserDetails)) {
            return false;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern != null && CHECKED_BY_ROUTE.contains(pattern.toString())) {
            return false;
        }
        // The path is read in its decoded form, the form the handler mapping uses. One that cannot
        // be read is on none of the routes left out here.
        String path = DecodedRequestPath.of(request);
        return path == null
                || (!path.contains("/open/") && !path.contains("/public/") && !path.contains("/internal/"));
    }

    private void read(Set<String> named, Object item) {
        if (item instanceof Map<?, ?> map) {
            NAMES.forEach(name -> add(named, map.get(name)));
            return;
        }
        if (item == null || item.getClass().getName().startsWith("java.")) {
            return;
        }
        readers.computeIfAbsent(item.getClass(), NamedInstituteGuard::reader).ifPresent(method -> addFrom(named, item, method));
        listReaders.computeIfAbsent(item.getClass(), NamedInstituteGuard::listReader).ifPresent(method -> addFrom(named, item, method));
    }

    private static void addFrom(Set<String> named, Object item, Method method) {
        try {
            add(named, method.invoke(item));
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.debug("institute of {} could not be read", item.getClass().getSimpleName());
        }
    }

    private static Optional<Method> reader(Class<?> type) {
        return method(type, String.class, "getInstituteId", "instituteId");
    }

    private static Optional<Method> listReader(Class<?> type) {
        return method(type, Collection.class, "getInstituteIds", "instituteIds");
    }

    private static Optional<Method> method(Class<?> type, Class<?> returns, String... names) {
        for (String name : names) {
            try {
                Method method = type.getMethod(name);
                if (returns.isAssignableFrom(method.getReturnType())) {
                    method.trySetAccessible();
                    return Optional.of(method);
                }
            } catch (NoSuchMethodException e) {
                // the next name
            }
        }
        return Optional.empty();
    }

    private static void add(Set<String> named, Object value) {
        if (value instanceof String text) {
            named.add(text);
        } else if (value instanceof Collection<?> several) {
            several.stream().limit(MAX_ITEMS).forEach(one -> add(named, one));
        }
    }

    /** Whether the caller is a member of this institute (or a platform super admin). */
    boolean isMember(CustomUserDetails user, String institute) {
        try {
            validator.requireInstituteMemberOrSuperAdmin(user, institute);
            return true;
        } catch (RuntimeException e) {
            return belongs(user.getUserId(), institute);
        }
    }

    private boolean belongs(String userId, String institute) {
        if (!StringUtils.hasText(userId)) {
            return false;
        }
        try {
            Set<String> own = memberships.getIfPresent(userId);
            if (own == null) {
                own = new LinkedHashSet<>();
                for (Map<String, String> row : authService.getObject().getRoleMembershipsStrict(userId)) {
                    String status = row.get("status");
                    if (("ACTIVE".equals(status) || "INVITED".equals(status)) && row.get("institute_id") != null) {
                        own.add(row.get("institute_id"));
                    }
                }
                memberships.put(userId, own);
            }
            return own.contains(institute);
        } catch (RuntimeException e) {
            log.warn("NAMED_INSTITUTE_LOOKUP_FAILED user={} error={}", InstituteAccessValidator.logId(userId),
                    e.getClass().getSimpleName());
            return false;
        }
    }

    private void check(HttpServletRequest request, Set<String> named, String where) {
        CustomUserDetails user = (CustomUserDetails) request.getAttribute("user");
        for (String institute : named) {
            if (!StringUtils.hasText(institute)) {
                continue;
            }
            try {
                validator.requireInstituteMemberOrSuperAdmin(user, institute);
            } catch (RuntimeException e) {
                if (belongs(user.getUserId(), institute)) {
                    continue;
                }
                boolean enforce = "enforce".equals(mode);
                Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                String route = request.getMethod() + ":" + (pattern != null ? pattern : "unknown");
                String reason = !StringUtils.hasText(request.getHeader("clientId")) ? "no_client_id"
                        : institute.equals(request.getHeader("clientId")) ? "no_role_there" : "other_institute";
                if (logged.asMap().putIfAbsent(user.getUserId() + route + reason, Boolean.TRUE) == null) {
                    log.info("{} route={} user={} institute={} reason={} in={}",
                            enforce ? "NAMED_INSTITUTE_REFUSED" : "NAMED_INSTITUTE_WOULD_REFUSE", route,
                            InstituteAccessValidator.logId(user.getUserId()),
                            InstituteAccessValidator.logId(institute), reason, where);
                }
                if (enforce) {
                    throw new ForbiddenException("Access denied: user does not belong to this institute");
                }
            }
        }
    }
}
