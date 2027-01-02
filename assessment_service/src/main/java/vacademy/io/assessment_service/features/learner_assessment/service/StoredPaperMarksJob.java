package vacademy.io.assessment_service.features.learner_assessment.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;

import java.util.Optional;

/**
 * Works out the result of a handed-in attempt once more, from the paper that is stored, for a
 * hand-in that is repeated while the result is still pending (see {@link AttemptAfterHandIn}).
 *
 * <p>The copy it is given can be old by the time this runs. So the row of the attempt is locked,
 * as a teacher's mark, an AI check and a release lock it first, and read after that. The attempt is
 * left as it is when by then its result is there or was released, a person has marked an answer, or
 * the paper is an uploaded sheet. Marks of the AI stay, as in every calculation of an attempt.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StoredPaperMarksJob {

    private final StudentAttemptService studentAttemptService;
    private final StudentAttemptRepository studentAttemptRepository;
    private final TypedAnswerEvaluation typedAnswerEvaluation;

    @PersistenceContext
    private EntityManager entityManager;

    /** @param handedIn the attempt as its caller has loaded it; only its id counts */
    @Async
    @Transactional
    @CacheEvict(value = "comparisonData", allEntries = true)
    public void markAgain(StudentAttempt handedIn) {
        StudentAttempt attempt = readUnderItsLock(handedIn);
        if (attempt == null || !AttemptAfterHandIn.waitsForItsResult(attempt)
                || typedAnswerEvaluation.hasAnswerSheet(attempt)) {
            log.info("Marks of a repeated hand-in not calculated again: attemptId={}", handedIn.getId());
            return;
        }
        // The end of the attempt was announced by its hand-in, hence no end source.
        studentAttemptService.updateStudentAttemptWithResultAfterMarksCalculation(Optional.of(attempt), null);
    }

    /**
     * The lock and the read are two statements in this order: a writer that had the row before is
     * seen, and no other row is locked, such as the one of the test, which its learners share.
     */
    private StudentAttempt readUnderItsLock(StudentAttempt handedIn) {
        if (studentAttemptRepository.lockById(handedIn.getId()) == null) {
            return null;
        }
        // On the thread of the request the session still holds the copy of the request, and would
        // answer from it.
        if (entityManager.contains(handedIn)) {
            entityManager.refresh(handedIn);
            return handedIn;
        }
        return studentAttemptRepository.findById(handedIn.getId()).orElse(null);
    }
}
