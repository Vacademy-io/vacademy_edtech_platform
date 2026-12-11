package vacademy.io.admin_core_service.features.onboarding.exam;

import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.admin_core_service.features.onboarding.steptype.StepData;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Puts the person on the assessment, brings their result back and finishes the step when it is
 * good enough. Calls to assessment_service are made outside transactions; only saving what came
 * back takes the step's lock.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnboardingExamService {

    /** Results are looked for this long after the person reached the step. */
    private static final Duration WATCHED_FOR = Duration.ofDays(180);

    private final ExamAssessmentClient client;
    private final AuthService authService;
    private final OnboardingStepInstanceRepository stepInstanceRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final OnboardingStepRepository stepRepository;
    private final OnboardingStepInstanceService stepInstanceService;
    private final PlatformTransactionManager transactionManager;

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(ExamStepEntered event) {
        refresh(event.stepInstanceId());
    }

    /** One scores call per assessment, however many people are on it. */
    @Scheduled(cron = "${onboarding.exam-refresh.cron:50 */10 * * * *}")
    @SchedulerLock(name = "OnboardingExamRefresh", lockAtMostFor = "PT9M", lockAtLeastFor = "PT30S")
    public void refreshOpen() {
        Map<String, Map<String, String>> peopleByAssessment = new HashMap<>();
        for (OnboardingStepInstance si : stepInstanceRepository.findOpenOfType(OnboardingStepTypeEnum.EXAM.name(),
                Date.from(Instant.now().minus(WATCHED_FOR)))) {
            try {
                Exam exam = load(si);
                if (!exam.config.online() || !registerIfNeeded(exam)) continue;
                peopleByAssessment.computeIfAbsent(exam.config.assessmentId(), k -> new HashMap<>())
                        .put(si.getId(), exam.userId());
            } catch (Exception e) {
                log.warn("onboarding.exam_refresh_failed stepInstanceId={}: {}", si.getId(), e.getMessage());
            }
        }
        peopleByAssessment.forEach((assessmentId, people) -> {
            try {
                Map<String, ExamAssessmentClient.Score> scores = client.scores(assessmentId, List.copyOf(people.values()));
                people.forEach((id, userId) -> {
                    if (scores.containsKey(userId)) saveScore(id, assessmentId, scores.get(userId));
                });
            } catch (Exception e) {
                log.warn("onboarding.exam_scores_failed assessmentId={}: {}", assessmentId, e.getMessage());
            }
        });
    }

    /** Registers the person if that is still to do and fetches their result. Never throws. */
    public void refresh(String stepInstanceId) {
        try {
            OnboardingStepInstance si = stepInstanceRepository.findById(stepInstanceId).orElse(null);
            if (si == null || !isOpen(si)) return;
            Exam exam = load(si);
            if (!exam.config.online() || !registerIfNeeded(exam)) return;
            ExamAssessmentClient.Score score = client.scores(exam.config.assessmentId(), List.of(exam.userId())).get(exam.userId());
            if (score != null) saveScore(stepInstanceId, exam.config.assessmentId(), score);
        } catch (Exception e) {
            log.warn("onboarding.exam_refresh_failed stepInstanceId={}: {}", stepInstanceId, e.getMessage());
        }
    }

    private boolean registerIfNeeded(Exam exam) {
        if (ExamResult.registered(exam.config, StepData.read(exam.si))) return true;
        String assessmentId = exam.config.assessmentId();
        try {
            UserDTO person = authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(List.of(exam.userId()))).stream()
                    .findFirst().orElseThrow(() -> new ResourceNotFoundException("Person not found"));
            ExamAssessmentClient.Registered done =
                    client.register(exam.instance.getInstituteId(), assessmentId, person, exam.si.getId());
            change(exam.si.getId(), (si, data) ->
                    ExamResult.register(data, assessmentId, done.name(), done.opensAt(), done.closesAt()));
            return true;
        } catch (Exception e) {
            log.warn("onboarding.exam_registration_failed stepInstanceId={} assessmentId={}: {}",
                    exam.si.getId(), assessmentId, e.getMessage());
            change(exam.si.getId(), (si, data) -> data.put(ExamResult.PROBLEM, true));
            return false;
        }
    }

    private void saveScore(String stepInstanceId, String assessmentId, ExamAssessmentClient.Score score) {
        change(stepInstanceId, (si, data) -> {
            if (!assessmentId.equals(StepData.text(data, ExamResult.ASSESSMENT))) return;
            ExamResult.score(data, score.marks(), score.max(), score.percent(), score.finals(), score.held());
        });
    }

    /** Marks of an exam taken in person. A pass finishes the step. */
    public void recordMarks(String stepInstanceId, ExamMarksRequest request, String actorUserId) {
        Exam exam = load(open(stepInstanceId));
        if (exam.config.online()) {
            throw new InvalidRequestException("Marks of an online exam come from the assessment.");
        }
        Double max = request.maxMarks() != null ? request.maxMarks() : exam.config.maxMarks();
        if (max == null || !(max > 0)) throw new InvalidRequestException("Enter the total marks.");
        if (request.marks() == null || !(request.marks() >= 0) || request.marks() > max) {
            throw new InvalidRequestException("Marks must be between 0 and the total.");
        }
        change(stepInstanceId, actorUserId, (si, data) ->
                ExamResult.score(data, request.marks(), max, ExamResult.percent(request.marks(), max), 1, 0));
    }

    public void giveAnotherAttempt(String stepInstanceId) {
        Exam exam = load(open(stepInstanceId));
        if (exam.config.online()) {
            if (!ExamResult.BELOW_PASS.equals(ExamResult.state(exam.config, StepData.read(exam.si)))) {
                throw new InvalidRequestException("Another attempt can be given once there is a result below the pass mark.");
            }
            try {
                client.grantAttempt(exam.instance.getInstituteId(), exam.config.assessmentId(), exam.userId());
            } catch (Exception e) {
                log.warn("onboarding.exam_attempt_failed stepInstanceId={}: {}", stepInstanceId, e.getMessage());
                throw new VacademyException("Another attempt could not be given just now. Please try again.");
            }
        }
        change(stepInstanceId, (si, data) -> {
            if (exam.config.online()) {
                data.put(ExamResult.RETRY_AFTER, data.path(ExamResult.FINAL).asInt() + data.path(ExamResult.HELD).asInt());
            } else {
                data.remove(List.of(ExamResult.MARKS, ExamResult.PERCENT));
            }
        });
    }

    public OnboardingExamDTO view(String stepInstanceId, boolean staff, boolean canEdit) {
        OnboardingStepInstance si = stepInstanceRepository.findById(stepInstanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        Exam exam = load(si);
        ObjectNode data = StepData.read(si);
        OnboardingExamDTO dto = OnboardingExamDTO.builder()
                .stepInstanceId(si.getId())
                .title(exam.step.getStepName())
                .mode(exam.config.online() ? ExamStepConfig.ONLINE : ExamStepConfig.IN_PERSON)
                .state(staff ? ExamResult.state(exam.config, data) : ExamResult.stateForFamily(exam.config, data))
                .instructions(exam.config.instructions())
                .assessmentId(exam.config.online() ? exam.config.assessmentId() : null)
                .assessmentName(StepData.text(data, ExamResult.NAME) != null
                        ? StepData.text(data, ExamResult.NAME) : exam.config.assessmentName())
                .opensAt(ExamResult.date(data, ExamResult.OPENS))
                .closesAt(ExamResult.date(data, ExamResult.CLOSES))
                .canEdit(canEdit)
                .build();
        if (staff) {
            Double max = StepData.number(data, ExamResult.MAX);
            dto.setMarks(StepData.number(data, ExamResult.MARKS));
            dto.setMaxMarks(max != null ? max : exam.config.maxMarks());
            dto.setPercent(StepData.number(data, ExamResult.PERCENT));
            dto.setPassPercent(exam.config.passPercent());
            dto.setLetThroughReason(StepData.text(data, ExamResult.REASON));
            dto.setRegistrationFailed(data.path(ExamResult.PROBLEM).asBoolean(false) ? true : null);
        }
        return dto;
    }

    private void change(String stepInstanceId, BiConsumer<OnboardingStepInstance, ObjectNode> change) {
        change(stepInstanceId, OnboardingStepInstanceService.AUTO_COMPLETE_ACTOR, change);
    }

    /** Applies a change under the step's lock and finishes the step if it now has a passing result. */
    private void change(String stepInstanceId, String actorUserId, BiConsumer<OnboardingStepInstance, ObjectNode> change) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            OnboardingStepInstance si = stepInstanceRepository.findByIdForUpdate(stepInstanceId).orElse(null);
            if (si == null || !isOpen(si)) return;
            ObjectNode data = StepData.read(si);
            change.accept(si, data);
            StepData.write(si, data);
            stepInstanceRepository.save(si);
            ExamStepConfig config = ExamStepConfig.of(stepRepository.findById(si.getStepId()).orElseThrow());
            if (ExamResult.passed(config, data) && (!config.online() || ExamResult.registered(config, data))) {
                stepInstanceService.completeStep(stepInstanceId, Map.of(), OnboardingRoleKey.ADMIN.name(), actorUserId);
            }
        });
    }

    private record Exam(OnboardingStepInstance si, OnboardingInstance instance, OnboardingStep step, ExamStepConfig config) {
        String userId() {
            return instance.getEffectiveSubjectUserId();
        }
    }

    private Exam load(OnboardingStepInstance si) {
        OnboardingStep step = stepRepository.findById(si.getStepId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        if (!OnboardingStepTypeEnum.EXAM.name().equalsIgnoreCase(step.getStepType())) {
            throw new InvalidRequestException("This is not an exam step.");
        }
        OnboardingInstance instance = instanceRepository.findById(si.getOnboardingInstanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding not found"));
        return new Exam(si, instance, step, ExamStepConfig.of(step));
    }

    private OnboardingStepInstance open(String stepInstanceId) {
        OnboardingStepInstance si = stepInstanceRepository.findById(stepInstanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        if (!isOpen(si)) throw new InvalidRequestException("This step is already finished.");
        return si;
    }

    private static boolean isOpen(OnboardingStepInstance si) {
        return OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(si.getStatus());
    }
}
