package vacademy.io.assessment_service.features.learner_assessment.scope;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * The participant status of a test's registration page is answered about the caller. A caller who
 * names another user id is answered about their own id; staff of the test's institute (staff of
 * the institute in the {@code clientId} header by {@link AssessmentInstituteGuard#isStaffOf}, and
 * the test mapped to that institute) and platform super admins are answered about the id they
 * name. Whether the caller is staff is asked only when the two ids differ. A caller for whom it
 * cannot be answered is answered about their own id as well: nobody is refused.
 *
 * <p>{@code assessment.participant-status-own.mode} (env ASSESSMENT_PARTICIPANT_STATUS_OWN_MODE):
 * {@code off} = the status of the id named, no line; {@code log} (default, and any unknown value)
 * = the same answer and a {@code PARTICIPANT_STATUS_OTHER_USER} line when the id named is not the
 * caller's; {@code enforce} = the same line and the rule above.
 *
 * <p>The line carries ids and fixed words only; {@code caller_is_staff} is {@code true} for the
 * callers who are answered about the id they name, {@code unknown} when the question could not be
 * answered. One line per caller and test in ten minutes; log mode asks the staff question only
 * when that line is due. Enforce mode asks it for every request that names another id and writes
 * one line per caller, test and answer, so a question without an answer has its line whatever was
 * written before.
 *
 * <p>No error of the check reaches the caller. The route needs sign-in; a request that carries no
 * caller all the same has no own id to be answered about and is answered as sent.
 */
@Slf4j
@Component
public class ParticipantStatusOwn {

    public static final String PROPERTY = "assessment.participant-status-own.mode";
    static final String MARKER = "PARTICIPANT_STATUS_OTHER_USER";

    private final ScopeMode mode;
    private final StaffOfInstitute staff;
    private final ScopeReads reads;
    private final ScopeLines lines;

    public ParticipantStatusOwn(@Value("${assessment.participant-status-own.mode:log}") String mode,
                                StaffOfInstitute staff, ScopeReads reads, ScopeLines lines) {
        this.mode = ScopeMode.read(PROPERTY, mode, log);
        this.staff = staff;
        this.reads = reads;
        this.lines = lines;
    }

    /** The user id the status is answered about: the one named, or in enforce mode the caller's own. */
    public String userToAnswerAbout(CustomUserDetails user, String clientId, String assessmentId, String named) {
        if (mode.off()) {
            return named;
        }
        String caller = null;
        try {
            caller = user == null ? null : user.getUserId();
            if (caller != null && caller.equals(named)) {
                return named;
            }
            if (!mode.enforces()) {
                // The answer is as sent either way: the question is asked for the line only.
                if (lineIsDue(ScopeLines.safe(caller), ScopeLines.safe(assessmentId))) {
                    otherUserLine(caller, assessmentId, staffOfTheTestsInstitute(user, clientId, assessmentId));
                }
                return named;
            }
            String callerIsStaff = staffOfTheTestsInstitute(user, clientId, assessmentId);
            if (lineIsDue(ScopeLines.safe(caller), ScopeLines.safe(assessmentId), callerIsStaff)) {
                otherUserLine(caller, assessmentId, callerIsStaff);
            }
            return caller == null || "true".equals(callerIsStaff) ? named : caller;
        } catch (RuntimeException e) {
            log.warn("Participant status check could not be made: {}", e.getClass().getSimpleName());
            return caller == null || !mode.enforces() ? named : caller;
        }
    }

    /**
     * {@code true}, {@code false}, or {@code unknown} when there is no caller or when the roles or
     * the test's institute could not be read. A platform super admin counts as staff of every
     * institute.
     */
    private String staffOfTheTestsInstitute(CustomUserDetails user, String clientId, String assessmentId) {
        if (user == null || user.getUserId() == null) {
            return "unknown";
        }
        try {
            if (AssessmentInstituteGuard.isSuperAdmin(user)) {
                return "true";
            }
            return switch (staff.ask(user, clientId)) {
                case YES -> String.valueOf(reads.testIsOfInstitute(assessmentId, clientId));
                case NO -> "false";
                case UNKNOWN -> "unknown";
            };
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    /** Whether a line for these parts is to be written now. A line that cannot be written decides nothing. */
    private boolean lineIsDue(String... parts) {
        try {
            return lines.first(MARKER, parts);
        } catch (RuntimeException e) {
            log.warn("Participant status line could not be written: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private void otherUserLine(String caller, String assessmentId, String callerIsStaff) {
        try {
            log.warn("PARTICIPANT_STATUS_OTHER_USER caller={} assessment={} caller_is_staff={} mode={} app={}",
                    ScopeLines.safe(caller), ScopeLines.safe(assessmentId), callerIsStaff, mode, ScopeLines.app());
        } catch (RuntimeException e) {
            log.warn("Participant status line could not be written: {}", e.getClass().getSimpleName());
        }
    }
}
