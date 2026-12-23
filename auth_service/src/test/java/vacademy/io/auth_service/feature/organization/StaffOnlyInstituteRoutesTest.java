package vacademy.io.auth_service.feature.organization;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.core.annotation.AnnotatedElementUtils;
import vacademy.io.auth_service.feature.analytics.controller.UserActivityAnalyticsController;
import vacademy.io.auth_service.feature.institute.controller.InstituteSettingsController;
import vacademy.io.auth_service.feature.organization.controller.OrganizationTeamController;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.exceptions.VacademyException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Every route of these controllers asks the guard, so one added later without a check fails here. */
class StaffOnlyInstituteRoutesTest {

    /** These refuse nobody under their setting's default, so none of them stands in for the staff check. */
    private static final Set<String> RULES_WITH_A_SETTING =
            Set.of("requireTeamAdmin", "requireCanJoinTeam", "requireDeviceLimitInRange");

    @TestFactory
    Stream<DynamicTest> everyRouteRefusesSomeoneWhoDoesNotWorkThere() {
        UserAccountAccessGuard refusing = Mockito.mock(UserAccountAccessGuard.class, call -> {
            if (RULES_WITH_A_SETTING.contains(call.getMethod().getName())) {
                return null;
            }
            throw new VacademyException(HttpStatus.FORBIDDEN, "refused");
        });
        UserActivityAnalyticsController analytics = new UserActivityAnalyticsController();
        InstituteSettingsController settings = new InstituteSettingsController();
        for (Object c : new Object[] { analytics, settings }) {
            ReflectionTestUtils.setField(c, "accessGuard", refusing);
        }
        OrganizationTeamController teams = Mockito.mock(OrganizationTeamController.class, Mockito.CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(teams, "accessGuard", refusing);
        Class<?> service = ReflectionTestUtils.getField(teams, "service") == null
                ? field(OrganizationTeamController.class, "service") : null;
        ReflectionTestUtils.setField(teams, "service", Mockito.mock((Class<?>) service, Mockito.RETURNS_DEEP_STUBS));
        return Stream.of(new Object[] { analytics, UserActivityAnalyticsController.class },
                        new Object[] { settings, InstituteSettingsController.class },
                        new Object[] { teams, OrganizationTeamController.class })
                .flatMap(c -> Arrays.stream(((Class<?>) c[1]).getDeclaredMethods())
                        .filter(m -> AnnotatedElementUtils.hasAnnotation(m, RequestMapping.class))
                        .map(m -> DynamicTest.dynamicTest(((Class<?>) c[1]).getSimpleName() + "." + m.getName(),
                                () -> assertRefused(c[0], m))));
    }

    private static Class<?> field(Class<?> type, String name) {
        try {
            return type.getDeclaredField(name).getType();
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertRefused(Object controller, Method method) {
        Object[] args = Arrays.stream(method.getParameterTypes()).map(t -> {
            if (t == String.class) return "x";
            if (t == int.class) return 1;
            if (t == Map.class) return Map.of("institute_id", "x", "max_active_sessions", 1);
            return Mockito.mock((Class<?>) t);
        }).toArray();
        InvocationTargetException e = assertThrows(InvocationTargetException.class, () -> method.invoke(controller, args));
        assertInstanceOf(VacademyException.class, e.getCause());
        assertEquals(HttpStatus.FORBIDDEN, ((VacademyException) e.getCause()).getStatus());
    }
}
