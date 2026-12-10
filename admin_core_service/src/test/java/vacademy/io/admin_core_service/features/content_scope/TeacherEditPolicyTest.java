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
 * What a TEACHER (not ADMIN) may change: learner details by a Display Settings flag, slides by
 * course ownership or the direct-edit flag. Everyone else is untouched.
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
        // By default the caller is a teacher and not an admin in the institute.
        when(branchScope.hasRoleIn(user, INST, "TEACHER")).thenReturn(true);
        when(branchScope.isAdminIn(user, INST)).thenReturn(false);
    }

    // ------------------------------------------------------------------ learner details

    @Test
    @DisplayName("an admin may edit learners and nothing is looked up")
    void adminNeedsNoLookup() {
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("ADMIN")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("an admin who also holds TEACHER is still an admin")
    void adminWhoIsAlsoTeacher() {
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER", "ADMIN")));
    }

    @Test
    @DisplayName("a teacher who was also given another staff role is not restricted")
    void teacherWithAnotherStaffRoleUnchanged() {
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER", "COUNSELLOR")));
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER", "CONTENT CREATOR")));
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER", "Branch Head")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("learner roles do not count as another staff role")
    void learnerRolesDoNotExempt() {
        assertFalse(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER", "STUDENT")));
        assertFalse(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER", "PARENT")));
    }

    @Test
    @DisplayName("a counsellor or other custom role is not affected, whatever the flag says")
    void otherRolesUnchanged() {
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("COUNSELLOR")));
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("CONTENT CREATOR")));
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of()));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("a teacher with no flag saved (every blob from before this switch) may not edit")
    void teacherWithoutFlagRefused() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY)).thenReturn(Map.of("learnerManagement", Map.of()));
        assertFalse(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("a teacher with no settings at all may not edit")
    void teacherWithoutSettingsRefused() {
        assertFalse(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("a teacher may edit once the teacher card switches it on")
    void teacherCardGrants() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("learnerManagement", Map.of("allowEditStudentDetails", true)));
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER", "STUDENT")));
    }

    @Test
    @DisplayName("an explicit false is refused")
    void explicitFalseRefused() {
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("learnerManagement", Map.of("allowEditStudentDetails", false)));
        assertFalse(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("a custom-role card of the teacher can grant it")
    void customCardGrants() {
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("learnerManagement", Map.of("allowEditStudentDetails", true))));
        assertTrue(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("a failed role lookup refuses the teacher instead of allowing the edit")
    void roleLookupFailureRefuses() {
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.empty());
        assertFalse(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER")));
    }

    @Test
    @DisplayName("a failed settings read refuses the teacher")
    void settingsFailureRefuses() {
        when(settings.getSettingByInstituteIdAndKey(anyString(), anyString())).thenThrow(new RuntimeException("db down"));
        assertFalse(policy.mayEditLearnerDetails(ME, INST, List.of("TEACHER")));
    }

    // ------------------------------------------------------------------------- slides

    @Test
    @DisplayName("mayBeTeacher is false for a caller who never holds TEACHER, so no row is read for them")
    void mayBeTeacherGate() {
        when(branchScope.holdsRoleInAnyInstitute(user, "TEACHER")).thenReturn(false);
        assertFalse(policy.mayBeTeacher(user));
        when(branchScope.holdsRoleInAnyInstitute(user, "TEACHER")).thenReturn(true);
        assertTrue(policy.mayBeTeacher(user));
        assertFalse(policy.mayBeTeacher(null));
    }

    @Test
    @DisplayName("a teacher may write into a draft course they created")
    void ownDraftAllowed() {
        courses(course("ch-1", "DRAFT", ME));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        verifyNoInteractions(roleClient);
    }

    @Test
    @DisplayName("a draft with no recorded creator stays open, as in the admin app")
    void draftWithoutCreatorAllowed() {
        courses(course("ch-1", "DRAFT", null));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("a teacher may not write into a draft somebody else created")
    void othersDraftRefused() {
        courses(course("ch-1", "DRAFT", "u-admin"));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("a teacher may not write into a published or in-review course without direct edit")
    void publishedRefused() {
        courses(course("ch-1", "ACTIVE", ME));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
        courses(course("ch-1", "IN_REVIEW", ME));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("the direct-edit flag lets a teacher write into a published course")
    void directEditAllowsPublished() {
        courses(course("ch-1", "ACTIVE", "u-admin"));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("directEditPublishedCourse", true)));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("the structure-edit flags also grant, as in the admin app's add-to-course and bulk-upload gate")
    void structureFlagsAlsoGrant() {
        courses(course("ch-1", "ACTIVE", "u-admin"));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditCourseStructure", true)));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canDeleteCourseStructure", true)));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("showAddSlide", true)));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("the dedicated canEditSlides switch lets a teacher write into any course")
    void editSlidesSwitchGrants() {
        courses(course("ch-1", "ACTIVE", "u-admin"), course("ch-2", "DRAFT", "u-admin"));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditSlides", true)));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1", "ch-2")));
        when(settings.getSettingByInstituteIdAndKey(INST, TEACHER_KEY))
                .thenReturn(Map.of("coursePage", Map.of("canEditSlides", false)));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1", "ch-2")));
    }

    @Test
    @DisplayName("canEditSlides on a custom-role card of the teacher also grants")
    void editSlidesOnCustomCard() {
        courses(course("ch-1", "ACTIVE", "u-admin"));
        when(roleClient.findRoleIdsOfUser(INST, ME)).thenReturn(Optional.of(Set.of("role-9")));
        when(settings.getSettingByInstituteIdAndKey(INST, ROLE_KEY)).thenReturn(
                Map.of("role-9", Map.of("coursePage", Map.of("canEditSlides", true))));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("one chapter in two courses needs every course to pass")
    void everyCourseMustPass() {
        courses(course("ch-1", "DRAFT", ME), course("ch-1", "ACTIVE", "u-admin"));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
    }

    @Test
    @DisplayName("an admin writes anywhere and the settings are not read")
    void adminUnrestricted() {
        when(branchScope.isAdminIn(user, INST)).thenReturn(true);
        courses(course("ch-1", "ACTIVE", "u-other"));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("a non-teacher (content creator, custom role) is not limited by this rule")
    void nonTeacherUnrestricted() {
        when(branchScope.hasRoleIn(user, INST, "TEACHER")).thenReturn(false);
        courses(course("ch-1", "ACTIVE", "u-other"));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("slides: a teacher who also holds another staff role is not restricted")
    void slidesTeacherWithAnotherStaffRoleUnrestricted() {
        when(branchScope.tokenRolesIn(INST)).thenReturn(List.of("TEACHER", "COUNSELLOR"));
        courses(course("ch-1", "ACTIVE", "u-other"));
        assertDoesNotThrow(() -> policy.requireSlideEdit(user, List.of("ch-1")));
        verifyNoInteractions(roleClient, settings);
    }

    @Test
    @DisplayName("slides: a teacher who is also a learner is still restricted")
    void slidesTeacherAlsoLearnerStillRestricted() {
        when(branchScope.tokenRolesIn(INST)).thenReturn(List.of("TEACHER", "STUDENT"));
        courses(course("ch-1", "ACTIVE", "u-other"));
        assertThrows(ForbiddenException.class, () -> policy.requireSlideEdit(user, List.of("ch-1")));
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
