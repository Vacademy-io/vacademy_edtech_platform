package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.admin_core_service.features.slide.controller.SlideController;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * One slide read by its id (/slide/v1/slide), for each value of security.reads.mode. It answers a
 * learner with a live membership in a batch that has the slide, and the authors of the slide; who
 * that is, what a request costs and which line is written.
 */
class OneSlideReadTest extends CourseContentReadRoutes {

    private static final String ONE_SLIDE = "/admin-core-service/slide/v1/slide";

    private final SlideService slideService = mock(SlideService.class);
    private Route oneSlide;

    @Override
    Class<?>[] handlers() {
        return new Class<?>[] {SlideController.class};
    }

    @Override
    Object[] behind() {
        return new Object[] {slideService};
    }

    @BeforeEach
    void theSlide() {
        SlideDTO assignment = new SlideDTO();
        assignment.setId(SLIDE);
        assignment.setSourceType("ASSIGNMENT");
        assignment.setTitle("An assignment for one batch");
        assignment.setStatus("PUBLISHED");
        when(slideService.getSlideDTOById(SLIDE)).thenReturn(assignment);
        oneSlide = new Route("slide.one", "not_member", SlideController.class, ONE_SLIDE + "?slideId=" + SLIDE,
                assignment, () -> verify(slideService).getSlideDTOById(SLIDE));
    }

    @AfterEach
    void noRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ── who is answered ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a learner with a live membership in a batch that has the slide is answered, whatever the app has selected")
    void enrolledLearner() throws Exception {
        for (SignedInCaller learner : List.of(ENROLLED, ENROLLED.selecting(null),
                ENROLLED.with(ELSEWHERE, "STUDENT").selecting(ELSEWHERE))) {
            inside(learner, oneSlide);
        }
    }

    @Test
    @DisplayName("the authors of the slide are answered")
    void authors() throws Exception {
        for (SignedInCaller author : AUTHORS) {
            inside(author, oneSlide);
        }
    }

    @Test
    @DisplayName("anyone else is answered in off and log, with a line in log, and gets 403 in enforce")
    void othersAreOutsideTheRule() throws Exception {
        for (SignedInCaller other : NOT_AUTHORS) {
            outside(other, oneSlide);
        }
    }

    @Test
    @DisplayName("a platform super admin is answered without a lookup")
    void platformSuperAdmin() throws Exception {
        outside(SUPER_ADMIN, oneSlide);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(SUPER_ADMIN)) {
            for (String mode : MODES) {
                assertEquals(oneSlide.served(), answer(mode, SUPER_ADMIN, oneSlide), mode);
                assertEquals(List.of(), lines(), mode);
                verifyNoInteractions(links, resolver);
            }
        }
    }

    @Test
    @DisplayName("whoever the grading routes let in on the slide is answered, and so is the creator of its course")
    void theSamePeopleAsTheGradingRoutesAndTheCreator() throws Exception {
        LearnerQuizAccessService grading = new LearnerQuizAccessService(links, validator);
        List<SignedInCaller> everyone = new ArrayList<>(AUTHORS);
        everyone.addAll(NOT_AUTHORS);
        everyone.add(ENROLLED);
        int letIn = 0;
        for (SignedInCaller caller : everyone) {
            boolean answered = answer("enforce", caller, oneSlide).status() == 200;
            validator.knows(caller);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
            boolean graded;
            try {
                grading.requireAccess(caller.principal(), SLIDE, caller.selected(), null, null);
                graded = true;
            } catch (ForbiddenException refused) {
                graded = false;
            }
            RequestContextHolder.resetRequestAttributes();
            boolean creator = caller.userId().equals(CREATOR.userId());
            // The grading routes want the institute selected; a read takes it from the token.
            boolean staffByToken = caller == ADMIN_WITH_NO_INSTITUTE_SELECTED;
            assertEquals(graded || creator || staffByToken, answered, caller.toString());
            letIn += graded ? 1 : 0;
        }
        // Staff of both institutes of the course and the enrolled learner; not the creator, a learner there,
        // and not staff whose app selects no institute.
        assertEquals(AUTHORS.size() - 3 + 1, letIn);
    }

    // ── a slide nobody reads ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a slide of no course: the handler's own answer in off and log, 403 in enforce")
    void slideOfNoCourse() throws Exception {
        when(slideService.getSlideDTOById("slide-of-nobody")).thenThrow(new VacademyException("Slide not found"));
        Route unknown = oneSlide.at(ONE_SLIDE + "?slideId=slide-of-nobody", null,
                () -> verify(slideService).getSlideDTOById("slide-of-nobody"));
        for (SignedInCaller caller : List.of(ADMIN, ENROLLED, STAFF_ELSEWHERE)) {
            Answer off = answer("off", caller, unknown);
            assertEquals(510, off.status(), "off " + caller);
            assertEquals("Slide not found", off.body().get("ex").asText());
            assertEquals(List.of(), lines(), "off " + caller);

            Answer log = answer("log", caller, unknown);
            assertEquals(510, log.status(), "log " + caller);
            assertEquals("Slide not found", log.body().get("ex").asText());
            unknown.asked().run();
            assertEquals(List.of(line("READ_WOULD_REFUSE", unknown, caller, "log")), lines(), "log " + caller);

            Answer enforce = answer("enforce", caller, unknown);
            assertEquals(403, enforce.status(), "enforce " + caller);
            assertEquals(REFUSED, enforce.body().get("ex").asText());
            verifyNoInteractions(slideService);
        }
    }

    // ── what a request costs ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("one statement for a learner of the batch; a lookup by index more for staff, a statement more for the creator")
    void lookups() throws Exception {
        for (String mode : List.of("log", "enforce")) {
            answer(mode, ENROLLED, oneSlide);
            verify(links).findLiveMemberships(ENROLLED.userId(), SLIDE);
            verifyNoMoreInteractions(links);
            verifyNoInteractions(resolver);
            // Nothing asks whether a learner of the batch is staff.
            verify(validator, never()).isStaffOfInstitute(any(), any());
            verify(validator, never()).requireInstituteStaff(any(), any());

            answer(mode, ADMIN, oneSlide);
            verify(links).findLiveMemberships(ADMIN.userId(), SLIDE);
            verify(resolver).institutesOf(InstituteRecord.SLIDE, List.of(SLIDE));
            verifyNoMoreInteractions(links, resolver);

            answer(mode, CREATOR, oneSlide);
            verify(links).findLiveMemberships(CREATOR.userId(), SLIDE);
            verify(links).findOwnersOfSlide(SLIDE);
            verifyNoMoreInteractions(links);
            verifyNoInteractions(resolver);

            answer(mode, STAFF_ELSEWHERE, oneSlide);
            verify(links).findLiveMemberships(STAFF_ELSEWHERE.userId(), SLIDE);
            verify(resolver).institutesOf(InstituteRecord.SLIDE, List.of(SLIDE));
            verify(links).findOwnersOfSlide(SLIDE);
            verifyNoMoreInteractions(links, resolver);
        }
    }

    // ── a lookup that fails ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a lookup that fails refuses nobody: the handler answers and READ_NOT_CHECKED is written")
    void lookupThatFails() throws Exception {
        when(links.findLiveMemberships(any(), any())).thenThrow(new DataAccessResourceFailureException("no connection"));
        for (SignedInCaller caller : List.of(ENROLLED, ADMIN, STAFF_ELSEWHERE, LEARNER)) {
            assertEquals(oneSlide.served(), answer("off", caller, oneSlide), "off " + caller);
            assertEquals(List.of(), lines(), "off " + caller);
            for (String mode : List.of("log", "enforce")) {
                assertEquals(oneSlide.served(), answer(mode, caller, oneSlide), mode + " " + caller);
                oneSlide.asked().run();
                assertEquals(List.of("READ_NOT_CHECKED route=slide.one reason=not_member user=" + caller.userId()
                        + " institute=" + caller.selected() + " error=DataAccessResourceFailureException mode=" + mode),
                        lines(), mode + " " + caller);
            }
        }
    }
}
