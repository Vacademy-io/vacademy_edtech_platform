package vacademy.io.admin_core_service.features.onboarding.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingFlowRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.parent_link.service.ParentLinkService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A family's own edit right on a step must not open the staff side of it. */
class OnboardingStaffRoleTest {

    private final OnboardingStepRepository steps = mock(OnboardingStepRepository.class);
    private final AudienceRoleAccessService roles = mock(AudienceRoleAccessService.class);
    private final OnboardingRoleAccessResolutionService service = new OnboardingRoleAccessResolutionService(
            steps, mock(OnboardingFlowRepository.class), mock(ParentLinkService.class), roles);
    private final CustomUserDetails caller = mock(CustomUserDetails.class);

    @BeforeEach
    void stepOpenToTheFamilyAndCounsellors() {
        OnboardingStep step = new OnboardingStep();
        step.setRoleAccess("""
                [{"role_key":"STUDENT","can_view":true,"can_edit":true},
                 {"role_key":"PARENT","can_view":true,"can_edit":true},
                 {"role_key":"COUNSELLOR","can_view":true,"can_edit":false}]""");
        when(steps.findById("s")).thenReturn(Optional.of(step));
        when(steps.findByFlowIdAndStatusOrderByStepOrderAsc("f", "ACTIVE")).thenReturn(List.of(step));
    }

    private String roleFor(String... held) {
        when(roles.resolvedCallerRoles(any(), any())).thenReturn(Set.of(held));
        return service.resolveStaffRoleKeyForStep(caller, "i", "s");
    }

    @Test
    void studentsAndParentsAreNeverStaff() {
        assertNull(roleFor("STUDENT"));
        assertFalse(service.hasAnyGrantInFlow(caller, "i", "f"));
        assertNull(roleFor("PARENT", "STUDENT"));
    }

    @Test
    void staffKeepTheirOwnGrant() {
        assertEquals("COUNSELLOR", roleFor("COUNSELLOR", "STUDENT"));
        assertEquals("ADMIN", roleFor("ADMIN", "STUDENT"));
    }
}
