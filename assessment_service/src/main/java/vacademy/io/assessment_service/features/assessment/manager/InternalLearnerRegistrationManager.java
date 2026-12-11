package vacademy.io.assessment_service.features.assessment.manager;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.features.assessment.dto.internal.RegisterLearnerRequest;
import vacademy.io.assessment_service.features.assessment.dto.internal.RegisterLearnerResponse;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.enums.UserRegistrationSources;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.Date;

/**
 * Puts one person on an assessment for another service (an onboarding exam step). The person may
 * be a lead with no batch and no email, so it is a direct registration. Safe to repeat: there is
 * one registration per person and assessment.
 */
@Component
@RequiredArgsConstructor
public class InternalLearnerRegistrationManager {

    private static final String ACTIVE = "ACTIVE";
    private static final String DELETED = "DELETED";

    private final AssessmentRepository assessmentRepository;
    private final AssessmentUserRegistrationRepository registrationRepository;

    @Transactional
    public RegisterLearnerResponse register(RegisterLearnerRequest request) {
        Assessment assessment = assessment(request);
        AssessmentUserRegistration registration = registrationRepository
                .findTopByUserIdAndAssessmentId(request.getUserId(), assessment.getId()).orElse(null);
        if (registration == null) {
            registrationRepository.save(create(request, assessment));
        } else if (!ACTIVE.equals(registration.getStatus())) {
            registration.setStatus(ACTIVE);
            registrationRepository.save(registration);
        }
        return new RegisterLearnerResponse(assessment.getName(), assessment.getBoundStartTime(), assessment.getBoundEndTime());
    }

    /** The same one more attempt as "Provide Reattempt" on the assessment's own page. */
    @Transactional
    public void grantAttempt(RegisterLearnerRequest request) {
        Assessment assessment = assessment(request);
        AssessmentUserRegistration registration = registrationRepository
                .findTopByUserIdAndAssessmentId(request.getUserId(), assessment.getId())
                .orElseThrow(() -> new ResourceNotFoundException("This person is not on the assessment"));
        int current = registration.getReattemptCount() == null ? 0 : registration.getReattemptCount();
        registration.setReattemptCount(current + 1);
        registrationRepository.save(registration);
    }

    private Assessment assessment(RegisterLearnerRequest request) {
        if (!StringUtils.hasText(request.getAssessmentId()) || !StringUtils.hasText(request.getInstituteId())
                || !StringUtils.hasText(request.getUserId())) {
            throw new ResourceNotFoundException("Assessment not found");
        }
        return assessmentRepository.findByAssessmentIdAndInstituteId(request.getAssessmentId(), request.getInstituteId())
                .filter(a -> !DELETED.equals(a.getStatus()))
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found"));
    }

    private static AssessmentUserRegistration create(RegisterLearnerRequest request, Assessment assessment) {
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setAssessment(assessment);
        registration.setInstituteId(request.getInstituteId());
        registration.setUserId(request.getUserId());
        registration.setUsername(StringUtils.hasText(request.getUsername()) ? request.getUsername() : request.getUserId());
        registration.setParticipantName(StringUtils.hasText(request.getFullName()) ? request.getFullName() : registration.getUsername());
        registration.setUserEmail(request.getEmail() == null ? "" : request.getEmail());
        registration.setPhoneNumber(request.getPhone());
        registration.setReattemptCount(assessment.getReattemptCount() == null ? 0 : assessment.getReattemptCount());
        registration.setStatus(ACTIVE);
        registration.setSource(UserRegistrationSources.ADMIN_PRE_REGISTRATION.name());
        registration.setSourceId(StringUtils.hasText(request.getSourceId()) ? request.getSourceId() : "onboarding");
        registration.setRegistrationTime(new Date());
        return registration;
    }
}
