package vacademy.io.assessment_service.features.scheduler.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EndedAttemptReportDataSender;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.common.scheduler.entity.SchedulerActivityLog;
import vacademy.io.common.scheduler.entity.TaskExecutionAudit;
import vacademy.io.common.scheduler.repository.TaskExecutionAuditRepository;
import vacademy.io.common.scheduler.service.SchedulingService;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * The hourly sweep that ends attempts whose clock ran out. It must leave
 * practice tests and surveys alone (they have no clock) and must not treat
 * "no duration" as a deadline that passed at the start.
 */
class AssessmentAttemptEndTaskExecutorTest {

    private StudentAttemptService attempts;
    private AssessmentAttemptEndTaskExecutor executor;
    private AiEvaluationSubmissionEnqueuer enqueuer;
    private TypedAnswerEvaluation typed;
    private EndedAttemptReportDataSender reportData;
    private TaskExecutionAuditRepository tasks;

    @BeforeEach
    void setUp() {
        attempts = mock(StudentAttemptService.class);
        executor = new AssessmentAttemptEndTaskExecutor();
        ReflectionTestUtils.setField(executor, "studentAttemptService", attempts);
        ReflectionTestUtils.setField(executor, "schedulingService", mock(SchedulingService.class));
        tasks = mock(TaskExecutionAuditRepository.class);
        ReflectionTestUtils.setField(executor, "taskExecutionAuditRepository", tasks);
        enqueuer = mock(AiEvaluationSubmissionEnqueuer.class);
        typed = mock(TypedAnswerEvaluation.class);
        ReflectionTestUtils.setField(executor, "aiEvaluationSubmissionEnqueuer", enqueuer);
        ReflectionTestUtils.setField(executor, "typedAnswerEvaluation", typed);
        reportData = mock(EndedAttemptReportDataSender.class);
        ReflectionTestUtils.setField(executor, "endedAttemptReportDataSender", reportData);
        // Every ending ends its attempt, unless a test says otherwise.
        when(attempts.endAttemptIfTimeIsOverAsync(any(), any(), any())).thenAnswer(ending -> CompletableFuture.completedFuture(
                attempts.getAllLiveAttempt().stream().filter(a -> a.getId().equals(ending.getArgument(0))).findFirst()));
    }

    /** What the ending of this attempt comes to: the ended attempt, or empty when it was left alone. */
    private void ending(StudentAttempt attempt, CompletableFuture<Optional<StudentAttempt>> outcome) {
        doReturn(outcome).when(attempts).endAttemptIfTimeIsOverAsync(eq(attempt.getId()), any(), eq("TIME_EXPIRED"));
    }

    private static StudentAttempt attempt(String id, Integer maxTimeMinutes, long startedMinutesAgo) {
        StudentAttempt sa = new StudentAttempt();
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        Assessment assessment = new Assessment();
        assessment.setAiEvaluationEnabled(true);
        registration.setAssessment(assessment);
        sa.setRegistration(registration);
        sa.setId(id);
        sa.setMaxTime(maxTimeMinutes);
        sa.setStartTime(new Date(System.currentTimeMillis() - startedMinutesAgo * 60_000L));
        return sa;
    }

    @Test
    void onlyATimedAttemptPastItsClockIsEnded() {
        StudentAttempt expiredExam = attempt("exam-expired", 60, 90);
        StudentAttempt runningExam = attempt("exam-running", 60, 10);
        StudentAttempt noDuration = attempt("exam-no-duration", 0, 500);
        StudentAttempt nullDuration = attempt("exam-null-duration", null, 500);
        StudentAttempt practice = attempt("practice", 20, 500);      // duration set, but untimed type
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(expiredExam, runningExam, noDuration, nullDuration, practice));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of("practice"));

        executor.execute(new SchedulerActivityLog(), "TEST");

        verify(attempts).endAttemptIfTimeIsOverAsync(eq("exam-expired"), any(), eq("TIME_EXPIRED"));
        verify(attempts, never()).endAttemptIfTimeIsOverAsync(eq("exam-running"), any(), any());
        verify(attempts, never()).endAttemptIfTimeIsOverAsync(eq("exam-no-duration"), any(), any());
        verify(attempts, never()).endAttemptIfTimeIsOverAsync(eq("exam-null-duration"), any(), any());
        verify(attempts, never()).endAttemptIfTimeIsOverAsync(eq("practice"), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theEndingAsksTheClockAgain() {
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(attempt("exam-expired", 60, 90)));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());

        executor.execute(new SchedulerActivityLog(), "TEST");

        ArgumentCaptor<Predicate<StudentAttempt>> timeIsOver = ArgumentCaptor.forClass(Predicate.class);
        verify(attempts).endAttemptIfTimeIsOverAsync(eq("exam-expired"), timeIsOver.capture(), any());
        assertThat(timeIsOver.getValue()).accepts(attempt("exam-expired", 60, 90))
                .rejects(attempt("exam-expired", 120, 90), attempt("exam-expired", 0, 90));
    }

    @Test
    void aTimedOutOnlineAttemptIsQueuedForAiLikeASubmittedOne() {
        StudentAttempt expiredEssay = attempt("essay-expired", 60, 90);
        StudentAttempt expiredUpload = attempt("upload-expired", 60, 90);
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(expiredEssay, expiredUpload));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());
        when(typed.isTypedAttempt(eq(expiredEssay), any())).thenReturn(true);
        when(typed.isTypedAttempt(eq(expiredUpload), any())).thenReturn(false);

        executor.execute(new SchedulerActivityLog(), "TEST");

        verify(enqueuer).enqueueIfEnabled(eq(expiredEssay), any());
        verify(enqueuer, never()).enqueueIfEnabled(eq(expiredUpload), any());
    }

    @Test
    void anAssessmentThatNeverOptedInIsNotEvenChecked() {
        StudentAttempt expired = attempt("exam-expired", 60, 90);
        expired.getRegistration().getAssessment().setAiEvaluationEnabled(null);
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(expired));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());

        executor.execute(new SchedulerActivityLog(), "TEST");

        verify(typed, never()).isTypedAttempt(any(), any());
        verify(enqueuer, never()).enqueueIfEnabled(any(), any());
    }

    @Test
    void aTimedOutAttemptWithACbeAnswerIsQueuedEvenWithAiEvaluationOff() {
        // Owner decision 2026-11-18: CBE answers always go to the AI.
        StudentAttempt cbe = attempt("cbe-expired", 60, 90);
        cbe.getRegistration().getAssessment().setAiEvaluationEnabled(null);
        StudentAttempt mcq = attempt("mcq-expired", 60, 90);
        mcq.getRegistration().getAssessment().setAiEvaluationEnabled(null);
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(cbe, mcq));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());
        when(typed.cbeAlwaysAiGraded(eq(cbe), any())).thenReturn(true);
        when(typed.cbeAlwaysAiGraded(eq(mcq), any())).thenReturn(false);
        when(typed.isTypedAttempt(eq(cbe), any())).thenReturn(true);

        executor.execute(new SchedulerActivityLog(), "TEST");

        verify(enqueuer).enqueueIfEnabled(eq(cbe), any());
        verify(enqueuer, never()).enqueueIfEnabled(eq(mcq), any());
    }

    @Test
    void aTimedOutAttemptsAnalysisDataIsSentOnceItsMarksAreCalculated() {
        StudentAttempt expired = attempt("exam-expired", 60, 90);
        StudentAttempt stillMarking = attempt("exam-marking", 60, 90);
        StudentAttempt markingFailed = attempt("exam-failed", 60, 90);
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(expired, stillMarking, markingFailed));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());
        ending(expired, CompletableFuture.completedFuture(Optional.of(expired)));
        ending(stillMarking, new CompletableFuture<>());
        ending(markingFailed, CompletableFuture.failedFuture(new RuntimeException("boom")));

        executor.execute(new SchedulerActivityLog(), "TEST");

        verify(reportData).sendNow("exam-expired");
        verify(reportData, never()).sendNow("exam-marking");
        verify(reportData, never()).sendNow("exam-failed");
    }

    @Test
    void anAttemptThatIsLeftAloneIsNeitherAnalysedNorQueuedAndItsTaskSaysSo() {
        StudentAttempt expired = attempt("exam-expired", 60, 90);
        StudentAttempt handedIn = attempt("exam-handed-in", 60, 90);
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(expired, handedIn));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());
        when(typed.isTypedAttempt(any(), any())).thenReturn(true);
        CompletableFuture<Optional<StudentAttempt>> later = new CompletableFuture<>();
        ending(handedIn, later);

        executor.execute(new SchedulerActivityLog(), "TEST");
        List<TaskExecutionAudit> stored = storedTasks();
        later.complete(Optional.empty());     // its ending comes to this after the tasks are stored

        verify(reportData).sendNow("exam-expired");
        verify(reportData, never()).sendNow("exam-handed-in");
        verify(enqueuer).enqueueIfEnabled(eq(expired), any());
        verify(enqueuer, never()).enqueueIfEnabled(eq(handedIn), any());
        assertThat(stored).extracting(TaskExecutionAudit::getSourceId, TaskExecutionAudit::getStatus, TaskExecutionAudit::getStatusMessage)
                .containsExactly(tuple("exam-expired", "FINISHED", "Completed Successfully"),
                        tuple("exam-handed-in", "FINISHED", "Not ended by this run: handed in, ended, saved again, or its time is not over any more"));
        verify(tasks).save(stored.get(1));
        verify(tasks, never()).save(stored.get(0));
    }

    /** It carries its whole paper, and one run can end thousands of them. */
    @Test
    void anEndedAttemptIsNotKeptUntilTheEndOfTheRun() {
        StudentAttempt expired = attempt("exam-expired", 60, 90);
        StudentAttempt another = attempt("exam-expired-too", 60, 90);
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(expired, another));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());
        // A mock keeps what it is called with, unless it is told not to.
        ReflectionTestUtils.setField(executor, "typedAnswerEvaluation", mock(TypedAnswerEvaluation.class, withSettings().stubOnly()));
        List<WeakReference<StudentAttempt>> ended = new ArrayList<>();
        doAnswer(ending -> {
            StudentAttempt saved = attempt(ending.getArgument(0), 60, 90);
            ended.add(new WeakReference<>(saved));
            return CompletableFuture.completedFuture(Optional.of(saved));
        }).when(attempts).endAttemptIfTimeIsOverAsync(any(), any(), any());
        when(tasks.saveAll(any())).thenAnswer(stored -> {
            assertThat(ended).hasSize(2);
            for (int i = 0; i < 100 && ended.get(0).get() != null; i++) {
                System.gc();
                Thread.sleep(20);
            }
            assertThat(ended.get(0).get()).as("the first ended attempt, while the run goes on").isNull();
            return stored.getArgument(0);
        });

        executor.execute(new SchedulerActivityLog(), "TEST");

        verify(reportData).sendNow("exam-expired");
        verify(reportData).sendNow("exam-expired-too");
        assertThat(storedTasks()).extracting(TaskExecutionAudit::getStatusMessage).containsOnly("Completed Successfully");
    }

    @Test
    void anAttemptWhoseMarksCalculationFailedIsStillQueuedForAi() {
        StudentAttempt expired = attempt("exam-failed", 60, 90);
        when(attempts.getAllLiveAttempt()).thenReturn(List.of(expired));
        when(attempts.getOpenUntimedAttemptIds()).thenReturn(Set.of());
        when(typed.isTypedAttempt(any(), any())).thenReturn(true);
        ending(expired, CompletableFuture.failedFuture(new RuntimeException("boom")));

        executor.execute(new SchedulerActivityLog(), "TEST");

        verify(enqueuer).enqueueIfEnabled(eq(expired), any());
        verify(reportData, never()).sendNow(any());
        assertThat(storedTasks()).singleElement().extracting(TaskExecutionAudit::getStatusMessage).isEqualTo("Completed Successfully");
        verify(tasks, never()).save(any());
    }

    @SuppressWarnings("unchecked")
    private List<TaskExecutionAudit> storedTasks() {
        ArgumentCaptor<List<TaskExecutionAudit>> stored = ArgumentCaptor.forClass(List.class);
        verify(tasks).saveAll(stored.capture());
        return stored.getValue();
    }
}
