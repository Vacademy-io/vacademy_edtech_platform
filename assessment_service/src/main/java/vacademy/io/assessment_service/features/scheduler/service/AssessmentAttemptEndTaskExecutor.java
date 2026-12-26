package vacademy.io.assessment_service.features.scheduler.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EndedAttemptReportDataSender;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.learner_assessment.enums.AssessmentAttemptEnum;
import vacademy.io.common.scheduler.entity.SchedulerActivityLog;
import vacademy.io.common.scheduler.entity.TaskExecutionAudit;
import vacademy.io.common.scheduler.enums.SchedulerStatusEnum;
import vacademy.io.common.scheduler.enums.TaskTypeEnum;
import vacademy.io.common.scheduler.repository.TaskExecutionAuditRepository;
import vacademy.io.common.scheduler.service.SchedulingService;
import vacademy.io.common.scheduler.service.TaskExecutor;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
public class AssessmentAttemptEndTaskExecutor implements TaskExecutor {

    @Autowired
    private SchedulingService schedulingService;

    @Autowired
    private StudentAttemptService studentAttemptService;

    @Autowired
    private TaskExecutionAuditRepository taskExecutionAuditRepository;

    @Autowired
    private AiEvaluationSubmissionEnqueuer aiEvaluationSubmissionEnqueuer;

    @Autowired
    private EndedAttemptReportDataSender endedAttemptReportDataSender;

    @Autowired
    private TypedAnswerEvaluation typedAnswerEvaluation;

    @Override
    public TaskTypeEnum getTaskName() {
        return TaskTypeEnum.UPDATE_ATTEMPT_STATUS;
    }

    @Override
    public void execute(SchedulerActivityLog activityLog, String source) {

        List<StudentAttempt> allLiveAttempts = studentAttemptService.getAllLiveAttempt();
        // Practice tests and surveys have no clock. Before this they were ended
        // here on the hour: a missing duration is max_time 0, and start + 0 is
        // always "over" - every open practice attempt was cut off at :00.
        Set<String> untimed = studentAttemptService.getOpenUntimedAttemptIds();
        List<StudentAttempt> attempts = new ArrayList<>();

        allLiveAttempts.forEach(attempt->{
            if(!untimed.contains(attempt.getId()) && isAttemptTimeOver(attempt)){
                attempts.add(attempt);
            }
        });
        createTaskExecutionAuditFromAttemptsAndUpdateAttemptStatus(activityLog, attempts, source);
        // "Release after the assessment ends" is AutoResultReleaseJob (every two minutes,
        // with the report email), no longer this hourly sweep.
    }


    private void createTaskExecutionAuditFromAttemptsAndUpdateAttemptStatus(SchedulerActivityLog activityLog, List<StudentAttempt> attempts, String source) {
        AtomicReference<String> activityLogStatus = new AtomicReference<>(SchedulerStatusEnum.FINISHED.name());
        List<TaskExecutionAudit> allTasks =  new ArrayList<>();
        // Only whether each attempt was ended: the ended attempt itself carries its whole paper.
        Map<String, CompletableFuture<Boolean>> endings = new HashMap<>();

        attempts.forEach(attempt->{
            // TIME_EXPIRED: this executor only picks up attempts whose clock ran out
            // (isAttemptTimeOver), so it is the one caller that can honestly label the
            // ASSESSMENT_END it causes. The ending asks the same rule again of the attempt as
            // it is by then: empty when it was handed in, ended, saved again or given more time.
            CompletableFuture<Optional<StudentAttempt>> ending = studentAttemptService
                    .endAttemptIfTimeIsOverAsync(attempt.getId(), this::isAttemptTimeOver, "TIME_EXPIRED");
            endings.put(attempt.getId(), ending.thenApply(Optional::isPresent));
            sendAnalysisDataOnceMarked(attempt, ending);
            queueTypedAiEvaluationOnceMarked(attempt, ending);
            allTasks.add(TaskExecutionAudit.builder()
                    .source(source)
                    .sourceId(attempt.getId())
                    .schedulerActivityLog(activityLog)
                    .statusMessage("Completed Successfully")
                    .status(SchedulerStatusEnum.FINISHED.name()).build());
        });

        taskExecutionAuditRepository.saveAll(allTasks);
        allTasks.forEach(task -> noteWhenLeftAlone(task, endings.get(task.getSourceId())));
        activityLog.setStatus(activityLogStatus.get());
        schedulingService.createOrUpdateSchedulerActivityLog(activityLog);
    }

    /**
     * The tasks are stored while the endings still run, so an ending that left its attempt as it
     * is corrects its task afterwards. The task stays FINISHED: a FAILED one is retried, and an
     * attempt that is still running is looked at again by the next run.
     */
    private void noteWhenLeftAlone(TaskExecutionAudit task, CompletableFuture<Boolean> ending) {
        ending.thenAccept(ended -> {
            if (!ended) {
                task.setStatusMessage("Not ended by this run: handed in, ended, saved again, or its time is not over any more");
                taskExecutionAuditRepository.save(task);
            }
        });
    }

    /**
     * The learner's submit sends the attempt to admin_core's AI analysis; an attempt the clock
     * ended never had that, so its AI report failed with "no analysable submission". Sent once
     * the marks exist (the data carries the per-question marks), filed there as on-demand so no
     * AI credits are spent until a report is asked for. Never throws into the sweep.
     */
    private void sendAnalysisDataOnceMarked(StudentAttempt attempt,
                                            CompletableFuture<Optional<StudentAttempt>> marked) {
        marked.thenAccept(ended -> ended.ifPresent(saved -> endedAttemptReportDataSender.sendNow(attempt.getId())))
                .exceptionally(e -> {
                    log.warn("[ended-attempt-report] marks calculation failed for {}, analysis data not sent: {}",
                            attempt.getId(), e.getMessage());
                    return null;
                });
    }

    /**
     * An attempt that was left alone is not queued here: its hand-in, or the run that ends it,
     * does that. One whose marks calculation failed is queued from the copy the sweep loaded.
     */
    private void queueTypedAiEvaluationOnceMarked(StudentAttempt attempt,
                                                  CompletableFuture<Optional<StudentAttempt>> marked) {
        marked.exceptionally(e -> Optional.of(attempt))
                .thenAccept(ended -> ended.ifPresent(this::queueTypedAiEvaluation));
    }

    /**
     * A timed-out online attempt is graded like a submitted one: its typed written
     * answers go to the AI when the assessment opted in. Uploaded sheets keep their
     * old path - only a learner's own submit queues those.
     */
    private void queueTypedAiEvaluation(StudentAttempt attempt) {
        try {
            Assessment assessment = attempt.getRegistration().getAssessment();
            // Checked here first so the hourly sweep opens no transaction for the
            // (almost every) attempt whose assessment never opted in - except an online
            // attempt with a CBE answer, which always goes to the AI (owner decision
            // 2026-11-18; see TypedAnswerEvaluation.cbeAlwaysAiGraded). That check reads
            // attempt_data first and touches the database only when it holds a CBE answer.
            if (!Boolean.TRUE.equals(assessment.getAiEvaluationEnabled())
                    && !typedAnswerEvaluation.cbeAlwaysAiGraded(attempt, assessment)) return;
            if (!typedAnswerEvaluation.isTypedAttempt(attempt, assessment)) return;
            aiEvaluationSubmissionEnqueuer.enqueueIfEnabled(attempt, assessment);
        } catch (Exception e) {
            log.error("[AI-EVAL-ENQUEUE] could not queue timed-out attempt {}: {}", attempt.getId(), e.getMessage());
        }
    }

    private boolean isAttemptTimeOver(StudentAttempt attempt) {
        try{
            // No duration means no deadline, not a deadline that passed at start.
            if (attempt.getMaxTime() == null || attempt.getMaxTime() <= 0) {
                return false;
            }
            Date currentTime = new Date();

            Date attemptEndTime = new Date(attempt.getStartTime().getTime() + attempt.getMaxTime() * 60 * 1000);

            // Check condition
            return attemptEndTime.before(currentTime);
        } catch (Exception e) {
            return false;
        }
    }

    //Retry If task Failed
    @Override
    public void retryTask(SchedulerActivityLog activityLog, Optional<List<String>> retriesSourceIds, String source) {
        //If There are no Retries Ids then Mark Task as FINISHED
        if (retriesSourceIds.isEmpty() || retriesSourceIds.get().isEmpty()) {
            activityLog.setStatus(SchedulerStatusEnum.FINISHED.name());
            schedulingService.createOrUpdateSchedulerActivityLog(activityLog);
            return;
        }

        List<String> sourceIds = retriesSourceIds.get();
        AtomicReference<String> activityLogStatus = new AtomicReference<>(SchedulerStatusEnum.FINISHED.name());

        List<TaskExecutionAudit> failedTasks = taskExecutionAuditRepository
                .findBySchedulerActivityLogAndSourceAndSourceIdIn(activityLog, source, sourceIds);

        Map<String, TaskExecutionAudit> auditMapBySourceId = failedTasks.stream()
                .collect(Collectors.toMap(TaskExecutionAudit::getSourceId, Function.identity()));

        List<StudentAttempt> failedAttempts = studentAttemptService.getAllAttemptsFromIds(sourceIds);

        List<TaskExecutionAudit> updatedTasks = new ArrayList<>();

        //Try to retry updating the task
        for (StudentAttempt attempt : failedAttempts) {
            TaskExecutionAudit taskAudit = auditMapBySourceId.get(attempt.getId());

            if (taskAudit == null) {
                continue;
            }

            attempt.setStatus(AssessmentAttemptEnum.ENDED.name());

            try {
                studentAttemptService.updateStudentAttempt(attempt);
                taskAudit.setStatus(SchedulerStatusEnum.FINISHED.name());
                taskAudit.setStatusMessage("Updated Successfully");
            } catch (Exception e) {
                log.error("Failed to update attempt ID {}: {}", attempt.getId(), e.getMessage());

                activityLogStatus.set(SchedulerStatusEnum.FAILED.name());
                taskAudit.setStatus(SchedulerStatusEnum.FAILED.name());
                taskAudit.setStatusMessage(e.getMessage());
            }

            updatedTasks.add(taskAudit);
        }

        taskExecutionAuditRepository.saveAll(updatedTasks);
        activityLog.setStatus(activityLogStatus.get());
        schedulingService.createOrUpdateSchedulerActivityLog(activityLog);
    }
}
