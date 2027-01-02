package vacademy.io.assessment_service.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.features.question_bank.controller.GetQuestionPaperController;
import vacademy.io.assessment_service.features.question_bank.manager.GetQuestionPaperManager;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;
import vacademy.io.assessment_service.features.submission_review.ReviewFixtures;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** A request through a real (proxied) controller, with the guard in each mode. */
class InstituteStaffRouteAspectTest {

    private final RecordInstituteChecks records = mock(RecordInstituteChecks.class);
    private final GetQuestionPaperManager manager = mock(GetQuestionPaperManager.class);

    private MockMvc mvc(String mode) {
        GetQuestionPaperController target = new GetQuestionPaperController();
        ReflectionTestUtils.setField(target, "getQuestionPaperManager", manager);
        ReflectionTestUtils.setField(target, "questionRepository", mock(QuestionRepository.class));
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(new InstituteStaffRouteAspect(
                new AssessmentInstituteGuard(mode, mock(InstituteRoleLookup.class), records)));
        GetQuestionPaperController controller = factory.getProxy();
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private int statusOf(String mode, String role) throws Exception {
        return mvc(mode).perform(get("/assessment-service/question-paper/view/v1/get-by-id")
                        .param("questionPaperId", "p-1").header("clientId", "inst-a")
                        .requestAttr("user", ReviewFixtures.user("u-1", role)))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void anotherInstitutesPaperIsRefusedOnlyWhenEnforced() throws Exception {
        when(records.refusal(eq("inst-a"), eq("u-1"), argThat(c -> c != null && c.papersRead().contains("p-1"))))
                .thenReturn("paper_not_in_institute");
        assertEquals(200, statusOf("log", "TEACHER"));
        verify(manager).attachSubjectTags(any());
        assertEquals(403, statusOf("enforce", "TEACHER"));
        verify(manager).attachSubjectTags(any());
    }

    @Test
    void aLearnerDoesNotReachTheMethodWhenEnforced() throws Exception {
        assertEquals(403, statusOf("enforce", "STUDENT"));
        verify(manager, never()).attachSubjectTags(any());
    }
}
