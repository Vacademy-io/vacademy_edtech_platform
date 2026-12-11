package vacademy.io.admin_core_service.features.content_scope;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.ChapterCourse;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.content_scope.service.TeacherEditPolicy;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Two switches an admin can turn OFF per role in Display Settings. The point of these tests: with
 * nothing saved (every institute today) nobody is restricted, and only an explicit false is.
 */
class TeacherEditPolicyTest {

    private static final String INST = "inst-1";
    private static final String ME = "u-teacher";
    private static final String TEACHER_KEY = "TEACHER_DISPLAY_SETTINGS";
    private static final String ROLE_KEY = "ROLE_DISPLAY_SETTINGS";

    private final ContentScopeRepository repository = mock(ContentScopeRepository.class);
    private final BranchScope branchScope = mock(BranchScope.class);
    private final InstituteRoleUserClient roleClient = mock(InstituteRoleUserClient.class);
    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<InstituteSettingService> provider = mock(ObjectProvider.class);
    private final TeacherEditPolicy policy = new TeacherEditPolicy(repository, branchScope, roleClient, provider);
    private final CustomUserDetails user = principal(ME);

    @BeforeEach
    void setUp() {
        when(provider.getObject()).thenReturn(settings);
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of()));
        when(branchScope.isAdminIn(user, INST)).thenReturn(false);
    }

    // ------------------------------------------------------------------ learner details

    @Test
    @DisplayName("an admin may always edit learners and nothing is looked up")
    void adminNeedsNoLookup() {
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("ADMIN")));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER", "admin")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("NOTHING SAVED = allowed: a teacher keeps editing learners exactly as today")
    void nothingSavedMeansAllowed() {
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER")));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("COUNSELLOR")));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER", "STUDENT")));
    }

    @Test
    @DisplayName("a settings blob saved before the switch existed (no key) is allowed")
    void oldBlobWithoutKeyAllowed() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("learnerManagement", Map.of("allowPortalAccess", true)));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("an explicit true is allowed")
    void explicitTrueAllowed() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("learnerManagement", Map.of("allowEditStudentDetails", true)));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("an explicit false on the teacher card restricts")
    void explicitFalseRestricts() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("learnerManagement", Map.of("allowEditStudentDetails", false)));
        assertFalse(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("custom role (faculty-assigned): its own card decides, and OFF there restricts")
    void customRoleCardDecides() {
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowEditStudentDetails", false))));
        assertFalse(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowEditStudentDetails", true))));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
    }

    @Test
    @DisplayName("custom role: switching the TEACHER card OFF does NOT leak onto it")
    void teacherCardOffDoesNotReachCustomRole() {
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("learnerManagement", Map.of("allowEditStudentDetails", false)));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowPortalAccess", true))));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
    }

    @Test
    @DisplayName("nothing saved: a faculty-assigned user costs no auth-service call at all")
    void nothingSavedCostsNoRoleLookup() {
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowPortalAccess", true))));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
        verifyNoInteractions(roleClient);
    }

    @Test
    @DisplayName("faculty-assigned user whose roles have no card at all is unaffected")
    void facultyWithoutAnyCardAllowed() {
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(Map.of());
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
    }

    @Test
    @DisplayName("not faculty-assigned: the TEACHER card decides, as on screen, and a role card is not read")
    void nonFacultyReadsTeacherCard() {
        when(branchScope.hasFacultyAssigned(user)).thenReturn(false);
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowEditStudentDetails", false))));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("learnerManagement", Map.of("allowEditStudentDetails", false)));
        assertFalse(policy.mayEditLearnerDetails(user, INST, List.of("Branch Head")));
    }

    @Test
    @DisplayName("with two role cards, one saying true keeps the user allowed")
    void anyTrueCardAllows() {
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-1", "role-2")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(Map.of(
                "role-1", Map.of("learnerManagement", Map.of("allowEditStudentDetails", false)),
                "role-2", Map.of("learnerManagement", Map.of("allowEditStudentDetails", true))));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("a failed role or settings lookup leaves the user as they were (allowed)")
    void lookupFailureLeavesBehaviourUnchanged() {
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowEditStudentDetails", false))));
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.empty());
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER")));
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of()));
        when(settings.getSettingByInstituteIdAndKey(anyString(), anyString())).thenThrow(new RuntimeException("db down"));
        assertTrue(policy.mayEditLearnerDetails(user, INST, List.of("TEACHER")));
    }

    // ------------------------------------------------------------------------- slides

    @Test
    @DisplayName("mayBeRestricted is false with no end-user token, so internal callers cost nothing")
    void noTokenNotRestricted() {
        when(branchScope.tokenRolesByInstitute()).thenReturn(null);
        assertFalse(policy.mayBeRestricted(user));
        when(branchScope.tokenRolesByInstitute()).thenReturn(Map.of());
        assertFalse(policy.mayBeRestricted(user));
        assertFalse(policy.mayBeRestricted(null));
    }

    @Test
    @DisplayName("mayBeRestricted is false for someone who is ADMIN in every institute of their token")
    void adminEverywhereNotRestricted() {
        when(branchScope.tokenRolesByInstitute()).thenReturn(Map.of(INST, List.of("ADMIN", "TEACHER"), "inst-2", List.of("ADMIN")));
        assertFalse(policy.mayBeRestricted(user));
    }

    @Test
    @DisplayName("mayBeRestricted is true when the token has an institute where they are not ADMIN")
    void nonAdminSomewhereMayBeRestricted() {
        when(branchScope.tokenRolesByInstitute()).thenReturn(Map.of(INST, List.of("TEACHER")));
        assertTrue(policy.mayBeRestricted(user));
        when(branchScope.tokenRolesByInstitute()).thenReturn(Map.of(INST, List.of("ADMIN"), "inst-2", List.of("COUNSELLOR")));
        assertTrue(policy.mayBeRestricted(user));
    }

    @Test
    @DisplayName("a user may write into a draft course they created, with no lookup at all")
    void ownDraftAllowed() {
        courses(course("ch-1", "DRAFT", ME));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("a draft with no recorded creator stays open, as in the admin app")
    void draftWithoutCreatorAllowed() {
        courses(course("ch-1", "DRAFT", null));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("NOTHING SAVED = allowed: a draft or published course somebody else owns is written exactly as today")
    void nothingSavedMeansAllowedForSlides() {
        courses(course("ch-1", "DRAFT", "u-admin"), course("ch-2", "ACTIVE", "u-admin"), course("ch-3", "IN_REVIEW", "u-x"));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1", "ch-2", "ch-3")));
    }

    @Test
    @DisplayName("an old blob with a coursePage section but no canEditSlides key is allowed")
    void oldCoursePageBlobAllowed() {
        courses(course("ch-1", "ACTIVE", "u-admin"));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("directEditPublishedCourse", false)));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("an explicit true is allowed")
    void slidesExplicitTrueAllowed() {
        courses(course("ch-1", "ACTIVE", "u-admin"));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditSlides", true)));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("switched off: somebody else's draft and a published course are refused")
    void switchedOffRefusesOthersCourses() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditSlides", false)));
        courses(course("ch-1", "DRAFT", "u-admin"));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
        courses(course("ch-1", "ACTIVE", ME));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("switched off: their own draft still works, so teachers can author courses")
    void switchedOffStillAllowsOwnDraft() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditSlides", false)));
        courses(course("ch-1", "DRAFT", ME));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("switched off on a role card the user holds")
    void switchedOffOnRoleCard() {
        courses(course("ch-1", "ACTIVE", "u-admin"));
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("coursePage", Map.of("canEditSlides", false))));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("slides, custom role: switching the TEACHER card OFF does not reach it")
    void slidesTeacherCardOffDoesNotReachCustomRole() {
        courses(course("ch-1", "ACTIVE", "u-admin"));
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditSlides", false)));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("coursePage", Map.of("showAddSlide", true))));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("one chapter in two courses: every course must pass")
    void everyCourseMustPass() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditSlides", false)));
        courses(course("ch-1", "DRAFT", ME), course("ch-1", "ACTIVE", "u-admin"));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("an admin of the institute is never restricted and the settings are not read")
    void adminUnrestricted() {
        when(branchScope.isAdminIn(user, INST)).thenReturn(true);
        courses(course("ch-1", "ACTIVE", "u-other"));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("a failed role or settings lookup leaves the user as they were (allowed)")
    void slidesLookupFailureAllowed() {
        courses(course("ch-1", "ACTIVE", "u-other"));
        when(branchScope.hasFacultyAssigned(user)).thenReturn(true);
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("coursePage", Map.of("canEditSlides", false))));
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of()));
        when(settings.getSettingByInstituteIdAndKey(anyString(), anyString())).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("a chapter with no live course link, or no chapters at all, is not restricted")
    void noLinkNoRestriction() {
        when(repository.findLiveChapterCourses(anyCollection())).thenReturn(List.of());
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of()));
        verify(repository, never()).findLiveChapterCourses(List.of());
    }

    // ------------------------------------------------------------------------ helpers

    private void courses(ChapterCourse... rows) {
        when(repository.findLiveChapterCourses(anyCollection())).thenReturn(List.of(rows));
    }

    private static ChapterCourse course(String chapterId, String status, String createdBy) {
        return new ChapterCourse() {
            public String getChapterId() { return chapterId; }
            public String getCourseId() { return "course-" + status; }
            public String getCourseStatus() { return status; }
            public String getCreatedByUserId() { return createdBy; }
            public String getInstituteId() { return INST; }
        };
    }

    // ------------------------------------------------------------ learners of all classes

    @Test
    @DisplayName("all-classes: nothing saved means a faculty-assigned role stays limited, with no auth-service call")
    void allClassesOffWhenNothingSaved() {
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowPortalAccess", true))));
        assertFalse(policy.seesLearnersOfAllClasses(user, INST));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(null);
        assertFalse(policy.seesLearnersOfAllClasses(user, INST));
        verify(roleClient, never()).findRoleIdsOfUser(anyString(), anyString());
    }

    @Test
    @DisplayName("all-classes: only the user's own role card switched ON lifts the limit")
    void allClassesOnlyForOwnRole() {
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(Map.of(
                "role-9", Map.of("learnerManagement", Map.of("viewAllClassLearners", false)),
                "role-3", Map.of("learnerManagement", Map.of("viewAllClassLearners", true))));
        assertFalse(policy.seesLearnersOfAllClasses(user, INST));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(Map.of(
                "role-9", Map.of("learnerManagement", Map.of("viewAllClassLearners", true))));
        assertTrue(policy.seesLearnersOfAllClasses(user, INST));
    }

    @Test
    @DisplayName("all-classes: a failed role lookup keeps the limit")
    void allClassesFailsClosed() {
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.empty());
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(Map.of(
                "role-9", Map.of("learnerManagement", Map.of("viewAllClassLearners", true))));
        assertFalse(policy.seesLearnersOfAllClasses(user, INST));
    }

    private static CustomUserDetails principal(String userId) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(false);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }
}
