package vacademy.io.admin_core_service.features.onboarding.task;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record OnboardingTaskDTO(String stepInstanceId, String title, String status, String instructions,
                                List<Item> checklist, String note, boolean canEdit) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Item(String key, String label, boolean done) {
    }
}
