package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.DataAccessResourceFailureException;
import vacademy.io.admin_core_service.features.slide.controller.AssessmentSlideController;
import vacademy.io.admin_core_service.features.slide.controller.AudioSlideController;
import vacademy.io.admin_core_service.features.slide.controller.SlideContentHistoryController;
import vacademy.io.admin_core_service.features.slide.dto.AudioSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.LinkedAssessmentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideContentHistoryDTO;
import vacademy.io.admin_core_service.features.slide.service.AssessmentSlideService;
import vacademy.io.admin_core_service.features.slide.service.AudioSlideService;
import vacademy.io.admin_core_service.features.slide.service.SlideContentHistoryService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * What the editor reads of one slide, for each value of security.reads.mode: the history of its
 * content, one version of that history, the audio of an audio slide, and the slides that show an
 * assessment. The first three answer the authors of the slide. The last answers staff of an
 * institute whose course has one of those slides, once there are slides to name; who that is,
 * what a request costs and which line is written.
 */
class SlideAuthoringReadsTest extends CourseContentReadRoutes {

    private static final String HISTORY = "/admin-core-service/slide/v1/content-history";
    private static final String AUDIO = "/admin-core-service/slide/audio-slide/";
    private static final String LINKED = "/admin-core-service/slide/assessment-slide/linked-slides";
    private static final String ASSESSMENT = "assessment-1";
    private static final long VERSION = 7L;

    private final SlideContentHistoryService historyService = mock(SlideContentHistoryService.class);
    private final AudioSlideService audioSlideService = mock(AudioSlideService.class);
    private final AssessmentSlideService assessmentSlideService = mock(AssessmentSlideService.class);

    private List<SlideContentHistoryDTO> versions;
    private AudioSlideDTO recording;

    private Route history;
    private Route oneVersion;
    private Route audio;
    private Route linkedSlides;

    @Override
    Class<?>[] handlers() {
        return new Class<?>[] {SlideContentHistoryController.class, AudioSlideController.class,
                AssessmentSlideController.class};
    }

    @Override
    Object[] behind() {
        return new Object[] {historyService, audioSlideService, assessmentSlideService};
    }

    @BeforeEach
    void theSlideAndTheAssessment() {
        SlideContentHistoryDTO listed = SlideContentHistoryDTO.builder().id(VERSION).sourceTable("document_slide")
                .changedAt(Timestamp.valueOf("2026-01-05 10:00:00")).changedBy(TEACHER.userId())
                .draftLength(28).publishedLength(18).build();
        SlideContentHistoryDTO version = SlideContentHistoryDTO.builder().id(VERSION).sourceTable("document_slide")
                .changedAt(Timestamp.valueOf("2026-01-05 10:00:00")).changedBy(TEACHER.userId())
                .draftLength(28).publishedLength(18)
                .draftValue("A draft nobody has published").publishedValue("What learners read").build();
        recording = new AudioSlideDTO();
        recording.setId("audio-1");
        recording.setTitle("A recording in the making");
        recording.setAudioFileId("file-1");
        recording.setTranscript("What is said in it");
        versions = List.of(listed);
        List<LinkedAssessmentSlideDTO> shownBy = List.of(LinkedAssessmentSlideDTO.builder().slideId(SLIDE)
                .slideTitle("A test at the end").chapterId(CHAPTER).chapterName("A chapter in the making").build());
        when(historyService.getHistoryForSlide(SLIDE, 0, 30)).thenReturn(versions);
        when(historyService.getHistoryDetail(SLIDE, VERSION)).thenReturn(version);
        when(audioSlideService.getAudioSlideDTOBySlideId(SLIDE)).thenReturn(recording);
        when(assessmentSlideService.getSlidesForAssessment(ASSESSMENT)).thenReturn(shownBy);
        when(resolver.institutesOf(InstituteRecord.ASSESSMENT_IN_SLIDES, List.of(ASSESSMENT)))
                .thenReturn(Map.of(ASSESSMENT, Set.of(HERE, ALSO)));

        history = new Route("slide.contentHistory", "not_staff", SlideContentHistoryController.class,
                HISTORY + "?slideId=" + SLIDE, versions, () -> verify(historyService).getHistoryForSlide(SLIDE, 0, 30));
        oneVersion = new Route("slide.contentHistoryDetail", "not_staff", SlideContentHistoryController.class,
                HISTORY + "/detail?slideId=" + SLIDE + "&historyId=" + VERSION, version,
                () -> verify(historyService).getHistoryDetail(SLIDE, VERSION));
        audio = new Route("slide.audio", "not_staff", AudioSlideController.class, AUDIO + SLIDE, recording,
                () -> verify(audioSlideService).getAudioSlideDTOBySlideId(SLIDE));
        // The slides are read first: who is calling matters once there are slides to name.
        linkedSlides = new Route("slide.linkedToAssessment", "not_staff", AssessmentSlideController.class,
                LINKED + "?assessmentId=" + ASSESSMENT, shownBy,
                () -> verify(assessmentSlideService).getSlidesForAssessment(ASSESSMENT)).readingFirst();
    }

    /** The three routes that name a slide. */
    private List<Route> ofASlide() {
        return List.of(history, oneVersion, audio);
    }

    private List<Route> everyRoute() {
        return List.of(history, oneVersion, audio, linkedSlides);
    }

    /** Whom a route answers among the people of the course, and who else comes across it. */
    private List<SignedInCaller> answeredBy(Route route) {
        return route == linkedSlides ? STAFF_OF_THE_COURSE : AUTHORS;
    }

    private List<SignedInCaller> notAnsweredBy(Route route) {
        List<SignedInCaller> others = new ArrayList<>(NOT_AUTHORS);
        others.add(ENROLLED);
        if (route == linkedSlides) {
            others.add(CREATOR);
            others.add(CREATOR_IN_THE_SECOND_INSTITUTE);
        }
        return others;
    }

    // ── who is answered ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("history and audio answer the authors of the slide, the slides of an assessment answer staff where they are")
    void thePeopleOfTheCourseAreAnswered() throws Exception {
        for (Route route : everyRoute()) {
            for (SignedInCaller person : answeredBy(route)) {
                inside(person, route);
            }
        }
    }

    @Test
    @DisplayName("anyone else is answered in off and log, with a line in log, and gets 403 in enforce")
    void othersAreOutsideTheRule() throws Exception {
        for (Route route : everyRoute()) {
            for (SignedInCaller other : notAnsweredBy(route)) {
                outside(other, route);
            }
        }
    }

    @Test
    @DisplayName("a teacher who is enrolled as well is staff where learners do not make courses")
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

    // ── an assessment that no slide shows ──────────────────────────────────────────────────

    @Test
    @DisplayName("an assessment that no slide shows answers everyone with an empty list, without a lookup or a line")
    void assessmentThatNoSlideShows() throws Exception {
        List<Route> requests = List.of(
                linkedSlides.at(LINKED + "?assessmentId=assessment-in-no-slide", List.of(),
                        () -> verify(assessmentSlideService).getSlidesForAssessment("assessment-in-no-slide")),
                linkedSlides.at(LINKED + "?assessmentId=", List.of(),
                        () -> verify(assessmentSlideService).getSlidesForAssessment("")));
        List<SignedInCaller> everyone = new ArrayList<>(AUTHORS);
        everyone.addAll(NOT_AUTHORS);
        everyone.add(ENROLLED);
        for (Route request : requests) {
            for (SignedInCaller caller : everyone) {
                for (String mode : MODES) {
                    assertEquals(request.served(), answer(mode, caller, request), mode + " " + caller);
                    request.asked().run();
                    assertEquals(List.of(), lines(), mode + " " + caller);
                    verifyNoInteractions(links, resolver, validator);
                }
            }
        }
    }

    // ── records nobody is staff or an author of ────────────────────────────────────────────

    @Test
    @DisplayName("a slide of no course has no authors, and slides of no course have no staff")
    void recordsOfNoCourse() throws Exception {
        // A slide with content and a history that no chapter of any course has.
        when(historyService.getHistoryForSlide("slide-of-nobody", 0, 30)).thenReturn(versions);
        when(audioSlideService.getAudioSlideDTOBySlideId("slide-of-nobody")).thenReturn(recording);
        Route itsVersions = history.at(HISTORY + "?slideId=slide-of-nobody", versions,
                () -> verify(historyService).getHistoryForSlide("slide-of-nobody", 0, 30));
        Route itsRecording = audio.at(AUDIO + "slide-of-nobody", recording,
                () -> verify(audioSlideService).getAudioSlideDTOBySlideId("slide-of-nobody"));
        for (Route route : List.of(itsVersions, itsRecording)) {
            outside(ADMIN, route);
            outside(STAFF_ELSEWHERE, route);
        }
        // The slides exist and no batch of any institute has them: the lookup names the assessment alone.
        for (Map<String, Set<String>> found : List.of(Map.of(ASSESSMENT, Set.<String>of()), Map.<String, Set<String>>of())) {
            when(resolver.institutesOf(InstituteRecord.ASSESSMENT_IN_SLIDES, List.of(ASSESSMENT))).thenReturn(found);
            outside(ADMIN, linkedSlides);
            outside(STAFF_ELSEWHERE, linkedSlides);
        }
    }

    // ── what a request costs ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a slide: one lookup by index for staff where it is, one statement for its creator, the memberships of nobody")
    void lookupsForASlide() throws Exception {
        for (Route route : ofASlide()) {
            for (String mode : List.of("log", "enforce")) {
                answer(mode, ADMIN, route);
                verify(resolver).institutesOf(InstituteRecord.SLIDE, List.of(SLIDE));
                verifyNoMoreInteractions(resolver);
                verifyNoInteractions(links);

                answer(mode, CREATOR, route);
                verify(links).findOwnersOfSlide(SLIDE);
                verifyNoMoreInteractions(links);
                verifyNoInteractions(resolver);

                // Staff of an institute the slide is not in: both are asked before the answer is no.
                answer(mode, STAFF_ELSEWHERE, route);
                verify(resolver).institutesOf(InstituteRecord.SLIDE, List.of(SLIDE));
                verify(links).findOwnersOfSlide(SLIDE);
                verifyNoMoreInteractions(resolver, links);

                // A learner of the batch is no author: the membership is not asked for.
                answer(mode, ENROLLED, route);
                verify(links).findOwnersOfSlide(SLIDE);
                verify(links, never()).findLiveMemberships(any(), any());
                verifyNoMoreInteractions(links);
                verifyNoInteractions(resolver);
            }
        }
    }

    @Test
    @DisplayName("the slides of an assessment: one lookup by index for staff, none for anyone else")
    void lookupsForTheSlidesOfAnAssessment() throws Exception {
        for (String mode : List.of("log", "enforce")) {
            for (SignedInCaller staff : List.of(ADMIN, STAFF_ELSEWHERE)) {
                answer(mode, staff, linkedSlides);
                verify(resolver).institutesOf(InstituteRecord.ASSESSMENT_IN_SLIDES, List.of(ASSESSMENT));
                verifyNoMoreInteractions(resolver);
                verifyNoInteractions(links);
            }
            for (SignedInCaller notStaff : List.of(CREATOR, LEARNER, ENROLLED, PARENT)) {
                answer(mode, notStaff, linkedSlides);
                verifyNoInteractions(resolver, links);
            }
        }
    }

    @Test
    @DisplayName("staff where only a link marked as deleted puts the slide are authors: the statement finds it")
    void slideBehindALinkMarkedAsDeleted() throws Exception {
        when(resolver.institutesOf(InstituteRecord.SLIDE, List.of(SLIDE))).thenReturn(Map.of(SLIDE, Set.of(ALSO)));
        for (Route route : ofASlide()) {
            inside(ADMIN, route);
            outside(STAFF_ELSEWHERE, route);
        }
    }

    // ── a lookup that fails ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a lookup that fails refuses nobody: the handler answers and READ_NOT_CHECKED is written")
    void lookupThatFails() throws Exception {
        when(resolver.institutesOf(any(), any())).thenThrow(new DataAccessResourceFailureException("no connection"));
        when(links.findOwnersOfSlide(any())).thenThrow(new DataAccessResourceFailureException("no connection"));
        for (Route route : everyRoute()) {
            // Staff reach the lookup on every route; the statement is asked for anyone on the first three.
            List<SignedInCaller> callers = route == linkedSlides ? List.of(ADMIN, STAFF_ELSEWHERE)
                    : List.of(ADMIN, CREATOR, STAFF_ELSEWHERE, LEARNER);
            for (SignedInCaller caller : callers) {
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
