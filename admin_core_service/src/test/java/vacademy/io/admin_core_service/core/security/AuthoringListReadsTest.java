package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.projection.SpelAwareProxyProjectionFactory;
import vacademy.io.admin_core_service.features.chapter.dto.ChapterDTO;
import vacademy.io.admin_core_service.features.chapter.dto.ChapterDTOWithDetail;
import vacademy.io.admin_core_service.features.module.dto.ModuleDTO;
import vacademy.io.admin_core_service.features.slide.controller.LearnerSlideController;
import vacademy.io.admin_core_service.features.slide.controller.SlideController;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDetailWithOperationProjection;
import vacademy.io.admin_core_service.features.slide.service.LearnerSlideService;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.admin_core_service.features.study_library.controller.StudyLibraryController;
import vacademy.io.admin_core_service.features.study_library.dto.ChapterDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.ModuleDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.service.StudyLibraryService;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The lists the course editor reads by chapter or batch id, for each value of security.reads.mode:
 * the slides of a chapter, the chapters and slides of a module in a batch, the modules and
 * chapters of a subject in a batch, and the slides of a chapter with one learner's progress.
 * They answer the authors of the course; who that is, what a request costs and which line is
 * written.
 */
class AuthoringListReadsTest extends CourseContentReadRoutes {

    private static final String SLIDES = "/admin-core-service/slide/v1/slides";
    private static final String STUDY_LIBRARY = "/admin-core-service/v1/study-library";
    private static final String WITH_PROGRESS = "/admin-core-service/slide/institute-learner/v1/get-slides-with-status";
    private static final String MODULE = "module-1";
    private static final String SUBJECT = "subject-1";

    private final SlideService slideService = mock(SlideService.class);
    private final StudyLibraryService studyLibraryService = mock(StudyLibraryService.class);
    private final LearnerSlideService learnerSlideService = mock(LearnerSlideService.class);
    private final TeacherScopeService teacherScopeService = mock(TeacherScopeService.class);

    private Route slidesOfChapter;
    private Route chaptersWithSlides;
    private Route modulesWithChapters;
    private Route slidesWithProgress;

    @Override
    Class<?>[] handlers() {
        return new Class<?>[] {SlideController.class, StudyLibraryController.class, LearnerSlideController.class};
    }

    @Override
    Object[] behind() {
        return new Object[] {slideService, studyLibraryService, learnerSlideService, teacherScopeService};
    }

    @BeforeEach
    void theLists() {
        SlideDTO draft = new SlideDTO();
        draft.setId(SLIDE);
        draft.setTitle("A slide nobody has published");
        draft.setStatus("DRAFT");
        ChapterDTO chapter = new ChapterDTO();
        chapter.setId(CHAPTER);
        chapter.setChapterName("A chapter in the making");
        ChapterDTOWithDetails chapterWithSlides = new ChapterDTOWithDetails();
        chapterWithSlides.setChapter(chapter);
        chapterWithSlides.setSlides(List.of(draft));
        ModuleDTO module = new ModuleDTO();
        module.setId(MODULE);
        module.setModuleName("A module in the making");
        SlideDetailWithOperationProjection progress = new SpelAwareProxyProjectionFactory().createProjection(
                SlideDetailWithOperationProjection.class,
                Map.of("slideId", SLIDE, "slideTitle", "A slide with progress", "percentageVideoWatched", "40"));

        List<SlideDTO> slides = List.of(draft);
        List<ChapterDTOWithDetails> chapters = List.of(chapterWithSlides);
        List<ModuleDTOWithDetails> modules = List.of(new ModuleDTOWithDetails(module,
                List.of(new ChapterDTOWithDetail(chapter, null, List.of(BATCH)))));
        List<SlideDetailWithOperationProjection> withProgress = List.of(progress);
        when(slideService.getSlides(CHAPTER)).thenReturn(slides);
        when(studyLibraryService.getChaptersWithSlides(eq(MODULE), eq(BATCH), any())).thenReturn(chapters);
        when(studyLibraryService.getModulesDetailsWithChapters(eq(SUBJECT), eq(BATCH), any())).thenReturn(modules);
        when(learnerSlideService.getLearnerSlides(eq(LEARNER.userId()), eq(CHAPTER), any())).thenReturn(withProgress);

        slidesOfChapter = new Route("slide.ofChapter", "not_staff", SlideController.class,
                SLIDES + "?chapterId=" + CHAPTER, slides, () -> verify(slideService).getSlides(CHAPTER));
        chaptersWithSlides = new Route("studyLibrary.chaptersWithSlides", "not_staff", StudyLibraryController.class,
                STUDY_LIBRARY + "/chapters-with-slides?moduleId=" + MODULE + "&packageSessionId=" + BATCH, chapters,
                () -> verify(studyLibraryService).getChaptersWithSlides(eq(MODULE), eq(BATCH), any()));
        modulesWithChapters = new Route("studyLibrary.modulesWithChapters", "not_staff", StudyLibraryController.class,
                STUDY_LIBRARY + "/modules-with-chapters?subjectId=" + SUBJECT + "&packageSessionId=" + BATCH, modules,
                () -> verify(studyLibraryService).getModulesDetailsWithChapters(eq(SUBJECT), eq(BATCH), any()));
        slidesWithProgress = new Route("slide.ofChapterWithProgress", "not_staff", LearnerSlideController.class,
                WITH_PROGRESS + "?userId=" + LEARNER.userId() + "&chapterId=" + CHAPTER, withProgress,
                () -> verify(learnerSlideService).getLearnerSlides(eq(LEARNER.userId()), eq(CHAPTER), any()));
    }

    private List<Route> everyRoute() {
        return List.of(slidesOfChapter, chaptersWithSlides, modulesWithChapters, slidesWithProgress);
    }

    /** The two routes that name a chapter, and the two that name a batch. */
    private List<Route> byChapter() {
        return List.of(slidesOfChapter, slidesWithProgress);
    }

    private List<Route> byBatch() {
        return List.of(chaptersWithSlides, modulesWithChapters);
    }

    // ── who is answered ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff where the course is, in either of its institutes, and its creator are answered in every mode")
    void authorsAreAnswered() throws Exception {
        for (Route route : everyRoute()) {
            for (SignedInCaller author : AUTHORS) {
                inside(author, route);
            }
        }
    }

    @Test
    @DisplayName("anyone else is answered in off and log, with a line in log, and gets 403 in enforce")
    void othersAreOutsideTheRule() throws Exception {
        for (Route route : everyRoute()) {
            for (SignedInCaller other : NOT_AUTHORS) {
                outside(other, route);
            }
            outside(ENROLLED, route);
        }
    }

    @Test
    @DisplayName("a teacher who is enrolled as well is an author where learners do not make courses")
    void enrolledTeacherWhereLearnersDoNotMakeCourses() throws Exception {
        validator.learnersCreateCourses(false);
        for (Route route : everyRoute()) {
            inside(LEARNER_WITH_OWN_COURSES, route);
        }
    }

    @Test
    @DisplayName("a platform super admin is answered without a lookup")
    void platformSuperAdmin() throws Exception {
        for (Route route : everyRoute()) {
            outside(SUPER_ADMIN, route);
            try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(SUPER_ADMIN)) {
                for (String mode : MODES) {
                    assertEquals(route.served(), answer(mode, SUPER_ADMIN, route), mode);
                    assertEquals(List.of(), lines(), mode);
                    verifyNoInteractions(links, resolver);
                }
            }
        }
    }

    @Test
    @DisplayName("with nothing set the routes answer everyone and write the line")
    void theModeIsLogUnlessSet() throws Exception {
        for (Route route : everyRoute()) {
            assertEquals(route.served(), answer(null, STAFF_ELSEWHERE, route));
            assertEquals(List.of(line("READ_WOULD_REFUSE", route, STAFF_ELSEWHERE, "log")), lines());
            assertEquals(route.served(), answer(null, ADMIN, route));
            assertEquals(List.of(), lines());
        }
    }

    // ── records nobody is an author of ─────────────────────────────────────────────────────

    @Test
    @DisplayName("a chapter or batch of no course has no authors")
    void recordOfNoCourse() throws Exception {
        Route slides = slidesOfChapter.at(SLIDES + "?chapterId=chapter-of-nobody", List.of(),
                () -> verify(slideService).getSlides("chapter-of-nobody"));
        Route chapters = chaptersWithSlides.at(
                STUDY_LIBRARY + "/chapters-with-slides?moduleId=" + MODULE + "&packageSessionId=batch-of-nobody",
                List.of(), () -> verify(studyLibraryService).getChaptersWithSlides(eq(MODULE), eq("batch-of-nobody"), any()));
        for (Route route : List.of(slides, chapters)) {
            outside(ADMIN, route);
            outside(STAFF_ELSEWHERE, route);
        }
    }

    @Test
    @DisplayName("a request that names no chapter or batch is answered as the handler does, without a lookup or a line")
    void noRecordNamed() throws Exception {
        List<Route> requests = List.of(
                slidesOfChapter.at(SLIDES, List.of(), () -> verify(slideService).getSlides(null)),
                slidesOfChapter.at(SLIDES + "?chapterId=", List.of(), () -> verify(slideService).getSlides("")),
                slidesOfChapter.at(SLIDES + "?chapterId= ", List.of(), () -> verify(slideService).getSlides(" ")),
                // What the editor sends for a course without chapters.
                slidesOfChapter.at(SLIDES + "?packageSessionId=" + BATCH, List.of(), () -> verify(slideService).getSlides(null)),
                slidesWithProgress.at(WITH_PROGRESS + "?userId=" + LEARNER.userId() + "&chapterId=", List.of(),
                        () -> verify(learnerSlideService).getLearnerSlides(eq(LEARNER.userId()), eq(""), any())),
                chaptersWithSlides.at(STUDY_LIBRARY + "/chapters-with-slides?moduleId=" + MODULE + "&packageSessionId=",
                        List.of(), () -> verify(studyLibraryService).getChaptersWithSlides(eq(MODULE), eq(""), any())),
                modulesWithChapters.at(STUDY_LIBRARY + "/modules-with-chapters?subjectId=" + SUBJECT + "&packageSessionId=",
                        List.of(), () -> verify(studyLibraryService).getModulesDetailsWithChapters(eq(SUBJECT), eq(""), any())));
        for (Route request : requests) {
            for (SignedInCaller caller : List.of(ADMIN, STAFF_ELSEWHERE, LEARNER)) {
                for (String mode : MODES) {
                    assertEquals(request.served(), answer(mode, caller, request), mode + " " + request.path());
                    request.asked().run();
                    assertEquals(List.of(), lines(), mode + " " + request.path());
                    verifyNoInteractions(links, resolver);
                }
            }
        }
    }

    // ── what a request costs ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a chapter: one lookup by index for staff where it is, one statement for its creator")
    void lookupsForAChapter() throws Exception {
        for (Route route : byChapter()) {
            for (String mode : List.of("log", "enforce")) {
                answer(mode, ADMIN, route);
                verify(resolver).institutesOf(InstituteRecord.CHAPTER, List.of(CHAPTER));
                verifyNoMoreInteractions(resolver);
                verifyNoInteractions(links);

                answer(mode, CREATOR, route);
                verify(links).findOwnersOfChapter(CHAPTER);
                verifyNoMoreInteractions(links);
                verifyNoInteractions(resolver);

                // Staff of an institute the chapter is not in: both are asked before the answer is no.
                answer(mode, STAFF_ELSEWHERE, route);
                verify(resolver).institutesOf(InstituteRecord.CHAPTER, List.of(CHAPTER));
                verify(links).findOwnersOfChapter(CHAPTER);
                verifyNoMoreInteractions(resolver, links);
            }
        }
    }

    @Test
    @DisplayName("a batch: one statement for everyone")
    void lookupsForABatch() throws Exception {
        for (Route route : byBatch()) {
            for (String mode : List.of("log", "enforce")) {
                for (SignedInCaller caller : List.of(ADMIN, CREATOR, STAFF_ELSEWHERE)) {
                    answer(mode, caller, route);
                    verify(links).findOwnersOfBatch(BATCH);
                    verifyNoMoreInteractions(links);
                    verifyNoInteractions(resolver);
                }
            }
        }
    }

    @Test
    @DisplayName("staff where only a link marked as deleted puts the chapter are authors: the statement finds it")
    void chapterBehindALinkMarkedAsDeleted() throws Exception {
        when(resolver.institutesOf(InstituteRecord.CHAPTER, List.of(CHAPTER))).thenReturn(Map.of(CHAPTER, Set.of(ALSO)));
        for (Route route : byChapter()) {
            inside(ADMIN, route);
            outside(STAFF_ELSEWHERE, route);
        }
    }

    // ── a lookup that fails ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a lookup that fails refuses nobody: the handler answers and READ_NOT_CHECKED is written")
    void lookupThatFails() throws Exception {
        when(resolver.institutesOf(any(), any())).thenThrow(new DataAccessResourceFailureException("no connection"));
        when(links.findOwnersOfChapter(any())).thenThrow(new DataAccessResourceFailureException("no connection"));
        when(links.findOwnersOfBatch(any())).thenThrow(new DataAccessResourceFailureException("no connection"));
        for (Route route : everyRoute()) {
            for (SignedInCaller caller : List.of(ADMIN, CREATOR, STAFF_ELSEWHERE, LEARNER)) {
                assertEquals(route.served(), answer("off", caller, route), "off " + caller);
                assertEquals(List.of(), lines(), "off " + caller);
                for (String mode : List.of("log", "enforce")) {
                    assertEquals(route.served(), answer(mode, caller, route), mode + " " + caller);
                    route.asked().run();
                    assertEquals(List.of("READ_NOT_CHECKED route=" + route.name() + " reason=not_staff user="
                            + caller.userId() + " institute=" + caller.selected()
                            + " error=DataAccessResourceFailureException mode=" + mode), lines(), mode + " " + caller);
                }
            }
        }
    }
}
