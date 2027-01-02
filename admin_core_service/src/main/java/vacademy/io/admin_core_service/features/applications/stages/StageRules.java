package vacademy.io.admin_core_service.features.applications.stages;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads and saves the lead stages of a process, all at once. */
@Service
@RequiredArgsConstructor
public class StageRules {

    private final StageRuleRepository rules;
    private final OnboardingStepRepository steps;
    private final LeadStatusRepository stages;

    /** Without those whose step or stage was deleted: they do nothing. */
    @Transactional(readOnly = true)
    public List<StageRuleDTO> read(OnboardingFlow flow) {
        Set<String> stepIds = stepIds(flow);
        Set<String> stageIds = stageIds(flow);
        return rules.findByFlowId(flow.getId()).stream()
                .filter(r -> (r.getStepId() == null || stepIds.contains(r.getStepId())) && stageIds.contains(r.getLeadStatusId()))
                .map(r -> new StageRuleDTO(r.getMoment(), r.getStepId(), r.getLeadStatusId())).toList();
    }

    @Transactional
    public void save(OnboardingFlow flow, List<StageRuleDTO> wanted) {
        Set<String> stepIds = stepIds(flow);
        Set<String> stageIds = stageIds(flow);
        Map<String, StageRule> before = rules.findByFlowId(flow.getId()).stream()
                .collect(Collectors.toMap(r -> key(r.getMoment(), r.getStepId()), Function.identity()));
        Set<String> seen = new HashSet<>();
        for (StageRuleDTO to : wanted == null ? List.<StageRuleDTO>of() : wanted) {
            if (to == null || to.moment() == null) throw new InvalidRequestException("Choose when the lead moves");
            String stepId = to.moment() == StageMoment.STEP ? to.stepId() : null;
            if (to.moment() == StageMoment.STEP && (stepId == null || !stepIds.contains(stepId))) {
                throw new InvalidRequestException("A step is no longer in this process. Open the page again.");
            }
            if (to.leadStatusId() == null || !stageIds.contains(to.leadStatusId())) {
                throw new InvalidRequestException("A lead stage was deleted. Open the page again.");
            }
            if (!seen.add(key(to.moment(), stepId))) throw new InvalidRequestException("Choose one stage for each step");
            StageRule rule = before.remove(key(to.moment(), stepId));
            if (rule != null && rule.getLeadStatusId().equals(to.leadStatusId())) continue;
            if (rule == null) rule = new StageRule();
            rule.setFlowId(flow.getId());
            rule.setInstituteId(flow.getInstituteId());
            rule.setMoment(to.moment());
            rule.setStepId(stepId);
            rule.setLeadStatusId(to.leadStatusId());
            rule.setOnSince(new Date());
            rules.save(rule);
        }
        rules.deleteAll(before.values());
    }

    static String key(StageMoment moment, String stepId) {
        return stepId == null ? moment.name() : moment.name() + ":" + stepId;
    }

    private Set<String> stepIds(OnboardingFlow flow) {
        return steps.findByFlowIdAndStatusOrderByStepOrderAsc(flow.getId(), "ACTIVE").stream().map(OnboardingStep::getId).collect(Collectors.toSet());
    }

    private Set<String> stageIds(OnboardingFlow flow) {
        return stages.findByInstituteIdAndIsActiveTrueOrderByDisplayOrderAsc(flow.getInstituteId()).stream()
                .map(LeadStatus::getId).collect(Collectors.toSet());
    }
}
