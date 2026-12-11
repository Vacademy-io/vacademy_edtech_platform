package vacademy.io.admin_core_service.features.onboarding.owner;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandler;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Puts a name and a date on a step when someone reaches it. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnboardingStepOwners {

    public static final String NONE = "NONE";
    public static final String PERSON = "PERSON";
    /** Whoever the person's lead is assigned to. */
    public static final String COUNSELLOR = "COUNSELLOR";
    public static final Set<String> RULES = Set.of(NONE, PERSON, COUNSELLOR);

    private final UserLeadProfileRepository leadProfileRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final AuthService authService;

    public void onEnter(OnboardingInstance instance, OnboardingStep step, OnboardingStepInstance stepInstance,
                        OnboardingStepTypeHandler handler) {
        String owner = null;
        try {
            owner = owner(instance, step, handler);
        } catch (Exception e) {
            log.warn("onboarding.owner_unresolved stepId={}: {}", step.getId(), e.getMessage());
        }
        Integer days = step.getDueInDays() != null ? step.getDueInDays()
                : handler == null ? null : handler.defaultDueInDays(step);
        stepInstance.setOwnerUserId(owner);
        stepInstance.setDueAt(days == null ? null
                : Date.from(stepInstance.getEnteredAt().toInstant().plus(Duration.ofDays(days))));
    }

    /** Told once the step is saved, so a rolled back change never tells anybody. */
    public void announce(OnboardingStepInstance stepInstance, String actorUserId) {
        if (StringUtils.hasText(stepInstance.getOwnerUserId())
                && !Objects.equals(stepInstance.getOwnerUserId(), actorUserId)) {
            eventPublisher.publishEvent(new StepOwnerSet(stepInstance.getId(), stepInstance.getOwnerUserId()));
        }
    }

    /** By user id; somebody who cannot be looked up is missing from the answer. */
    public Map<String, String> names(Collection<String> userIds) {
        List<String> ids = userIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        try {
            return authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(ids)).stream()
                    .filter(u -> u.getFullName() != null)
                    .collect(Collectors.toMap(UserDTO::getId, UserDTO::getFullName, (a, b) -> a));
        } catch (Exception e) {
            log.warn("onboarding.owner_names_failed: {}", e.getMessage());
            return Map.of();
        }
    }

    private String owner(OnboardingInstance instance, OnboardingStep step, OnboardingStepTypeHandler handler) {
        if (PERSON.equals(step.getOwnerRule())) return step.getOwnerUserId();
        if (COUNSELLOR.equals(step.getOwnerRule())) {
            return leadProfileRepository.findByUserIdAndInstituteId(instance.getSubjectUserId(), instance.getInstituteId())
                    .map(UserLeadProfile::getAssignedCounselorId).filter(StringUtils::hasText).orElse(null);
        }
        return handler == null ? null : handler.defaultOwner(step);
    }
}
