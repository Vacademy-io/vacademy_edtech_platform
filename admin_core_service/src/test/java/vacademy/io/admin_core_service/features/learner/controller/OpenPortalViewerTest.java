package vacademy.io.admin_core_service.features.learner.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.core.security.GuardedChild;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.learner.service.LearnerPortalAccessService;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.admin_core_service.features.parent_portal.service.ParentPortalSettingService;
import vacademy.io.admin_core_service.features.parent_portal.service.ParentViewSessionService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.learner.UserWithJwtDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Whoever opens another person's session is named to auth-service, which decides whether it is started. */
class OpenPortalViewerTest {

    private static final String INSTITUTE = "inst-1";
    private static final String LEARNER = "learner-1";

    private final AuthService authService = mock(AuthService.class);
    private final WorkflowTriggerService workflows = mock(WorkflowTriggerService.class);
    private final CustomUserDetails staff = SignedInCaller.of("staff-1").with(INSTITUTE, "TEACHER").principal();
    private final CustomUserDetails guardian = SignedInCaller.of("guardian-1").with(INSTITUTE, "PARENT").principal();

    private LearnerPortalAccessController portal() {
        return new LearnerPortalAccessController(new LearnerPortalAccessService(mock(InstituteRepository.class),
                mock(InstituteSettingService.class), mock(InternalClientUtils.class), workflows, authService,
                mock(StudentSessionInstituteGroupMappingRepository.class)), mock(CredentialSendGuard.class));
    }

    private static VacademyException notStarted() {
        return new VacademyException(HttpStatus.FORBIDDEN, "They sign in themselves");
    }

    @Test
    @DisplayName("a learner's portal is opened in the name of the signed-in member of staff")
    void theMemberOfStaffIsNamed() {
        when(authService.generateJwtTokensForViewer(LEARNER, INSTITUTE, "staff-1")).thenThrow(notStarted());

        VacademyException refused = assertThrows(VacademyException.class,
                () -> portal().getLearnerPortalAccess(staff, INSTITUTE, "package-1", LEARNER));

        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        assertEquals("They sign in themselves", refused.getMessage());
        verify(authService).generateJwtTokensForViewer(LEARNER, INSTITUTE, "staff-1");
        verifyNoMoreInteractions(authService);
        // Nothing of the institute's own set-up runs for a session that was not started.
        verifyNoInteractions(workflows);
    }

    @Test
    @DisplayName("a child's view is opened in the name of the guardian")
    void theGuardianIsNamed() {
        GuardianAccessGuard guard = mock(GuardianAccessGuard.class);
        when(guard.requireLinkedChild(guardian, LEARNER))
                .thenReturn(new GuardedChild(LEARNER, INSTITUTE, List.of("batch-1"), "Asha"));
        ParentViewSessionService views =
                new ParentViewSessionService(guard, mock(ParentPortalSettingService.class), authService);
        UserWithJwtDTO session = new UserWithJwtDTO();
        session.setAccessToken("access");
        when(authService.generateJwtTokensForViewer(LEARNER, INSTITUTE, "guardian-1")).thenReturn(session)
                .thenThrow(notStarted());

        assertEquals("access", views.createViewSession(guardian, LEARNER).getAccessToken());
        VacademyException refused = assertThrows(VacademyException.class,
                () -> views.createViewSession(guardian, LEARNER));
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
    }
}
