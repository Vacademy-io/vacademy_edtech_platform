package vacademy.io.admin_core_service.features.applications.step;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.service.EnrolService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandler;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.List;
import java.util.Map;

/** Makes the person a student of one batch. Everything asked of them comes before this step. */
@Component
@RequiredArgsConstructor
public class EnrolStepTypeHandler implements OnboardingStepTypeHandler {

    static final String BATCH = "package_session_id";
    static final String FEE_PLAN = "fee_plan_id";
    static final String FEE_OPTIONS = "fee_option_ids";
    static final String ELECTIVES = "elective_subject_ids";

    private final EnrolService enrolService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public boolean supports(String stepType) {
        return OnboardingStepTypeEnum.ENROL.name().equalsIgnoreCase(stepType);
    }

    @Override
    public void onEnter(OnboardingStepInstance stepInstance, OnboardingStep step) {
        eventPublisher.publishEvent(new EnrolStepEntered(stepInstance.getId()));
    }

    @Override
    public boolean awaitsLearner(OnboardingStepInstance stepInstance, OnboardingStep step) {
        return false;
    }

    @Override
    public OnboardingStepInstanceStatus onSubmit(OnboardingStepInstance stepInstance, OnboardingStep step,
                                                 Map<String, Object> payload, String actorRoleKey,
                                                 String actorUserId, boolean requireComplete) {
        if (OnboardingRoleKey.isFamily(actorRoleKey)) throw new ForbiddenException("The institute finishes this step.");
        if (!requireComplete) return OnboardingStepInstanceStatus.IN_PROGRESS;
        String batchId = payload == null || payload.get(BATCH) == null ? null : String.valueOf(payload.get(BATCH));
        if (!StringUtils.hasText(batchId)) throw new InvalidRequestException("Choose the batch they join.");
        Object plan = payload.get(FEE_PLAN);
        List<String> options = payload.get(FEE_OPTIONS) instanceof java.util.Collection<?> chosen
                ? chosen.stream().map(String::valueOf).toList() : List.of();
        List<String> electives = payload.get(ELECTIVES) instanceof java.util.Collection<?> picked
                ? picked.stream().map(String::valueOf).toList() : List.of();
        enrolService.enrol(stepInstance, batchId, plan == null ? null : String.valueOf(plan), options, electives, actorUserId);
        return OnboardingStepInstanceStatus.COMPLETED;
    }
}
