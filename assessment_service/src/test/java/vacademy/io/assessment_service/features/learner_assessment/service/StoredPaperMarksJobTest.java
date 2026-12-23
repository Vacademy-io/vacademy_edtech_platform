package vacademy.io.assessment_service.features.learner_assessment.service;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.scheduling.annotation.Async;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;

import java.lang.reflect.Method;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The marks of a repeated hand-in go by the attempt as it is stored when the job runs, read after
 * its row is locked, and not by the copy the request had. HandedInPaperDbTest shows it on a database.
 */
class StoredPaperMarksJobTest {

    private final StudentAttemptService service = mock(StudentAttemptService.class);
    private final TypedAnswerEvaluation answers = mock(TypedAnswerEvaluation.class);
    private final StudentAttemptRepository attempts = mock(StudentAttemptRepository.class);
    private final EntityManager session = mock(EntityManager.class);
    private final StoredPaperMarksJob job = new StoredPaperMarksJob(service, attempts, answers);
    private final StudentAttempt ofTheRequest = waiting();

    @BeforeEach
    void theSession() {
        ReflectionTestUtils.setField(job, "entityManager", session);
    }

    /** Handed in, and its result was never worked out. */
    private static StudentAttempt waiting() {
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("attempt-1");
        attempt.setStatus("ENDED");
        attempt.setSubmitTime(new Date(1_000_000));
        attempt.setSubmitData("{}");
        attempt.setAttemptData("{}");
        attempt.setResultStatus("PENDING");
        attempt.setMarksRevision(0);
        return attempt;
    }

    private void storedAs(StudentAttempt attempt) {
        when(attempts.lockById("attempt-1")).thenReturn(attempt == null ? null : "attempt-1");
        when(attempts.findById("attempt-1")).thenReturn(Optional.ofNullable(attempt));
    }

    @Test
    void theAttemptIsLockedThenReadAndItsResultWorkedOutFromThatCopy() {
        StudentAttempt stored = waiting();
        storedAs(stored);

        job.markAgain(ofTheRequest);

        InOrder order = inOrder(attempts, service);
        order.verify(attempts).lockById("attempt-1");
        order.verify(attempts).findById("attempt-1");
        order.verify(service).updateStudentAttemptWithResultAfterMarksCalculation(
                org.mockito.ArgumentMatchers.argThat(given -> given.orElseThrow() == stored), eq((String) null));
        order.verifyNoMoreInteractions();
    }

    @Test
    void onTheThreadOfTheRequestTheCopyOfTheSessionIsReadAgain() {
        when(session.contains(same(ofTheRequest))).thenReturn(true);
        when(attempts.lockById("attempt-1")).thenReturn("attempt-1");

        job.markAgain(ofTheRequest);

        InOrder order = inOrder(attempts, session, service);
        order.verify(attempts).lockById("attempt-1");
        order.verify(session).refresh(ofTheRequest);
        order.verify(service).updateStudentAttemptWithResultAfterMarksCalculation(Optional.of(ofTheRequest), null);
        verify(attempts, never()).findById(any());

        // The row has a result by now: the copy says so once it is read again, and nothing is worked out.
        doAnswer(call -> {
            call.<StudentAttempt>getArgument(0).setResultStatus("COMPLETED");
            return null;
        }).when(session).refresh(ofTheRequest);
        job.markAgain(ofTheRequest);
        verify(service).updateStudentAttemptWithResultAfterMarksCalculation(any(), any());
    }

    @Test
    void whatWasStoredSinceTheRequestDecides() {
        Map<String, Consumer<StudentAttempt>> leftAlone = new LinkedHashMap<>();
        leftAlone.put("the first job has stored the result", attempt -> attempt.setResultStatus("COMPLETED"));
        leftAlone.put("a person has marked an answer", attempt -> attempt.setMarksRevision(1));
        leftAlone.put("the result was released", attempt -> {
            attempt.setReportReleaseStatus("RELEASED");
            attempt.setReportLastReleaseDate(new Date(2_000_000));
        });
        leftAlone.put("the result was released and hidden again", attempt -> {
            attempt.setReportReleaseStatus("PENDING");
            attempt.setReportLastReleaseDate(new Date(2_000_000));
        });
        leftAlone.forEach((why, since) -> {
            StudentAttempt stored = waiting();
            since.accept(stored);
            storedAs(stored);
            job.markAgain(ofTheRequest);
        });
        verifyNoInteractions(service);
    }

    @Test
    void anUploadedSheetAndAnAttemptThatIsGoneAreLeftAlone() {
        StudentAttempt sheet = waiting();
        storedAs(sheet);
        when(answers.hasAnswerSheet(sheet)).thenReturn(true);
        job.markAgain(ofTheRequest);

        storedAs(null);
        job.markAgain(ofTheRequest);

        verifyNoInteractions(service);
    }

    @Test
    void itRunsLikeTheMarksJobOfAHandIn() throws Exception {
        Method again = StoredPaperMarksJob.class.getMethod("markAgain", StudentAttempt.class);
        Method first = StudentAttemptService.class.getMethod("updateStudentAttemptResultAfterMarksCalculationAsync",
                Optional.class);
        for (Method job : new Method[] {again, first}) {
            assertThat(job.isAnnotationPresent(Async.class)).isTrue();
            assertThat(job.isAnnotationPresent(Transactional.class)).isTrue();
        }
        assertThat(again.getAnnotation(Async.class).value()).isEqualTo(first.getAnnotation(Async.class).value());
        assertThat(again.getAnnotation(CacheEvict.class)).isEqualTo(first.getAnnotation(CacheEvict.class));
    }
}
