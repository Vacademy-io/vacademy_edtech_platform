package vacademy.io.admin_core_service.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * A request that changes courses, lessons, prices, invites or pages names records by their id, and so
 * does one of a dashboard screen. The caller must work in an institute each of those records belongs to.
 * {@link CallerRouteRules#CHANGES} and {@link CallerRouteRules#isStaffScreen} say which requests these are;
 * the rules there are about the institute the request is made for, this one is about the records.
 *
 * <p>Ids are read from the address and from the body by {@link OwnRecordIds}. Course content used by
 * several institutes may be changed by staff of any of them. An id that names no record yet passes
 * (the dashboard makes the ids of new lessons), and so does a record with no institute on file. A row
 * that is every institute's is changed by none of them, and a request that cannot be read to its end
 * is treated like one that names another institute's record. Platform super admins pass.
 *
 * <p>{@code security.own-records.mode} (env SECURITY_OWN_RECORDS_MODE): {@code log} (default) writes
 * {@code OWN_RECORD_WOULD_REFUSE}, once per caller, route and kind of record in ten minutes;
 * {@code enforce} answers 403; {@code off} does nothing. A lookup that fails says nothing about the
 * caller: the request goes on and {@code OWN_RECORD_LOOKUP_FAILED} is written, once per route and kind
 * in ten minutes. When the database gave no answer in time, nothing more is asked for that request, so
 * it waits once at most.
 *
 * <p>Dashboard screens have a switch of their own with the same values, {@code security.staff-records.mode}
 * (env SECURITY_STAFF_RECORDS_MODE), and lines that begin with {@code STAFF_RECORD} instead. What
 * {@code security.staff-records.watch} names only writes its line while the mode is {@code enforce}: a route
 * or a kind as in the line, or {@code route:kind}, separated by commas.
 */
@ControllerAdvice
public class OwnRecordsGuard extends RequestBodyAdviceAdapter implements HandlerInterceptor, WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(OwnRecordsGuard.class);
    private static final String BASE = "/admin-core-service";
    /** Ids asked about in one statement, and in one request. */
    static final int STATEMENT_IDS = 200;
    static final int REQUEST_IDS = 10_000;
    /** On a request for which the database gave no answer in time. */
    private static final String NO_ANSWER = OwnRecordsGuard.class.getName() + ".noAnswer";
    private static final String SHARED_ROW = "SHARED_ROW";
    private static final String NOT_READ = "NOT_READ";

    /** The requests one switch decides about, and what their lines begin with. */
    private static final class Part {
        private final String lines;
        private String mode;
        private Set<String> watched = Set.of();

        private Part(String lines, String mode) {
            this.lines = lines;
            set(mode);
        }

        private void set(String value) {
            String asked = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
            mode = "off".equals(asked) || "enforce".equals(asked) ? asked : "log";
        }

        private boolean isOff() {
            return "off".equals(mode);
        }

        private boolean refuses(String route, String kind) {
            return "enforce".equals(mode) && !watched.contains(route) && !watched.contains(kind)
                    && !watched.contains(route + ":" + kind);
        }
    }

    /** The path below the service's own, and the part of the rule the request belongs to. */
    private record Asked(String path, Part part) {
    }

    private final InstituteAccessValidator validator;
    private final CallerRouteRules rules;
    private final RecordInstituteResolver records;
    private final Part changes;
    private final Part screens = new Part("STAFF_RECORD", "log");
    private final OwnRecordIds ids = new OwnRecordIds(new AntPathMatcher());
    /** Institutes found for a record; one without any is asked about each time. */
    private final Cache<String, Set<String>> found = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5)).maximumSize(50_000).build();
    private final Cache<String, Boolean> logged = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10)).maximumSize(20_000).build();

    public OwnRecordsGuard(InstituteAccessValidator validator, CallerRouteRules rules, RecordInstituteResolver records,
                           @Value("${security.own-records.mode:log}") String mode) {
        this.validator = validator;
        this.rules = rules;
        this.records = records;
        this.changes = new Part("OWN_RECORD", mode);
        log.info("security.own-records.mode={}", changes.mode);
    }

    @Value("${security.staff-records.mode:log}")
    void setScreensMode(String mode) {
        screens.set(mode);
        log.info("security.staff-records.mode={}", screens.mode);
    }

    @Value("${security.staff-records.watch:}")
    void setScreensWatched(String names) {
        screens.watched = Arrays.stream(StringUtils.commaDelimitedListToStringArray(names)).map(String::trim)
                .filter(StringUtils::hasText).collect(Collectors.toUnmodifiableSet());
        if (!screens.watched.isEmpty()) {
            log.info("security.staff-records.watch: {} only written, not refused: {}", screens.watched.size(),
                    String.join(", ", screens.watched));
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(BASE + "/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Asked asked = asked(request);
        if (asked != null) {
            Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            check(request, asked.part(), () -> ids.inAddress(asked.path(), request.getParameterMap(),
                    variables instanceof Map<?, ?> named ? named : Map.of()), "address");
        }
        return true;
    }

    @Override
    public boolean supports(MethodParameter parameter, Type targetType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        return !changes.isOff() || !screens.isOff();
    }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage input, MethodParameter parameter, Type targetType,
                                Class<? extends HttpMessageConverter<?>> converterType) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            Asked asked = asked(attributes.getRequest());
            if (asked != null) {
                check(attributes.getRequest(), asked.part(), () -> ids.inBody(asked.path(), body), "body");
            }
        }
        return body;
    }

    /** What this rule asks of a signed-in request; null when it is not about this one. */
    private Asked asked(HttpServletRequest request) {
        if (changes.isOff() && screens.isOff() || !(request.getAttribute("user") instanceof CustomUserDetails user)) {
            return null;
        }
        String decoded = DecodedRequestPath.of(request);
        if (decoded == null || !decoded.startsWith(BASE)) {
            return null;
        }
        String path = decoded.substring(BASE.length());
        Part part = rules.isChange(request.getMethod(), path) ? changes
                : rules.isStaffScreen(request.getMethod(), path) ? screens : null;
        return part == null || part.isOff() || validator.isPlatformSuperAdmin(user) ? null : new Asked(path, part);
    }

    private void check(HttpServletRequest request, Part part, Supplier<OwnRecordIds.Found> read, String where) {
        CustomUserDetails user = (CustomUserDetails) request.getAttribute("user");
        OwnRecordIds.Found named = read(request, part, read);
        Map<String, Boolean> works = new LinkedHashMap<>();
        int asked = 0;
        boolean complete = named.complete();
        for (Map.Entry<InstituteRecord, Set<String>> kind : named.records().entrySet()) {
            List<String> askedOfKind = kind.getValue().stream().limit(Math.max(0, REQUEST_IDS - asked)).toList();
            complete &= askedOfKind.size() == kind.getValue().size();
            asked += askedOfKind.size();
            if (request.getAttribute(NO_ANSWER) != null) {
                continue;
            }
            Map<String, Set<String>> others;
            try {
                others = ofOthers(request, user, kind.getKey(), askedOfKind, works);
            } catch (RuntimeException e) {
                failed(request, part, kind.getKey().name(), e);
                if (e instanceof DataAccessResourceFailureException || e instanceof QueryTimeoutException) {
                    request.setAttribute(NO_ANSWER, Boolean.TRUE);
                }
                continue;
            }
            if (!others.isEmpty()) {
                boolean shared = others.values().stream().allMatch(Set::isEmpty);
                refuse(request, part, user, shared ? SHARED_ROW : kind.getKey().name(), others, where);
            }
        }
        for (String shared : named.sharedRows()) {
            refuse(request, part, user, SHARED_ROW, Map.of(shared, Set.of()), where);
        }
        if (!complete) {
            refuse(request, part, user, NOT_READ, Map.of("", Set.of()), where);
        }
    }

    /** The ids in the request; a request whose ids cannot be read is one that was not read to its end. */
    private OwnRecordIds.Found read(HttpServletRequest request, Part part, Supplier<OwnRecordIds.Found> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            failed(request, part, "ids", e);
            return new OwnRecordIds.Found(Map.of(), Set.of(), false);
        }
    }

    private void failed(HttpServletRequest request, Part part, String kind, RuntimeException e) {
        String route = route(request);
        if (logged.asMap().putIfAbsent("failed|" + route + "|" + kind, Boolean.TRUE) == null) {
            log.warn("{}_LOOKUP_FAILED route={} kind={} error={}", part.lines, route, kind, e.getClass().getSimpleName());
        }
    }

    /** Of these records, those that belong to institutes the caller does not work in, or to every institute. */
    private Map<String, Set<String>> ofOthers(HttpServletRequest request, CustomUserDetails user, InstituteRecord kind,
                                              List<String> recordIds, Map<String, Boolean> works) {
        Map<String, Set<String>> known = new LinkedHashMap<>();
        List<String> unknown = new ArrayList<>();
        for (String id : recordIds) {
            Set<String> institutes = found.getIfPresent(kind + ":" + id);
            if (institutes == null) {
                unknown.add(id);
            } else {
                known.put(id, institutes);
            }
        }
        known.putAll(ask(kind, unknown));
        Map<String, Set<String>> others = new LinkedHashMap<>();
        known.forEach((id, institutes) -> {
            if (!mayChange(request, user, kind, institutes, works)) {
                others.put(id, institutes);
            }
        });
        // An answer kept from before may be out of date: a course has just been shared with this institute.
        List<String> kept = others.keySet().stream().filter(id -> !unknown.contains(id)).toList();
        ask(kind, kept).forEach((id, institutes) -> {
            if (mayChange(request, user, kind, institutes, works)) {
                others.remove(id);
            } else {
                others.put(id, institutes);
            }
        });
        return others;
    }

    private boolean mayChange(HttpServletRequest request, CustomUserDetails user, InstituteRecord kind,
                              Set<String> institutes, Map<String, Boolean> works) {
        return institutes.isEmpty() ? !kind.isEveryonesWithoutInstitute()
                : institutes.stream().anyMatch(of -> worksIn(request, user, of, works));
    }

    private Map<String, Set<String>> ask(InstituteRecord kind, List<String> recordIds) {
        Map<String, Set<String>> answer = new LinkedHashMap<>();
        for (int from = 0; from < recordIds.size(); from += STATEMENT_IDS) {
            answer.putAll(records.institutesOf(kind, recordIds.subList(from, Math.min(recordIds.size(), from + STATEMENT_IDS))));
        }
        answer.forEach((id, institutes) -> {
            if (!institutes.isEmpty()) {
                found.put(kind + ":" + id, Set.copyOf(institutes));
            }
        });
        return answer;
    }

    private boolean worksIn(HttpServletRequest request, CustomUserDetails user, String institute, Map<String, Boolean> works) {
        return works.computeIfAbsent(institute, of -> rules.worksIn(request, user, of));
    }

    private void refuse(HttpServletRequest request, Part part, CustomUserDetails user, String kind,
                        Map<String, Set<String>> others, String where) {
        String route = route(request);
        boolean enforce = part.refuses(route, kind);
        if (logged.asMap().putIfAbsent(user.getUserId() + "|" + route + "|" + kind, Boolean.TRUE) == null) {
            Collection<String> owners = new LinkedHashSet<>();
            others.values().forEach(owners::addAll);
            log.info("{}_{} route={} kind={} user={} institute={} owner={} record={} records={} in={}",
                    part.lines, enforce ? "REFUSED" : "WOULD_REFUSE", route, kind,
                    InstituteAccessValidator.logId(user.getUserId()),
                    InstituteAccessValidator.logId(validator.clientInstituteId()),
                    owners.isEmpty() ? "none" : InstituteAccessValidator.logId(owners.iterator().next()),
                    InstituteAccessValidator.logId(others.keySet().iterator().next()), others.size(), where);
        }
        if (enforce) {
            throw new ForbiddenException(switch (kind) {
                case SHARED_ROW -> "Access denied: every institute uses this, so it cannot be changed";
                case NOT_READ -> "Access denied: this request names too many records, or one that cannot be read";
                default -> "Access denied: this record belongs to another institute";
            });
        }
    }

    private static String route(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return request.getMethod() + ":" + (pattern != null && StringUtils.hasText(pattern.toString()) ? pattern : "unknown");
    }
}
