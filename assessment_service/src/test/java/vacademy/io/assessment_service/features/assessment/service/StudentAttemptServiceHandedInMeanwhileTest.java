package vacademy.io.assessment_service.features.assessment.service;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository.RunningAttemptRow;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The writers that work beside the learner - the autosave, its marks job, and the job that ends
 * attempts after their time - ask the row whether the attempt is still running, and store nothing
 * when it was handed in meanwhile. The order of their calls and how their transaction ends;
 * HandedInPaperDbTest shows what reaches a database.
 */
class StudentAttemptServiceHandedInMeanwhileTest {

    private static final String ID = "att-1";
    /** Over with the 60 minutes it started with, not over with 120. */
    private static final Predicate<StudentAttempt> OVER = attempt -> attempt.getMaxTime() <= 60;

    private final StudentAttemptRepository repo = mock(StudentAttemptRepository.class);
    private final AssessmentWorkflowEventPublisher events = mock(AssessmentWorkflowEventPublisher.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final Session session = mock(Session.class);
    private final Transactions transactions = new Transactions();
    private final StudentAttempt attempt = running();
    private StudentAttemptService service;
    /** The service behind the transaction its annotations ask for. */
    private StudentAttemptService jobs;

    /** Notes how each transaction ends. */
    private static final class Transactions extends AbstractPlatformTransactionManager {
        final List<String> ends = new ArrayList<>();
        private boolean open;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return open;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            open = true;
        }

        @Override
        protected Object doSuspend(Object transaction) {
            open = false;
            return "suspended";
        }

        @Override
        protected void doResume(Object transaction, Object suspended) {
            open = true;
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            open = false;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            ends.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            ends.add("rollback");
        }
    }

    @BeforeEach
    void setUp() {
        service = spy(new StudentAttemptService());
        AttemptDataParserService parser = mock(AttemptDataParserService.class);
        when(parser.getTimeElapsedInSecondsFromAttemptData("{}")).thenReturn(42L);
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(entityManager.unwrap(Session.class)).thenReturn(session);
        ReflectionTestUtils.setField(service, "attemptDataParserService", parser);
        ReflectionTestUtils.setField(service, "studentAttemptRepository", repo);
        ReflectionTestUtils.setField(service, "assessmentWorkflowEventPublisher", events);
        ReflectionTestUtils.setField(service, "typedAnswerEvaluation", mock(TypedAnswerEvaluation.class));
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
        doReturn(5.0).when(service).calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(any());

        ProxyFactory proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        jobs = (StudentAttemptService) proxy.getProxy();
    }

    private static StudentAttempt running() {
        Assessment assessment = new Assessment();
        assessment.setEvaluationType("AUTO");
        assessment.setResultType("AUTO_AFTER_SUBMISSION");
        assessment.setPlayMode("EXAM");
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setAssessment(assessment);
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId(ID);
        attempt.setRegistration(registration);
        attempt.setStatus("LIVE");
        attempt.setMaxTime(60);
        attempt.setAttemptData("{}");
        attempt.setStartTime(new Date(500));
        attempt.setServerLastSync(new Date(1_000));
        attempt.setClientLastSync(new Date(2_000));
        return attempt;
    }

    /** What the row says once it is locked. */
    private record Row(Integer getMaxTime, Date getStartTime, Date getServerLastSync) implements RunningAttemptRow {
        /** With the times of the attempt that was marked. */
        static Row with(int minutes) {
            return new Row(minutes, new Date(500), new Date(1_000));
        }
    }

    // ---- the marks job of an autosave

    @Test
    void theMarksJobWritesTheTotalsWithOneStatementAndNothingElse() {
        when(repo.updateTotalsWhileRunning(ID, 5.0, 42L)).thenReturn(1);

        CompletableFuture<StudentAttempt> job = jobs.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt));

        assertThat(job).isCompletedWithValue(attempt);
        assertThat(attempt.getTotalMarks()).isEqualTo(5.0);
        assertThat(attempt.getTotalTimeInSeconds()).isEqualTo(42L);
        InOrder order = inOrder(service, repo);
        order.verify(service).calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(Optional.of(attempt));
        order.verify(repo).updateTotalsWhileRunning(ID, 5.0, 42L);
        verifyNoMoreInteractions(repo);     // no second read, no save
        assertThat(transactions.ends).containsExactly("commit");
    }

    @Test
    void aMarksJobWhoseStatementFindsNoRunningAttemptIsRolledBackWithoutAnError() {
        when(repo.updateTotalsWhileRunning(ID, 5.0, 42L)).thenReturn(0);

        CompletableFuture<StudentAttempt> job = jobs.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt));

        assertThat(job).isCompletedWithValue(attempt);
        assertThat(attempt.getTotalMarks()).isNull();
        verify(repo).updateTotalsWhileRunning(ID, 5.0, 42L);
        verifyNoMoreInteractions(repo);
        assertThat(transactions.ends).containsExactly("rollback");
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "ENDED"})
    void theMarksJobOfASaveAfterTheHandInKeepsTheTotalsOfTheHandIn(String status) {
        attempt.setStatus(status);
        attempt.setSubmitTime(status.equals("LIVE") ? new Date() : null);

        assertThat(jobs.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt)))
                .isCompletedWithValue(attempt);

        assertThat(attempt.getTotalMarks()).isNull();
        verifyNoInteractions(repo);
        assertThat(transactions.ends).containsExactly("commit");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anAttemptTheSessionHoldsIsNeverWrittenAsAWholeRow(boolean held) {
        when(entityManager.contains(attempt)).thenReturn(held);
        when(repo.updateTotalsWhileRunning(ID, 5.0, 42L)).thenReturn(1);

        jobs.updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt));

        if (held) verify(session).setReadOnly(attempt, true);
        else verifyNoInteractions(session);
    }

    // ---- the autosave itself

    @Test
    void aSaveWritesThePaperAndItsTimesWithOneStatementAndNothingElse() {
        when(entityManager.contains(attempt)).thenReturn(true);
        when(repo.updatePaperWhileRunning(ID, "{}", new Date(1_000), new Date(2_000))).thenReturn(1);

        assertThat(service.saveRunningAttempt(attempt)).isTrue();

        InOrder order = inOrder(session, repo);
        order.verify(session).setReadOnly(attempt, true);
        order.verify(repo).updatePaperWhileRunning(ID, "{}", new Date(1_000), new Date(2_000));
        verifyNoMoreInteractions(repo);
    }

    @Test
    void aSaveThatFindsNoRunningAttemptSaysThatNothingIsStored() {
        when(repo.updatePaperWhileRunning(ID, "{}", new Date(1_000), new Date(2_000))).thenReturn(0);

        assertThat(service.saveRunningAttempt(attempt)).isFalse();

        verify(repo).updatePaperWhileRunning(ID, "{}", new Date(1_000), new Date(2_000));
        verifyNoMoreInteractions(repo);
    }

    // ---- the job that ends attempts after their time

    @Test
    void anEndingReadsTheAttemptMarksItLocksItsRowAndSavesInThisOrder() {
        when(repo.findById(ID)).thenReturn(Optional.of(attempt));
        when(repo.lockWhileRunning(ID)).thenReturn(Row.with(60));

        Optional<StudentAttempt> ended = jobs.endAttemptIfTimeIsOverAsync(ID, OVER, "TIME_EXPIRED").join();

        assertThat(ended).containsSame(attempt);
        assertThat(attempt.getStatus()).isEqualTo("ENDED");
        assertThat(attempt.getResultMarks()).isEqualTo(5.0);
        assertThat(attempt.getTotalTimeInSeconds()).isEqualTo(42L);
        InOrder order = inOrder(entityManager, service, repo, events);
        order.verify(entityManager).clear();
        order.verify(repo).findById(ID);
        order.verify(entityManager).detach(attempt);
        order.verify(service).calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(Optional.of(attempt));
        order.verify(repo).lockWhileRunning(ID);
        order.verify(repo).save(attempt);
        order.verify(events).publishAssessmentEnd(attempt, "TIME_EXPIRED");
        order.verify(events).publishResultReleased(attempt, null, null);
        order.verify(repo).markResultNoticePending(ID);
        verifyNoMoreInteractions(repo, events);
        assertThat(transactions.ends).containsExactly("commit");
    }

    @ParameterizedTest
    @ValueSource(strings = {"handed in", "ended", "given more time", "gone"})
    void anEndingLeavesAloneWhatIsNotOverAnyMoreWhenItStarts(String meanwhile) {
        switch (meanwhile) {
            case "handed in" -> attempt.setSubmitTime(new Date());
            case "ended" -> attempt.setStatus("ENDED");
            case "given more time" -> attempt.setMaxTime(120);
            default -> { }
        }
        when(repo.findById(ID)).thenReturn(meanwhile.equals("gone") ? Optional.empty() : Optional.of(attempt));

        assertThat(jobs.endAttemptIfTimeIsOverAsync(ID, OVER, "TIME_EXPIRED").join()).isEmpty();

        verify(service, never()).calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(any());
        verify(repo).findById(ID);
        verifyNoMoreInteractions(repo);
        verifyNoInteractions(events);
    }

    /** Null: the row is no running attempt any more. 120: it runs on, with more time. */
    @ParameterizedTest
    @NullSource
    @ValueSource(ints = 120)
    void anEndingWhoseAttemptIsNotOverAnyMoreOnceItIsMarkedIsRolledBackWithoutAnError(Integer minutesByNow) {
        when(repo.findById(ID)).thenReturn(Optional.of(attempt));
        when(repo.lockWhileRunning(ID)).thenReturn(minutesByNow == null ? null : Row.with(minutesByNow));

        assertThat(jobs.endAttemptIfTimeIsOverAsync(ID, OVER, "TIME_EXPIRED").join()).isEmpty();

        verify(service).calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(any());
        verify(repo).findById(ID);
        verify(repo).lockWhileRunning(ID);
        verifyNoMoreInteractions(repo);     // no save, no result notice
        verifyNoInteractions(events);
        assertThat(transactions.ends).containsExactly("rollback");
    }

    private static Stream<Arguments> timesOfTheMarkedCopyAndOfTheRow() {
        Date start = new Date(500);
        Date saved = new Date(1_000);
        Timestamp sameMillisecond = new Timestamp(1_000);
        sameMillisecond.setNanos(999_999);
        return Stream.of(
                arguments("saved once", start, saved, new Timestamp(500), sameMillisecond, true),
                arguments("never saved", start, null, new Timestamp(500), null, true),
                arguments("saved again", start, saved, start, new Date(1_001), false),
                arguments("saved for the first time", start, null, start, saved, false),
                arguments("its save is not there any more", start, saved, start, null, false),
                arguments("started", start, saved, new Date(501), saved, false));
    }

    /** A save, a restart and a start each move one of the two times: the marks are those of an older paper. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("timesOfTheMarkedCopyAndOfTheRow")
    void anEndingStoresItsMarksOnlyWhenTheRowHasTheTimesOfThePaperItMarked(String what, Date start, Date saved,
                                                                          Date startByNow, Date savedByNow, boolean ends) {
        attempt.setStartTime(start);
        attempt.setServerLastSync(saved);
        when(repo.findById(ID)).thenReturn(Optional.of(attempt));
        when(repo.lockWhileRunning(ID)).thenReturn(new Row(60, startByNow, savedByNow));

        assertThat(jobs.endAttemptIfTimeIsOverAsync(ID, OVER, "TIME_EXPIRED").join().isPresent()).isEqualTo(ends);

        verify(service).calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(any());
        verify(repo).findById(ID);
        verify(repo).lockWhileRunning(ID);
        if (ends) {
            verify(repo).save(attempt);
            verify(events).publishAssessmentEnd(attempt, "TIME_EXPIRED");
        } else {
            verifyNoMoreInteractions(repo);
            verifyNoInteractions(events);
        }
        assertThat(transactions.ends).containsExactly(ends ? "commit" : "rollback");
    }

    @Test
    void anEndingThatIsRolledBackLeavesTheTransactionOfItsCallerAlone() {
        when(repo.findById(ID)).thenReturn(Optional.of(attempt));
        when(repo.lockWhileRunning(ID)).thenReturn(null);

        new TransactionTemplate(transactions).executeWithoutResult(callers ->
                assertThat(jobs.endAttemptIfTimeIsOverAsync(ID, OVER, "TIME_EXPIRED").join()).isEmpty());

        assertThat(transactions.ends).containsExactly("rollback", "commit");
    }

    @Test
    void theHandInStoresTheResultOnItsOwnCopyWithoutAnotherReadOrLock() {
        attempt.setStatus("ENDED");
        attempt.setSubmitTime(new Date());

        assertThat(jobs.updateStudentAttemptResultAfterMarksCalculationAsync(Optional.of(attempt)))
                .isCompletedWithValue(attempt);

        assertThat(attempt.getResultMarks()).isEqualTo(5.0);
        InOrder order = inOrder(repo, events);
        order.verify(repo).save(attempt);
        order.verify(events).publishResultReleased(attempt, null, null);
        order.verify(repo).markResultNoticePending(ID);
        verifyNoMoreInteractions(repo, events);
        verifyNoInteractions(entityManager);
        assertThat(transactions.ends).containsExactly("commit");
    }
}
