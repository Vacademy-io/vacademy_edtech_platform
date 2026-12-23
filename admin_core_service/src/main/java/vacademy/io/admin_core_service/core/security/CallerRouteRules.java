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
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;

/**
 * Two rules for routes that have no check of their own on who is asking:
 *
 * <ul>
 *   <li>{@link #STAFF}: screens of the admin dashboard, for someone who works in the institute.</li>
 *   <li>{@link #PERSON}: one person's records, named in the address: for that person, a parent
 *       linked to them, or staff of an institute they belong to.</li>
 * </ul>
 *
 * <p>{@link NamedInstituteGuard} already keeps callers to their own institutes, and
 * {@link RecordRouteGuard} does it for record ids; these decide between people of one institute.
 *
 * <p>{@code security.caller-rules.mode}: {@code log} writes {@code CALLER_RULE_WOULD_REFUSE} once per
 * caller and route in ten minutes; {@code enforce} (default) answers 403; {@code off} does nothing.
 */
@Configuration
public class CallerRouteRules implements WebMvcConfigurer, HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(CallerRouteRules.class);
    private static final String BASE = "/admin-core-service";

    static final List<String> STAFF = List.of(
            "/admin/course-approval/v1/**", "/admin/offline/v1/**", "/admin/offline-access/v1/**",
            "/admin/domain-routing/v1/**", "/admin/learner-portal/v1/**",
            "/common/custom-fields/student-values", "/common/field-mapping/**",
            "/institute/institute_learner-operation/v1/**", "/institute/learner-batch/v1/**",
            "/institute/template/v1/**", "/institute/v1/faculty/**", "/instructor-copilot/v1/**",
            "/learner-credentials/v1/**", "/learner-invitation/create", "/learner-invitation/update",
            "/learner-invitation/update-learner-invitation-status", "/learner-invitation/invitation-details",
            "/learner-invitation/invitation-responses", "/learner-invitation/learner-invitation-detail-by-id",
            "/learner-password-reset/v1/template-config", "/learner-password-reset/v1/link",
            "/learner-password-reset/v1/send",
            "/learner-packages/v1/search-by-user-id", "/learner/info/v1/learner-details",
            "/learner-tracking/activity-log/v1/learner-activity",
            "/learner-tracking/activity-log/assignment-slide/grade",
            "/learner-tracking/activity-log/quiz-slide/save-question-feedback",
            "/lms/v1/**", "/lms-report-setting/**", "/migration/**",
            "/rating/get-source-ratings-admin", "/slide-activity/admin/v1/**", "/tag-management/**",
            "/timeline/v1/**", "/translations/v1/**", "/v1/application/stage", "/v1/automations/**",
            "/v1/counselor-pool/**", "/v1/counsellor-rating/**", "/v1/counsellor-workbench/**",
            "/v1/oauth/meta/**", "/v1/referral-option/**", "/v1/telephony/ai-config/**",
            "/v1/telephony/config/**", "/v1/telephony/numbers/**", "/v1/user-account/**",
            "/v1/workflow/**", "/youtube/**");

    /** Route -> the parameter that names the person. */
    record Person(String route, String parameter) {
    }

    static final List<Person> PERSON = List.of(
            new Person("/documents/v1/**", "userId"), new Person("/folder/v1/**", "userId"),
            new Person("/booking/v1/calendar", "userId"), new Person("/get-sessions/by-user-id", "userId"),
            new Person("/learner-tracking/**", "userId"), new Person("/rating/action/**", "userId"),
            new Person("/scorm/tracking/v1/*/admin/learner-answers", "userId"),
            new Person("/v1/referral-detail/**", "userId"),
            new Person("/institute/v1/certificate/learner/get", "learnerId"));

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final GuardianAccessGuard guardians;
    private final String mode;
    private final AntPathMatcher paths = new AntPathMatcher();
    private final Cache<String, Boolean> logged = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10)).maximumSize(20_000).build();

    public CallerRouteRules(InstituteAccessValidator validator, RecordInstituteResolver records,
                            GuardianAccessGuard guardians, @Value("${security.caller-rules.mode:enforce}") String mode) {
        this.validator = validator;
        this.records = records;
        this.guardians = guardians;
        this.mode = mode == null ? "enforce" : mode.trim().toLowerCase(Locale.ROOT);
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
            // A path that cannot be read names no route, so it is not one these rules leave alone.
            boolean enforce = "enforce".equals(mode);
            log.info("{} rule=path route={}:unreadable user={}", enforce ? "CALLER_RULE_REFUSED" : "CALLER_RULE_WOULD_REFUSE",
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
        String refusal;
        try {
            refusal = refusal(request, user, path);
        } catch (RuntimeException e) {
            // A lookup that failed says nothing about the caller.
            log.warn("CALLER_RULE_LOOKUP_FAILED error={}", e.getClass().getSimpleName());
            return true;
        }
        if (refusal == null) {
            return true;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        // Where no pattern names the route its path does, written as one line of text.
        String route = request.getMethod() + ":" + (pattern == null ? path.replaceAll("[\\p{C}\\p{Z}]+", "_") : pattern);
        boolean enforce = "enforce".equals(mode);
        if (logged.asMap().putIfAbsent(user.getUserId() + "|" + route, Boolean.TRUE) == null) {
            log.info("{} rule={} route={} user={} institute={}", enforce ? "CALLER_RULE_REFUSED" : "CALLER_RULE_WOULD_REFUSE",
                    refusal, route, InstituteAccessValidator.logId(user.getUserId()),
                    InstituteAccessValidator.logId(institute(request)));
        }
        if (enforce) {
            throw new ForbiddenException("staff".equals(refusal) ? "Only staff of this institute can do this"
                    : "You can only open your own records");
        }
        return true;
    }

    /** "staff" or "person" when that rule refuses the caller; null when neither does. */
    String refusal(HttpServletRequest request, CustomUserDetails user, String path) {
        for (Person rule : PERSON) {
            String person = paths.match(rule.route(), path) ? request.getParameter(rule.parameter()) : null;
            if (StringUtils.hasText(person) && !person.equals(user.getUserId())) {
                return mayOpen(request, user, person) ? null : "person";
            }
        }
        for (String area : STAFF) {
            if (paths.match(area, path)) {
                String institute = institute(request);
                return isStaff(user, institute) || isStaffInToken(request, institute) ? null : "staff";
            }
        }
        return null;
    }

    private boolean mayOpen(HttpServletRequest request, CustomUserDetails user, String person) {
        String named = institute(request);
        List<String> theirs = records.ofPerson(person);
        // Someone on record nowhere (a teacher's calendar, a new lead): staff of the institute in use.
        Set<String> institutes = theirs.isEmpty() && named != null ? Set.of(named) : Set.copyOf(theirs);
        return institutes.stream().anyMatch(institute -> isStaff(user, institute) || isStaffInToken(request, institute))
                || guardians.isLinkedChild(user, person);
    }

    private boolean isStaff(CustomUserDetails user, String institute) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        if (!StringUtils.hasText(institute)) {
            return validator.isStaffPrincipal(user);
        }
        return validator.isStaffOfInstitute(user, institute);
    }

    /**
     * The roles in the signed token, which hold for every institute. The loaded roles are only
     * those of the {@code clientId} header, and some screens do not send it. No institute named:
     * staff of any.
     */
    private static boolean isStaffInToken(HttpServletRequest request, String institute) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return false;
        }
        Object authorities;
        try {
            authorities = JwtService.parseSignedClaims(header.substring(7)).get("authorities");
        } catch (RuntimeException e) {
            return false;
        }
        return staffIn(authorities, institute);
    }

    static boolean staffIn(Object authorities, String institute) {
        return authorities instanceof Map<?, ?> map && map.entrySet().stream()
                .filter(entry -> !StringUtils.hasText(institute) || institute.equals(entry.getKey()))
                .anyMatch(entry -> entry.getValue() instanceof Map<?, ?> held
                        && held.get("roles") instanceof Collection<?> roles
                        && roles.stream().anyMatch(CallerRouteRules::isStaffRole));
    }

    private static boolean isStaffRole(Object role) {
        return role != null && StringUtils.hasText(role.toString())
                && !Set.of("STUDENT", "PARENT", "GUARDIAN").contains(role.toString().trim().toUpperCase(Locale.ROOT))
                && !InstituteAccessValidator.isCommerceRoleName(role.toString());
    }

    private static String institute(HttpServletRequest request) {
        for (String name : List.of("instituteId", "institute_id")) {
            if (StringUtils.hasText(request.getParameter(name))) {
                return request.getParameter(name);
            }
        }
        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> path
                && path.get("instituteId") != null) {
            return path.get("instituteId").toString();
        }
        String header = request.getHeader("clientId");
        return StringUtils.hasText(header) ? header : null;
    }
}
