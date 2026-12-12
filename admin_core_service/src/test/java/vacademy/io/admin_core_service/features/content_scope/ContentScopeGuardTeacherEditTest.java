package vacademy.io.admin_core_service.features.content_scope;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.SlidePlacement;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.content_scope.service.TeacherEditPolicy;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The slide-edit guard consults {@link TeacherEditPolicy}, and only for a caller who may be a teacher. */
class ContentScopeGuardTeacherEditTest {

    private final ContentScopeRepository repository = mock(ContentScopeRepository.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<InstituteSettingService> settings = mock(ObjectProvider.class);
    private final TeacherEditPolicy policy = mock(TeacherEditPolicy.class);
    private final ContentScopeGuard guard = new ContentScopeGuard(repository,
            new BranchScope(mock(FacultySubjectPackageSessionMappingRepository.class), mock(JwtService.class)),
            settings, new ObjectMapper());
    private final CustomUserDetails user = principal("u-1");

    ContentScopeGuardTeacherEditTest() {
        ReflectionTestUtils.setField(guard, "teacherEditPolicy", policy);
        when(repository.findInstituteIdsWithFacultyMappings(anyString())).thenReturn(List.of());
    }

    @Test
    void aSlideWriteIsCheckedAgainstTheChapterItNames() {
        when(policy.mayBeRestricted(user)).thenReturn(true);
        assertDoesNotThrow(() -> guard.requireSlideEdit(user, "ch-1", (String) null));
        verify(policy).requireSlideEdit(user, Set.of("ch-1"));
    }

    @Test
    void anExistingSlideIsAlsoJudgedByEveryChapterItSitsIn() {
        when(policy.mayBeRestricted(user)).thenReturn(true);
        when(repository.findLiveSlidePlacements(anyCollection())).thenReturn(List.of(placement("s-1", "ch-2")));
        guard.requireSlideEdit(user, "ch-1", "s-1");
        verify(policy).requireSlideEdit(user, Set.of("ch-1", "ch-2"));
    }

    @Test
    void theTeacherRefusalReachesTheCaller() {
        when(policy.mayBeRestricted(user)).thenReturn(true);
        doThrow(new ForbiddenException(TeacherEditPolicy.SLIDE_EDIT_REFUSED)).when(policy).requireSlideEdit(any(), any());
        assertThrows(ForbiddenException.class, () -> guard.requireSlideEdit(user, "ch-1", (String) null));
    }

    @Test
    void aSharedContentRowIsNotFollowedToTheOriginalCourse() {
        // A teacher's editable copy of a published course shares its content rows with the
        // original. Saving a slide in the copy names that shared row; the teacher rule must judge
        // only the copy's chapter, never the original course's chapter the row also sits in.
        when(policy.mayBeRestricted(user)).thenReturn(true);
        when(repository.findChapterIdsBySourceIds(anyCollection())).thenReturn(List.of("ch-original"));
        when(repository.findLiveSlidePlacements(anyCollection())).thenReturn(List.of(placement("s-copy", "ch-copy")));
        guard.requireSlideEdit(user, "ch-copy", "s-copy", "shared-document-row");
        verify(policy).requireSlideEdit(user, Set.of("ch-copy"));
        verify(repository, never()).findChapterIdsBySourceIds(anyCollection());
    }

    @Test
    void thePlainSlideWriteNeverConsultsTheTeacherRule() {
        // Live-class link rename/delete, drip rules and assessment deletion use this one.
        when(policy.mayBeRestricted(user)).thenReturn(true);
        assertDoesNotThrow(() -> guard.requireSlideWrite(user, "ch-1", "s-1"));
        assertDoesNotThrow(() -> guard.requireSlidesWrite(user, List.of("s-1")));
        verifyNoInteractions(policy);
    }

    @Test
    void aCallerWhoCannotBeATeacherCostsNothingExtra() {
        when(policy.mayBeRestricted(user)).thenReturn(false);
        assertDoesNotThrow(() -> guard.requireSlideEdit(user, "ch-1", "s-1"));
        verify(policy, never()).requireSlideEdit(any(), any());
        verify(repository, never()).findLiveSlidePlacements(anyCollection());
    }

    @Test
    void withNoPolicyWiredNothingChanges() {
        ReflectionTestUtils.setField(guard, "teacherEditPolicy", null);
        assertDoesNotThrow(() -> guard.requireSlideEdit(user, "ch-1", "s-1"));
        verifyNoInteractions(policy);
    }

    private static SlidePlacement placement(String slideId, String chapterId) {
        return new SlidePlacement() {
            public String getSlideId() { return slideId; }
            public String getChapterId() { return chapterId; }
            public String getStatus() { return "ACTIVE"; }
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
