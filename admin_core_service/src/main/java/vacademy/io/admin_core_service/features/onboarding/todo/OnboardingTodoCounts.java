package vacademy.io.admin_core_service.features.onboarding.todo;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record OnboardingTodoCounts(long all, long mine, long noOwner, long overdue) {
}
