package vacademy.io.admin_core_service.features.onboarding.service;

import vacademy.io.admin_core_service.features.applications.step.SelectionStepConfig;
import vacademy.io.admin_core_service.features.onboarding.documents.DocumentsStepConfig;
import vacademy.io.admin_core_service.features.onboarding.exam.ExamStepConfig;
import vacademy.io.admin_core_service.features.onboarding.interview.InterviewStepConfig;
import vacademy.io.admin_core_service.features.onboarding.task.TaskStepConfig;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.payment.PaymentStepConfig;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Arrays;
import java.util.Map;

/** Refuses a step nobody could ever finish: an unknown type, a fee with no amount, no documents. */
final class OnboardingStepConfigRules {

    private OnboardingStepConfigRules() {
    }

    static void requireValid(String stepType, Map<String, Object> config) {
        OnboardingStepTypeEnum type = Arrays.stream(OnboardingStepTypeEnum.values())
                .filter(t -> t.name().equalsIgnoreCase(stepType)).findFirst()
                .orElseThrow(() -> new InvalidRequestException("Unknown step type: " + stepType));
        switch (type) {
            case PAYMENT -> PaymentStepConfig.requireValid(config);
            case DOCUMENTS -> DocumentsStepConfig.requireValid(config);
            case TASK -> TaskStepConfig.requireValid(config);
            case EXAM -> ExamStepConfig.requireValid(config);
            case INTERVIEW -> InterviewStepConfig.requireValid(config);
            case SELECTION -> SelectionStepConfig.requireValid(config);
            case FORM, ENROL -> { }
        }
    }
}
