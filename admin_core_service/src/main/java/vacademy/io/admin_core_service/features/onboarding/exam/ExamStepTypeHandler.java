package vacademy.io.admin_core_service.features.onboarding.exam;

import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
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

import java.util.Map;

/**
 * Finished by a result at or above the pass mark. Below it, staff decide: let the person through
 * with a reason, give another attempt, or end the onboarding.
 */
@Component
@RequiredArgsConstructor
public class ExamStepTypeHandler implements OnboardingStepTypeHandler {

    static final String LET_THROUGH = "let_through";
    static final String REASON = "reason";

    private final ApplicationEventPublisher eventPublisher;

    @Override
    public boolean supports(String stepType) {
        return OnboardingStepTypeEnum.EXAM.name().equalsIgnoreCase(stepType);
    }

    /** Registration is a call to another service, so it waits until the step before this one is saved. */
    @Override
    public void onEnter(OnboardingStepInstance stepInstance, OnboardingStep step) {
        if (ExamStepConfig.of(step).online()) eventPublisher.publishEvent(new ExamStepEntered(stepInstance.getId()));
    }

    @Override
    public boolean awaitsLearner(OnboardingStepInstance stepInstance, OnboardingStep step) {
        ExamStepConfig config = ExamStepConfig.of(step);
        return config.online() && ExamResult.NOT_TAKEN.equals(ExamResult.state(config, StepData.read(stepInstance)));
    }

    @Override
    public OnboardingStepInstanceStatus onSubmit(OnboardingStepInstance stepInstance, OnboardingStep step,
                                                 Map<String, Object> payload, String actorRoleKey,
                                                 String actorUserId, boolean requireComplete) {
        if (OnboardingRoleKey.isFamily(actorRoleKey)) {
            throw new ForbiddenException("This step finishes when your result is ready.");
        }
        if (!requireComplete) return OnboardingStepInstanceStatus.IN_PROGRESS;
        ObjectNode data = StepData.read(stepInstance);
        if (ExamResult.passed(ExamStepConfig.of(step), data)) return OnboardingStepInstanceStatus.COMPLETED;

        if (payload == null || !"true".equalsIgnoreCase(String.valueOf(payload.get(LET_THROUGH)))) {
            throw new InvalidRequestException("There is no passing result for this exam yet.");
        }
        String reason = StepData.note(payload.get(REASON));
        if (reason == null) throw new InvalidRequestException("Give a reason for letting this person through.");
        data.put(ExamResult.REASON, reason);
        StepData.write(stepInstance, data);
        return OnboardingStepInstanceStatus.COMPLETED;
    }
}
