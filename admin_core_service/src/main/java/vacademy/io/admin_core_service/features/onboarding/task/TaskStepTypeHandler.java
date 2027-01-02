package vacademy.io.admin_core_service.features.onboarding.task;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandler;
import vacademy.io.admin_core_service.features.onboarding.steptype.StepData;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Work for staff. The family only sees that the institute is on it. */
@Component
public class TaskStepTypeHandler implements OnboardingStepTypeHandler {

    static final String DONE = "done";
    static final String NOTE = "note";

    @Override
    public boolean supports(String stepType) {
        return OnboardingStepTypeEnum.TASK.name().equalsIgnoreCase(stepType);
    }

    @Override
    public boolean awaitsLearner(OnboardingStepInstance stepInstance, OnboardingStep step) {
        return false;
    }

    @Override
    public OnboardingStepInstanceStatus onSubmit(OnboardingStepInstance stepInstance, OnboardingStep step,
                                                 Map<String, Object> payload, String actorRoleKey,
                                                 String actorUserId, boolean requireComplete) {
        if (OnboardingRoleKey.isFamily(actorRoleKey)) throw new ForbiddenException("Only staff can do this step.");
        ObjectNode data = StepData.read(stepInstance);
        if (payload != null && payload.get(DONE) instanceof Collection<?> ticked) {
            ArrayNode done = data.putArray(DONE);
            ticked.stream().map(String::valueOf).distinct().limit(TaskStepConfig.MAX_ITEMS).forEach(done::add);
        }
        if (payload != null && payload.containsKey(NOTE)) data.put(NOTE, StepData.note(payload.get(NOTE)));
        StepData.write(stepInstance, data);
        if (!requireComplete) return OnboardingStepInstanceStatus.IN_PROGRESS;

        Set<String> done = done(data);
        List<String> left = TaskStepConfig.of(step).items().stream()
                .filter(i -> !done.contains(i.key())).map(TaskStepConfig.Item::label).toList();
        if (!left.isEmpty()) throw new InvalidRequestException("Still to do: " + String.join(", ", left));
        return OnboardingStepInstanceStatus.COMPLETED;
    }

    public OnboardingTaskDTO view(OnboardingStepInstance stepInstance, OnboardingStep step, boolean canEdit) {
        TaskStepConfig config = TaskStepConfig.of(step);
        ObjectNode data = StepData.read(stepInstance);
        Set<String> done = done(data);
        return new OnboardingTaskDTO(stepInstance.getId(), step.getStepName(), stepInstance.getStatus(), config.instructions(),
                config.items().stream().map(i -> new OnboardingTaskDTO.Item(i.key(), i.label(), done.contains(i.key()))).toList(),
                StepData.text(data, NOTE), canEdit);
    }

    private static Set<String> done(ObjectNode data) {
        Set<String> out = new HashSet<>();
        data.path(DONE).forEach(n -> out.add(n.asText()));
        return out;
    }
}
