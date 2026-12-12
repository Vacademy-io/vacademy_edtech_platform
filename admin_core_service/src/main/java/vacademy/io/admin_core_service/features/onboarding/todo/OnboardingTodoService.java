package vacademy.io.admin_core_service.features.onboarding.todo;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.owner.OnboardingStepOwners;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingFlowRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingRoleAccessResolutionService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Every open step in an institute that the caller may work on, whoever's onboarding it belongs to. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnboardingTodoService {

    private static final Set<String> SCOPES = Set.of("ALL", "MINE", "NO_OWNER", "OVERDUE");
    private static final int MAX_PAGE_SIZE = 50;

    private final OnboardingStepInstanceRepository stepInstanceRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final OnboardingStepRepository stepRepository;
    private final OnboardingFlowRepository flowRepository;
    private final OnboardingRoleAccessResolutionService roleAccess;
    private final OnboardingStepInstanceService stepInstanceService;
    private final OnboardingStepOwners owners;

    public Page<OnboardingTodoDTO> list(CustomUserDetails user, String instituteId, String scope, String flowId,
                                        int pageNo, int pageSize) {
        if (!SCOPES.contains(scope)) throw new InvalidRequestException("Unknown list: " + scope);
        Reach reach = reach(user, instituteId);
        Date now = new Date();
        Page<OnboardingStepInstance> page = stepInstanceRepository.findWaiting(instituteId, reach.everything(),
                user.getUserId(), reach.stepIds(), scope, now, blankToNull(flowId),
                PageRequest.of(Math.max(pageNo, 0), Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE)));

        List<OnboardingStepInstance> rows = page.getContent();
        Map<String, OnboardingInstance> instances = byId(instanceRepository.findAllById(
                ids(rows, OnboardingStepInstance::getOnboardingInstanceId)), OnboardingInstance::getId);
        Map<String, OnboardingStep> steps = byId(stepRepository.findAllById(
                ids(rows, OnboardingStepInstance::getStepId)), OnboardingStep::getId);
        Map<String, OnboardingFlow> flows = byId(flowRepository.findAllById(
                ids(instances.values(), OnboardingInstance::getFlowId)), OnboardingFlow::getId);
        Map<String, String> names = owners.names(Stream.concat(
                rows.stream().map(OnboardingStepInstance::getOwnerUserId),
                instances.values().stream().map(OnboardingInstance::getEffectiveSubjectUserId)).toList());

        return page.map(si -> {
            OnboardingInstance instance = instances.get(si.getOnboardingInstanceId());
            OnboardingStep step = steps.get(si.getStepId());
            OnboardingFlow flow = flows.get(instance.getFlowId());
            boolean family = waitsOnFamily(si, step);
            return new OnboardingTodoDTO(si.getId(), instance.getId(), step.getId(), step.getStepName(), step.getStepType(),
                    Boolean.TRUE.equals(step.getIsOptional()), instance.getFlowId(), flow == null ? null : flow.getName(),
                    instance.getEffectiveSubjectUserId(), names.get(instance.getEffectiveSubjectUserId()),
                    si.getOwnerUserId(), si.getOwnerUserId() == null ? null : names.get(si.getOwnerUserId()),
                    si.getEnteredAt(), si.getDueAt(), si.getDueAt() != null && si.getDueAt().before(now),
                    family ? "FAMILY" : "STAFF", canEdit(user, instituteId, reach, si, step));
        });
    }

    public OnboardingTodoCounts counts(CustomUserDetails user, String instituteId, String flowId) {
        Reach reach = reach(user, instituteId);
        Object[] row = stepInstanceRepository.countWaiting(instituteId, reach.everything(), user.getUserId(),
                reach.stepIds(), new Date(), blankToNull(flowId)).get(0);
        return new OnboardingTodoCounts(number(row[0]), number(row[1]), number(row[2]), number(row[3]));
    }

    private boolean canEdit(CustomUserDetails user, String instituteId, Reach reach, OnboardingStepInstance si, OnboardingStep step) {
        if (reach.everything() || user.getUserId().equals(si.getOwnerUserId())) return true;
        String role = roleAccess.resolveStaffRoleKeyForStep(user, instituteId, step.getId());
        return role != null && stepInstanceService.isActionableForRole(step, role);
    }

    private boolean waitsOnFamily(OnboardingStepInstance si, OnboardingStep step) {
        try {
            return stepInstanceService.waitsOnFamily(si, step);
        } catch (Exception e) {
            log.warn("onboarding.todo_waiting_on_failed stepInstanceId={}: {}", si.getId(), e.getMessage());
            return false;
        }
    }

    /** stepIds is never empty, as the query needs something to compare with. */
    private record Reach(boolean everything, Collection<String> stepIds) {
    }

    private Reach reach(CustomUserDetails user, String instituteId) {
        Set<String> roles = roleAccess.staffRoles(user, instituteId);
        if (roles.contains(OnboardingRoleKey.ADMIN.name())) return new Reach(true, List.of(""));
        Set<String> stepIds = roleAccess.grantedStepIds(instituteId, roles);
        return new Reach(false, stepIds.isEmpty() ? List.of("") : stepIds);
    }

    private static <T> List<String> ids(Collection<T> rows, Function<T, String> id) {
        return rows.stream().map(id).distinct().toList();
    }

    private static <T> Map<String, T> byId(Collection<T> rows, Function<T, String> id) {
        return rows.stream().collect(Collectors.toMap(id, Function.identity()));
    }

    private static long number(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }
}
