package vacademy.io.admin_core_service.features.onboarding.todo;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.Date;

/** One open step waiting on somebody. waitingOn is STAFF or FAMILY. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record OnboardingTodoDTO(String stepInstanceId, String onboardingInstanceId, String stepId, String stepName,
                                String stepType, boolean isOptional, String flowId, String flowName,
                                String personUserId, String personName, String ownerUserId, String ownerName,
                                Date enteredAt, Date dueAt, boolean overdue, String waitingOn, boolean canEdit) {
}
