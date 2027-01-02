package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * {@link CallerRouteRules#CHANGES} against the routes the controllers of this service declare: every
 * pattern names a route that exists, no route a learner's page or an open page uses is among them, and
 * none of them is declared without a method, for then a GET would reach it and a GET is not asked about.
 */
class StaffChangesRouteTableTest {

    private static final String BASE = "/admin-core-service";

    /** "METHOD /path" of every declared route, without the service's prefix; ANY where no method is declared. */
    private static final Set<String> ROUTES = new TreeSet<>();
    private static final AntPathMatcher PATHS = new AntPathMatcher();
    private static final CallerRouteRules RULES = new CallerRouteRules(mock(InstituteAccessValidator.class),
            mock(RecordInstituteResolver.class), mock(GuardianAccessGuard.class), "enforce");

    @BeforeAll
    static void readTheControllers() throws Exception {
        ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        for (BeanDefinition found : scan.findCandidateComponents("vacademy.io.admin_core_service")) {
            Class<?> controller = Class.forName(found.getBeanClassName(), false, StaffChangesRouteTableTest.class.getClassLoader());
            RequestMapping type = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                List<String> methods = mapping.method().length == 0 ? List.of("ANY")
                        : Arrays.stream(mapping.method()).map(Enum::name).toList();
                for (String prefix : paths(type)) {
                    for (String path : paths(mapping)) {
                        String whole = ("/" + prefix + "/" + path).replaceAll("/+", "/").replaceAll("/$", "");
                        if (whole.startsWith(BASE)) {
                            methods.forEach(name -> ROUTES.add(name + " " + whole.substring(BASE.length())));
                        }
                    }
                }
            }
        }
        assertTrue(ROUTES.size() > 2000, "the controllers were read: " + ROUTES.size());
    }

    private static List<String> paths(RequestMapping mapping) {
        return mapping == null || mapping.path().length == 0 ? List.of("") : List.of(mapping.path());
    }

    private static String path(String route) {
        return route.substring(route.indexOf(' ') + 1);
    }

    private static boolean isChange(String route) {
        return RULES.isChange(route.substring(0, route.indexOf(' ')), path(route));
    }

    @Test
    @DisplayName("every pattern names at least one route that changes something, every exception one that exists")
    void noPatternIsEmpty() {
        for (String area : CallerRouteRules.CHANGES) {
            assertTrue(ROUTES.stream().anyMatch(route -> isChange(route) && PATHS.match(area, path(route))), area);
        }
        for (String exception : CallerRouteRules.NOT_CHANGES) {
            assertTrue(ROUTES.stream().anyMatch(route -> !route.startsWith("GET ") && PATHS.match(exception, path(route))
                    && CallerRouteRules.CHANGES.stream().anyMatch(area -> PATHS.match(area, path(route)))), exception);
        }
    }

    @Test
    @DisplayName("no route for learners, for people without a login or for our own services is among them")
    void noOtherPersonsRoute() {
        Set<String> others = ROUTES.stream().filter(StaffChangesRouteTableTest::isChange)
                .filter(route -> path(route).matches("(?i).*/(open|public|internal|webhook|callback|learner|my)(/.*)?"))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of(), others);
    }

    @Test
    @DisplayName("a route it names is declared with its methods; without them a GET would reach it unasked")
    void noSecondDoor() {
        Set<String> both = ROUTES.stream().filter(route -> route.startsWith("ANY ") && isChange(route))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of(), both);
    }

    @Test
    @DisplayName("no route is in two of the lists, so each follows one switch")
    void oneSwitchPerRoute() {
        Set<String> twice = ROUTES.stream().filter(StaffChangesRouteTableTest::isChange)
                .filter(route -> CallerRouteRules.STAFF.stream().anyMatch(area -> PATHS.match(area, path(route)))
                        || CallerRouteRules.PERSON.stream().anyMatch(rule -> PATHS.match(rule.route(), path(route))))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of(), twice);
    }
}
