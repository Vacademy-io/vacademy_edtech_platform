package vacademy.io.admin_core_service.features.learner_review.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import vacademy.io.admin_core_service.features.learner_review.dto.ChapterMasteryDTO;
import vacademy.io.admin_core_service.features.learner_review.dto.ReviewIngestDTO;
import vacademy.io.admin_core_service.features.learner_review.entity.LearnerReviewCard;
import vacademy.io.admin_core_service.features.learner_review.repository.LearnerReviewCardRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LearnerReviewServiceTest {

    private static final String ME = "user-me";

    private LearnerReviewCardRepository repository;
    private LearnerReviewService service;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(LearnerReviewCardRepository.class);
        service = new LearnerReviewService(repository);
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(repository.findByUserIdAndSlideIdAndSourceKey(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
    }

    private static ReviewIngestDTO.Item mcq(String key, boolean right) {
        ReviewIngestDTO.Item it = new ReviewIngestDTO.Item();
        it.setKey(key);
        it.setKind("MCQ");
        it.setFront("Level of dopamine in schizophrenia?");
        it.setOptions(List.of("Increased", "Decreased"));
        it.setCorrectIndex(0);
        it.setAnsweredCorrect(right);
        return it;
    }

    private static ReviewIngestDTO body(ReviewIngestDTO.Item... items) {
        ReviewIngestDTO b = new ReviewIngestDTO();
        b.setInstituteId("inst");
        b.setSlideId("slide-1");
        b.setCourseId("course-1");
        b.setChapterId("ch-1");
        b.setCards(List.of(items));
        return b;
    }

    @Test
    void wrongAnswerComesBackTomorrowRightAnswerInAWeek() {
        assertEquals(2, service.ingest(ME, body(mcq("q1", false), mcq("q2", true))));
        ArgumentCaptor<LearnerReviewCard> saved = ArgumentCaptor.forClass(LearnerReviewCard.class);
        verify(repository, Mockito.times(2)).save(saved.capture());
        LearnerReviewCard wrong = saved.getAllValues().get(0), right = saved.getAllValues().get(1);
        assertEquals(0, wrong.getReviewStage());
        assertEquals(1, wrong.getTimesWrong());
        assertEquals(ME, wrong.getUserId());
        assertTrue(Duration.between(Instant.now(), wrong.getNextReviewAt()).toHours() >= 23);
        assertEquals(2, right.getReviewStage());
        assertTrue(Duration.between(Instant.now(), right.getNextReviewAt()).toDays() >= 6);
    }

    @Test
    void wrongAgainResetsAnExistingCard() {
        LearnerReviewCard card = new LearnerReviewCard();
        card.setUserId(ME);
        card.setReviewStage(3);
        card.setNextReviewAt(Instant.now().plus(Duration.ofDays(10)));
        when(repository.findByUserIdAndSlideIdAndSourceKey(ME, "slide-1", "q1")).thenReturn(Optional.of(card));
        service.ingest(ME, body(mcq("q1", false)));
        assertEquals(0, card.getReviewStage());
    }

    @Test
    void invalidItemsAreSkipped() {
        ReviewIngestDTO.Item noAnswer = mcq("q1", false);
        noAnswer.setCorrectIndex(7);
        ReviewIngestDTO.Item badKind = mcq("q2", false);
        badKind.setKind("ESSAY");
        assertEquals(0, service.ingest(ME, body(noAnswer, badKind)));
        verify(repository, never()).save(any());
    }

    @Test
    void reviewingSomeoneElsesCardIsNotFound() {
        LearnerReviewCard card = new LearnerReviewCard();
        card.setUserId("someone-else");
        when(repository.findById("c1")).thenReturn(Optional.of(card));
        assertThrows(VacademyException.class, () -> service.recordReview(ME, "c1", true));
    }

    @Test
    void masteryBlendsScheduleAndAccuracy() {
        LearnerReviewCard a = new LearnerReviewCard();
        a.setReviewStage(4);
        a.setTimesCorrect(3);
        a.setNextReviewAt(Instant.now().plus(Duration.ofDays(30)));
        LearnerReviewCard b = new LearnerReviewCard();
        b.setReviewStage(0);
        b.setTimesWrong(1);
        b.setNextReviewAt(Instant.now().minusSeconds(60));
        ChapterMasteryDTO m = LearnerReviewService.chapterMastery("ch-1", List.of(a, b), Instant.now());
        assertEquals(2, m.getCards());
        assertEquals(1, m.getDue());
        assertEquals(75, m.getAccuracy());
        assertEquals(63, m.getMastery());
        assertEquals("GROWING", m.getLevel());
    }
}
