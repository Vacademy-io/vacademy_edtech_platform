package vacademy.io.admin_core_service.features.onboarding.payment;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandler;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Map;

/**
 * A fee on the way through a flow (registration, prospectus, exam, seat booking...). The step
 * is finished by the money arriving; the one other way through is staff letting the person off,
 * which needs a reason.
 */
@Component
@RequiredArgsConstructor
public class PaymentStepTypeHandler implements OnboardingStepTypeHandler {

    static final String WAIVE = "waive";
    static final String REASON = "reason";
    static final int MAX_REASON = 500;

    /** The charge service reaches back into onboarding through the workflow engine. */
    private final ObjectProvider<OnboardingPaymentService> paymentService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public boolean supports(String stepType) {
        return OnboardingStepTypeEnum.PAYMENT.name().equalsIgnoreCase(stepType);
    }

    /** Not raised here: creating an invoice can fail, and must not undo the step before this one. */
    @Override
    public void onEnter(OnboardingStepInstance stepInstance, OnboardingStep step) {
        eventPublisher.publishEvent(new PaymentStepEntered(stepInstance.getId()));
    }

    @Override
    public void onSkip(OnboardingStepInstance stepInstance, OnboardingStep step, String reason, String actorUserId) {
        paymentService.getObject().cancelOpenCharges(stepInstance.getId(), "Skipped: " + reason, actorUserId);
    }

    @Override
    public Integer defaultDueInDays(OnboardingStep step) {
        return PaymentStepConfig.of(step).dueInDays();
    }

    @Override
    public OnboardingStepInstanceStatus onSubmit(OnboardingStepInstance stepInstance, OnboardingStep step,
                                                 Map<String, Object> payload, String actorRoleKey,
                                                 String actorUserId, boolean requireComplete) {
        if (!requireComplete) return OnboardingStepInstanceStatus.IN_PROGRESS;
        if (paymentService.getObject().isPaid(stepInstance.getId())) return OnboardingStepInstanceStatus.COMPLETED;

        if (payload == null || !"true".equalsIgnoreCase(String.valueOf(payload.get(WAIVE)))) {
            throw new InvalidRequestException("This payment has not been received yet.");
        }
        if (OnboardingRoleKey.STUDENT.name().equals(actorRoleKey) || OnboardingRoleKey.PARENT.name().equals(actorRoleKey)) {
            throw new ForbiddenException("Only staff can waive a payment.");
        }
        Object raw = payload.get(REASON);
        String reason = raw == null ? "" : String.valueOf(raw).trim();
        if (!StringUtils.hasText(reason)) {
            throw new InvalidRequestException("Give a reason for waiving this payment.");
        }
        if (reason.length() > MAX_REASON) reason = reason.substring(0, MAX_REASON);
        paymentService.getObject().cancelOpenCharges(stepInstance.getId(), "Waived: " + reason, actorUserId);
        stepInstance.setSkipReason(reason);
        return OnboardingStepInstanceStatus.COMPLETED;
    }
}
