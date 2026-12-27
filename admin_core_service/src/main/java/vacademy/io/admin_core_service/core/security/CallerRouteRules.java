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
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * Three rules for routes that have no check of their own on who is asking:
 *
 * <ul>
 *   <li>{@link #STAFF}: screens of the admin dashboard, for someone who works in the institute.</li>
 *   <li>{@link #CHANGES}: requests that change what the institute teaches, sells and shows, for
 *       someone who works in it. Reading there is left alone.</li>
 *   <li>{@link #PERSON}: one person's records, named in the address: for that person, a parent
 *       linked to them, or staff of an institute they belong to.</li>
 * </ul>
 *
 * <p>{@link NamedInstituteGuard} already keeps callers to their own institutes, and
 * {@link RecordRouteGuard} does it for record ids; these decide between people of one institute.
 *
 * <p>{@code security.caller-rules.mode}: {@code log} writes {@code CALLER_RULE_WOULD_REFUSE} once per
 * caller and route in ten minutes; {@code enforce} (default) answers 403; {@code off} does nothing.
 * {@link #CHANGES} has a switch of its own with the same three values, {@code security.staff-changes.mode},
 * which is {@code log} unless it is set.
 */
@Configuration
public class CallerRouteRules implements WebMvcConfigurer, HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(CallerRouteRules.class);
    private static final String BASE = "/admin-core-service";

    static final List<String> STAFF = List.of(
            "/admin/course-approval/v1/**", "/admin/offline/v1/**", "/admin/offline-access/v1/**",
            "/admin/domain-routing/v1/**", "/admin/learner-portal/v1/**", "/applicant/v1/enquiry/search",
            "/common/custom-fields/student-values", "/common/field-mapping/**",
            "/institute/institute_learner-operation/v1/**", "/institute/learner-batch/v1/**",
            "/institute/template/v1/**", "/institute/v1/faculty/**", "/instructor-copilot/v1/**",
            "/learner-credentials/v1/**", "/learner-invitation/create", "/learner-invitation/update",
            "/learner-invitation/update-learner-invitation-status",
            "/learner-invitation/update-learner-invitation-response-status", "/learner-invitation/invitation-details",
            "/learner-invitation/invitation-responses", "/learner-invitation/learner-invitation-detail-by-id",
            "/learner-password-reset/v1/template-config", "/learner-password-reset/v1/link",
            "/learner-password-reset/v1/send",
            "/learner-packages/v1/search-by-user-id", "/learner/info/v1/learner-details",
            "/learner-tracking/activity-log/v1/learner-activity",
            "/learner-tracking/activity-log/assignment-slide/grade",
            "/learner-tracking/activity-log/quiz-slide/save-question-feedback",
            "/live-sessions/schedule/*/recording/**", "/live-sessions/recording/*/assessment/*/publish",
            "/lms/v1/**", "/lms-report-setting/**", "/migration/**",
            "/rating/get-source-ratings-admin", "/slide-activity/admin/v1/**",
            "/system-files/v1/access", "/system-files/v1/list", "/tag-management/**",
            "/timeline/v1/**", "/translations/v1/**", "/v1/agent/**", "/v1/application/stage", "/v1/automations/**",
            "/v1/communication/**", "/v1/counselor-pool/**", "/v1/counsellor-rating/**", "/v1/counsellor-workbench/**",
            "/v1/learner-access/**", "/v1/oauth/meta/**", "/v1/referral-option/**", "/v1/telephony/ai-config/**",
            "/v1/telephony/config/**", "/v1/telephony/exotel/**", "/v1/telephony/numbers/**", "/v1/user-account/**",
            "/v1/workflow/**", "/youtube/**");

    /**
     * Courses and their structure, lessons, live classes and bookings, prices, invites, product and website
     * pages, form fields, certificates and the accounts classes are held with. Looked at for every method but
     * GET and HEAD. The last two read with a POST what only the dashboard shows.
     */
    static final List<String> CHANGES = List.of(
            "/booking/v1/**", "/catalouge-batch/v1/**", "/chapter/v1/**", "/common/custom-fields/**",
            "/course/teacher/v1/**", "/course/v1/**", "/course-settings/v1/**", "/discussion/admin/v1/**",
            "/enquiry/link-counselor", "/enquiry/v1/admin/**", "/institute/v1/add-letterhead-file-id",
            "/institute/v1/certificate/update-*", "/institute/v1/certificate/verification-document/**",
            "/level/v1/**", "/live-presenter/v1/**", "/live-sessions/content/**", "/live-sessions/provider/connect/**",
            "/live-sessions/provider/meeting/create", "/live-sessions/provider/meeting/create-for-session",
            "/live-sessions/provider/meeting/provision-now", "/live-sessions/provider/meeting/recordings/**",
            "/live-sessions/v1/**",
            "/package-session/v1/**", "/scorm/v1/**", "/sessions/v1/**", "/slide/**", "/subject/v1/**",
            "/system-files/v1/add", "/system-files/v1/email-assets/add", "/teacher/course-approval/v1/**",
            "/v1/course-catalogue/**", "/v1/enroll-invite/**", "/v1/learner-home/admin/**", "/v1/payment-option/**",
            "/v1/payment-plan/**", "/v1/product-page/**", "/v1/regional-pricing/**", "/vimotion/v1/**",
            "/get-sessions/search", "/institute/institute_learner/stats/users");

    /**
     * Below {@link #CHANGES}, but sent from the learner's pages too: lists read with a POST, a form's file,
     * paying for a class.
     */
    static final List<String> NOT_CHANGES = List.of(
            "/common/custom-fields/register-enroll-request", "/common/custom-fields/upload-file",
            "/live-sessions/v1/payment/**",
            "/subject/v1/subjects-by-ids", "/v1/enroll-invite/by-referral-option-ids",
            "/v1/enroll-invite/get-by-payment-option-ids", "/v1/enroll-invite/get-enroll-invite",
            "/v1/payment-option/get-payment-options", "/v1/payment-plan/markdown/lookup");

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

    private String changesMode = "log";

    /**
     * security.staff-changes.mode (env SECURITY_STAFF_CHANGES_MODE): off, log (default) or enforce for
     * {@link #CHANGES}; any other value is log.
     */
    @Value("${security.staff-changes.mode:log}")
    void setChangesMode(String mode) {
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        changesMode = "off".equals(value) || "enforce".equals(value) ? value : "log";
        log.info("security.staff-changes.mode={}", changesMode);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(BASE + "/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (("off".equals(mode) && "off".equals(changesMode)) || HttpMethod.OPTIONS.matches(request.getMethod())
                || !(request.getAttribute("user") instanceof CustomUserDetails user)) {
            return true;
        }
        // The path is compared in its decoded form, the form the handler mapping uses.
        String decoded = DecodedRequestPath.of(request);
        if (decoded == null) {
            if ("off".equals(mode)) {
                return true;
            }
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
        boolean enforce = "enforce".equals("change".equals(refusal) ? changesMode : mode);
        if (logged.asMap().putIfAbsent(user.getUserId() + "|" + route, Boolean.TRUE) == null) {
            log.info("{} rule={} route={} user={} institute={} selected={}",
                    enforce ? "CALLER_RULE_REFUSED" : "CALLER_RULE_WOULD_REFUSE",
                    refusal, route, InstituteAccessValidator.logId(user.getUserId()),
                    String.join(",", institutes(request).stream().map(InstituteAccessValidator::logId).toList()),
                    InstituteAccessValidator.logId(request.getHeader("clientId")));
        }
        if (enforce) {
            throw new ForbiddenException("person".equals(refusal) ? "You can only open your own records"
                    : "Only staff of this institute can do this");
        }
        return true;
    }

    /** "person", "staff" or "change" when that rule refuses the caller; null when none does. */
    String refusal(HttpServletRequest request, CustomUserDetails user, String path) {
        String refusal = "off".equals(mode) ? null : refusalOfScreens(request, user, path);
        if (refusal == null && !"off".equals(changesMode) && isChange(request.getMethod(), path)
                && !worksInAll(request, user)) {
            return "change";
        }
        return refusal;
    }

    /** True for a request {@link #CHANGES} is about. */
    boolean isChange(String method, String path) {
        return !HttpMethod.GET.matches(method) && !HttpMethod.HEAD.matches(method)
                && CHANGES.stream().anyMatch(area -> paths.match(area, path))
                && NOT_CHANGES.stream().noneMatch(route -> paths.match(route, path));
    }

    /**
     * True for a request to a screen of the admin dashboard: {@link #STAFF}, and the areas only the
     * dashboard uses ({@link StaffOnlyRoutes}). {@link OwnRecordsGuard} asks about the records these name.
     */
    boolean isStaffScreen(String method, String path) {
        return !HttpMethod.OPTIONS.matches(method) && (STAFF.stream().anyMatch(area -> paths.match(area, path))
                || StaffOnlyRoutes.covers(paths, BASE + path));
    }

    private String refusalOfScreens(HttpServletRequest request, CustomUserDetails user, String path) {
        for (Person rule : PERSON) {
            String person = paths.match(rule.route(), path) ? request.getParameter(rule.parameter()) : null;
            if (StringUtils.hasText(person) && !person.equals(user.getUserId())) {
                return mayOpen(request, user, person) ? null : "person";
            }
        }
        for (String area : STAFF) {
            if (paths.match(area, path)) {
                return worksInAll(request, user) ? null : "staff";
            }
        }
        return null;
    }

    private boolean mayOpen(HttpServletRequest request, CustomUserDetails user, String person) {
        List<String> inUse = institutes(request);
        List<String> theirs = records.ofPerson(person);
        // Someone on record nowhere (a teacher's calendar, a new lead): staff of the institute in use.
        Set<String> institutes = Set.copyOf(theirs.isEmpty() ? inUse : theirs);
        return institutes.stream().anyMatch(institute -> worksIn(request, user, institute))
                || guardians.isLinkedChild(user, person);
    }

    /** Staff of each institute the address names; with none named, of any. */
    private boolean worksInAll(HttpServletRequest request, CustomUserDetails user) {
        List<String> named = institutes(request);
        return named.isEmpty() ? worksIn(request, user, null)
                : named.stream().allMatch(institute -> worksIn(request, user, institute));
    }

    /**
     * Staff by the roles in the signed token, or by those loaded for this request. The token is read
     * first: it costs no lookup.
     */
    boolean worksIn(HttpServletRequest request, CustomUserDetails user, String institute) {
        return isStaffInToken(request, user, institute) || isStaff(user, institute);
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
     * The roles in the signed token, which names every institute. The loaded roles are only those of
     * the {@code clientId} header, and some screens do not send it. Where the header names this
     * institute, a role in the token counts while it is among the loaded ones. No institute named:
     * staff of any.
     */
    public static boolean isStaffInToken(HttpServletRequest request, CustomUserDetails user, String institute) {
        String selected = request.getHeader("clientId");
        return staffIn(authoritiesInToken(request), institute, (of, role) -> !of.equals(selected) || holds(user, role));
    }

    /** Whether the signed token lists {@code institute}, with whatever role. */
    public static boolean isListedInToken(HttpServletRequest request, String institute) {
        return authoritiesInToken(request) instanceof Map<?, ?> map && map.containsKey(institute);
    }

    /** The roles by institute in the signed token; null when the request carries none that can be read. */
    private static Object authoritiesInToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        try {
            return JwtService.parseSignedClaims(header.substring(7)).get("authorities");
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** @param stillHeld of an institute and one of the caller's roles there: whether that role counts */
    static boolean staffIn(Object authorities, String institute, BiPredicate<String, String> stillHeld) {
        return authorities instanceof Map<?, ?> map && map.entrySet().stream()
                .filter(entry -> !StringUtils.hasText(institute) || institute.equals(entry.getKey()))
                .anyMatch(entry -> entry.getValue() instanceof Map<?, ?> held
                        && held.get("roles") instanceof Collection<?> roles
                        && roles.stream().anyMatch(role -> isStaffRole(role)
                                && stillHeld.test(String.valueOf(entry.getKey()), role.toString())));
    }

    private static boolean holds(CustomUserDetails user, String role) {
        return user != null && user.getAuthorities() != null && user.getAuthorities().stream().anyMatch(authority -> authority != null
                && authority.getAuthority() != null && authority.getAuthority().trim().equalsIgnoreCase(role.trim()));
    }

    private static boolean isStaffRole(Object role) {
        return role != null && StringUtils.hasText(role.toString())
                && !Set.of("STUDENT", "PARENT", "GUARDIAN").contains(role.toString().trim().toUpperCase(Locale.ROOT))
                && !InstituteAccessValidator.isCommerceRoleName(role.toString());
    }

    /** The institutes the address names, in its parameters and its path; else the one of the clientId header. */
    private static List<String> institutes(HttpServletRequest request) {
        Set<String> named = new LinkedHashSet<>();
        for (String name : List.of("instituteId", "institute_id")) {
            String[] values = request.getParameterValues(name);
            if (values != null) {
                named.addAll(Arrays.asList(values));
            }
        }
        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> path
                && path.get("instituteId") != null) {
            named.add(path.get("instituteId").toString());
        }
        named.removeIf(institute -> !StringUtils.hasText(institute));
        if (named.isEmpty() && StringUtils.hasText(request.getHeader("clientId"))) {
            named.add(request.getHeader("clientId"));
        }
        return List.copyOf(named);
    }
}
