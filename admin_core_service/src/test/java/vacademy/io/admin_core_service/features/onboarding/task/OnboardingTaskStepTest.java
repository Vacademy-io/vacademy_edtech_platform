package vacademy.io.admin_core_service.features.onboarding.task;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OnboardingTaskStepTest {

    private final TaskStepTypeHandler handler = new TaskStepTypeHandler();
    private final OnboardingStep step = OnboardingStep.builder().stepName("Set up").stepType("TASK")
            .stepTypeConfig("{\"checklist\":[{\"key\":\"a\",\"label\":\"ID card\"},{\"key\":\"b\",\"label\":\"Bus route\"}]}").build();
    private final OnboardingStepInstance si = OnboardingStepInstance.builder().id("si").status("IN_PROGRESS").build();

    @Test
    void everythingOnTheListHasToBeTickedByStaff() {
        assertThrows(ForbiddenException.class, () -> handler.onSubmit(si, step, Map.of(), "STUDENT", "u", true));
        assertEquals(OnboardingStepInstanceStatus.IN_PROGRESS,
                handler.onSubmit(si, step, Map.of("done", List.of("a"), "note", "Card printed"), "ADMIN", "s", false));
        var left = assertThrows(InvalidRequestException.class, () -> handler.onSubmit(si, step, Map.of(), "ADMIN", "s", true));
        assertTrue(left.getMessage().contains("Bus route") && !left.getMessage().contains("ID card"));
        assertEquals(OnboardingStepInstanceStatus.COMPLETED,
                handler.onSubmit(si, step, Map.of("done", List.of("a", "b")), "ADMIN", "s", true));
        assertEquals("Card printed", handler.view(si, step, true).note());
        assertTrue(handler.view(si, step, true).checklist().stream().allMatch(OnboardingTaskDTO.Item::done));
    }

    @Test
    void itemsNeedNamesAndTheirOwnKeys() {
        assertDoesNotThrow(() -> TaskStepConfig.requireValid(null));
        assertThrows(InvalidRequestException.class, () -> TaskStepConfig.requireValid(
                Map.of("checklist", List.of(Map.of("key", "a", "label", " ")))));
        assertThrows(InvalidRequestException.class, () -> TaskStepConfig.requireValid(
                Map.of("checklist", List.of(Map.of("key", "a", "label", "x"), Map.of("key", "a", "label", "y")))));
    }
}
