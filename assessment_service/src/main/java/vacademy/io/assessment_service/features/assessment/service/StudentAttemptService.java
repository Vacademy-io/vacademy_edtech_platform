package vacademy.io.assessment_service.features.assessment.service;

import vacademy.io.assessment_service.features.submission_review.model.QuestionKinds;

import vacademy.io.assessment_service.features.assessment.copy_intake.service.CopyIntakeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Session;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vacademy.io.assessment_service.features.assessment.dto.QuestionWiseBasicDetailDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.request.RevaluateRequest;
import vacademy.io.assessment_service.features.assessment.dto.manual_evaluation.ManualAttemptResponseDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.QuestionAssessmentSectionMapping;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.enums.AttemptResultStatusEnum;
import vacademy.io.assessment_service.features.assessment.enums.QuestionResponseEnum;
import vacademy.io.assessment_service.features.assessment.enums.ReleaseResultStatusEnum;
import vacademy.io.assessment_service.features.assessment.enums.ResultTypeEnum;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.learner_assessment.constants.AttemptJsonConstants;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.LearnerAssessmentAttemptDataDto;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.LearnerManualAttemptDataDto;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.enums.AssessmentAttemptEnum;
import vacademy.io.assessment_service.features.learner_assessment.enums.AssessmentAttemptResultEnum;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionWiseMarksService;
import vacademy.io.assessment_service.features.notification.service.AssessmentNotificationService;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.enums.EvaluationTypes;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;
import vacademy.io.assessment_service.features.submission_review.model.MarksSource;
import vacademy.io.common.exceptions.VacademyException;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.StreamSupport;

@Slf4j
@Service
public class StudentAttemptService {

    /** Internal choice ("any 4 of 5"); absent in unit tests that do not need it. */
    @Autowired(required = false)
    private vacademy.io.assessment_service.features.assessment.service.evaluation_ai.DashboardChoiceGroups choiceGroups;

    @Autowired
    StudentAttemptRepository studentAttemptRepository;

    /** The current session; absent in unit tests. */
    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    QuestionAssessmentSectionMappingRepository questionAssessmentSectionMappingRepository;

    @Autowired
    QuestionWiseMarksService questionWiseMarksService;

    @Autowired
    SectionRepository sectionRepository;

    @Autowired
    QuestionRepository questionRepository;

    @Autowired
    AssessmentNotificationService assessmentNotificationService;

    @Autowired
    AttemptDataParserService attemptDataParserService;

    @Autowired
    AssessmentWorkflowEventPublisher assessmentWorkflowEventPublisher;

    @Autowired
    TypedAnswerEvaluation typedAnswerEvaluation;

    /** What counts in a saved paper when it is marked. Optional in unit tests (then the paper is used as sent). */
    @Autowired(required = false)
    AttemptJsonScope attemptJsonScope = AttemptJsonScope.off();

    /** Submission review: SKIPPED_PROTECTED history of a re-mark. Optional in unit tests. */
    @Autowired(required = false)
    vacademy.io.assessment_service.features.submission_review.service.MarkHistory markHistory;

    @Autowired(required = false)
    vacademy.io.assessment_service.features.assessment.repository.EvaluationLogsRepository evaluationLogsRepository;

    /**
     * Submission review: a re-mark works on one attempt at a time under its row lock (the
     * lock every marks writer takes first), on a copy read after the lock. Optional in unit
     * tests (then the old unlocked path runs).
     */
    @Autowired(required = false)
    org.springframework.transaction.PlatformTransactionManager transactionManager;

    /** Submission review R6 total (newest row per paper key, choice groups). Optional in unit tests. */
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    vacademy.io.assessment_service.features.submission_review.service.SubmissionReleaseService submissionReleaseService;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    vacademy.io.assessment_service.features.submission_review.service.SubmissionReviewStore submissionReviewStore;

    /**
     * Set only around a revaluate ("re-mark with the answer key") of one attempt, never on
     * submit or autosave. While set, a legacy row with no marks_source counts as a teacher's
     * mark when the test is marked by hand (contract 7.5), and every row the re-mark skipped
     * is collected for the history.
     */
    static final class RevaluateScope {
        final LegacyProtection protectLegacy;
        final java.util.List<String> skippedKeys = new java.util.ArrayList<>();

        RevaluateScope(LegacyProtection protectLegacy) {
            this.protectLegacy = protectLegacy;
        }
    }

    /**
     * Which legacy (NULL marks_source) rows a re-mark keeps. NONE: re-score them all.
     * PERSON_MARKED (the attempt has a MANUAL_EVALUATION log): only questions a person marks
     * (not answer-key types - nothing ever wrote a source on key-scored rows, so those are
     * the key's own marks; also a MANUAL test answered on screen). ALL: a hand-marked
     * (evaluationType MANUAL) attempt on an uploaded sheet, where every legacy row is the
     * teacher's (contract 4.4 rule 5).
     */
    enum LegacyProtection { NONE, PERSON_MARKED, ALL }

    private static final ThreadLocal<RevaluateScope> REVALUATE = new ThreadLocal<>();

    /**
     * Who started the marks calculation on this thread: the {@code route=} of the lines of
     * {@link AttemptJsonScope}, and nothing else. Set and removed by the outermost caller.
     */
    private static final ThreadLocal<String> JSON_ROUTE = new ThreadLocal<>();

    private <T> T onJsonRoute(String route, java.util.function.Supplier<T> work) {
        if (!attemptJsonScope.active() || JSON_ROUTE.get() != null) {
            return work.get();
        }
        JSON_ROUTE.set(route);
        try {
            return work.get();
        } finally {
            JSON_ROUTE.remove();
        }
    }

    public StudentAttempt updateStudentAttempt(StudentAttempt studentAttempt) {
        return studentAttemptRepository.save(studentAttempt);
    }

    /**
     * Stores the paper and the sync times of a running attempt, and nothing else of its row: the
     * copy in memory is as old as the request that read it, and the learner can hand the paper in
     * meanwhile.
     *
     * @return false when the attempt was handed in or ended meanwhile; nothing is stored then
     */
    public boolean saveRunningAttempt(StudentAttempt studentAttempt) {
        neverWriteAsAWholeRow(studentAttempt);
        return studentAttemptRepository.updatePaperWhileRunning(studentAttempt.getId(), studentAttempt.getAttemptData(),
                studentAttempt.getServerLastSync(), studentAttempt.getClientLastSync()) > 0;
    }

    /** From here on the session of this request keeps the attempt only to read: later changes of the object are not written by it. */
    public void keepOnlyToRead(StudentAttempt studentAttempt) {
        neverWriteAsAWholeRow(studentAttempt);
    }

    /**
     * The same for an attempt that ended without a hand-in, which its learner can still hand in.
     *
     * @return false when the attempt was handed in meanwhile; nothing is stored then
     */
    public boolean saveUntilHandedIn(StudentAttempt studentAttempt) {
        neverWriteAsAWholeRow(studentAttempt);
        return studentAttemptRepository.updatePaperUntilHandedIn(studentAttempt.getId(), studentAttempt.getAttemptData(),
                studentAttempt.getServerLastSync(), studentAttempt.getClientLastSync()) > 0;
    }

    /**
     * A request keeps one session for its whole length, and a session writes the whole row of
     * every attempt it holds whose fields have changed. This copy stays in the session, so nothing
     * has to be read again, but the session no longer compares or writes it.
     */
    private void neverWriteAsAWholeRow(StudentAttempt studentAttempt) {
        if (entityManager != null && entityManager.contains(studentAttempt)) {
            entityManager.unwrap(Session.class).setReadOnly(studentAttempt, true);
        }
    }

    /** Ends the running transaction without storing any of it, and without an error for its caller. */
    private static void rollBackQuietly() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
    }

    /**
     * Sets the attempt's max_time. A save cannot change it (the column is insert-only, see
     * StudentAttempt.maxTime), so code that changes it on an existing attempt must come here.
     */
    public void overwriteMaxTime(String attemptId, int minutes) {
        studentAttemptRepository.overwriteMaxTime(attemptId, minutes);
    }

    public StudentAttempt updateLeaderBoard(StudentAttempt studentAttempt) {
        return updateStudentAttempt(studentAttempt);
    }


    // @Transactional is load-bearing, not decorative: without it the rows loaded by
    // the marks calculation detach the instant their read finishes, so saveAll() falls
    // back to merge() and fires a SELECT per row — each dragging this entity's four
    // EAGER @ManyToOne graphs. A 42-question paper became ~84 round trips per autosave
    // per candidate, which took a live exam's background recalcs to 29s on 2026-08-29.
    // Inside a transaction the entities stay managed, dirty checking emits plain
    // batched UPDATEs, and the same work costs a couple of round trips.
    @Async
    @Transactional
    @CacheEvict(value = "comparisonData", allEntries = true)
    public CompletableFuture<StudentAttempt> updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional<StudentAttempt> studentAttemptOptional) {
        return CompletableFuture.completedFuture(onJsonRoute(AttemptJsonScope.UPDATE,
                () -> updateStudentAttemptWithTotalAfterMarksCalculation(studentAttemptOptional)));
    }

    @Async
    @Transactional
    @CacheEvict(value = "comparisonData", allEntries = true)
    public CompletableFuture<StudentAttempt> updateStudentAttemptResultAfterMarksCalculationAsync(Optional<StudentAttempt> studentAttemptOptional) {
        return onJsonRoute(AttemptJsonScope.SUBMIT,
                () -> updateStudentAttemptResultAfterMarksCalculationAsync(studentAttemptOptional, null));
    }

    /** @param endSource see {@link #updateStudentAttemptWithResultAfterMarksCalculation(Optional, String)}. */
    @Async
    @Transactional
    @CacheEvict(value = "comparisonData", allEntries = true)
    public CompletableFuture<StudentAttempt> updateStudentAttemptResultAfterMarksCalculationAsync(Optional<StudentAttempt> studentAttemptOptional,
                                                                                                 String endSource) {
        return CompletableFuture.completedFuture(onJsonRoute(AttemptJsonScope.OTHER,
                () -> updateStudentAttemptWithResultAfterMarksCalculation(studentAttemptOptional, endSource)));
    }

    /**
     * Ends an attempt whose time is over the way
     * {@link #updateStudentAttemptWithResultAfterMarksCalculation(Optional, String)} does, unless the
     * learner hands it in first. The caller picks its attempts from a list that can be minutes old
     * when this runs, so the attempt is read again before anything is worked out, and its row is
     * locked before anything is written. An attempt that was handed in, ended or given more time
     * by then is left exactly as it is. So is one that was started, restarted or saved again since
     * it was read: the marks are those of an older paper, and the caller's next run ends it with
     * the newer one.
     *
     * @param timeIsOver the caller's rule, asked of the attempt as it is now
     * @return the ended attempt, or empty when it was left alone
     */
    @Async
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @CacheEvict(value = "comparisonData", allEntries = true)
    public CompletableFuture<Optional<StudentAttempt>> endAttemptIfTimeIsOverAsync(String attemptId,
                                                                                   Predicate<StudentAttempt> timeIsOver,
                                                                                   String endSource) {
        // On the thread of a web request the session still holds the caller's list, and would
        // answer from it instead of asking the database.
        if (entityManager != null) entityManager.clear();
        StudentAttempt attempt = studentAttemptRepository.findById(attemptId).orElse(null);
        if (attempt == null || AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus())
                || attempt.getSubmitTime() != null || !timeIsOver.test(attempt)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        // Detached, like the copy a hand-in passes to its marks job: the session writes what it
        // holds before some of the queries below, and would write this one half done.
        if (entityManager != null) entityManager.detach(attempt);

        Long timeElapsedInSeconds = attemptDataParserService.getTimeElapsedInSecondsFromAttemptData(attempt.getAttemptData());
        double totalMarks = onJsonRoute(AttemptJsonScope.EXPIRE,
                () -> calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(Optional.of(attempt)));

        StudentAttemptRepository.RunningAttemptRow row = studentAttemptRepository.lockWhileRunning(attemptId);
        if (row != null) attempt.setMaxTime(row.getMaxTime());
        if (row == null || !sameTime(row.getStartTime(), attempt.getStartTime())
                || !sameTime(row.getServerLastSync(), attempt.getServerLastSync()) || !timeIsOver.test(attempt)) {
            rollBackQuietly();
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return CompletableFuture.completedFuture(
                Optional.of(storeResult(attempt, totalMarks, timeElapsedInSeconds, endSource)));
    }

    /** To the millisecond, whatever kind of Date each of them is. */
    private static boolean sameTime(Date one, Date other) {
        return one == null || other == null ? one == other : one.getTime() == other.getTime();
    }

    @CacheEvict(value = "comparisonData", allEntries = true)
    public StudentAttempt updateStudentAttemptWithResultAfterMarksCalculation(Optional<StudentAttempt> studentAttemptOptional) {
        // Responses entered for a learner: typed in by staff, read from a scanned sheet, or
        // sent through the partner API. A re-mark comes here with its own word already set.
        return onJsonRoute(AttemptJsonScope.ENTRY,
                () -> updateStudentAttemptWithResultAfterMarksCalculation(studentAttemptOptional, null));
    }

    /**
     * @param endSource why this call is ending the attempt (e.g. TIME_EXPIRED), used as the
     *                  ASSESSMENT_END trigger's endSource. Pass null when the caller has
     *                  already emitted ASSESSMENT_END itself (the learner submit path) or
     *                  when ending the attempt is not what this call means — the reason
     *                  cannot be inferred from here, because callers reach this method with
     *                  a non-ENDED attempt for several different reasons.
     */
    @Transactional
    @CacheEvict(value = "comparisonData", allEntries = true)
    public StudentAttempt updateStudentAttemptWithResultAfterMarksCalculation(Optional<StudentAttempt> studentAttemptOptional,
                                                                             String endSource) {
        if (studentAttemptOptional.isEmpty()) throw new VacademyException("Student Attempt Not Found");

        String attemptData = studentAttemptOptional.get().getAttemptData();

        Long timeElapsedInSeconds = attemptDataParserService.getTimeElapsedInSecondsFromAttemptData(attemptData);

        double totalMarks = calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(studentAttemptOptional);

        return storeResult(studentAttemptOptional.get(), totalMarks, timeElapsedInSeconds, endSource);
    }

    private StudentAttempt storeResult(StudentAttempt attempt, double totalMarks, Long timeElapsedInSeconds,
                                       String endSource) {
        attempt.setTotalMarks(totalMarks);
        attempt.setTotalTimeInSeconds(timeElapsedInSeconds);

        // MANUAL-evaluation assessments are graded by an evaluator (tool or AI),
        // which sets COMPLETED itself. Auto marks calculation (submit flow /
        // attempt-expiry cron) must not flip such attempts to COMPLETED
        // ("Evaluated") or release their results.
        boolean isManualEvaluation = isManualEvaluationAssessment(attempt);
        // An online attempt whose written answers the AI is about to grade is held
        // the same way: until then those answers carry only the word-overlap score,
        // and the AI's marks are a draft the teacher reviews and releases.
        // A Spreadsheet & Written Response (CBE) answer is never auto-scored: it is
        // stored as 0 / PENDING, so the attempt is held for the teacher even when
        // the assessment's AI evaluation is off - releasing it would publish that 0.
        // A long answer with only a keyword-match score (KEYWORD) waits for the teacher too
        // (owner decision 2026-11-19); it is released when its last answer is confirmed.
        boolean awaitsKeyword = !isManualEvaluation && awaitsKeywordConfirmation(attempt);
        boolean heldForAi = !isManualEvaluation && (awaitsAiGrading(attempt) || awaitsTeacherGrading(attempt)
                || awaitsKeyword);
        if (heldForAi) {
            // Still an AUTO attempt: keep result_marks as the release path expects;
            // the AI run replaces both totals when it completes.
            attempt.setResultMarks(totalMarks);
        }
        if (isManualEvaluation || heldForAi) {
            // A re-mark that leaves a keyword suggestion on an unreleased attempt reopens a
            // stored COMPLETED: the after-end cron releases on COMPLETED alone, and would
            // publish the unconfirmed suggestion (spec decision 5).
            boolean releasedNow = ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus());
            if (!AssessmentAttemptResultEnum.COMPLETED.name().equals(attempt.getResultStatus())
                    || (awaitsKeyword && !releasedNow)) {
                attempt.setResultStatus(AssessmentAttemptResultEnum.PENDING.name());
            }
            // Nothing automatic will ever release a manually-evaluated attempt
            // (autoRelease is skipped below), so make the hold explicit. Left
            // NULL, the attempt was invisible on the learner's Reports list —
            // it filters on report_release_status IN ('RELEASED','PENDING') —
            // and read "Not available" in the admin's Result Status column;
            // the PDF-upload submit path already writes PENDING. Only fill the
            // gap: a RELEASED attempt that comes back through here (a
            // re-calculation) must stay released.
            if (attempt.getReportReleaseStatus() == null) {
                attempt.setReportReleaseStatus(ReleaseResultStatusEnum.PENDING.name());
            }
        } else {
            attempt.setResultMarks(totalMarks);
            attempt.setResultStatus(AssessmentAttemptResultEnum.COMPLETED.name());
        }
        // True only when THIS call is what ends the attempt. On the learner submit path
        // handleAttemptLiveOrEndedStatusWhenSubmit has already set ENDED and fired
        // ASSESSMENT_END, so this is false there and the event cannot double-fire.
        boolean endedByThisCall = !AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus());
        if (endedByThisCall) {
            attempt.setStatus(AssessmentAttemptEnum.ENDED.name());
        }

        // Auto-release result based on assessment's result_type. An OMR-mode assessment
        // is never auto-released: its scanned sheets are reviewed (faint marks, double
        // bubbles, a mis-bubbled roll number) and the admin releases them.
        boolean heldForOmrReview = isOmrModeAssessment(attempt);
        boolean justReleased = !isManualEvaluation && !heldForAi && !heldForOmrReview
                && autoReleaseResultIfApplicable(attempt);

        StudentAttempt saved = studentAttemptRepository.save(attempt);
        if (endedByThisCall && endSource != null) {
            assessmentWorkflowEventPublisher.publishAssessmentEnd(saved, endSource);
        }
        if (justReleased) {
            assessmentWorkflowEventPublisher.publishResultReleased(saved, null, null);
            // The result email (report PDF attached) is sent by AutoResultReleaseJob a minute
            // or two later, not here: rendering a PDF on the submit request would slow every
            // submission of a live exam. Written as its own UPDATE, not an entity field, so a
            // later save of an older copy of this attempt cannot set the flag again. After
            // commit, so a failure here cannot roll back the learner's submission.
            // EXAM: queued as before. A mock / practice test is retaken freely (up to 19
            // attempts each in prod), so a report email per attempt would be spam: only the
            // FIRST attempt is queued, and the job sends it only when the test has its own
            // result template, once the attempt's AI analysis is ready.
            if (isExamPlayMode(saved)) {
                queueResultNoticeAfterCommit(saved.getId());
            } else if (isFirstAttempt(saved)) {
                queueResultNoticeAfterAiAfterCommit(saved.getId());
            }
        }
        return saved;
    }

    static boolean isFirstAttempt(StudentAttempt attempt) {
        Integer number = attempt.getAttemptNumber();
        return number == null || number <= 1;
    }

    private void queueResultNoticeAfterAiAfterCommit(String attemptId) {
        Date since = new Date();
        runAfterCommit(() -> {
            try {
                studentAttemptRepository.markResultNoticeAfterAi(attemptId, since);
            } catch (Exception e) {
                log.error("[AUTO-RELEASE] could not queue the result email for attempt {}: {}",
                        attemptId, e.getMessage());
            }
        });
    }

    private static boolean isExamPlayMode(StudentAttempt attempt) {
        try {
            String playMode = attempt.getRegistration().getAssessment().getPlayMode();
            return "EXAM".equalsIgnoreCase(playMode);
        } catch (Exception e) {
            return false;
        }
    }

    private void queueResultNoticeAfterCommit(String attemptId) {
        runAfterCommit(() -> {
            try {
                studentAttemptRepository.markResultNoticePending(attemptId);
            } catch (Exception e) {
                log.error("[AUTO-RELEASE] could not queue the result email for attempt {}: {}",
                        attemptId, e.getMessage());
            }
        });
    }

    private static void runAfterCommit(Runnable mark) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    mark.run();
                }
            });
        } else {
            mark.run();
        }
    }

    private boolean awaitsAiGrading(StudentAttempt attempt) {
        try {
            return typedAnswerEvaluation.awaitsAiGrading(attempt, attempt.getRegistration().getAssessment());
        } catch (Exception e) {
            log.error("Failed to resolve AI grading for attempt {}: {}", attempt.getId(), e.getMessage());
            return false;
        }
    }

    private boolean awaitsTeacherGrading(StudentAttempt attempt) {
        try {
            return typedAnswerEvaluation.awaitsTeacherGrading(attempt, attempt.getRegistration().getAssessment());
        } catch (Exception e) {
            log.error("Failed to resolve teacher grading for attempt {}: {}", attempt.getId(), e.getMessage());
            return false;
        }
    }

    private boolean awaitsKeywordConfirmation(StudentAttempt attempt) {
        try {
            return typedAnswerEvaluation.awaitsKeywordConfirmation(attempt, attempt.getRegistration().getAssessment());
        } catch (Exception e) {
            log.error("Failed to resolve keyword confirmation for attempt {}: {}", attempt.getId(), e.getMessage());
            return false;
        }
    }

    private boolean isOmrModeAssessment(StudentAttempt attempt) {
        try {
            Assessment assessment = attempt.getRegistration().getAssessment();
            return assessment != null && Boolean.TRUE.equals(assessment.getOmrMode());
        } catch (Exception e) {
            log.error("Failed to resolve OMR mode for attempt {}: {}", attempt.getId(), e.getMessage());
            return false;
        }
    }

    private boolean isManualEvaluationAssessment(StudentAttempt attempt) {
        try {
            Assessment assessment = attempt.getRegistration().getAssessment();
            return assessment != null
                    && EvaluationTypes.MANUAL.name().equals(assessment.getEvaluationType());
        } catch (Exception e) {
            log.error("Failed to resolve evaluation type for attempt {}: {}", attempt.getId(), e.getMessage());
            return false;
        }
    }


    @CacheEvict(value = "comparisonData", allEntries = true)
    public StudentAttempt updateStudentAttemptWithTotalAfterMarksCalculation(Optional<StudentAttempt> studentAttemptOptional) {
        if (studentAttemptOptional.isEmpty()) throw new VacademyException("Student Attempt Not Found");

        String attemptData = studentAttemptOptional.get().getAttemptData();

        Long timeElapsedInSeconds = attemptDataParserService.getTimeElapsedInSecondsFromAttemptData(attemptData);

        double totalMarks = calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(studentAttemptOptional);

        // This runs async off an autosave, so the learner can hand the paper in while the
        // marks are worked out, and the copy we were handed is from before that. StudentAttempt
        // has no @Version: saving the copy would write back its whole row. So only the two
        // totals are written, by one statement that finds the attempt only while it is still
        // running, and before the question_wise_marks rows of this job go out. When it finds
        // nothing the job is rolled back: its rows belong to an older paper, and the submit
        // and expiry paths compute the authoritative ones. (A re-mark of a running attempt
        // comes here too. It holds the row's lock, so the statement finds its attempt.)
        StudentAttempt attempt = studentAttemptOptional.get();
        if (AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus()) || attempt.getSubmitTime() != null) {
            log.debug("Skipping live-sync marks write, attempt already submitted: attemptId={}", attempt.getId());
            return attempt;
        }
        if (studentAttemptRepository.updateTotalsWhileRunning(attempt.getId(), totalMarks, timeElapsedInSeconds) == 0) {
            log.debug("Rolling back live-sync marks, attempt no longer running: attemptId={}", attempt.getId());
            rollBackQuietly();
            return attempt;
        }
        neverWriteAsAWholeRow(attempt);
        attempt.setTotalMarks(totalMarks);
        attempt.setTotalTimeInSeconds(timeElapsedInSeconds);
        return attempt;

    }


    /**
     * @return true when this call transitioned the attempt into RELEASED, so the caller can
     *         fire ASSESSMENT_RESULT_RELEASED exactly once — after the row is saved, and not
     *         again for an attempt that was already released.
     */
    private boolean autoReleaseResultIfApplicable(StudentAttempt attempt) {
        try {
            Assessment assessment = attempt.getRegistration().getAssessment();
            String resultType = assessment.getResultType();
            if (resultType == null) return false;

            boolean alreadyReleased = ReleaseResultStatusEnum.RELEASED.name()
                    .equals(attempt.getReportReleaseStatus());
            // A teacher pressed "Hide result again": no automatic release shows it again.
            if (!alreadyReleased && attempt.getResultWithheldAt() != null) return false;

            if (ResultTypeEnum.AUTO_AFTER_SUBMISSION.name().equals(resultType)) {
                attempt.setReportReleaseStatus(ReleaseResultStatusEnum.RELEASED.name());
                attempt.setReportLastReleaseDate(new Date());
                return !alreadyReleased;
            } else if (ResultTypeEnum.AUTO_AFTER_ASSESSMENT_END.name().equals(resultType)) {
                Date now = new Date();
                // A mock or practice test never ends (its window closes in 9999),
                // so "after the assessment ends" would mean never. Release on
                // submission instead - the only reading that shows results at all.
                boolean openEnded = OPEN_ENDED_PLAY_MODES.contains(
                        assessment.getPlayMode() == null ? "" : assessment.getPlayMode().toUpperCase());
                if (openEnded || (assessment.getBoundEndTime() != null && now.after(assessment.getBoundEndTime()))) {
                    attempt.setReportReleaseStatus(ReleaseResultStatusEnum.RELEASED.name());
                    attempt.setReportLastReleaseDate(now);
                    return !alreadyReleased;
                }
            }
        } catch (Exception e) {
            log.error("Failed to auto-release result for attempt {}: {}", attempt.getId(), e.getMessage());
        }
        return false;
    }

    @Transactional
    public Double calculateTotalMarksForAttemptAndUpdateQuestionWiseMarks(Optional<StudentAttempt> studentAttemptOptional) {
        return calculateTotalMarks(studentAttemptOptional);
    }

    /**
     * This method calculates the total marks for a learner's assessment attempt based on the questions
     * they answered and their responses. It iterates over the sections and questions, applying the
     * appropriate marking strategy for each question type.
     *
     * <p>All DB access is batched up front (marking schemes, sections, existing
     * question_wise_marks rows) and the attempt JSON is parsed once, because the
     * previous per-question form (3+ selects and a full re-parse per question)
     * took 20-30s per attempt during live exams and saturated the async pool.
     * The question_wise_marks upserts are flushed in one saveAll at the end —
     * including on the failure path, preserving the pre-batching behaviour
     * where every question scored before a mid-loop failure kept its row.
     *
     * @param studentAttemptOptional - The student's attempt details, wrapped in an Optional.
     * @return The total marks for the learner's attempt.
     */
    public double calculateTotalMarks(Optional<StudentAttempt> studentAttemptOptional){
        MarksCalculationContext context = null;
        try{
            double totalMarks = 0.0;

            if (studentAttemptOptional.isEmpty()) {
                return 0.0;
            }

            StudentAttempt studentAttempt = studentAttemptOptional.get();
            Assessment assessment = studentAttempt.getRegistration().getAssessment();
            String attemptData = studentAttempt.getAttemptData();

            List<String> sectionList = attemptDataParserService.extractSectionJsonStrings(attemptData);

            context = buildMarksCalculationContext(assessment, studentAttempt, sectionList, attemptData);

            for (String section : context.sectionList) {
                totalMarks += calculateMarksForSection(section, assessment, studentAttempt, context);
            }

            flushQuestionWiseMarks(context);
            context.paperReading.done();
            context = null;

            return totalMarks;
        } catch (Exception e) {
            log.error("Failed To Calculate Marks: " +e.getMessage());
            // Persist whatever was scored before the failure — the pre-batching
            // code saved each question's row as it went, so a mid-loop failure
            // must not wipe the per-question breakdown for the whole attempt.
            flushQuestionWiseMarks(context);
            if (context != null) context.paperReading.done();
            return 0.0;
        }
    }

    private void flushQuestionWiseMarks(MarksCalculationContext context) {
        if (context == null || context.dirtyQuestionWiseMarks.isEmpty()) {
            return;
        }
        try {
            questionWiseMarksService.createQuestionWiseMarks(context.dirtyQuestionWiseMarks);
        } catch (Exception e) {
            log.error("Failed to persist question wise marks: {}", e.getMessage());
        }
    }

    /** Batched lookups for one calculateTotalMarks run, keyed by questionId + "|" + sectionId. */
    private static class MarksCalculationContext {
        /** The section entries to mark: the paper's own, as sent, or those that count (see {@link AttemptJsonScope}). */
        List<String> sectionList;
        /** What this calculation uses of the paper, and what it found in it. */
        AttemptJsonScope.Reading paperReading;
        final Map<String, QuestionAssessmentSectionMappingRepository.MarkingSchemeRow> markingSchemeByQuestionAndSection = new HashMap<>();
        final Map<String, Section> sectionById = new HashMap<>();
        final Map<String, QuestionWiseMarks> marksRowByQuestionAndSection = new HashMap<>();
        final Map<String, String> responseJsonByQuestionId = new HashMap<>();
        final List<QuestionWiseMarks> dirtyQuestionWiseMarks = new ArrayList<>();
        final Set<String> dirtyKeys = new HashSet<>();
        /** "qid|sid" where any marks row (an old duplicate too) holds a person's or the AI's mark. */
        final Set<String> protectedKeys = new HashSet<>();
        /** For a question its section's own list holds more than once: how many more times. */
        final Map<String, Integer> listedAgain = new HashMap<>();
    }

    private MarksCalculationContext buildMarksCalculationContext(Assessment assessment, StudentAttempt studentAttempt,
                                                                 List<String> sectionList, String attemptData) {
        MarksCalculationContext context = new MarksCalculationContext();
        context.sectionList = sectionList;
        context.paperReading = attemptJsonScope.reading(JSON_ROUTE.get(), studentAttempt.getId(),
                assessment == null ? null : assessment.getId(), sectionList.size());

        List<String> sectionIds = new ArrayList<>();
        for (String sectionJson : sectionList) {
            String sectionId = attemptDataParserService.extractSectionIdFromSectionJson(sectionJson);
            if (sectionId != null && !sectionIds.contains(sectionId)) {
                sectionIds.add(sectionId);
            }
        }
        if (sectionIds.isEmpty()) {
            context.paperReading.noSectionHasAnId();
            return context;
        }

        for (QuestionAssessmentSectionMappingRepository.MarkingSchemeRow row : questionAssessmentSectionMappingRepository
                .findMarkingSchemeRowsBySectionIds(sectionIds)) {
            String key = row.getQuestionId() + "|" + row.getSectionId();
            QuestionAssessmentSectionMappingRepository.MarkingSchemeRow current = context.markingSchemeByQuestionAndSection
                    .get(key);
            // The per-question query this replaces picked the newest row by created_at
            // when duplicates exist; keep that tie-break.
            if (current == null || (row.getCreatedAt() != null
                    && (current.getCreatedAt() == null || row.getCreatedAt().after(current.getCreatedAt())))) {
                context.markingSchemeByQuestionAndSection.put(key, row);
            }
            if (current != null) {
                context.listedAgain.merge(key, 1, Integer::sum);
            }
        }

        sectionRepository.findAllById(sectionIds).forEach(section -> context.sectionById.put(section.getId(), section));

        // Newest row first, as every other reader (MarkWriter, R6, the per-key lookup): an old
        // duplicate row must never be the one re-scored or counted.
        List<QuestionWiseMarks> existingRows = new ArrayList<>(questionWiseMarksService
                .getAllQuestionWiseMarksForAttemptId(studentAttempt.getId(), assessment.getId()));
        existingRows.sort(Comparator.comparing(QuestionWiseMarks::getCreatedAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        for (QuestionWiseMarks existing : existingRows) {
            String questionId = existing.getQuestion() != null ? existing.getQuestion().getId() : null;
            String sectionId = existing.getSectionId() != null ? existing.getSectionId()
                    : (existing.getSection() != null ? existing.getSection().getId() : null);
            if (questionId != null && sectionId != null) {
                context.marksRowByQuestionAndSection.putIfAbsent(questionId + "|" + sectionId, existing);
                if (isEvaluatorMarked(existing)) context.protectedKeys.add(questionId + "|" + sectionId);
            }
        }

        // One parse of the whole attempt JSON. Replaces getQuestionDetails' full
        // re-parse per question; like it, the first question node wins on duplicate
        // ids and any parse failure degrades to "{}" per question downstream.
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            JsonNode rootNode = objectMapper.readTree(attemptData);
            JsonNode sections = entriesToMark(rootNode.path(AttemptJsonConstants.sections), context, objectMapper);
            for (JsonNode section : sections) {
                for (JsonNode question : section.path(AttemptJsonConstants.questions)) {
                    String questionId = question.path(AttemptJsonConstants.questionId).asText();
                    if (!context.responseJsonByQuestionId.containsKey(questionId)) {
                        context.responseJsonByQuestionId.put(questionId, objectMapper.writeValueAsString(question));
                    }
                }
            }
        } catch (Exception e) {
            log.error("Failed to parse attempt data for marks calculation: {}", e.getMessage());
        }

        return context;
    }

    /**
     * The section entries the paper is marked from, decided by {@link AttemptJsonScope} on the rows
     * the context holds. The given node itself, and the section list untouched, unless something is
     * left out: then both hold what remains of the paper.
     */
    private JsonNode entriesToMark(JsonNode sections, MarksCalculationContext context, ObjectMapper objectMapper)
            throws JsonProcessingException {
        JsonNode toMark = context.paperReading.sectionsToUse(sections, context.sectionById, new AttemptJsonScope.Held(
                context.markingSchemeByQuestionAndSection.keySet(), context.listedAgain,
                key -> context.markingSchemeByQuestionAndSection.get(key).getQuestionType()));
        if (toMark != sections) {
            List<String> remaining = new ArrayList<>();
            for (JsonNode section : toMark) {
                remaining.add(objectMapper.writeValueAsString(section));
            }
            context.sectionList = remaining;
        }
        return toMark;
    }

    private double calculateMarksForSection(String sectionJson, Assessment assessment, StudentAttempt studentAttempt,
                                            MarksCalculationContext context) {
        double sectionMarks = 0.0;
        List<String> questionJsons = attemptDataParserService.extractQuestionJsonsFromSection(sectionJson);

        for (String question : questionJsons) {
            sectionMarks += calculateMarksForQuestion(sectionJson, question, assessment, studentAttempt, context);
        }

        return sectionMarks;
    }

    private double calculateMarksForQuestion(String sectionJson, String questionJson, Assessment assessment,
                                             StudentAttempt studentAttempt, MarksCalculationContext context) {
        String sectionId = attemptDataParserService.extractSectionIdFromSectionJson(sectionJson);
        String questionId = attemptDataParserService.extractQuestionIdFromQuestionJson(questionJson);

        String typeNamed = attemptDataParserService.extractResponseTypeFromQuestionJson(questionJson);

        QuestionAssessmentSectionMappingRepository.MarkingSchemeRow markingScheme = context.markingSchemeByQuestionAndSection
                .get(questionId + "|" + sectionId);

        if (markingScheme == null) {
            return 0.0;
        }

        String type = context.paperReading.typeToMarkWith(typeNamed, markingScheme::getQuestionType);
        String questionWiseResponseData = context.responseJsonByQuestionId.getOrDefault(questionId, "{}");

        QuestionWiseBasicDetailDto questionWiseBasicDetailDto = QuestionBasedStrategyFactory.calculateMarks(
                markingScheme.getMarkingJson(),
                markingScheme.getAutoEvaluationJson(),
                questionWiseResponseData,
                type
        );
        String answerStatus = questionWiseBasicDetailDto.getAnswerStatus();

        Section section = context.sectionById.get(sectionId);
        if (section == null) throw new VacademyException("Section Not Found");

        Long timeTakenInSecs = attemptDataParserService.extractTimeTakenInSecondsFromQuestionJson(questionJson);

        QuestionWiseMarks marksRow = context.marksRowByQuestionAndSection.get(questionId + "|" + sectionId);
        if (marksRow != null && (isEvaluatorMarked(marksRow)
                || legacyProtectedOnRevaluate(marksRow, scoringType(type, markingScheme.getMarkingJson()))
                || context.protectedKeys.contains(questionId + "|" + sectionId))) {
            // Read by the AI (and maybe a teacher) - a recalculation must not put
            // the word-overlap score back over that mark.
            RevaluateScope scope = REVALUATE.get();
            if (scope != null) scope.skippedKeys.add(sectionId + ":" + questionId);
            return marksRow.getMarks();
        }
        double marksObtained = context.paperReading.markToGive(questionWiseBasicDetailDto.getMarks(),
                markingScheme.getMarkingJson(), questionId + "|" + sectionId);
        boolean released = ReleaseResultStatusEnum.RELEASED.name().equals(studentAttempt.getReportReleaseStatus());
        if (marksRow != null) {
            if (!Objects.isNull(timeTakenInSecs)) {
                marksRow.setTimeTakenInSeconds(timeTakenInSecs);
            }
            if (!Objects.isNull(questionWiseResponseData)) {
                marksRow.setResponseJson(questionWiseResponseData);
            }
            String source = keywordSource(type, answerStatus, marksRow.getMarksSource(), released);
            if (Math.abs(marksRow.getMarks() - marksObtained) > 0.0001
                    || !Objects.equals(marksRow.getStatus(), answerStatus)
                    || !Objects.equals(marksRow.getMarksSource(), source)) {
                // Submission review: the answer's mark changed - an open edit form must notice.
                marksRow.setRevision(marksRow.getRevision() + 1);
            }
            marksRow.setMarks(marksObtained);
            marksRow.setSection(section);
            marksRow.setStatus(answerStatus);
            marksRow.setMarksSource(source);
            if (context.dirtyKeys.add(questionId + "|" + sectionId)) {
                context.dirtyQuestionWiseMarks.add(marksRow);
            }
        } else {
            // getReferenceById writes just the FK — the mapping row's existence
            // guarantees the question exists, so the proxy is never resolved.
            QuestionWiseMarks created = QuestionWiseMarks.builder()
                    .assessment(assessment)
                    .studentAttempt(studentAttempt)
                    .question(questionRepository.getReferenceById(questionId))
                    .timeTakenInSeconds(timeTakenInSecs)
                    .responseJson(questionWiseResponseData)
                    .section(section)
                    .status(answerStatus)
                    .marksSource(keywordSource(type, answerStatus, null, released))
                    .marks(marksObtained).build();
            context.marksRowByQuestionAndSection.put(questionId + "|" + sectionId, created);
            context.dirtyKeys.add(questionId + "|" + sectionId);
            context.dirtyQuestionWiseMarks.add(created);
        }

        return marksObtained;
    }

    /**
     * marks_source of a row the answer key just scored (owner decision 2026-11-19): a long
     * answer the keyword match scored is KEYWORD, "Needs marking" until a teacher or the AI
     * confirms it; unscored (PENDING) drops it. A re-mark of a released result never adds
     * KEYWORD, so old results do not turn "released with unmarked answers". Other types keep
     * their source.
     */
    static String keywordSource(String scoringType, String status, String current, boolean released) {
        if (!QuestionKinds.isLongAnswer(scoringType)) return current;
        boolean scored = QuestionResponseEnum.CORRECT.name().equals(status)
                || QuestionResponseEnum.INCORRECT.name().equals(status);
        if (!scored) return MarksSource.KEYWORD.equals(current) ? null : current;
        return released ? current : MarksSource.KEYWORD;
    }

    /**
     * A mark the answer key must not overwrite: the AI's, or one a person set (submission
     * review: a teacher's MANUAL mark or its legacy alias TEACHER from PR #3814, an OMR fix,
     * an offline entry). Also guards the submit and offline re-scoring of such rows.
     */
    static boolean isEvaluatorMarked(QuestionWiseMarks marksRow) {
        String source = marksRow.getMarksSource();
        return MarksSource.AI.equals(source) || MarksSource.isProtected(source);
    }

    public LearnerAssessmentAttemptDataDto validateAndCreateJsonObject(String jsonContent) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            return objectMapper.readValue(jsonContent, LearnerAssessmentAttemptDataDto.class);
        } catch (Exception e) {
            throw new VacademyException("Invalid json format: " + e.getMessage());
        }
    }

    public LearnerManualAttemptDataDto validateAndCreateManualAttemptJsonObject(String jsonContent) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            return objectMapper.readValue(jsonContent, LearnerManualAttemptDataDto.class);
        } catch (Exception e) {
            throw new VacademyException("Invalid json format: " + e.getMessage());
        }
    }

    public String getQuestionDetails(String questionId, String attemptDataJson) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            JsonNode rootNode = objectMapper.readTree(attemptDataJson);

            // Iterate over the sections array
            JsonNode sections = rootNode.path(AttemptJsonConstants.sections);
            for (JsonNode section : sections) {
                JsonNode questions = section.path(AttemptJsonConstants.questions);

                // Iterate over the questions in the current section
                for (JsonNode question : questions) {
                    // Compare question_id to find the correct question
                    if (question.path(AttemptJsonConstants.questionId).asText().equals(questionId)) {
                        return objectMapper.writeValueAsString(question); // Return question as JSON string
                    }
                }
            }
            return "{}"; // Return empty JSON if questionId not found
        } catch (Exception e) {
            return "{}"; // Return empty JSON in case of error
        }
    }

    public List<StudentAttempt> getStudentAttemptsByIds(List<String> attemptIds) {
        return StreamSupport
                .stream(studentAttemptRepository.findAllById(attemptIds).spliterator(), false)
                .toList();
    }

    public List<StudentAttempt> getAllParticipantsAttemptForAssessment(String assessmentId) {
        return studentAttemptRepository.findAllParticipantsFromAssessmentAndStatusNotIn(assessmentId, List.of("DELETED"));
    }

    public void revaluateForAllParticipants(String assessmentId) {
        revaluateForAllParticipants(assessmentId, null);
    }

    public void revaluateForAllParticipants(String assessmentId, String actorUserId) {
        List<StudentAttempt> allAttempts = studentAttemptRepository.findAllParticipantsFromAssessmentAndStatusNotIn(assessmentId, List.of("DELETED"));
        revaluateAssessmentForAttempts(allAttempts, "ENTIRE_ASSESSMENT", actorUserId);
    }

    public void revaluateAssessmentForAttempts(List<StudentAttempt> allAttempts) {
        revaluateAssessmentForAttempts(allAttempts, "ENTIRE_ASSESSMENT_PARTICIPANTS", null);
    }

    public void revaluateAssessmentForAttempts(List<StudentAttempt> allAttempts, String mode, String actorUserId) {
        allAttempts.forEach(loaded -> inAttemptLock(loaded, attempt -> {
            if (attempt.getStatus().equals("ENDED")) {
                Double before = attempt.getTotalMarks();
                RevaluateScope scope = new RevaluateScope(legacyProtection(attempt));
                REVALUATE.set(scope);
                StudentAttempt saved;
                try {
                    saved = onJsonRoute(AttemptJsonScope.REVALUATE,
                            () -> updateStudentAttemptWithResultAfterMarksCalculation(Optional.of(attempt)));
                } finally {
                    REVALUATE.remove();
                }
                afterRevaluate(saved != null ? saved : attempt, before, scope.skippedKeys, mode, actorUserId, null);
            } else if (attempt.getStatus().equals("LIVE")) {
                onJsonRoute(AttemptJsonScope.REVALUATE,
                        () -> updateStudentAttemptWithTotalAfterMarksCalculation(Optional.of(attempt)));
            }
        }));
    }

    /**
     * Runs one attempt's re-mark in its own transaction holding the attempt row lock (the
     * lock MarkWriter, the release and the AI callback take first), on a copy read AFTER the
     * lock. The list was loaded when the re-mark started, possibly minutes ago: saving that
     * copy would undo a release or a teacher's mark made since.
     */
    private void inAttemptLock(StudentAttempt loaded, java.util.function.Consumer<StudentAttempt> work) {
        if (transactionManager == null) {
            work.accept(loaded);
            return;
        }
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            studentAttemptRepository.lockById(loaded.getId());
            StudentAttempt fresh = studentAttemptRepository.findById(loaded.getId()).orElse(null);
            if (fresh == null) return;
            work.accept(fresh);
        });
    }

    public void revaluateForCustomParticipantsAndQuestions(Assessment assessment, RevaluateRequest request) {
        revaluateForCustomParticipantsAndQuestions(assessment, request, null);
    }

    public void revaluateForCustomParticipantsAndQuestions(Assessment assessment, RevaluateRequest request,
                                                           String actorUserId) {
        List<StudentAttempt> allAttempts = StreamSupport
                .stream(studentAttemptRepository.findAllById(request.getAttemptIds()).spliterator(), false)
                .toList();
        List<RevaluateRequest.RevaluateQuestionDto> questionDtos = request.getQuestions();
        // One attempt at a time, under its lock, on a fresh copy (see inAttemptLock).
        for (StudentAttempt loaded : allAttempts) {
            inAttemptLock(loaded, attempt -> {
                Double before = attempt.getTotalMarks();
                LegacyProtection protectLegacy = legacyProtection(attempt);
                AttemptJsonScope.Reading paperReading = attemptJsonScope.reading(AttemptJsonScope.REVALUATE,
                        attempt.getId(), assessment.getId(), 0);
                for (RevaluateRequest.RevaluateQuestionDto question : questionDtos) {
                    String sectionId = question.getSectionId();
                    List<String> questionIds = question.getQuestionIds();
                    RevaluateScope scope = new RevaluateScope(protectLegacy);
                    REVALUATE.set(scope);
                    try {
                        calculateMarksForSectionIdAndQuestionIds(Optional.of(attempt), sectionId, questionIds,
                                assessment, paperReading);
                    } finally {
                        REVALUATE.remove();
                    }
                    for (String key : scope.skippedKeys) {
                        int colon = key.indexOf(':');
                        recordSkipped(attempt, List.of(key), "PARTICIPANTS_AND_QUESTIONS", actorUserId,
                                key.substring(0, colon), key.substring(colon + 1));
                    }
                }
                paperReading.done();
                updateMarksAfterRevaluation(attempt, assessment.getId());
                afterRevaluate(attempt, before, List.of(), "PARTICIPANTS_AND_QUESTIONS", actorUserId, null);
            });
        }
    }

    /**
     * A legacy row (no marks_source) a person marked - only during a revaluate. On a test
     * that is not hand-marked, an answer-key question is never protected this way: the
     * answer key wrote that row (no scoring path sets a source), so "Re-mark with answer
     * key" must re-score it (pre-ship review R1).
     */
    private static boolean legacyProtectedOnRevaluate(QuestionWiseMarks row, String questionType) {
        RevaluateScope scope = REVALUATE.get();
        if (scope == null || row.getMarksSource() != null) return false;
        return switch (scope.protectLegacy) {
            case ALL -> true;
            case PERSON_MARKED -> !QuestionKinds.isObjective(questionType);
            case NONE -> false;
        };
    }

    /** The question type the key scores with: the response's, else the marking scheme's. */
    static String scoringType(String responseType, String markingJson) {
        if (responseType != null && !responseType.isBlank()) return responseType;
        if (markingJson == null || markingJson.isBlank()) return null;
        try {
            JsonNode node = new ObjectMapper().readTree(markingJson).path("type");
            return node.isMissingNode() || node.isNull() ? null : node.asText();
        } catch (Exception e) {
            return null;
        }
    }

    private LegacyProtection legacyProtection(StudentAttempt attempt) {
        try {
            Assessment assessment = attempt.getRegistration().getAssessment();
            if (assessment != null && EvaluationTypes.MANUAL.name().equals(assessment.getEvaluationType())) {
                // ALL only when a person marks an uploaded sheet: there a legacy row is the
                // teacher's mark (a scanned sheet has no option ids for the key to score). A
                // hand-marked test answered on screen (the learner app submits it through the
                // normal endpoint when no PDF is attached) has key-scored objective rows, which
                // the re-mark must re-score (second review of F1).
                return marksAnUploadedSheet(attempt) ? LegacyProtection.ALL : LegacyProtection.PERSON_MARKED;
            }
            boolean logged = evaluationLogsRepository != null && evaluationLogsRepository.existsBySourceIdAndType(
                    attempt.getId(),
                    vacademy.io.assessment_service.features.assessment.enums.EvaluationLogsTypeEnum.MANUAL_EVALUATION.name());
            return logged ? LegacyProtection.PERSON_MARKED : LegacyProtection.NONE;
        } catch (Exception e) {
            log.warn("Could not tell whether attempt {} was marked by hand: {}", attempt.getId(), e.getMessage());
            return LegacyProtection.PERSON_MARKED;
        }
    }

    /**
     * Whether the attempt's marks were given on an uploaded answer sheet: a copy-check copy,
     * the learner's (or an admin's) uploaded sheet in attempt_data "fileId", or an older
     * attempt whose sheet only reached evaluated_file_id (the upload used to write it there
     * and drop the "fileId" key).
     */
    static boolean marksAnUploadedSheet(StudentAttempt attempt) {
        if ("COPY_CHECK".equals(attempt.getStatus())) return true;
        if (attempt.getEvaluatedFileId() != null && !attempt.getEvaluatedFileId().isBlank()) return true;
        String data = attempt.getAttemptData();
        if (data == null || data.isBlank()) return false;
        try {
            JsonNode id = new ObjectMapper().readTree(data).path("fileId");
            return id.isTextual() && !id.asText().isBlank();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Submission review after a re-mark (contract 7.5, D9, D11): one SKIPPED_PROTECTED event
     * per attempt that kept a person's marks, and "Released, changed" when the re-mark moved
     * a released total.
     */
    private void afterRevaluate(StudentAttempt attempt, Double totalBefore, List<String> skippedKeys, String mode,
                                String actorUserId, String unused) {
        try {
            if (!skippedKeys.isEmpty()) {
                recordSkipped(attempt, skippedKeys, mode, actorUserId, null, null);
            }
            Double after = attempt.getTotalMarks();
            boolean changed = (totalBefore == null) != (after == null)
                    || (totalBefore != null && Math.abs(totalBefore - after) > 0.005);
            if (changed && ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus())) {
                studentAttemptRepository.bumpRevisionAfterRevaluate(attempt.getId(), new Date());
            }
        } catch (Exception e) {
            log.warn("Could not record the re-mark of attempt {}: {}", attempt.getId(), e.getMessage());
        }
    }

    private void recordSkipped(StudentAttempt attempt, List<String> keys, String mode, String actorUserId,
                               String sectionId, String questionId) {
        if (markHistory == null) return;
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("keys", keys);
        payload.put("mode", mode);
        boolean released = ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus());
        markHistory.save(markHistory.base(attempt,
                        vacademy.io.assessment_service.features.submission_review.model.MarkEventType.SKIPPED_PROTECTED,
                        vacademy.io.assessment_service.features.submission_review.model.ActorType.SYSTEM, actorUserId,
                        released)
                .sectionId(sectionId).questionId(questionId)
                .payloadJson(vacademy.io.assessment_service.features.submission_review.service.MarkHistory.json(payload))
                .reason("Kept the mark a person gave")
                .build());
    }

    @Async
    public CompletableFuture<Void> revaluateForAllParticipantsWrapper(Assessment assessment, String instituteId) {
        return revaluateForAllParticipantsWrapper(assessment, instituteId, null);
    }

    @Async
    public CompletableFuture<Void> revaluateForAllParticipantsWrapper(Assessment assessment, String instituteId,
                                                                      String actorUserId) {
        return CompletableFuture.runAsync(() -> revaluateForAllParticipants(assessment.getId(), actorUserId))
                .thenRun(() -> sendEmail(instituteId, assessment));
    }

    @Async
    public CompletableFuture<Void> revaluateForParticipantIdsWrapper(Assessment assessment, List<String> allAttemptIds, String instituteId) {
        return revaluateForParticipantIdsWrapper(assessment, allAttemptIds, instituteId, null);
    }

    @Async
    public CompletableFuture<Void> revaluateForParticipantIdsWrapper(Assessment assessment, List<String> allAttemptIds,
                                                                     String instituteId, String actorUserId) {
        List<StudentAttempt> allAttempts = StreamSupport
                .stream(studentAttemptRepository.findAllById(allAttemptIds).spliterator(), false)
                .toList();

        return CompletableFuture.runAsync(() -> revaluateAssessmentForAttempts(allAttempts,
                        "ENTIRE_ASSESSMENT_PARTICIPANTS", actorUserId))
                .thenRun(() -> sendEmail(instituteId, assessment));
    }

    @Async
    public CompletableFuture<Void> revaluateCustomParticipantAndQuestionsWrapper(Assessment assessment, RevaluateRequest request, String instituteId) {
        return revaluateCustomParticipantAndQuestionsWrapper(assessment, request, instituteId, null);
    }

    @Async
    public CompletableFuture<Void> revaluateCustomParticipantAndQuestionsWrapper(Assessment assessment,
                                                                                RevaluateRequest request,
                                                                                String instituteId,
                                                                                String actorUserId) {
        return CompletableFuture.runAsync(() -> revaluateForCustomParticipantsAndQuestions(assessment, request,
                        actorUserId))
                .thenRun(() -> sendEmail(instituteId, assessment));
    }


    public void updateMarksAfterRevaluation(StudentAttempt studentAttempt, String assessmentId) {
        List<QuestionWiseMarks> allQuestionWiseMarks = questionWiseMarksService.getAllQuestionWiseMarksForAttemptId(studentAttempt.getId(), assessmentId);
        // Submission review R6 (newest row per question of the paper, choice groups): the total
        // every other screen shows. Summing every row counted old duplicates and rows of
        // questions no longer on the paper. The query above flushed this re-mark's rows.
        Double r6 = r6Total(studentAttempt);
        holdForKeywordAfterRemark(studentAttempt);
        if (r6 != null) {
            studentAttempt.setTotalMarks(r6);
            if (studentAttempt.getStatus().equals("ENDED")) {
                studentAttempt.setResultMarks(r6);
            }
            studentAttemptRepository.save(studentAttempt);
            return;
        }
        double totalMarks = 0.0;

        for (QuestionWiseMarks questionWiseMarks : allQuestionWiseMarks) {
            totalMarks += questionWiseMarks.getMarks();
        }
        // Internal choice ("any 4 of 5"): the extra answers keep their marks but leave
        // the total. Nothing changes for a paper without groups.
        if (choiceGroups != null) {
            java.util.Map<String, Double> byQuestion = new java.util.HashMap<>();
            for (QuestionWiseMarks m : allQuestionWiseMarks) {
                if (m.getQuestion() != null) byQuestion.put(m.getQuestion().getId(), m.getMarks());
            }
            for (String left : choiceGroups.notCountedByMarks(assessmentId, byQuestion)) {
                Double marks = byQuestion.get(left);
                if (marks != null) totalMarks -= marks;
            }
        }

        studentAttempt.setTotalMarks(totalMarks);
        if (studentAttempt.getStatus().equals("ENDED")) {
            studentAttempt.setResultMarks(totalMarks);
        }

        studentAttemptRepository.save(studentAttempt);
    }

    /**
     * The per-question re-mark can turn an answer into a keyword suggestion (marks_source
     * KEYWORD) on an attempt already stored COMPLETED but not yet released (e.g. a test
     * released after its end). Hold it as the submit does: result PENDING, so the after-end
     * cron (result_status = 'COMPLETED') does not publish the suggestion; the teacher's
     * confirmation of the last answer completes it again (MarkWriter).
     */
    private void holdForKeywordAfterRemark(StudentAttempt attempt) {
        if (!AssessmentAttemptEnum.ENDED.name().equals(attempt.getStatus())) return;
        if (!AssessmentAttemptResultEnum.COMPLETED.name().equals(attempt.getResultStatus())) return;
        if (ReleaseResultStatusEnum.RELEASED.name().equals(attempt.getReportReleaseStatus())) return;
        if (isManualEvaluationAssessment(attempt) || !awaitsKeywordConfirmation(attempt)) return;
        attempt.setResultStatus(AssessmentAttemptResultEnum.PENDING.name());
        if (attempt.getReportReleaseStatus() == null) {
            attempt.setReportReleaseStatus(ReleaseResultStatusEnum.PENDING.name());
        }
    }

    private Double r6Total(StudentAttempt attempt) {
        if (submissionReleaseService == null || submissionReviewStore == null) return null;
        try {
            var state = submissionReviewStore.attempt(attempt.getId());
            return state == null ? null : submissionReleaseService.snapshot(attempt, state).total();
        } catch (Exception e) {
            log.warn("Could not compute the review total of attempt {}: {}", attempt.getId(), e.getMessage());
            return null;
        }
    }

    public void calculateMarksForSectionIdAndQuestionIds(Optional<StudentAttempt> studentAttemptOptional, String sectionId, List<String> questionIds, Assessment assessment,
                                                         AttemptJsonScope.Reading paperReading) {
        questionIds.forEach(questionId -> {
            calculateMarksForSectionIdAndQuestionId(studentAttemptOptional, sectionId, questionId, assessment, paperReading);
        });
    }


    /** @param paperReading what a re-mark uses of the answers, and what it found in them (see {@link AttemptJsonScope}) */
    public double calculateMarksForSectionIdAndQuestionId(Optional<StudentAttempt> studentAttemptOptional, String sectionId, String questionId, Assessment assessment,
                                                          AttemptJsonScope.Reading paperReading) {
        if (studentAttemptOptional.isEmpty()) throw new VacademyException("Student Attempt Not Found");

        StudentAttempt studentAttempt = studentAttemptOptional.get();
        String jsonAttemptData = studentAttempt.getAttemptData();
        if (Objects.isNull(jsonAttemptData)) return 0.0;

        Optional<QuestionAssessmentSectionMapping> questionAssessmentSectionMapping =
                questionAssessmentSectionMappingRepository.findByQuestionIdAndSectionId(questionId, sectionId);

        if (questionAssessmentSectionMapping.isEmpty()) {
            return 0.0;
        }

        QuestionAssessmentSectionMapping markingScheme = questionAssessmentSectionMapping.get();
        Question questionAsked = markingScheme.getQuestion();

        // Submission review guard (contract 7.5): a mark a person set (or the AI's) is kept.
        Optional<QuestionWiseMarks> existing = questionWiseMarksService
                .getQuestionWiseMarkForAssessmentIdAndSectionIdAndQuestionIdAndAttemptId(assessment.getId(),
                        studentAttempt.getId(), sectionId, questionId);
        if (existing.isPresent() && (isEvaluatorMarked(existing.get())
                || legacyProtectedOnRevaluate(existing.get(), questionAsked.getQuestionType()))) {
            RevaluateScope scope = REVALUATE.get();
            if (scope != null) scope.skippedKeys.add(sectionId + ":" + questionId);
            return existing.get().getMarks();
        }
        String questionWiseResponseData = paperReading.answerToMark(getQuestionDetails(questionId, jsonAttemptData));

        QuestionWiseBasicDetailDto questionWiseBasicDetailDto = QuestionBasedStrategyFactory.calculateMarks(
                markingScheme.getMarkingJson(),
                questionAsked.getAutoEvaluationJson(),
                questionWiseResponseData,
                questionAsked.getQuestionType()
        );

        String answerStatus = questionWiseBasicDetailDto.getAnswerStatus();

        Section section = questionAssessmentSectionMapping.get().getSection();

        // Any older duplicate row of this question a person or the AI marked keeps the
        // question too (the guard above sees one row only). A list lookup, so old duplicate
        // rows add no new failure path (PR #3814).
        for (QuestionWiseMarks row : questionWiseMarksService.getAllQuestionWiseMarksForQuestionIdsAndAttemptId(
                studentAttempt.getId(), List.of(questionId), section.getId())) {
            if (isEvaluatorMarked(row)) {
                RevaluateScope scope = REVALUATE.get();
                if (scope != null) scope.skippedKeys.add(sectionId + ":" + questionId);
                return row.getMarks();
            }
        }

        double marksObtained = paperReading.markToGive(questionWiseBasicDetailDto.getMarks(),
                markingScheme.getMarkingJson(), questionId + "|" + sectionId);
        boolean released = ReleaseResultStatusEnum.RELEASED.name().equals(studentAttempt.getReportReleaseStatus());
        String source = keywordSource(questionAsked.getQuestionType(), answerStatus,
                existing.map(QuestionWiseMarks::getMarksSource).orElse(null), released);
        questionWiseMarksService.updateQuestionWiseMarksForEveryQuestion(
                assessment, studentAttempt, questionAsked, questionWiseResponseData, null, answerStatus, section,
                marksObtained, source
        );

        return marksObtained;
    }


    private void sendEmail(String instituteId, Assessment assessment) {
        assessmentNotificationService.sendNotificationsToAdminsAfterReevaluating(assessment, instituteId);
    }

    public Optional<StudentAttempt> getStudentAttemptById(String id) {
        return studentAttemptRepository.findById(id);
    }

    public Page<ManualAttemptResponseDto> getAllManualAssignedAttempt(String userId, String assessmentId, String instituteId, String name, List<String> evaluationStatus, Pageable pageable) {
        if (Objects.isNull(evaluationStatus)) evaluationStatus = new ArrayList<>();
        return studentAttemptRepository.findAllAssignedAttemptForUserIdWithFilter(userId, instituteId, assessmentId, name, evaluationStatus, pageable);
    }

    public List<StudentAttempt> getAllLiveAttempt() {
        // A copy checked in a bulk AI check without a student (COPY_CHECK) is not an
        // attempt anyone is sitting: the hourly sweep must never end it on time.
        return studentAttemptRepository.findByStatusNotIn(
                List.of(AssessmentAttemptEnum.ENDED.name(), CopyIntakeService.COPY_CHECK_ATTEMPT_STATUS));
    }

    /**
     * Assessment types with no clock. A practice test is "no time limits" and a
     * survey cannot even be given a duration; the learner app shows them no
     * timer. Their attempts must never be ended for running out of time.
     */
    public static final List<String> UNTIMED_PLAY_MODES = List.of("PRACTICE", "SURVEY");

    /** Always-available types: their live window is "now until 9999", so they never end. */
    public static final List<String> OPEN_ENDED_PLAY_MODES = List.of("MOCK", "PRACTICE");

    public Set<String> getOpenUntimedAttemptIds() {
        return new HashSet<>(studentAttemptRepository.findOpenAttemptIdsByPlayModes(
                List.of(AssessmentAttemptEnum.ENDED.name()), UNTIMED_PLAY_MODES));
    }

    public List<StudentAttempt> getAllAttemptsFromIds(List<String> attemptIds) {
        return StreamSupport.stream(studentAttemptRepository.findAllById(attemptIds).spliterator(), false)
                .toList();
    }
}
