package vacademy.io.admin_core_service.features.onboarding.owner;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.List;

/** The bell in the admin app, for whoever a step was just given to. */
@Slf4j
@Component
@RequiredArgsConstructor
public class StepOwnerAlert {

    private final OnboardingStepInstanceRepository stepInstanceRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final OnboardingStepRepository stepRepository;
    private final AuthService authService;
    private final NotificationService notificationService;

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(StepOwnerSet event) {
        try {
            OnboardingStepInstance si = stepInstanceRepository.findById(event.stepInstanceId()).orElseThrow();
            if (!"IN_PROGRESS".equals(si.getStatus())) return;
            OnboardingInstance instance = instanceRepository.findById(si.getOnboardingInstanceId()).orElseThrow();
            OnboardingStep step = stepRepository.findById(si.getStepId()).orElseThrow();
            String person = authService.getUsersFromAuthServiceByUserIds(List.of(instance.getEffectiveSubjectUserId()))
                    .stream().findFirst().map(UserDTO::getFullName).orElse("Someone");
            notificationService.createSystemAlertAnnouncement(instance.getInstituteId(), List.of(event.ownerUserId()),
                    "Onboarding: " + step.getStepName(),
                    person + " is waiting on this step. It is on your onboarding to-do list.",
                    "SYSTEM", "Onboarding", "ADMIN", null);
        } catch (Exception e) {
            log.warn("onboarding.owner_alert_failed stepInstanceId={}: {}", event.stepInstanceId(), e.getMessage());
        }
    }
}
