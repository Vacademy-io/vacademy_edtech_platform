package vacademy.io.admin_core_service.features.teacher_scope;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.course.dto.CourseDTO;
import vacademy.io.admin_core_service.features.course.dto.CourseDTOWithDetails;
import vacademy.io.admin_core_service.features.engagement.planning.EngagementTeacherScope;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.study_library.dto.LevelDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.SessionDTOWithDetails;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeCourses;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.institute.dto.LevelDTO;
import vacademy.io.common.institute.dto.PackageSessionDTO;
import vacademy.io.common.institute.dto.SessionDTO;
import vacademy.io.common.institute.entity.PackageEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TeacherScopeTest {

    private static final String INSTITUTE = "inst-1";
    private static final Map<String, String> ASSIGNED = Map.of("ps-a", "course-1", "ps-b", "course-1");

    // ------------------------------------------------------------- decision

    @Test
    void settingOffIsOffForEveryone() {
        TeacherScope scope = TeacherScope.decide(false, true, false, () -> ASSIGNED);
        assertFalse(scope.restricted());
        assertTrue(scope.allowsBatch("anything"));
        assertTrue(scope.allowsCourse("anything"));
    }

    @Test
    void adminIsNeverRestricted() {
        AtomicInteger loads = new AtomicInteger();
        TeacherScope scope = TeacherScope.decide(true, true, true, () -> {
            loads.incrementAndGet();
            return ASSIGNED;
        });
        assertFalse(scope.restricted());
        assertEquals(0, loads.get(), "assignments are not read for an admin");
    }

    @Test
    void nonTeacherIsNotRestricted() {
        assertFalse(TeacherScope.decide(true, false, false, () -> ASSIGNED).restricted());
    }

    @Test
    void teacherIsLimitedToAssignedBatchesAndTheirCourses() {
        TeacherScope scope = TeacherScope.decide(true, true, false, () -> ASSIGNED);
        assertTrue(scope.restricted());
        assertTrue(scope.allowsBatch("ps-a"));
        assertFalse(scope.allowsBatch("ps-z"));
        assertFalse(scope.allowsBatch(null));
        assertTrue(scope.allowsCourse("course-1"));
        assertFalse(scope.allowsCourse("course-2"));
    }

    @Test
    void teacherWithNoAssignmentsSeesNothing() {
        TeacherScope scope = TeacherScope.decide(true, true, false, Map::of);
        assertTrue(scope.restricted());
        assertEquals(List.of(TeacherScope.NONE), scope.narrowBatchFilter(null));
        assertEquals(List.of(TeacherScope.NONE), scope.narrowBatchFilter(List.of("ps-a")));
        assertTrue(scope.keepBatches(List.of("ps-a"), id -> id).isEmpty());
        assertFalse(scope.allowsCourse("course-1"));
    }

    // --------------------------------------------------------- batch filter

    @Test
    void unrestrictedFilterIsUnchanged() {
        assertNull(TeacherScope.OFF.narrowBatchFilter(null));
        assertEquals(List.of("ps-z"), TeacherScope.OPEN.narrowBatchFilter(List.of("ps-z")));
    }

    @Test
    void noRequestedBatchMeansEveryAssignedBatch() {
        TeacherScope scope = TeacherScope.decide(true, true, false, () -> ASSIGNED);
        assertEquals(java.util.Set.of("ps-a", "ps-b"), new java.util.HashSet<>(scope.narrowBatchFilter(List.of())));
        assertEquals(java.util.Set.of("ps-a", "ps-b"), new java.util.HashSet<>(scope.narrowBatchFilter(java.util.Arrays.asList("", null))));
    }

    @Test
    void requestedBatchesAreIntersected() {
        TeacherScope scope = TeacherScope.decide(true, true, false, () -> ASSIGNED);
        assertEquals(List.of("ps-a"), scope.narrowBatchFilter(List.of("ps-a", "ps-z")));
        assertEquals(List.of(TeacherScope.NONE), scope.narrowBatchFilter(List.of("ps-z")),
                "an unassigned batch must match nothing, never fall back to 'no filter'");
    }

    // ------------------------------------------------------- course payloads

    @Test
    void courseInitIsNarrowedToAssignedBatchesSessionsAndLevels() {
        TeacherScope scope = TeacherScope.decide(true, true, false, () -> Map.of("ps-a", "course-1"));
        CourseDTOWithDetails assigned = course("course-1",
                List.of(batch("ps-a", "s1", "l1"), batch("ps-b", "s1", "l2"), batch("ps-c", "s2", "l1")),
                List.of(session("s1", "l1", "l2"), session("s2", "l1")));
        CourseDTOWithDetails other = course("course-2", List.of(batch("ps-x", "s1", "l1")), List.of(session("s1", "l1")));

        List<CourseDTOWithDetails> result = TeacherScopeCourses.narrow(new ArrayList<>(List.of(assigned, other)), scope);

        assertEquals(1, result.size());
        CourseDTOWithDetails kept = result.get(0);
        assertEquals(List.of("ps-a"), kept.getPackageSessions().stream().map(PackageSessionDTO::getId).toList());
        assertEquals(1, kept.getSessions().size());
        assertEquals("s1", kept.getSessions().get(0).getSessionDTO().getId());
        assertEquals(List.of("l1"), kept.getSessions().get(0).getLevelWithDetails().stream()
                .map(LevelDTOWithDetails::getId).toList());
    }

    @Test
    void unrestrictedCoursesAreUntouched() {
        List<CourseDTOWithDetails> courses = new ArrayList<>(List.of(
                course("course-2", List.of(batch("ps-x", "s1", "l1")), List.of(session("s1", "l1")))));
        assertSame(courses, TeacherScopeCourses.narrow(courses, TeacherScope.OFF));
        assertEquals(1, courses.get(0).getPackageSessions().size());
    }

    // ------------------------------------------------------- the service

    private final FacultySubjectPackageSessionMappingRepository faculty =
            mock(FacultySubjectPackageSessionMappingRepository.class);
    private final EngagementTeacherScope assignments = mock(EngagementTeacherScope.class);
    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<InstituteSettingService> settingsProvider = mock(ObjectProvider.class);
    private final TeacherScopeService service = new TeacherScopeService(
            new BranchScope(faculty, mock(JwtService.class)), assignments, ValidatorSwitches.off(new InstituteAccessValidator()),
            settingsProvider, new ObjectMapper());

    @BeforeEach
    void request() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(settingsProvider.getObject()).thenReturn(settings);
        when(assignments.activeAssignmentsOf(anyString(), anyString())).thenReturn(ASSIGNED);
    }

    @AfterEach
    void reset() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true); // learners and staff alike carry it; it must grant nothing
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    @Test
    void teacherIsRestrictedWhenTheSettingIsOn() {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, TeacherScopeService.SETTING_KEY))
                .thenReturn(Map.of("enabled", true));
        TeacherScope scope = service.scopeFor(principal("u-teacher", "TEACHER"), INSTITUTE);
        assertTrue(scope.restricted());
        assertEquals(ASSIGNED.keySet(), scope.batchIds());
    }

    @Test
    void teacherIsOpenWhenTheSettingIsOffOrMissingOrUnreadable() {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, TeacherScopeService.SETTING_KEY))
                .thenReturn(Map.of("enabled", false));
        assertFalse(service.scopeFor(principal("u-1", "TEACHER"), INSTITUTE).restricted());

        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, TeacherScopeService.SETTING_KEY)).thenReturn(null);
        assertFalse(service.scopeFor(principal("u-2", "TEACHER"), INSTITUTE).restricted());

        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, TeacherScopeService.SETTING_KEY))
                .thenThrow(new RuntimeException("boom"));
        assertFalse(service.scopeFor(principal("u-3", "TEACHER"), INSTITUTE).restricted());
    }

    @Test
    void adminTeacherAndNonTeachersAreNeverRestrictedAndDoNotReadTheSetting() {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, TeacherScopeService.SETTING_KEY))
                .thenReturn(Map.of("enabled", true));
        assertFalse(service.scopeFor(principal("u-admin", "ADMIN", "TEACHER"), INSTITUTE).restricted());
        assertFalse(service.scopeFor(principal("u-learner", "STUDENT"), INSTITUTE).restricted());
        assertFalse(service.scopeFor(principal("u-custom", "EVALUATOR"), INSTITUTE).restricted());
        assertFalse(service.scopeFor(null, INSTITUTE).restricted());
        verify(settings, never()).getSettingByInstituteIdAndKey(anyString(), anyString());
    }

    @Test
    void scopeIsReadOncePerRequest() {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, TeacherScopeService.SETTING_KEY))
                .thenReturn(Map.of("enabled", "true"));
        CustomUserDetails teacher = principal("u-teacher", "TEACHER");
        service.scopeFor(teacher, INSTITUTE);
        service.scopeFor(teacher, INSTITUTE);
        service.scopeFor(teacher, INSTITUTE);
        verify(assignments, times(1)).activeAssignmentsOf("u-teacher", INSTITUTE);
        verify(settings, times(1)).getSettingByInstituteIdAndKey(INSTITUTE, TeacherScopeService.SETTING_KEY);
    }

    @Test
    void outOfScopeCourseIsRefusedUnlessTheTeacherCreatedIt() {
        CustomUserDetails teacher = principal("u-teacher", "TEACHER");
        TeacherScope scope = TeacherScope.decide(true, true, false, () -> ASSIGNED);
        assertDoesNotThrow(() -> service.requireCourse(scope, teacher, "course-1", "someone-else"));
        assertThrows(ForbiddenException.class, () -> service.requireCourse(scope, teacher, "course-2", "someone-else"));
        assertDoesNotThrow(() -> service.requireCourse(scope, teacher, "course-2", "u-teacher"));
        assertThrows(ForbiddenException.class, () -> service.requireBatch(scope, "ps-z"));
    }

    // ------------------------------------------------------------- builders

    private static CourseDTOWithDetails course(String id, List<PackageSessionDTO> batches,
                                               List<SessionDTOWithDetails> sessions) {
        PackageEntity pkg = new PackageEntity();
        pkg.setId(id);
        CourseDTO course = new CourseDTO(pkg);
        return new CourseDTOWithDetails(course, new ArrayList<>(sessions), new ArrayList<>(batches));
    }

    private static PackageSessionDTO batch(String id, String sessionId, String levelId) {
        PackageSessionDTO dto = new PackageSessionDTO();
        dto.setId(id);
        SessionDTO session = new SessionDTO();
        session.setId(sessionId);
        LevelDTO level = new LevelDTO();
        level.setId(levelId);
        dto.setSession(session);
        dto.setLevel(level);
        return dto;
    }

    private static SessionDTOWithDetails session(String sessionId, String... levelIds) {
        SessionDTO session = new SessionDTO();
        session.setId(sessionId);
        List<LevelDTOWithDetails> levels = new ArrayList<>();
        for (String levelId : levelIds) {
            LevelDTOWithDetails level = mock(LevelDTOWithDetails.class);
            when(level.getId()).thenReturn(levelId);
            levels.add(level);
        }
        return new SessionDTOWithDetails(session, levels);
    }
}
