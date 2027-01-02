package vacademy.io.admin_core_service.features.content_scope;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.BatchInstitute;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.ChapterLink;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.SlidePlacement;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.faculty.entity.FacultySubjectPackageSessionMapping;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Branch lectures: who may write which course content. */
class ContentScopeGuardTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_INSTITUTE = "inst-2";
    private static final String MY_BATCH = "ps-mine";
    private static final String MY_BATCH_2 = "ps-mine-2";
    private static final String OTHER_BATCH = "ps-other";
    private static final String OWN_CHAPTER = "ch-own";
    private static final String SHARED_CHAPTER = "ch-shared";
    private static final String OTHERS_CHAPTER = "ch-others";
    private static final String OTHER_BATCH_2 = "ps-other-2";
    private static final String KEY = "CONTENT_OWNERSHIP_SETTING";

    private final ContentScopeRepository repository = mock(ContentScopeRepository.class);
    private final FacultySubjectPackageSessionMappingRepository faculty =
            mock(FacultySubjectPackageSessionMappingRepository.class);
    private final InstituteSettingService settings = mock(InstituteSettingService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<InstituteSettingService> settingsProvider = mock(ObjectProvider.class);
    private final ContentScopeGuard guard = new ContentScopeGuard(repository,
            new BranchScope(faculty, mock(JwtService.class)), settingsProvider, new ObjectMapper());

    private final CustomUserDetails branchTeacher = principal("u-branch", "BRANCH FACULTY");
    private final CustomUserDetails admin = principal("u-admin", "ADMIN");
    private final CustomUserDetails teacher = principal("u-teacher", "TEACHER");

    @BeforeEach
    void setUp() {
        clientIdHeader(INSTITUTE);
        when(settingsProvider.getObject()).thenReturn(settings);
        setting(INSTITUTE, true);
        // The branch teacher: an active mapping, and grants on two batches of the institute.
        FacultySubjectPackageSessionMapping mapping = new FacultySubjectPackageSessionMapping();
        mapping.setStatus("ACTIVE");
        when(faculty.findByUserId("u-branch")).thenReturn(List.of(mapping));
        when(faculty.findByUserId("u-admin")).thenReturn(List.of(mapping));
        when(faculty.findAccessIdsByUserIdAndInstituteId(eq("u-branch"), eq(INSTITUTE), any()))
                .thenReturn(List.of(MY_BATCH, MY_BATCH_2));
        // Everyone here holds a faculty mapping in the institute, so the setting and role decide.
        when(repository.findInstituteIdsWithFacultyMappings(anyString())).thenReturn(List.of(INSTITUTE));

        when(repository.findBatchInstitutes(anyCollection())).thenAnswer(call -> {
            java.util.Collection<String> ids = call.getArgument(0);
            return ids.stream().filter(id -> id.startsWith("ps-")).map(id -> batch(id, INSTITUTE)).toList();
        });
        when(repository.findLiveChapterLinks(anyCollection())).thenAnswer(call -> {
            java.util.Collection<String> ids = call.getArgument(0);
            List<ChapterLink> links = new java.util.ArrayList<>();
            if (ids.contains(OWN_CHAPTER)) {
                links.add(link(OWN_CHAPTER, MY_BATCH, "ACTIVE"));
                links.add(link(OWN_CHAPTER, MY_BATCH_2, "ACTIVE"));
            }
            if (ids.contains(SHARED_CHAPTER)) {
                links.add(link(SHARED_CHAPTER, MY_BATCH, "ACTIVE"));
                links.add(link(SHARED_CHAPTER, OTHER_BATCH, "ACTIVE"));
            }
            if (ids.contains(OTHERS_CHAPTER)) {
                links.add(link(OTHERS_CHAPTER, OTHER_BATCH, "ACTIVE"));
                links.add(link(OTHERS_CHAPTER, OTHER_BATCH_2, "ACTIVE"));
            }
            return links;
        });
    }

    @AfterEach
    void resetRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ------------------------------------------------------------ setting off

    @Test
    @DisplayName("setting off: nothing is checked and no role or grant lookup runs")
    void settingOffChecksNothing() {
        setting(INSTITUTE, false);

        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, SHARED_CHAPTER));
        assertDoesNotThrow(() -> guard.requireChapterCreate(branchTeacher, List.of(OTHER_BATCH)));
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, SHARED_CHAPTER, "s-1"));
        assertDoesNotThrow(() -> guard.requireUnrestrictedForBatches(branchTeacher, List.of(OTHER_BATCH)));

        verifyNoInteractions(faculty);
        // ...and no chapter or slide is resolved either: one lookup of the caller's institutes, then the setting.
        verify(repository, never()).findLiveChapterLinks(anyCollection());
        verify(repository, never()).findLiveSlidePlacements(anyCollection());
        verify(repository, never()).findBatchInstitutes(anyCollection());
        ContentScopeGuard.Scope scope = guard.scopeFor(branchTeacher, INSTITUTE);
        assertFalse(scope.enabled());
        assertFalse(scope.restricted());
        assertTrue(scope.batchIds().isEmpty());
        verifyNoInteractions(faculty);
    }

    @Test
    @DisplayName("setting absent or unreadable counts as off")
    void absentOrBrokenSettingIsOff() {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, KEY)).thenReturn(null);
        assertFalse(guard.branchLecturesEnabled(INSTITUTE));
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, KEY)).thenThrow(new RuntimeException("boom"));
        assertFalse(guard.branchLecturesEnabled(INSTITUTE));
        when(settings.getSettingByInstituteIdAndKey(OTHER_INSTITUTE, KEY)).thenReturn(Map.of("branchLectures", "yes"));
        assertFalse(guard.branchLecturesEnabled(OTHER_INSTITUTE));
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, SHARED_CHAPTER));
    }

    // ------------------------------------------------------ unrestricted roles

    @Test
    @DisplayName("ADMIN and TEACHER are untouched, and their grants are never read")
    void adminAndTeacherUntouched() {
        for (CustomUserDetails user : List.of(admin, teacher)) {
            assertDoesNotThrow(() -> guard.requireChapterWrite(user, SHARED_CHAPTER));
            assertDoesNotThrow(() -> guard.requireChapterCreate(user, List.of(OTHER_BATCH)));
            assertDoesNotThrow(() -> guard.requireSlideWrite(user, SHARED_CHAPTER, "s-1", "src-1"));
            assertDoesNotThrow(() -> guard.requireUnrestrictedForBatches(user, List.of(OTHER_BATCH)));
            ContentScopeGuard.Scope scope = guard.scopeFor(user, INSTITUTE);
            assertTrue(scope.enabled());
            assertFalse(scope.restricted());
        }
        verify(faculty, never()).findAccessIdsByUserIdAndInstituteId(anyString(), anyString(), any());
        verify(faculty, never()).findByUserId(anyString());
        verify(repository, never()).findLiveChapterLinks(anyCollection());
    }

    @Test
    @DisplayName("a caller with no faculty mapping anywhere costs one lookup: no setting, role or grant read")
    void noFacultyMappingIsTheFastPath() {
        when(repository.findInstituteIdsWithFacultyMappings("u-admin")).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.requireSlideWrite(admin, SHARED_CHAPTER, "s-1", "src-1"));
        assertDoesNotThrow(() -> guard.requireChapterWrite(admin, List.of(SHARED_CHAPTER), List.of(OTHER_BATCH)));
        assertDoesNotThrow(() -> guard.requireStructureWrite(admin, List.of(MY_BATCH), List.of("sub-1"), List.of("mod-1")));
        verifyNoInteractions(faculty, settings);
        verify(repository, never()).findLiveChapterLinks(anyCollection());
        verify(repository, never()).findLiveSlidePlacements(anyCollection());
        verify(repository, never()).findChapterIdsBySourceIds(anyCollection());
    }

    @Test
    @DisplayName("a custom role with no faculty mapping, or none on this institute's batches, is not restricted")
    void noGrantsMeansNotRestricted() {
        CustomUserDetails custom = principal("u-custom", "ACCOUNTANT");
        when(faculty.findByUserId("u-custom")).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.requireChapterWrite(custom, SHARED_CHAPTER));
        verify(faculty, never()).findAccessIdsByUserIdAndInstituteId(eq("u-custom"), anyString(), any());

        CustomUserDetails elsewhere = principal("u-elsewhere", "BRANCH FACULTY", "HAS_FACULTY_ASSIGNED");
        when(faculty.findAccessIdsByUserIdAndInstituteId(eq("u-elsewhere"), eq(INSTITUTE), any())).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.requireChapterWrite(elsewhere, SHARED_CHAPTER));
        assertFalse(guard.scopeFor(elsewhere, INSTITUTE).restricted());
    }

    @Test
    @DisplayName("an ADMIN authority minted for another institute does not lift the restriction here")
    void adminOfAnotherInstituteIsNotAdminHere() {
        clientIdHeader(OTHER_INSTITUTE);
        when(faculty.findAccessIdsByUserIdAndInstituteId(eq("u-admin"), eq(INSTITUTE), any()))
                .thenReturn(List.of(MY_BATCH));
        assertThrows(ForbiddenException.class, () -> guard.requireChapterWrite(admin, SHARED_CHAPTER));
    }

    // ------------------------------------------------------------- no principal

    @Test
    @DisplayName("no end-user principal: every check is a no-op and nothing is looked up")
    void noPrincipalIsNoOp() {
        CustomUserDetails blank = principal(null, "BRANCH FACULTY");
        for (CustomUserDetails user : Arrays.asList(null, blank)) {
            assertDoesNotThrow(() -> guard.requireChapterCreate(user, List.of(OTHER_BATCH)));
            assertDoesNotThrow(() -> guard.requireChapterCreate(user, OTHER_BATCH + "," + MY_BATCH));
            assertDoesNotThrow(() -> guard.requireChapterWrite(user, SHARED_CHAPTER));
            assertDoesNotThrow(() -> guard.requireChapterWrite(user, SHARED_CHAPTER, OTHER_BATCH));
            assertDoesNotThrow(() -> guard.requireChaptersWrite(user, List.of(SHARED_CHAPTER)));
            assertDoesNotThrow(() -> guard.requireSlideWrite(user, SHARED_CHAPTER, "s-1", "src-1"));
            assertDoesNotThrow(() -> guard.requireSlideWrite(user, SHARED_CHAPTER, new SlideDTO()));
            assertDoesNotThrow(() -> guard.requireSlidesWrite(user, List.of("s-1")));
            assertDoesNotThrow(() -> guard.requireStructureWrite(user, List.of(MY_BATCH), List.of("sub"), List.of("mod")));
            assertDoesNotThrow(() -> guard.requireUnrestrictedForBatches(user, List.of(MY_BATCH)));
            assertDoesNotThrow(() -> guard.requireUnrestrictedForCourse(user, "course"));
        }
        verifyNoInteractions(repository, faculty, settings);
    }

    @Test
    @DisplayName("the request's user is found from the request, and is null outside one")
    void requestCaller() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("user", branchTeacher);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertSame(branchTeacher, guard.requestCaller());

        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        assertNull(guard.requestCaller());
        RequestContextHolder.resetRequestAttributes();
        assertNull(guard.requestCaller());
    }

    // ----------------------------------------------------------------- chapters

    @Test
    @DisplayName("own chapter: every live link is a granted batch; shared: any link outside the grants")
    void ownVersusSharedChapter() {
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, OWN_CHAPTER));
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> guard.requireChapterWrite(branchTeacher, SHARED_CHAPTER));
        assertEquals(ContentScopeGuard.SHARED_LECTURE, refused.getMessage());
        assertThrows(ForbiddenException.class,
                () -> guard.requireChaptersWrite(branchTeacher, List.of(OWN_CHAPTER, SHARED_CHAPTER)));
    }

    @Test
    @DisplayName("a deleted link to another batch no longer makes a chapter shared; a chapter deleted everywhere keeps its last answer")
    void deletedLinks() {
        when(repository.findLiveChapterLinks(anyCollection())).thenReturn(List.of(link("ch-was-shared", MY_BATCH, "ACTIVE")));
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, "ch-was-shared"));
        verify(repository, never()).findDeletedChapterLinks(anyCollection());

        when(repository.findLiveChapterLinks(anyCollection())).thenReturn(List.of());
        when(repository.findDeletedChapterLinks(List.of("ch-gone"))).thenReturn(List.of(
                link("ch-gone", MY_BATCH, "DELETED"), link("ch-gone", OTHER_BATCH, "DELETED")));
        assertThrows(ForbiddenException.class, () -> guard.requireChapterWrite(branchTeacher, "ch-gone"));

        when(repository.findDeletedChapterLinks(List.of("ch-mine-gone")))
                .thenReturn(List.of(link("ch-mine-gone", MY_BATCH, "DELETED")));
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, "ch-mine-gone"));

        when(repository.findDeletedChapterLinks(List.of("ch-unlinked"))).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, "ch-unlinked"));
    }

    @Test
    @DisplayName("create: every requested batch must be granted")
    void createOnlyOnGrantedBatches() {
        assertDoesNotThrow(() -> guard.requireChapterCreate(branchTeacher, List.of(MY_BATCH)));
        assertDoesNotThrow(() -> guard.requireChapterCreate(branchTeacher, MY_BATCH + "," + MY_BATCH_2));
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> guard.requireChapterCreate(branchTeacher, MY_BATCH + "," + OTHER_BATCH));
        assertEquals(ContentScopeGuard.BATCH_NOT_GRANTED, refused.getMessage());
        assertThrows(ForbiddenException.class, () -> guard.requireChapterCreate(branchTeacher, List.of(OTHER_BATCH)));
    }

    @Test
    @DisplayName("update / copy / move: an own chapter may still not be linked to a batch outside the grants")
    void ownChapterCannotBeLinkedOutsideGrants() {
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, OWN_CHAPTER, MY_BATCH + "," + MY_BATCH_2));
        assertEquals(ContentScopeGuard.BATCH_NOT_GRANTED, assertThrows(ForbiddenException.class,
                () -> guard.requireChapterWrite(branchTeacher, OWN_CHAPTER, MY_BATCH + "," + OTHER_BATCH)).getMessage());
        assertEquals(ContentScopeGuard.SHARED_LECTURE, assertThrows(ForbiddenException.class,
                () -> guard.requireChapterWrite(branchTeacher, List.of(SHARED_CHAPTER), List.of(MY_BATCH))).getMessage());
    }

    // ------------------------------------------------------------------- slides

    @Test
    @DisplayName("a new slide is judged by the chapter it is written into")
    void newSlideByTargetChapter() {
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-new"));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, SHARED_CHAPTER, "s-new"));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, SHARED_CHAPTER, (String) null));
    }

    @Test
    @DisplayName("an existing slide is resolved to its chapters: naming an own chapter does not open a shared slide")
    void slideResolvedThroughChapterToSlides() {
        when(repository.findLiveSlidePlacements(List.of("s-shared")))
                .thenReturn(List.of(placement("s-shared", SHARED_CHAPTER, "PUBLISHED")));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-shared"));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, null, "s-shared"));
        assertThrows(ForbiddenException.class, () -> guard.requireSlidesWrite(branchTeacher, List.of("s-shared")));

        when(repository.findLiveSlidePlacements(List.of("s-own")))
                .thenReturn(List.of(placement("s-own", OWN_CHAPTER, "DRAFT")));
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-own"));
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, null, "s-own"));
        assertDoesNotThrow(() -> guard.requireSlidesWrite(branchTeacher, List.of("s-own")));
    }

    @Test
    @DisplayName("a slide in more than one chapter needs every one of them to be own")
    void slideInSeveralChapters() {
        when(repository.findLiveSlidePlacements(List.of("s-both"))).thenReturn(List.of(
                placement("s-both", OWN_CHAPTER, "PUBLISHED"), placement("s-both", SHARED_CHAPTER, "PUBLISHED")));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-both"));

        // The shared placement was deleted (the slide was moved out): only the live one counts.
        when(repository.findLiveSlidePlacements(List.of("s-moved")))
                .thenReturn(List.of(placement("s-moved", OWN_CHAPTER, "PUBLISHED")));
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-moved"));
        verify(repository, never()).findDeletedSlidePlacements(anyCollection());

        // Deleted everywhere: the deleted placements decide, so a deleted shared slide cannot be revived.
        when(repository.findDeletedSlidePlacements(List.of("s-dead")))
                .thenReturn(List.of(placement("s-dead", SHARED_CHAPTER, "DELETED")));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, null, "s-dead"));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-dead"));

        // Several slides: each is resolved on its own.
        when(repository.findLiveSlidePlacements(List.of("s-a", "s-b")))
                .thenReturn(List.of(placement("s-a", OWN_CHAPTER, "PUBLISHED")));
        when(repository.findDeletedSlidePlacements(List.of("s-b")))
                .thenReturn(List.of(placement("s-b", SHARED_CHAPTER, "DELETED")));
        assertThrows(ForbiddenException.class, () -> guard.requireSlidesWrite(branchTeacher, List.of("s-a", "s-b")));
    }

    @Test
    @DisplayName("the content row named in the body is resolved too: an own slide cannot carry a shared slide's content id")
    void contentRowResolved() {
        when(repository.findChapterIdsBySourceIds(List.of("src-shared"))).thenReturn(List.of(SHARED_CHAPTER));
        when(repository.findChapterIdsBySourceIds(List.of("src-own"))).thenReturn(List.of(OWN_CHAPTER));
        when(repository.findChapterIdsBySourceIds(List.of("src-new"))).thenReturn(List.of());

        assertThrows(ForbiddenException.class,
                () -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-new", "src-shared"));
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-new", "src-own"));
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, "s-new", "src-new"));

        SlideDTO body = new SlideDTO();
        body.setId("s-new");
        QuizSlideDTO quiz = new QuizSlideDTO();
        quiz.setId("src-shared");
        body.setQuizSlide(quiz);
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, body));
        quiz.setId("src-own");
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, OWN_CHAPTER, body));
    }

    // ---------------------------------------------------- structure and courses

    @Test
    @DisplayName("subject and module writes are refused for a restricted caller only")
    void structureWrites() {
        when(repository.findInstituteIdsBySubjectIds(eq(List.of("sub-1")), anyCollection())).thenReturn(List.of(INSTITUTE));
        when(repository.findInstituteIdsByModuleIds(eq(List.of("mod-1")), anyCollection())).thenReturn(List.of(INSTITUTE));

        assertEquals(ContentScopeGuard.SHARED_STRUCTURE, assertThrows(ForbiddenException.class,
                () -> guard.requireStructureWrite(branchTeacher, List.of(MY_BATCH), null, null)).getMessage());
        assertThrows(ForbiddenException.class,
                () -> guard.requireStructureWrite(branchTeacher, null, List.of("sub-1"), null));
        assertThrows(ForbiddenException.class,
                () -> guard.requireStructureWrite(branchTeacher, null, null, List.of("mod-1")));
        // A subject of some other institute only.
        assertDoesNotThrow(() -> guard.requireStructureWrite(branchTeacher, null, List.of("sub-elsewhere"), null));

        // ADMIN and TEACHER, mapping or not, are not restricted.
        assertDoesNotThrow(() -> guard.requireStructureWrite(teacher, List.of(MY_BATCH), List.of("sub-1"), List.of("mod-1")));
        assertDoesNotThrow(() -> guard.requireStructureWrite(admin, List.of(MY_BATCH), List.of("sub-1"), List.of("mod-1")));
    }

    @Test
    @DisplayName("whole-batch and whole-course operations are refused for a restricted caller only")
    void courseLevelOperations() {
        when(repository.findInstituteIdsByCourseIds(List.of("course-1"))).thenReturn(List.of(INSTITUTE));
        assertEquals(ContentScopeGuard.COURSE_LEVEL, assertThrows(ForbiddenException.class,
                () -> guard.requireUnrestrictedForBatches(branchTeacher, List.of(MY_BATCH))).getMessage());
        assertThrows(ForbiddenException.class, () -> guard.requireUnrestrictedForCourse(branchTeacher, "course-1"));
        assertDoesNotThrow(() -> guard.requireUnrestrictedForBatches(admin, List.of(MY_BATCH)));
        assertDoesNotThrow(() -> guard.requireUnrestrictedForCourse(teacher, "course-1"));
    }

    // ---------------------------------------------------- shared content roles

    @Test
    @DisplayName("shared content role: a lecture any granted batch uses is writable; one only other batches use is not")
    void sharedContentRoleChapters() {
        sharedContentRoles(INSTITUTE, " branch faculty ");

        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, SHARED_CHAPTER));
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, OWN_CHAPTER));
        assertEquals(ContentScopeGuard.OTHER_BATCHES_LECTURE, assertThrows(ForbiddenException.class,
                () -> guard.requireChapterWrite(branchTeacher, OTHERS_CHAPTER)).getMessage());
        assertThrows(ForbiddenException.class,
                () -> guard.requireChaptersWrite(branchTeacher, List.of(SHARED_CHAPTER, OTHERS_CHAPTER)));

        // Slides follow the chapters they sit in.
        when(repository.findLiveSlidePlacements(List.of("s-shared"))).thenReturn(List.of(placement("s-shared", SHARED_CHAPTER, "ACTIVE")));
        when(repository.findLiveSlidePlacements(List.of("s-others"))).thenReturn(List.of(placement("s-others", OTHERS_CHAPTER, "ACTIVE")));
        assertDoesNotThrow(() -> guard.requireSlideWrite(branchTeacher, null, "s-shared"));
        assertThrows(ForbiddenException.class, () -> guard.requireSlideWrite(branchTeacher, null, "s-others"));
    }

    @Test
    @DisplayName("shared content role: a write naming batches needs one granted batch among them")
    void sharedContentRoleBatches() {
        sharedContentRoles(INSTITUTE, "BRANCH FACULTY");

        assertDoesNotThrow(() -> guard.requireChapterCreate(branchTeacher, List.of(MY_BATCH, OTHER_BATCH)));
        assertEquals(ContentScopeGuard.BATCH_NOT_GRANTED, assertThrows(ForbiddenException.class,
                () -> guard.requireChapterCreate(branchTeacher, List.of(OTHER_BATCH, OTHER_BATCH_2))).getMessage());
        assertDoesNotThrow(() -> guard.requireChapterWrite(branchTeacher, SHARED_CHAPTER, MY_BATCH + "," + OTHER_BATCH));
        assertThrows(ForbiddenException.class,
                () -> guard.requireChapterWrite(branchTeacher, SHARED_CHAPTER, OTHER_BATCH));
    }

    @Test
    @DisplayName("shared content role: subjects and modules open, whole-batch and whole-course operations still refused")
    void sharedContentRoleStructure() {
        sharedContentRoles(INSTITUTE, "Branch Faculty");
        when(repository.findInstituteIdsBySubjectIds(eq(List.of("sub-1")), anyCollection())).thenReturn(List.of(INSTITUTE));
        when(repository.findInstituteIdsByModuleIds(eq(List.of("mod-1")), anyCollection())).thenReturn(List.of(INSTITUTE));
        when(repository.findInstituteIdsByCourseIds(List.of("course-1"))).thenReturn(List.of(INSTITUTE));

        assertDoesNotThrow(() -> guard.requireStructureWrite(branchTeacher, List.of(MY_BATCH), List.of("sub-1"), List.of("mod-1")));
        assertEquals(ContentScopeGuard.COURSE_LEVEL, assertThrows(ForbiddenException.class,
                () -> guard.requireUnrestrictedForBatches(branchTeacher, List.of(MY_BATCH))).getMessage());
        assertThrows(ForbiddenException.class, () -> guard.requireUnrestrictedForCourse(branchTeacher, "course-1"));

        ContentScopeGuard.Scope scope = guard.scopeFor(branchTeacher, INSTITUTE);
        assertTrue(scope.restricted());
        assertTrue(scope.sharedContent());
    }

    @Test
    @DisplayName("role not listed, empty list or no list: the branch rules are unchanged")
    void sharedContentRoleNotListed() {
        when(repository.findInstituteIdsBySubjectIds(eq(List.of("sub-1")), anyCollection())).thenReturn(List.of(INSTITUTE));
        for (Object roles : List.<Object>of(List.of("ACCOUNTANT"), List.of(), "BRANCH FACULTY")) {
            when(settings.getSettingByInstituteIdAndKey(INSTITUTE, KEY))
                    .thenReturn(Map.of("branchLectures", true, "sharedContentRoles", roles));
            assertEquals(ContentScopeGuard.SHARED_LECTURE, assertThrows(ForbiddenException.class,
                    () -> guard.requireChapterWrite(branchTeacher, SHARED_CHAPTER)).getMessage());
            assertThrows(ForbiddenException.class,
                    () -> guard.requireChapterCreate(branchTeacher, List.of(MY_BATCH, OTHER_BATCH)));
            assertThrows(ForbiddenException.class,
                    () -> guard.requireStructureWrite(branchTeacher, null, List.of("sub-1"), null));
            assertFalse(guard.scopeFor(branchTeacher, INSTITUTE).sharedContent());
        }
        setting(INSTITUTE, true);
        assertFalse(guard.scopeFor(branchTeacher, INSTITUTE).sharedContent());
        assertFalse(guard.scopeFor(admin, INSTITUTE).sharedContent());
    }

    @Test
    @DisplayName("shared content roles do nothing while branch lectures is off, or for ADMIN and TEACHER")
    void sharedContentRolesNeedTheSwitch() {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE, KEY))
                .thenReturn(Map.of("branchLectures", false, "sharedContentRoles", List.of("BRANCH FACULTY")));
        ContentScopeGuard.Scope off = guard.scopeFor(branchTeacher, INSTITUTE);
        assertFalse(off.enabled());
        assertFalse(off.sharedContent());

        sharedContentRoles(INSTITUTE, "TEACHER", "ADMIN");
        assertFalse(guard.scopeFor(teacher, INSTITUTE).restricted());
        assertFalse(guard.scopeFor(teacher, INSTITUTE).sharedContent());
    }

    // -------------------------------------------------------------- read helper

    @Test
    @DisplayName("scope: enabled, restricted and the granted batches")
    void scopeForTheReadHelper() {
        ContentScopeGuard.Scope scope = guard.scopeFor(branchTeacher, INSTITUTE);
        assertTrue(scope.enabled());
        assertTrue(scope.restricted());
        assertEquals(Set.of(MY_BATCH, MY_BATCH_2), scope.batchIds());

        setting(OTHER_INSTITUTE, false);
        assertFalse(guard.scopeFor(branchTeacher, OTHER_INSTITUTE).enabled());
        assertFalse(guard.scopeFor(branchTeacher, null).enabled());
    }

    // ------------------------------------------------------------------ helpers

    private void setting(String instituteId, boolean on) {
        when(settings.getSettingByInstituteIdAndKey(instituteId, KEY)).thenReturn(Map.of("branchLectures", on));
    }

    private void sharedContentRoles(String instituteId, String... roles) {
        when(settings.getSettingByInstituteIdAndKey(instituteId, KEY))
                .thenReturn(Map.of("branchLectures", true, "sharedContentRoles", List.of(roles)));
    }

    private static void clientIdHeader(String clientId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", clientId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId == null ? "nobody" : userId);
        dto.setFullName("Test User");
        dto.setRootUser(false);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static BatchInstitute batch(String batchId, String instituteId) {
        return new BatchInstitute() {
            public String getBatchId() { return batchId; }
            public String getInstituteId() { return instituteId; }
        };
    }

    private static ChapterLink link(String chapterId, String batchId, String status) {
        return new ChapterLink() {
            public String getChapterId() { return chapterId; }
            public String getBatchId() { return batchId; }
            public String getStatus() { return status; }
            public String getInstituteId() { return INSTITUTE; }
        };
    }

    private static SlidePlacement placement(String slideId, String chapterId, String status) {
        return new SlidePlacement() {
            public String getSlideId() { return slideId; }
            public String getChapterId() { return chapterId; }
            public String getStatus() { return status; }
        };
    }
}
