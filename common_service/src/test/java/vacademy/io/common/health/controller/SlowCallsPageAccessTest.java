package vacademy.io.common.health.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.health.service.HealthDiagnosticsService;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The slow calls page answers our own services, and from outside only platform admins. */
class SlowCallsPageAccessTest {

    private static BaseHealthController controller() {
        BaseHealthController controller = new BaseHealthController() {
        };
        controller.healthService = new HealthDiagnosticsService() {
            @Override
            public Map<String, Object> getSlowQuerySummary(int recentLimit) {
                return Map.of("asked", recentLimit);
            }
        };
        return controller;
    }

    @Test
    void ourOwnServicesAreAnswered() {
        FakeRequest inside = new FakeRequest("GET", "/x/health/slow-queries");
        assertEquals(Map.of("asked", 100), controller().slowQueries(inside.proxy(), 5_000).getBody());
    }

    @Test
    void fromOutsideOnlyPlatformAdmins() {
        FakeRequest outside = new FakeRequest("GET", "/x/health/slow-queries").header("X-Forwarded-For", "203.0.113.7");
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(VacademyException.class,
                () -> controller().slowQueries(outside.proxy(), 20)).getStatus());

        outside.attributes.put("user", new CustomUserDetails());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(VacademyException.class,
                () -> controller().slowQueries(outside.proxy(), 20)).getStatus());
    }
}
