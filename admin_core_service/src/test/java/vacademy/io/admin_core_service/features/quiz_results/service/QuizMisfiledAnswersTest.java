package vacademy.io.admin_core_service.features.quiz_results.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.learner_tracking.util.AutoEvaluationScorer;
import vacademy.io.admin_core_service.features.quiz_results.dto.LearnerQuizDetailResponse;
import vacademy.io.admin_core_service.features.quiz_results.dto.QuizAttemptProjection;
import vacademy.io.admin_core_service.features.quiz_results.dto.QuizLearnerProjection;
import vacademy.io.admin_core_service.features.quiz_results.dto.QuizQuestionProjection;
import vacademy.io.admin_core_service.features.quiz_results.dto.QuizResponseProjection;
import vacademy.io.admin_core_service.features.quiz_results.dto.QuizSlideMetaProjection;
import vacademy.io.admin_core_service.features.quiz_results.repository.QuizResultsRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An attempt the learner app filed under the wrong quiz slide holds answers to ANOTHER
 * quiz's questions. Graded against the batch-wide answer key, those answers used to be
 * credited to the quiz the attempt was filed under: 6 correct Post Quiz answers on a 5-mark
 * Pre Quiz showed as 6/5 = 120% in the learner side view.
 */
class QuizMisfiledAnswersTest {

    private static final String BATCH = "batch-1";
    private static final String USER = "u1";

    private QuizResultsRepository repository;
    private QuizResultsService service;
    private final List<QuizSlideMetaProjection> metas = new ArrayList<>();
    private final List<QuizQuestionProjection> questions = new ArrayList<>();
    private final List<QuizResponseProjection> responses = new ArrayList<>();
    private final List<QuizAttemptProjection> attempts = new ArrayList<>();

    @BeforeEach
    void setUp() {
        repository = mock(QuizResultsRepository.class);
        AutoEvaluationScorer scorer = mock(AutoEvaluationScorer.class);
        when(scorer.correctAnswerIds(any(), any())).thenReturn(Set.of());
        service = new QuizResultsService(repository, scorer);

        QuizLearnerProjection learner = mock(QuizLearnerProjection.class);
        when(learner.getUserId()).thenReturn(USER);
        when(repository.getBatchRoster(eq(BATCH), anyInt())).thenReturn(List.of(learner));
        when(repository.getQuizSlides(eq(BATCH), isNull())).thenReturn(metas);
        when(repository.getQuestions(eq(BATCH), isNull(), anyBoolean())).thenReturn(questions);
        when(repository.getQuestionOptions(eq(BATCH), isNull(), anyBoolean())).thenReturn(List.of());
        when(repository.getLatestAttemptResponses(eq(BATCH), isNull(), eq(USER))).thenReturn(responses);
        when(repository.getAttempts(eq(BATCH), isNull(), eq(USER))).thenReturn(attempts);
    }

    private void quiz(String slideId, int questionCount) {
        QuizSlideMetaProjection meta = mock(QuizSlideMetaProjection.class);
        when(meta.getSlideId()).thenReturn(slideId);
        when(meta.getTotalMarks()).thenReturn((double) questionCount);
        when(meta.getQuestionCount()).thenReturn((long) questionCount);
        metas.add(meta);
        attempted(slideId);
    }

    private void question(String slideId, String questionId) {
        QuizQuestionProjection q = mock(QuizQuestionProjection.class);
        when(q.getSlideId()).thenReturn(slideId);
        when(q.getQuestionId()).thenReturn(questionId);
        when(q.getMarks()).thenReturn(1.0);
        questions.add(q);
    }

    private void attempted(String slideId) {
        QuizAttemptProjection attempt = mock(QuizAttemptProjection.class);
        when(attempt.getSlideId()).thenReturn(slideId);
        when(attempt.getUserId()).thenReturn(USER);
        when(attempt.getAttemptCount()).thenReturn(1L);
        attempts.add(attempt);
    }

    private void correctAnswer(String filedUnderSlide, String questionId) {
        QuizResponseProjection r = mock(QuizResponseProjection.class);
        when(r.getSlideId()).thenReturn(filedUnderSlide);
        when(r.getUserId()).thenReturn(USER);
        when(r.getQuestionId()).thenReturn(questionId);
        when(r.getResponseStatus()).thenReturn("CORRECT");
        responses.add(r);
    }

    private LearnerQuizDetailResponse.QuizRow row(LearnerQuizDetailResponse detail, String slideId) {
        return detail.getQuizzes().stream().filter(q -> slideId.equals(q.getSlideId())).findFirst().orElseThrow();
    }

    @Test
    void anotherQuizsAnswersFiledUnderThisQuizDoNotScoreHere() {
        quiz("pre", 2);
        quiz("post", 3);
        question("pre", "pre-1");
        question("pre", "pre-2");
        question("post", "post-1");
        question("post", "post-2");
        question("post", "post-3");
        correctAnswer("pre", "pre-1");
        // Misfiled: three Post Quiz answers saved on the Pre Quiz attempt.
        correctAnswer("pre", "post-1");
        correctAnswer("pre", "post-2");
        correctAnswer("pre", "post-3");
        correctAnswer("post", "post-1");

        LearnerQuizDetailResponse detail = service.getLearnerDetail(BATCH, USER, null);

        LearnerQuizDetailResponse.QuizRow pre = row(detail, "pre");
        assertEquals(1.0, pre.getMarksObtained());
        assertEquals(50.0, pre.getScorePercent());   // was 4/2 = 200%
        assertEquals(1, pre.getCorrectCount());
        assertEquals(1, pre.getUnansweredCount());
        assertEquals(1.0, row(detail, "post").getMarksObtained());
        assertEquals(2.0, detail.getLearner().getMarksObtained());
    }

    @Test
    void aQuizPlacedOnTwoSlidesScoresOnBoth() {
        quiz("copy-a", 2);
        quiz("copy-b", 2);
        // One quiz, one set of questions, asked on two slides of the batch.
        for (String slide : List.of("copy-a", "copy-b")) {
            question(slide, "shared-1");
            question(slide, "shared-2");
        }
        correctAnswer("copy-a", "shared-1");
        correctAnswer("copy-b", "shared-1");
        correctAnswer("copy-b", "shared-2");

        LearnerQuizDetailResponse detail = service.getLearnerDetail(BATCH, USER, null);

        assertEquals(50.0, row(detail, "copy-a").getScorePercent());
        assertEquals(100.0, row(detail, "copy-b").getScorePercent());
    }
}
