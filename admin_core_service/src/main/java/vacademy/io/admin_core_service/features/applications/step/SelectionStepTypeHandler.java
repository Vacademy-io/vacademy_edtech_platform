package vacademy.io.admin_core_service.features.applications.step;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.dto.ChoiceDTO;
import vacademy.io.admin_core_service.features.applications.dto.SelectionDTO;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;
import vacademy.io.admin_core_service.features.applications.entity.Decision;
import vacademy.io.admin_core_service.features.applications.service.ApplicationDecisions;
import vacademy.io.admin_core_service.features.applications.service.ApplicationReader;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.repository.IntakeRepository;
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
import java.util.Optional;

/** Waits until a place is offered and taken. Staff decide on the merit list; the family answers here. */
@Component
@RequiredArgsConstructor
public class SelectionStepTypeHandler implements OnboardingStepTypeHandler {

    static final String CHOICE = "choice_id";
    static final String ACCEPT = "accept";

    private final ApplicationDecisions decisions;
    private final ApplicationReader reader;
    private final IntakeRepository intakes;

    @Override
    public boolean supports(String stepType) {
        return OnboardingStepTypeEnum.SELECTION.name().equalsIgnoreCase(stepType);
    }

    @Override
    public boolean awaitsLearner(OnboardingStepInstance stepInstance, OnboardingStep step) {
        return decisions.ofRun(stepInstance.getOnboardingInstanceId()).stream()
                .flatMap(a -> decisions.choicesOf(a.getId()).stream())
                .anyMatch(c -> c.isOpenOffer(ApplicationReader.today()));
    }

    @Override
    public OnboardingStepInstanceStatus onSubmit(OnboardingStepInstance stepInstance, OnboardingStep step,
                                                 Map<String, Object> payload, String actorRoleKey,
                                                 String actorUserId, boolean requireComplete) {
        boolean family = OnboardingRoleKey.isFamily(actorRoleKey);
        Optional<AdmissionApplication> application = decisions.ofRun(stepInstance.getOnboardingInstanceId());
        if (application.isEmpty()) {
            if (family) throw new ForbiddenException("The institute finishes this step.");
            return requireComplete ? OnboardingStepInstanceStatus.COMPLETED : OnboardingStepInstanceStatus.IN_PROGRESS;
        }
        String choiceId = payload == null || payload.get(CHOICE) == null ? null : String.valueOf(payload.get(CHOICE));
        boolean declines = payload != null && "false".equalsIgnoreCase(String.valueOf(payload.get(ACCEPT)));
        if (!requireComplete) return OnboardingStepInstanceStatus.IN_PROGRESS;
        if (!StringUtils.hasText(choiceId)) {
            boolean taken = decisions.choicesOf(application.get().getId()).stream()
                    .map(ApplicationChoice::getDecision).anyMatch(d -> d == Decision.ACCEPTED || d == Decision.ENROLLED);
            if (taken) return OnboardingStepInstanceStatus.COMPLETED;
            throw new InvalidRequestException("Choose the course they are taking.");
        }
        if (declines) {
            decisions.decline(application.get(), choiceId);
            return OnboardingStepInstanceStatus.IN_PROGRESS;
        }
        decisions.accept(application.get(), choiceId, family);
        return OnboardingStepInstanceStatus.COMPLETED;
    }

    /** A family is told of offers and waiting lists. Turning somebody down is for the institute to tell them. */
    public SelectionDTO view(OnboardingStepInstance stepInstance, OnboardingStep step, boolean canRespond, boolean forStaff) {
        String message = SelectionStepConfig.of(step).offerMessage();
        AdmissionApplication application = decisions.ofRun(stepInstance.getOnboardingInstanceId()).orElse(null);
        if (application == null) return new SelectionDTO(null, null, message, List.of(), canRespond, false);
        List<ChoiceDTO> choices = reader.choices(List.of(application.getId())).getOrDefault(application.getId(), List.of());
        return new SelectionDTO(intakes.findById(application.getIntakeId()).map(Intake::getName).orElse(null),
                application.getNumber(), message, forStaff ? choices : choices.stream().map(SelectionStepTypeHandler::forFamily).toList(),
                canRespond && OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(stepInstance.getStatus()), true);
    }

    static ChoiceDTO forFamily(ChoiceDTO c) {
        return Decision.NOT_SELECTED.name().equals(c.decision())
                ? new ChoiceDTO(c.id(), c.programmeId(), c.programmeName(), c.levelName(), c.preference(), Decision.PENDING.name(), null, false)
                : c;
    }
}
