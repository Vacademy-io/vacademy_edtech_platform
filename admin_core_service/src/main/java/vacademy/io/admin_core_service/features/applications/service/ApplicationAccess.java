package vacademy.io.admin_core_service.features.applications.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.repository.AdmissionApplicationRepository;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.service.IntakeService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingRoleAccessResolutionService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgLeadScopeService;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.List;
import java.util.Optional;

/**
 * Who sees and decides on applications: whoever the application process gives something to do, and for deciding, whoever
 * may edit its selection step; in a process without one, admins. Admins always. A centre's staff see their own centre's intakes only.
 */
@Component
@RequiredArgsConstructor
public class ApplicationAccess {

    private final InstituteAccessValidator institutes;
    private final OnboardingRoleAccessResolutionService roles;
    private final OnboardingStepRepository steps;
    private final OnboardingStepInstanceService stepInstances;
    private final SubOrgLeadScopeService centres;
    private final IntakeService intakes;
    private final AdmissionApplicationRepository applications;

    public List<String> centreIds(CustomUserDetails user) {
        return centres.callerSubOrgIds(user.getUserId());
    }

    public ApplicationReader.FlowAccess flow(CustomUserDetails user, String instituteId, String flowId) {
        Optional<OnboardingStep> selection = selectionStep(flowId);
        boolean view = roles.hasAnyGrantInFlow(user, instituteId, flowId);
        return new ApplicationReader.FlowAccess(view, view && selection.map(s -> canEdit(user, instituteId, s))
                .orElseGet(() -> InstituteAccessValidator.isAdminPrincipalOf(user, instituteId) || institutes.isPlatformSuperAdmin(user)), selection.isPresent());
    }

    Optional<OnboardingStep> selectionStep(String flowId) {
        return steps.findByFlowIdAndStatusOrderByStepOrderAsc(flowId, "ACTIVE").stream()
                .filter(s -> OnboardingStepTypeEnum.SELECTION.name().equalsIgnoreCase(s.getStepType())).findFirst();
    }

    private boolean canEdit(CustomUserDetails user, String instituteId, OnboardingStep step) {
        String role = roles.resolveStaffRoleKeyForStep(user, instituteId, step.getId());
        return OnboardingRoleKey.ADMIN.name().equals(role) || (role != null && stepInstances.isActionableForRole(step, role));
    }

    public Intake requireIntake(CustomUserDetails user, String intakeId, boolean decide) {
        Intake intake = intakes.get(intakeId);
        institutes.requireInstituteStaffOrSuperAdmin(user, intake.getInstituteId());
        List<String> own = centreIds(user);
        if (!own.isEmpty() && (intake.getSubOrgId() == null || !own.contains(intake.getSubOrgId()))) {
            throw new ForbiddenException("This intake belongs to another centre");
        }
        if (intake.getApplicationFlowId() == null) throw new ResourceNotFoundException("This intake has no application process");
        ApplicationReader.FlowAccess can = flow(user, intake.getInstituteId(), intake.getApplicationFlowId());
        if (!can.view() || (decide && !can.decide())) {
            throw new ForbiddenException(decide ? "Your role cannot decide on applications" : "Your role has no access to applications");
        }
        return intake;
    }

    /** As {@link #requireIntake}, for leaving out instead of refusing. */
    public boolean maySee(CustomUserDetails user, Intake intake) {
        List<String> own = centreIds(user);
        return (own.isEmpty() || (intake.getSubOrgId() != null && own.contains(intake.getSubOrgId())))
                && flow(user, intake.getInstituteId(), intake.getApplicationFlowId()).view();
    }

    public AdmissionApplication requireApplication(CustomUserDetails user, String applicationId, boolean decide) {
        AdmissionApplication application = applications.findById(applicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Application not found"));
        requireIntake(user, application.getIntakeId(), decide);
        return application;
    }
}
