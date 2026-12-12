package vacademy.io.admin_core_service.features.onboarding.interview;

import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.booking.entity.BookingPage;
import vacademy.io.admin_core_service.features.booking.repository.BookingPageRepository;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandler;
import vacademy.io.admin_core_service.features.onboarding.steptype.StepData;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Map;

/** The family picks the time; staff record how it went, which finishes the step. */
@Component
@RequiredArgsConstructor
public class InterviewStepTypeHandler implements OnboardingStepTypeHandler {

    private final InterviewBookings bookings;
    private final BookingPageRepository pageRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public boolean supports(String stepType) {
        return OnboardingStepTypeEnum.INTERVIEW.name().equalsIgnoreCase(stepType);
    }

    @Override
    public String defaultOwner(OnboardingStep step) {
        String pageId = InterviewStepConfig.of(step).bookingPageId();
        return StringUtils.hasText(pageId) ? pageRepository.findById(pageId).map(BookingPage::getHostUserId).orElse(null) : null;
    }

    @Override
    public boolean awaitsLearner(OnboardingStepInstance stepInstance, OnboardingStep step) {
        ObjectNode data = StepData.read(stepInstance);
        if (InterviewData.at(data) != null || bookings.current(StepData.text(data, InterviewData.BOOKING)).isPresent()) {
            return false;
        }
        return instanceRepository.findById(stepInstance.getOnboardingInstanceId()).map(OnboardingInstance::getInstituteId)
                .flatMap(instituteId -> bookings.page(InterviewStepConfig.of(step), instituteId)).isPresent();
    }

    @Override
    public OnboardingStepInstanceStatus onSubmit(OnboardingStepInstance stepInstance, OnboardingStep step,
                                                 Map<String, Object> payload, String actorRoleKey,
                                                 String actorUserId, boolean requireComplete) {
        if (OnboardingRoleKey.isFamily(actorRoleKey)) {
            throw new ForbiddenException("This step finishes after your interview.");
        }
        ObjectNode data = StepData.read(stepInstance);
        if (payload != null && payload.containsKey(InterviewData.SCORE)) {
            Double score = score(payload.get(InterviewData.SCORE), InterviewStepConfig.of(step).maxScore());
            if (score == null) data.remove(InterviewData.SCORE);
            else data.put(InterviewData.SCORE, score);
        }
        if (payload != null && payload.containsKey(InterviewData.NOTE)) {
            data.put(InterviewData.NOTE, StepData.note(payload.get(InterviewData.NOTE)));
        }
        StepData.write(stepInstance, data);
        if (!requireComplete) return OnboardingStepInstanceStatus.IN_PROGRESS;
        callOff(data);
        return OnboardingStepInstanceStatus.COMPLETED;
    }

    @Override
    public void onSkip(OnboardingStepInstance stepInstance, OnboardingStep step, String reason, String actorUserId) {
        callOff(StepData.read(stepInstance));
    }

    /** A meeting already held is left alone; only one still ahead is cancelled. */
    private void callOff(ObjectNode data) {
        String bookingId = StepData.text(data, InterviewData.BOOKING);
        if (bookingId != null) eventPublisher.publishEvent(new InterviewCalledOff(bookingId));
    }

    private static Double score(Object raw, Double max) {
        if (raw == null || String.valueOf(raw).isBlank()) return null;
        double score;
        try {
            score = Double.parseDouble(String.valueOf(raw));
        } catch (NumberFormatException e) {
            throw new InvalidRequestException("The score must be a number.");
        }
        if (!(score >= 0 && score <= (max == null ? 1000 : max))) {
            throw new InvalidRequestException("The score is outside the range set for this interview.");
        }
        return score;
    }
}
