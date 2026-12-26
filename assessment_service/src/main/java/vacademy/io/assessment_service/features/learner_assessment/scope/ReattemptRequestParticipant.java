package vacademy.io.assessment_service.features.learner_assessment.scope;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.dto.reattempt.CreateReattemptRequestDto;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

/**
 * A request for another attempt or more time, or a problem report, comes from a participant of the
 * test, and is reviewed by the staff of the test.
 *
 * <p>The request: the caller is registered for the test named (any registration row counts, as on
 * the other learner routes of a test). The institute the request is filed under is the one of that
 * registration, whatever the body names; for a registration that carries none it is the institute
 * the test is mapped to, when that is exactly one. The attempt id is kept when it is the caller's
 * own attempt of that test, and dropped otherwise: a grant of more time then goes to the caller's
 * latest attempt of the test. A test that does not exist, and a caller who is not registered, are
 * refused before anything is stored, so no automation runs and no staff notice is sent for them.
 *
 * <p>The review: the test of the request is mapped to the reviewer's institute, or the requester's
 * registration for that test is in it. The reviewer's institute is the {@code instituteId} of the
 * request. That the reviewer works there is settled before by the check of staff routes
 * ({@link AssessmentInstituteGuard}), which refuses while {@code assessment.institute-guard.mode}
 * is {@code enforce}, its default. A request filed under another institute is left to the route,
 * which answers that there is none. What a grant touches is the requester's own attempt of that
 * test, or the requester's registration for it.
 *
 * <p>A platform super admin files and reviews as sent, without a line, in every mode.
 *
 * <p>{@code assessment.reattempt-request-participant.mode} (env
 * ASSESSMENT_REATTEMPT_REQUEST_PARTICIPANT_MODE): {@code off} = both routes as sent, no line;
 * {@code log} (default, and any unknown value) = both routes as sent, with a
 * {@code REATTEMPT_REQUEST_NOT_PARTICIPANT} line for a request the rule would refuse or store
 * otherwise than the route alone (under another institute, or without the attempt named) and a
 * {@code REATTEMPT_REVIEW_OTHER_INSTITUTE} line for a review it would refuse; {@code enforce} = the
 * same lines and the rule above. Two differences have no line: a blank attempt id is stored as
 * none, and a request for which neither the registration nor the body names an institute is filed
 * under the test's only one, where the route alone refuses it.
 *
 * <p>A question that cannot be answered refuses nothing: the route goes on as sent and the line
 * says {@code reason=unknown}. The lines carry ids and fixed words only. In ten minutes there is
 * one per caller, test and reason (ids that are no test share one), and for reviews one per
 * reviewer and request plus one when it could not be answered. No error of the check reaches the
 * caller.
 *
 * <p>In the request line {@code attempt_named} is {@code none} when the body names no attempt,
 * {@code own} when the attempt named is registered under the caller's user id (for this or for
 * another test) and {@code other} when it is registered under another user id or does not exist.
 * A learner's own attempt that is registered under an earlier user id is {@code other} as well.
 * {@code registered} is {@code true}, {@code false}, or {@code no_institute} for a registration
 * that carries no institute. With {@code registered=true} a request for a test that exists is
 * filed whatever attempt it names; an attempt that is not kept is left out.
 */
@Slf4j
@Component
public class ReattemptRequestParticipant {

    public static final String PROPERTY = "assessment.reattempt-request-participant.mode";
    static final String NOT_PARTICIPANT = "REATTEMPT_REQUEST_NOT_PARTICIPANT";
    static final String OTHER_INSTITUTE = "REATTEMPT_REVIEW_OTHER_INSTITUTE";

    private final ScopeMode mode;
    private final ScopeReads reads;
    private final ScopeLines lines;

    public ReattemptRequestParticipant(@Value("${assessment.reattempt-request-participant.mode:log}") String mode,
                                       ScopeReads reads, ScopeLines lines) {
        this.mode = ScopeMode.read(PROPERTY, mode, log);
        this.reads = reads;
        this.lines = lines;
    }

    /** What enforce mode does with a request: refuse it, or store it with this institute and this attempt id. */
    private record RequestDecision(String refusal, String institute, String attempt) {
    }

    /**
     * Before a request is stored. Throws only in enforce mode; in enforce mode the body then names
     * the institute the request is filed under, and the caller's own attempt of this test or none.
     */
    public void beforeRequest(CustomUserDetails user, CreateReattemptRequestDto body) {
        if (mode.off()) {
            return;
        }
        RequestDecision decision;
        try {
            decision = decideRequest(user, body);
        } catch (RuntimeException e) {
            log.warn("Request check could not be made: {}", e.getClass().getSimpleName());
            return;
        }
        if (decision == null || !mode.enforces()) {
            return;
        }
        if (decision.refusal() != null) {
            throw new VacademyException(decision.refusal());
        }
        body.setInstituteId(decision.institute());
        body.setAttemptId(decision.attempt());
    }

    /** Null = the request goes on as sent: the route refuses it itself, or nothing could be read about it. */
    private RequestDecision decideRequest(CustomUserDetails user, CreateReattemptRequestDto body) {
        if (user == null || user.getUserId() == null || body == null || !StringUtils.hasText(body.getAssessmentId())) {
            // A request without a caller or a test is refused by the route itself.
            return null;
        }
        if (AssessmentInstituteGuard.isSuperAdmin(user)) {
            return null;
        }
        String caller = user.getUserId();
        boolean attemptNamed = StringUtils.hasText(body.getAttemptId());
        // A text that is no id is no attempt's. It is not asked about: a character the database does
        // not take would leave the whole question without an answer.
        String attemptAsked = ScopeLines.isId(body.getAttemptId()) ? body.getAttemptId() : null;
        ScopeReads.RequestFacts facts;
        try {
            facts = reads.requestFacts(caller, body.getAssessmentId(), attemptAsked);
        } catch (RuntimeException e) {
            requestLine(caller, body, attemptNamed ? "unknown" : "none", "unknown", "unknown", " reason=unknown");
            return null;
        }
        boolean attemptOfCaller = attemptAsked != null && caller.equals(facts.attemptUser());
        boolean attemptKept = attemptOfCaller && body.getAssessmentId().equals(facts.attemptAssessment());
        boolean withoutInstitute = facts.registered() && facts.registrationInstitute() == null;
        String institute = withoutInstitute ? facts.onlyInstituteOfTest() : facts.registrationInstitute();
        // Only for a registration without an institute does the route file under the one the body names.
        boolean otherInstituteFiled = withoutInstitute && StringUtils.hasText(body.getInstituteId())
                && !body.getInstituteId().equals(institute);
        if (!facts.testExists() || !facts.registered() || otherInstituteFiled || attemptNamed && !attemptKept) {
            requestLine(caller, body, !attemptNamed ? "none" : attemptOfCaller ? "own" : "other",
                    String.valueOf(facts.testExists()),
                    !facts.registered() ? "false" : withoutInstitute ? "no_institute" : "true", "");
        }
        if (!facts.testExists()) {
            return new RequestDecision("Assessment not found", null, null);
        }
        if (!facts.registered()) {
            return new RequestDecision("You are not registered for this assessment", null, null);
        }
        // Without an institute the route answers that it cannot resolve one.
        return new RequestDecision(null, institute, attemptKept ? attemptAsked : null);
    }

    /** Before a request is reviewed. Throws only in enforce mode. */
    public void beforeReview(CustomUserDetails user, String requestId, String instituteId) {
        if (mode.off()) {
            return;
        }
        boolean ofAnotherInstitute;
        try {
            ofAnotherInstitute = reviewOfAnotherInstitute(user, requestId, instituteId);
        } catch (RuntimeException e) {
            log.warn("Review check could not be made: {}", e.getClass().getSimpleName());
            return;
        }
        if (ofAnotherInstitute && mode.enforces()) {
            throw new VacademyException("Request not found");
        }
    }

    /** False also when the institute has no such request (the route answers that itself) and when nothing could be read. */
    private boolean reviewOfAnotherInstitute(CustomUserDetails user, String requestId, String instituteId) {
        String reviewer = user == null ? null : user.getUserId();
        if (reviewer != null && AssessmentInstituteGuard.isSuperAdmin(user)) {
            return false;
        }
        ScopeReads.ReviewFacts facts;
        try {
            facts = reads.reviewFacts(requestId, instituteId);
        } catch (RuntimeException e) {
            reviewLine(reviewer, requestId, instituteId, " reason=unknown");
            return false;
        }
        if (facts == null || facts.testOfInstitute() || facts.registeredInInstitute()) {
            return false;
        }
        reviewLine(reviewer, requestId, instituteId, "");
        return true;
    }

    private void requestLine(String caller, CreateReattemptRequestDto body, String attemptNamed, String testExists,
                             String registered, String unanswered) {
        boolean noTest = "false".equals(testExists);
        String reason = noTest ? "no_test" : registered + "|" + attemptNamed;
        try {
            // Ids that are no test share one line, so a caller who tries many does not fill the log.
            if (lines.first(NOT_PARTICIPANT, ScopeLines.safe(caller), noTest ? "-" : ScopeLines.safe(body.getAssessmentId()),
                    reason)) {
                log.warn("REATTEMPT_REQUEST_NOT_PARTICIPANT user={} assessment={} institute_named={} attempt_named={} test_exists={} mode={} registered={}{} app={}",
                        ScopeLines.safe(caller), ScopeLines.safe(body.getAssessmentId()), ScopeLines.safe(body.getInstituteId()),
                        attemptNamed, testExists, mode, registered, unanswered, ScopeLines.app());
            }
        } catch (RuntimeException e) {
            // A line that cannot be written decides nothing.
            log.warn("Request line could not be written: {}", e.getClass().getSimpleName());
        }
    }

    private void reviewLine(String reviewer, String requestId, String instituteId, String unanswered) {
        try {
            if (lines.first(OTHER_INSTITUTE, ScopeLines.safe(reviewer), ScopeLines.safe(requestId), unanswered)) {
                log.warn("REATTEMPT_REVIEW_OTHER_INSTITUTE reviewer={} request={} reviewer_institute={} mode={}{} app={}",
                        ScopeLines.safe(reviewer), ScopeLines.safe(requestId), ScopeLines.safe(instituteId), mode, unanswered,
                        ScopeLines.app());
            }
        } catch (RuntimeException e) {
            // A line that cannot be written decides nothing.
            log.warn("Review line could not be written: {}", e.getClass().getSimpleName());
        }
    }
}
