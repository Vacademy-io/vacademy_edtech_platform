package vacademy.io.admin_core_service.features.student_analysis.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.student_analysis.entity.StudentAnalysisProcess;
import vacademy.io.admin_core_service.features.student_analysis.entity.UserLinkedData;
import vacademy.io.admin_core_service.features.student_analysis.repository.StudentAnalysisProcessRepository;
import vacademy.io.admin_core_service.features.student_analysis.repository.UserLinkedDataRepository;
import vacademy.io.admin_core_service.features.student_analysis.dto.UserLinkedDataUpdateRequest;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StudentAnalysisAccessTest {

    @Mock StudentAnalysisProcessRepository processes;
    @Mock UserLinkedDataRepository linked;
    @Mock GuardianAccessGuard guardians;
    @Mock InstituteAccessValidator validator;
    @Mock StaffRouteGuard staff;
    @Spy ReadRule readRule = new ReadRule("enforce");
    @InjectMocks StudentAnalysisController controller;

    private final CustomUserDetails teacher = user("t-1", "TEACHER");

    private static CustomUserDetails user(String id, String role) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(id);
        doReturn(List.of(new SimpleGrantedAuthority(role))).when(user).getAuthorities();
        return user;
    }

    @BeforeEach
    void setUp() {
        when(validator.clientInstituteId()).thenReturn("inst-a");
        when(validator.isStaffOfInstitute(any(), eq("inst-a"))).thenReturn(true);
        when(processes.findByUserIdAndInstituteIdAndStatusOrderByCreatedAtDesc(any(), any(), any(), any())).thenReturn(Page.empty());
        when(processes.findByUserIdAndStatusOrderByCreatedAtDesc(any(), any(), any())).thenReturn(Page.empty());
    }

    private int report(String institute, CustomUserDetails caller) {
        StudentAnalysisProcess process = new StudentAnalysisProcess("learner", institute, null, null);
        when(processes.findById("p-1")).thenReturn(Optional.of(process));
        return controller.getReport("p-1", caller).getStatusCode().value();
    }

    @Test
    void staffReadOnlyReportsOfTheirInstitute() {
        assertEquals(404, report("inst-b", teacher));
        assertNotEquals(404, report("inst-a", teacher));
        assertNotEquals(404, report("inst-b", user("learner", "STUDENT")));
    }

    @Test
    void theListForStaffIsTheirInstitutesOwn() {
        controller.getCompletedReportsForUser("learner", 0, 10, teacher);
        verify(processes).findByUserIdAndInstituteIdAndStatusOrderByCreatedAtDesc(eq("learner"), eq("inst-a"), any(), any());
        verify(processes, never()).findByUserIdAndStatusOrderByCreatedAtDesc(any(), any(), any());
    }

    @Test
    void linkedDataIsForTheLearnerTheirParentAndTheirStaff() {
        doThrow(new ForbiddenException("no")).when(staff).staffOfLearner(any(), any(), any());
        assertThrows(ForbiddenException.class, () -> controller.getUserLinkedData("learner", teacher));
        assertThrows(ForbiddenException.class, () -> controller.updateUserLinkedData("learner", List.of(), teacher));
        CustomUserDetails self = user("learner", "STUDENT");
        when(guardians.isLinkedChild(self, "learner")).thenReturn(true);
        assertEquals(200, controller.getUserLinkedData("learner", self).getStatusCode().value());
        assertThrows(ForbiddenException.class, () -> controller.updateUserLinkedData("learner", List.of(), self));
    }

    @Test
    void anEntryOfAnotherLearnerIsLeftAlone() {
        when(linked.findById("d-1")).thenReturn(Optional.of(new UserLinkedData("someone-else", "strength", "x", 1)));
        UserLinkedDataUpdateRequest delete = mock(UserLinkedDataUpdateRequest.class);
        when(delete.getAction()).thenReturn("delete");
        when(delete.getId()).thenReturn("d-1");
        controller.updateUserLinkedData("learner", List.of(delete), teacher);
        verify(linked, never()).delete(any());
        verify(linked, never()).deleteById(any());
    }
}
