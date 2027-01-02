package vacademy.io.admin_core_service.features.content_scope;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.content_scope.dto.LearnerLoginGrantsDTO;
import vacademy.io.admin_core_service.features.content_scope.service.LearnerLoginGrants;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Only a switch an admin saved as true allows a role to work with learners' logins. */
class LearnerLoginGrantsTest {

    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    private final LearnerLoginGrants grants = new LearnerLoginGrants(settings);

    private LearnerLoginGrantsDTO with(Object teacher, Object roles) {
        when(settings.getSettingByInstituteIdAndKey("a", "TEACHER_DISPLAY_SETTINGS")).thenReturn(teacher);
        when(settings.getSettingByInstituteIdAndKey("a", "ROLE_DISPLAY_SETTINGS")).thenReturn(roles);
        return grants.of("a");
    }

    private static Map<String, Object> card(Map<String, Object> switches) {
        return Map.of("learnerManagement", switches);
    }

    @Test
    void nothingSavedAllowsNothing() {
        assertEquals(new LearnerLoginGrantsDTO(List.of(), Map.of()), with(null, null));
        assertEquals(new LearnerLoginGrantsDTO(List.of(), Map.of()), with("text", List.of()));
    }

    @Test
    void theOlderScreenSwitchesDoNotCount() {
        assertEquals(new LearnerLoginGrantsDTO(List.of(), Map.of("r1", List.of())),
                with(card(Map.of("allowViewPassword", true, "allowPortalAccess", true)),
                        Map.of("r1", card(Map.of("allowViewPassword", true)))));
    }

    @Test
    void eachSwitchAllowsItsOwnRightAndOnlyWhenTrue() {
        assertEquals(new LearnerLoginGrantsDTO(List.of("view"),
                        Map.of("r1", List.of("edit", "portal"), "r2", List.of(), "r3", List.of())),
                with(card(Map.of("viewLearnerLogins", true, "openLearnerPortal", false)),
                        Map.of("r1", card(Map.of("allowEditCredentials", true, "openLearnerPortal", true)),
                                "r2", card(Map.of("viewLearnerLogins", "true", "openLearnerPortal", 1)),
                                "r3", Map.of("sidebar", List.of()))));
    }
}
