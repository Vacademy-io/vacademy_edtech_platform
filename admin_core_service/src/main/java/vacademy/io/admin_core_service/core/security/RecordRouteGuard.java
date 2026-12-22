package vacademy.io.admin_core_service.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Routes that name a record and no institute: a signed-in caller must belong to an institute the
 * record is of. {@link NamedInstituteGuard} covers routes that name the institute itself.
 *
 * <p>A record whose institute cannot be told (it does not exist, carries none, or the lookup
 * failed) is let through to the route, with a line in the log. {@code security.record-route.mode}:
 * {@code log} (RECORD_ROUTE_WOULD_REFUSE) | {@code enforce} (default, 403) | {@code off}.
 */
@Configuration
public class RecordRouteGuard implements WebMvcConfigurer, HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RecordRouteGuard.class);
    private static final String BASE = "/admin-core-service";

    private final NamedInstituteGuard members;
    private final RecordInstituteResolver records;
    private final String mode;
    private final AntPathMatcher paths = new AntPathMatcher();
    /** Pattern with the record as {id} -> its institutes. The first match decides. */
    private final Map<String, Function<String, List<String>>> routes = new LinkedHashMap<>();
    private final Cache<String, List<String>> known = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5)).maximumSize(50_000).build();

    public RecordRouteGuard(NamedInstituteGuard members, RecordInstituteResolver records,
                            @Value("${security.record-route.mode:enforce}") String mode) {
        this.members = members;
        this.records = records;
        this.mode = mode == null ? "enforce" : mode.trim().toLowerCase(Locale.ROOT);
        Function<String, List<String>> audience = id -> records.ofAudiences(List.of(id));
        Function<String, List<String>> batch = id -> records.ofPackageSessions(List.of(id));
        routes.put("/v1/audience/lead/{id:[0-9a-f-]{36}}/**", records::ofAudienceResponse);
        routes.put("/v1/audience/campaign/{id:[0-9a-f-]{36}}/**", audience);
        routes.put("/v1/lead-followup/{id:[0-9a-f-]{36}}", records::ofAudienceResponse);
        routes.put("/timeline/v1/student/{id}/**", records::ofPerson);
        routes.put("/v1/applicant/parent/{id}", records::ofPerson);
        routes.put("/v1/applicant/{id}/stages", records::ofApplicant);
        routes.put("/v1/invoices/{id:[0-9a-f-]{36}}/**", records::ofInvoice);
        routes.put("/v1/counselor-pool/by-audience/{id}", audience);
        routes.put("/v1/counselor-pool/{id:[0-9a-f-]{36}}/**", records::ofCounselorPool);
        routes.put("/institute/template/v1/{id:[0-9a-f-]{36}}", records::ofTemplate);
        routes.put("/slide/v1/get-slides/{id}", records::ofChapter);
        routes.put("/course/v1/copy-lineage/{id}", batch);
        routes.put("/enrollment-policy/package-session/{id}/**", batch);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(BASE + "/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("off".equals(mode) || HttpMethod.OPTIONS.matches(request.getMethod())
                || !(request.getAttribute("user") instanceof CustomUserDetails user)) {
            return true;
        }
        // The path is compared in its decoded form, the form the handler mapping uses.
        String decoded = DecodedRequestPath.of(request);
        if (decoded == null) {
            // A path that cannot be read names no route, so it is not one this rule leaves alone.
            boolean enforce = "enforce".equals(mode);
            log.info("{} route={}:unreadable user={}", enforce ? "RECORD_ROUTE_REFUSED" : "RECORD_ROUTE_WOULD_REFUSE",
                    request.getMethod(), InstituteAccessValidator.logId(user.getUserId()));
            if (enforce) {
                throw new ForbiddenException("Access denied: the path of this request cannot be read");
            }
            return true;
        }
        if (!decoded.startsWith(BASE)) {
            return true;
        }
        String path = decoded.substring(BASE.length());
        if (path.startsWith("/timeline/v1/events") || path.equals("/timeline/v1/journey")) {
            String type = request.getParameter("type");
            String kind = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
            // The kind of record is part of the route's name: an answer is remembered for that kind only.
            check(request, user, "/timeline/v1/*?type=" + kind, request.getParameter("typeId"), timeline(kind));
        } else if (path.startsWith("/live-sessions/provider/meeting/")) {
            check(request, user, "/live-sessions/provider/meeting/*", request.getParameter("scheduleId"),
                    records::ofLiveSessionSchedule);
        } else {
            for (Map.Entry<String, Function<String, List<String>>> route : routes.entrySet()) {
                if (paths.match(route.getKey(), path)) {
                    String id = paths.extractUriTemplateVariables(route.getKey(), path).get("id");
                    // The person themself, and a parent asking about themself.
                    if (!user.getUserId().equals(id)) {
                        check(request, user, route.getKey(), id, route.getValue());
                    }
                    break;
                }
            }
        }
        return true;
    }

    /** The record a timeline belongs to; null for a type not covered here. */
    private Function<String, List<String>> timeline(String kind) {
        return switch (kind) {
            case "AUDIENCE_RESPONSE" -> records::ofAudienceResponse;
            case "USER_LEAD_PROFILE" -> records::ofLeadProfile;
            case "STUDENT", "LEAD" -> id -> {
                List<String> person = records.ofPerson(id);
                return person.isEmpty() ? records.ofAudienceResponse(id) : person;
            };
            case "APPLICANT" -> records::ofApplicant;
            default -> null;
        };
    }

    private void check(HttpServletRequest request, CustomUserDetails user, String route, String id,
                       Function<String, List<String>> lookup) {
        if (lookup == null || !StringUtils.hasText(id)) {
            return;
        }
        List<String> institutes;
        try {
            institutes = known.get(route + "|" + id, key -> lookup.apply(id).stream().filter(StringUtils::hasText).toList());
        } catch (RuntimeException e) {
            log.warn("RECORD_ROUTE_LOOKUP_FAILED route={} error={}", route, e.getClass().getSimpleName());
            return;
        }
        if (institutes == null || institutes.isEmpty()) {
            log.info("RECORD_ROUTE_UNRESOLVED route={} id={}", route, InstituteAccessValidator.logId(id));
            return;
        }
        if (institutes.stream().anyMatch(institute -> members.isMember(user, institute))) {
            return;
        }
        boolean enforce = "enforce".equals(mode);
        log.info("{} route={}:{} user={} institute={}", enforce ? "RECORD_ROUTE_REFUSED" : "RECORD_ROUTE_WOULD_REFUSE",
                request.getMethod(), route, InstituteAccessValidator.logId(user.getUserId()),
                InstituteAccessValidator.logId(institutes.get(0)));
        if (enforce) {
            throw new ForbiddenException("Access denied: this record belongs to another institute");
        }
    }
}
