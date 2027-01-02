package vacademy.io.admin_core_service.features.onboarding.documents;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandler;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Papers to hand in. Finished when every required one is in and, where asked for, approved. */
@Component
@RequiredArgsConstructor
public class DocumentsStepTypeHandler implements OnboardingStepTypeHandler {

    private final OnboardingStepDocumentRepository documentRepository;

    @Override
    public boolean supports(String stepType) {
        return OnboardingStepTypeEnum.DOCUMENTS.name().equalsIgnoreCase(stepType);
    }

    @Override
    public boolean awaitsLearner(OnboardingStepInstance stepInstance, OnboardingStep step) {
        DocumentsStepConfig config = DocumentsStepConfig.of(step);
        if (!config.needsReview()) return true;
        Map<String, OnboardingStepDocument> handedIn = live(stepInstance.getId());
        return config.papers().stream().filter(DocumentsStepConfig.Paper::isNeeded)
                .map(p -> handedIn.get(p.getKey()))
                .anyMatch(d -> d == null || OnboardingStepDocument.SENT_BACK.equals(d.getStatus()));
    }

    @Override
    public OnboardingStepInstanceStatus onSubmit(OnboardingStepInstance stepInstance, OnboardingStep step,
                                                 Map<String, Object> payload, String actorRoleKey,
                                                 String actorUserId, boolean requireComplete) {
        if (!requireComplete) return OnboardingStepInstanceStatus.IN_PROGRESS;
        List<String> waitingFor = waitingFor(DocumentsStepConfig.of(step), live(stepInstance.getId()));
        if (!waitingFor.isEmpty()) {
            throw new InvalidRequestException("Still needed: " + String.join(", ", waitingFor));
        }
        return OnboardingStepInstanceStatus.COMPLETED;
    }

    /** Names of the papers that keep the step open. */
    static List<String> waitingFor(DocumentsStepConfig config, Map<String, OnboardingStepDocument> handedIn) {
        return config.papers().stream().filter(p -> {
            if (!p.isNeeded()) return false;
            OnboardingStepDocument d = handedIn.get(p.getKey());
            return d == null || OnboardingStepDocument.SENT_BACK.equals(d.getStatus())
                    || (config.needsReview() && !OnboardingStepDocument.APPROVED.equals(d.getStatus()));
        }).map(DocumentsStepConfig.Paper::getName).toList();
    }

    Map<String, OnboardingStepDocument> live(String stepInstanceId) {
        return documentRepository.findByStepInstanceIdAndStatusNot(stepInstanceId, OnboardingStepDocument.REPLACED)
                .stream().collect(Collectors.toMap(OnboardingStepDocument::getDocumentKey, Function.identity(), (a, b) -> a));
    }
}
