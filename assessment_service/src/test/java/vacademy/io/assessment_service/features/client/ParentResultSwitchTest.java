package vacademy.io.assessment_service.features.client;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Parents switch of Settings → Assessment → Notifications ({@code resultNotifications.parents}).
 * Default ON, so an institute that never saw the switch keeps telling parents as before.
 */
class ParentResultSwitchTest {

    @Test
    void onlyAnExplicitFalseTurnsTheParentsOff() {
        assertThat(AdminCoreServiceClient.parentsOn(Map.of("parents", false))).isFalse();
        assertThat(AdminCoreServiceClient.parentsOn(Map.of("parents", true))).isTrue();
    }

    @Test
    void absentNullOrUnreadableReadsAsOn() {
        assertThat(AdminCoreServiceClient.parentsOn(Map.of())).isTrue();
        assertThat(AdminCoreServiceClient.parentsOn(null)).isTrue();
        Map<String, Object> nullValue = new HashMap<>();
        nullValue.put("parents", null);
        assertThat(AdminCoreServiceClient.parentsOn(nullValue)).isTrue();
        assertThat(AdminCoreServiceClient.parentsOn(Map.of("parents", "no"))).isTrue();
        assertThat(AdminCoreServiceClient.parentsOn(Map.of("roles", Map.of("STUDENT", false)))).isTrue();
    }
}
