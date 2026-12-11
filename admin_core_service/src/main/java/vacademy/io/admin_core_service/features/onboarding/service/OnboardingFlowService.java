package vacademy.io.admin_core_service.features.onboarding.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.dto.CreateOnboardingFlowRequest;
import vacademy.io.admin_core_service.features.onboarding.dto.UpdateOnboardingFlowRequest;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingFlowStatus;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingFlowRepository;
import vacademy.io.admin_core_service.features.onboarding.autostart.OnboardingFlowRules;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Date;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OnboardingFlowService {

    private final OnboardingFlowRepository onboardingFlowRepository;

    public OnboardingFlow createFlow(String instituteId, String createdByUserId, CreateOnboardingFlowRequest request) {
        if (!StringUtils.hasText(request.getName())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The flow needs a name");
        }
        String startRule = OnboardingFlowRules.toJson(request.getStartRule());
        OnboardingFlow flow = OnboardingFlow.builder()
                .instituteId(instituteId)
                .name(request.getName())
                .description(request.getDescription())
                .status(OnboardingFlowStatus.DRAFT.name())
                .audienceRule(OnboardingFlowRules.toJson(request.getAudienceRule()))
                .startRule(startRule)
                .startMode(startMode(startRule))
                .createdByUserId(createdByUserId)
                .build();
        return onboardingFlowRepository.save(flow);
    }

    public List<OnboardingFlow> listFlows(String instituteId, String status) {
        return StringUtils.hasText(status)
                ? onboardingFlowRepository.findByInstituteIdAndStatus(instituteId, status)
                : onboardingFlowRepository.findByInstituteId(instituteId);
    }

    public OnboardingFlow getFlow(String flowId) {
        return onboardingFlowRepository.findById(flowId)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding flow not found: " + flowId));
    }

    public OnboardingFlow updateFlow(String flowId, UpdateOnboardingFlowRequest request) {
        OnboardingFlow flow = getFlow(flowId);
        if (StringUtils.hasText(request.getName())) flow.setName(request.getName());
        if (request.getDescription() != null) flow.setDescription(request.getDescription());
        if (StringUtils.hasText(request.getStatus())) flow.setStatus(request.getStatus());
        if (request.getAudienceRule() != null) {
            flow.setAudienceRule(OnboardingFlowRules.toJson(request.getAudienceRule()));
        }
        if (request.getStartRule() != null) {
            flow.setStartRule(OnboardingFlowRules.toJson(request.getStartRule()));
            flow.setStartMode(startMode(flow.getStartRule()));
        }
        flow.setUpdatedAt(new Date());
        return onboardingFlowRepository.save(flow);
    }

    /** start_mode is only a label; it follows the start rule so the two can never disagree. */
    private static String startMode(String startRule) {
        return startRule == null ? "MANUAL" : "BOTH";
    }

    public void archiveFlow(String flowId) {
        OnboardingFlow flow = getFlow(flowId);
        flow.setStatus(OnboardingFlowStatus.ARCHIVED.name());
        flow.setUpdatedAt(new Date());
        onboardingFlowRepository.save(flow);
    }
}
