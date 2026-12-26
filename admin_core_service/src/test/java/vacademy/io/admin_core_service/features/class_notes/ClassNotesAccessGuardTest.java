package vacademy.io.admin_core_service.features.class_notes;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesAccessGuard;
import vacademy.io.admin_core_service.features.faculty.entity.FacultySubjectPackageSessionMapping;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Who may act on a batch's class record: staff of the owning institute, narrowed by branch. */
class ClassNotesAccessGuardTest {

    private static final String INSTITUTE = "inst-1";
    private static final String BATCH = "ps-1";
    private static final String OTHER_BATCH = "ps-2";

    private final PackageSessionRepository packageSessions = mock(PackageSessionRepository.class);
    private final FacultySubjectPackageSessionMappingRepository faculty =
            mock(FacultySubjectPackageSessionMappingRepository.class);
    private final StudentSessionInstituteGroupMappingRepository memberships =
            mock(StudentSessionInstituteGroupMappingRepository.class);
    private final ClassNotesAccessGuard guard = new ClassNotesAccessGuard(ValidatorSwitches.off(new InstituteAccessValidator()),
            packageSessions, faculty, memberships, mock(JwtService.class));

    @BeforeEach
    void setUp() {
        clientIdHeader(INSTITUTE);
        when(packageSessions.findInstituteIdByPackageSessionId(BATCH)).thenReturn(Optional.of(INSTITUTE));
        when(packageSessions.findInstituteIdByPackageSessionId(OTHER_BATCH)).thenReturn(Optional.of(INSTITUTE));
        when(faculty.findByUserId(anyString())).thenReturn(List.of());
    }

    @AfterEach
    void resetRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void clientIdHeader(String clientId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", clientId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static CustomUserDetails principal(boolean root, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1");
        dto.setFullName("Test User");
        dto.setRootUser(root);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private void activeMappingsFor(String... batches) {
        FacultySubjectPackageSessionMapping mapping = new FacultySubjectPackageSessionMapping();
        mapping.setStatus("ACTIVE");
        when(faculty.findByUserId("u-1")).thenReturn(List.of(mapping));
        when(faculty.findAccessIdsByUserIdAndInstituteId("u-1", INSTITUTE, List.of("ACTIVE")))
                .thenReturn(List.of(batches));
    }

    @Test
    @DisplayName("a teacher of the institute may act on its batch")
    void teacherAllowed() {
        assertDoesNotThrow(() -> guard.requireStaffForBatch(principal(false, "TEACHER"), INSTITUTE, BATCH));
    }

    @Test
    @DisplayName("a learner is refused, root flag or not")
    void learnerRefused() {
        assertThrows(ForbiddenException.class,
                () -> guard.requireStaffForBatch(principal(true, "STUDENT"), INSTITUTE, BATCH));
        assertThrows(ForbiddenException.class,
                () -> guard.requireStaffForBatch(principal(true, "STUDENT", "TEACHER"), INSTITUTE, BATCH));
    }

    @Test
    @DisplayName("staff signed in to another institute are refused")
    void otherInstituteStaffRefused() {
        clientIdHeader("inst-2");
        assertThrows(ForbiddenException.class,
                () -> guard.requireStaffForBatch(principal(false, "ADMIN"), INSTITUTE, BATCH));
    }

    @Test
    @DisplayName("a batch of another institute is refused even to an admin")
    void batchOfAnotherInstituteRefused() {
        when(packageSessions.findInstituteIdByPackageSessionId("ps-foreign")).thenReturn(Optional.of("inst-2"));
        assertThrows(ForbiddenException.class,
                () -> guard.requireStaffForBatch(principal(false, "ADMIN"), INSTITUTE, "ps-foreign"));
        when(packageSessions.findInstituteIdByPackageSessionId("ps-missing")).thenReturn(Optional.empty());
        assertThrows(ForbiddenException.class,
                () -> guard.requireStaffForBatch(principal(false, "ADMIN"), INSTITUTE, "ps-missing"));
    }

    @Test
    @DisplayName("a branch-scoped user may act only on a batch they hold an active mapping for")
    void branchScopedNarrowed() {
        activeMappingsFor(BATCH);
        CustomUserDetails branchUser = principal(true, "BRANCH_HEAD");
        assertDoesNotThrow(() -> guard.requireStaffForBatch(branchUser, INSTITUTE, BATCH));
        assertThrows(ForbiddenException.class,
                () -> guard.requireStaffForBatch(branchUser, INSTITUTE, OTHER_BATCH));
    }

    @Test
    @DisplayName("the HAS_FACULTY_ASSIGNED authority alone marks a user as branch-scoped")
    void facultyAssignedAuthorityNarrows() {
        when(faculty.findAccessIdsByUserIdAndInstituteId("u-1", INSTITUTE, List.of("ACTIVE")))
                .thenReturn(List.of(BATCH));
        CustomUserDetails branchUser = principal(false, "BRANCH_HEAD", "HAS_FACULTY_ASSIGNED");
        assertThrows(ForbiddenException.class,
                () -> guard.requireStaffForBatch(branchUser, INSTITUTE, OTHER_BATCH));
    }

    @Test
    @DisplayName("institute ADMIN and TEACHER are not narrowed by their mappings")
    void adminAndTeacherNotNarrowed() {
        activeMappingsFor(BATCH);
        assertDoesNotThrow(() -> guard.requireStaffForBatch(principal(false, "ADMIN"), INSTITUTE, OTHER_BATCH));
        assertDoesNotThrow(() -> guard.requireStaffForBatch(principal(false, "TEACHER"), INSTITUTE, OTHER_BATCH));
        verify(faculty, never()).findAccessIdsByUserIdAndInstituteId(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("custom-role staff with no mappings are not narrowed, as in the batch list")
    void customRoleWithoutMappingsNotNarrowed() {
        assertDoesNotThrow(() -> guard.requireStaffForBatch(principal(false, "COORDINATOR"), INSTITUTE, BATCH));
    }

    @Test
    @DisplayName("the branch of a new record is the caller's active sub-org mapping on the batch")
    void subOrgOfCaller() {
        when(faculty.findSubOrgIdsByUserAndPackageSession("u-1", BATCH)).thenReturn(List.of("sub-9", "sub-3"));
        when(faculty.findSubOrgIdsByUserAndPackageSession("u-1", OTHER_BATCH)).thenReturn(List.of());
        assertEquals("sub-9", guard.callerSubOrgIdForBatch(principal(false, "TEACHER"), BATCH));
        assertNull(guard.callerSubOrgIdForBatch(principal(false, "TEACHER"), OTHER_BATCH));
    }

    @Test
    @DisplayName("a learner counts as enrolled only with a live membership in that batch")
    void enrolment() {
        when(memberships.existsActiveMembership("u-1", List.of(BATCH))).thenReturn(true);
        when(memberships.existsActiveMembership("u-1", List.of(OTHER_BATCH))).thenReturn(false);
        assertTrue(guard.isEnrolledLearner(principal(true, "STUDENT"), BATCH));
        assertFalse(guard.isEnrolledLearner(principal(true, "STUDENT"), OTHER_BATCH));
        // Staff are not enrolled: the learner view is never a side door for another batch.
        assertFalse(guard.isEnrolledLearner(principal(true, "ADMIN"), OTHER_BATCH));
        assertFalse(guard.isEnrolledLearner(null, BATCH));
    }
}
