package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.MethodMetadata;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Which of the routes under {@code /live-sessions/} the staff list of {@link CallerRouteRules}
 * covers, over the routes the controllers of this service declare.
 */
class LiveSessionStaffRoutesTest {

    private static final String AREA = "/admin-core-service/live-sessions/";

    private static final List<String> MADE_FROM_A_RECORDING = List.of(
            "GET /admin-core-service/live-sessions/schedule/{scheduleId}/recording/{recordingId}/assessments",
            "GET /admin-core-service/live-sessions/schedule/{scheduleId}/recording/{recordingId}/transcribe",
            "POST /admin-core-service/live-sessions/recording/{recordingId}/assessment/{artifactId}/publish",
            "POST /admin-core-service/live-sessions/schedule/{scheduleId}/recording/{recordingId}/create-assessment",
            "POST /admin-core-service/live-sessions/schedule/{scheduleId}/recording/{recordingId}/study-notes",
            "POST /admin-core-service/live-sessions/schedule/{scheduleId}/recording/{recordingId}/transcribe");

    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final CustomUserDetails learner = user("learner");
    private final CustomUserDetails teacher = user("teacher");

    private static CustomUserDetails user(String id) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(id);
        return user;
    }

    private boolean passes(String mode, CustomUserDetails user, String route) {
        String[] parts = route.split(" ");
        MockHttpServletRequest request = new MockHttpServletRequest(parts[0], parts[1].replaceAll("\\{[^}]+}", "id-1"));
        request.setAttribute("user", user);
        request.addHeader("clientId", "a");
        try {
            return new CallerRouteRules(validator, mock(RecordInstituteResolver.class), mock(GuardianAccessGuard.class),
                    mode).preHandle(request, new MockHttpServletResponse(), new Object());
        } catch (ForbiddenException e) {
            assertEquals("Only staff of this institute can do this", e.getMessage());
            return false;
        }
    }

    @Test
    @DisplayName("of all routes under /live-sessions/ the list covers the six over what is made from a recording")
    void theSixAndNoOther() {
        TreeSet<String> routes = routes();
        // The scan sees the callback of the same controller and the routes of the other controllers.
        assertTrue(routes.contains("POST " + AREA + "transcription/callback"));
        assertTrue(routes.contains("POST " + AREA + "provider/meeting/recording/init-upload"));
        assertTrue(routes.contains("POST " + AREA + "provider/meeting/recording/complete"));
        assertTrue(routes.contains("GET " + AREA + "provider/meeting/recordings"));
        assertTrue(routes.contains("POST " + AREA + "content/link"));
        assertTrue(routes.size() > 50, "routes found: " + routes.size());

        when(validator.isStaffOfInstitute(teacher, "a")).thenReturn(true);
        List<String> forStaff = routes.stream().filter(route -> !passes("enforce", learner, route)).toList();
        assertEquals(MADE_FROM_A_RECORDING, forStaff);
        for (String route : routes) {
            assertTrue(passes("enforce", teacher, route), route);
            assertTrue(passes("log", learner, route), route);
            assertTrue(passes("off", learner, route), route);
        }
    }

    @Test
    @DisplayName("each of the two patterns is needed, and neither matches a route of another controller")
    void theTwoPatterns() {
        AntPathMatcher paths = new AntPathMatcher();
        List<String> patterns = CallerRouteRules.STAFF.stream().filter(p -> p.startsWith("/live-sessions/")).toList();
        assertEquals(List.of("/live-sessions/schedule/*/recording/**", "/live-sessions/recording/*/assessment/*/publish"),
                patterns);
        List<List<String>> matched = patterns.stream().map(pattern -> routes().stream().filter(route -> paths.match(
                "/admin-core-service" + pattern, route.substring(route.indexOf(' ') + 1))).toList()).toList();
        List<String> byDate = new ArrayList<>(MADE_FROM_A_RECORDING);
        byDate.removeIf(route -> route.endsWith("/publish"));
        assertEquals(List.of(byDate, MADE_FROM_A_RECORDING.stream().filter(r -> r.endsWith("/publish")).toList()), matched);
    }

    /** "METHOD /path" of every handler the controllers declare under {@link #AREA}. */
    private static TreeSet<String> routes() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        scanner.addIncludeFilter(new AnnotationTypeFilter(org.springframework.stereotype.Controller.class));
        TreeSet<String> routes = new TreeSet<>();
        for (BeanDefinition definition : scanner.findCandidateComponents("vacademy.io.admin_core_service")) {
            AnnotationMetadata controller = ((AnnotatedBeanDefinition) definition).getMetadata();
            List<String> bases = paths(controller.getAnnotationAttributes(RequestMapping.class.getName()));
            // Every mapping annotation is a @RequestMapping: read merged, with the method it stands for.
            for (MethodMetadata handler : controller.getAnnotatedMethods(RequestMapping.class.getName())) {
                Map<String, Object> mapping = handler.getAnnotationAttributes(RequestMapping.class.getName());
                RequestMethod[] methods = (RequestMethod[]) mapping.get("method");
                for (String base : bases) {
                    for (String path : paths(mapping)) {
                        String full = base + path;
                        for (String method : methods.length == 0 ? List.of("ANY")
                                : Arrays.stream(methods).map(Enum::name).toList()) {
                            if (full.startsWith(AREA)) {
                                routes.add(method + " " + full);
                            }
                        }
                    }
                }
            }
        }
        return routes;
    }

    private static List<String> paths(Map<String, Object> mapping) {
        List<String> paths = mapping == null ? List.of()
                : List.of(((String[]) mapping.get("path")).length > 0 ? (String[]) mapping.get("path")
                        : (String[]) mapping.get("value"));
        return paths.isEmpty() ? List.of("") : paths;
    }
}
