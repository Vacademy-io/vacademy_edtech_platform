package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentInstituteMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The learner leaderboard of a test is for the people of that test: a learner registered for it
 * (every attempt has a registration), staff of the institute that owns it, and platform super
 * admins. The institute the request names must be the test's own.
 *
 * <p>Staff are staff of the institute they work in (the {@code clientId} header), by the rule of
 * {@link AssessmentInstituteGuard}; the root flag is not consulted.
 *
 * <p>{@code assessment.leaderboard-participant.mode} (env ASSESSMENT_LEADERBOARD_PARTICIPANT_MODE):
 * {@code log} (default, and any unknown value) = write {@code LEADERBOARD_NOT_PARTICIPANT} and
 * answer; {@code enforce} = 403. In log mode no error of the check reaches the caller. The line
 * carries ids only.
 */
@Slf4j
@Component
public class LeaderboardAccess {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final String mode;
    private final AssessmentUserRegistrationRepository registrationRepository;
    private final AssessmentInstituteMappingRepository assessmentInstituteMappingRepository;
    private final AssessmentInstituteGuard instituteGuard;

    public LeaderboardAccess(@Value("${assessment.leaderboard-participant.mode:log}") String mode,
                             AssessmentUserRegistrationRepository registrationRepository,
                             AssessmentInstituteMappingRepository assessmentInstituteMappingRepository,
                             AssessmentInstituteGuard instituteGuard) {
        String given = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = "enforce".equals(given) ? given : "log";
        this.registrationRepository = registrationRepository;
        this.assessmentInstituteMappingRepository = assessmentInstituteMappingRepository;
        this.instituteGuard = instituteGuard;
    }

    /** {@code reason} null = allowed. */
    private record Found(String reason, LeaderboardCaller caller) {
    }

    /** Returns who asks when the leaderboard may be answered; throws only in enforce mode. */
    public LeaderboardCaller check(CustomUserDetails user, String clientId, String assessmentId, String instituteId) {
        Found found;
        try {
            found = find(user, clientId, assessmentId, instituteId);
        } catch (RuntimeException e) {
            log.warn("Leaderboard check could not be made: {}", e.getClass().getSimpleName());
            found = new Found("check_failed", LeaderboardCaller.UNKNOWN);
        }
        String reason = found.reason();
        if (reason == null) {
            return found.caller();
        }
        log.warn("LEADERBOARD_NOT_PARTICIPANT user={} assessment={} institute={} reason={} mode={}",
                safe(user == null ? null : user.getUserId()), safe(assessmentId), safe(instituteId), reason, mode);
        if ("enforce".equals(mode)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "assessment_not_in_institute".equals(reason)
                    ? "This assessment does not belong to this institute"
                    : "You are not registered for this assessment");
        }
        return found.caller();
    }

    private Found find(CustomUserDetails user, String clientId, String assessmentId, String instituteId) {
        if (user == null || user.getUserId() == null) {
            return new Found("no_user", LeaderboardCaller.OTHER);
        }
        if (AssessmentInstituteGuard.isSuperAdmin(user)) {
            return new Found(null, LeaderboardCaller.SUPER_ADMIN);
        }
        if (assessmentId == null || instituteId == null) {
            return new Found("assessment_not_in_institute", LeaderboardCaller.OTHER);
        }
        Optional<AssessmentUserRegistration> registration = registrationRepository
                .findTopByUserIdAndAssessmentId(user.getUserId(), assessmentId);
        LeaderboardCaller caller = registration.map(LeaderboardCaller::learner).orElse(LeaderboardCaller.OTHER);
        boolean ownInstitute = registration.map(r -> instituteId.equals(r.getInstituteId())).orElse(false)
                || assessmentInstituteMappingRepository.findByAssessmentIdAndInstituteId(assessmentId, instituteId).isPresent();
        if (!ownInstitute) {
            return new Found("assessment_not_in_institute", caller);
        }
        if (registration.isPresent()) {
            return new Found(null, caller);
        }
        return instituteId.equals(clientId) && instituteGuard.isStaffOf(user, clientId)
                ? new Found(null, LeaderboardCaller.STAFF)
                : new Found("not_a_participant", caller);
    }

    private static String safe(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return ID.matcher(id).matches() ? id : "invalid";
    }
}
