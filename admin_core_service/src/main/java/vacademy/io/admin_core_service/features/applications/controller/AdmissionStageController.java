package vacademy.io.admin_core_service.features.applications.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.applications.stages.StageRuleDTO;
import vacademy.io.admin_core_service.features.applications.stages.StageRules;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingFlowService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/** Which lead stage each part of a process stands for. Set up by admins. */
@RestController
@RequestMapping("/admin-core-service/v1/admission-stages/{flowId}")
@RequiredArgsConstructor
public class AdmissionStageController {

    private final StageRules rules;
    private final OnboardingFlowService flows;
    private final InstituteAccessValidator institutes;

    @GetMapping
    public ResponseEntity<List<StageRuleDTO>> read(@RequestAttribute("user") CustomUserDetails user, @PathVariable("flowId") String flowId) {
        return ResponseEntity.ok(rules.read(forAdmin(user, flowId)));
    }

    @PutMapping
    public ResponseEntity<List<StageRuleDTO>> save(@RequestAttribute("user") CustomUserDetails user, @PathVariable("flowId") String flowId,
                                                   @RequestBody List<StageRuleDTO> request) {
        OnboardingFlow flow = forAdmin(user, flowId);
        rules.save(flow, request);
        return ResponseEntity.ok(rules.read(flow));
    }

    private OnboardingFlow forAdmin(CustomUserDetails user, String flowId) {
        OnboardingFlow flow = flows.getFlow(flowId);
        institutes.requireInstituteAdminOrSuperAdmin(user, flow.getInstituteId());
        return flow;
    }
}
