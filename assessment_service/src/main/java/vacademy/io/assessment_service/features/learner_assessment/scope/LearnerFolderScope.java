package vacademy.io.assessment_service.features.learner_assessment.scope;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListRequest;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * The learner folder list is answered for the caller: the user ids of the request are the caller's
 * own id, as on the learner test list, so the folders and their counts are those of the tests that
 * list shows. Staff who open the learner app get their own folders by the same rule. A platform
 * super admin is answered as asked, without a line. The batch ids are used as sent.
 *
 * <p>The count route ({@code assessment-count-for-user-id}) answers the same in every mode; a line
 * says that it was called.
 *
 * <p>{@code assessment.learner-folder-scope.mode} (env ASSESSMENT_LEARNER_FOLDER_SCOPE_MODE):
 * {@code off} = the request as sent, no line; {@code log} (default, and any unknown value) = the
 * request as sent, a {@code LEARNER_FOLDER_LIST_OTHER_USER} line when it names a user id that is
 * not the caller's, and a {@code LEARNER_TEST_COUNT_CALLED} line for the count route;
 * {@code enforce} = the same lines, and the folder list is answered for the caller's own id. One
 * line of each kind per caller in ten minutes. The lines carry ids, counts and fixed words only.
 * No error of the check reaches the caller.
 */
@Slf4j
@Component
public class LearnerFolderScope {

    public static final String PROPERTY = "assessment.learner-folder-scope.mode";
    static final String OTHER_USER = "LEARNER_FOLDER_LIST_OTHER_USER";
    static final String COUNT_CALLED = "LEARNER_TEST_COUNT_CALLED";

    private final ScopeMode mode;
    private final ScopeLines lines;

    public LearnerFolderScope(@Value("${assessment.learner-folder-scope.mode:log}") String mode, ScopeLines lines) {
        this.mode = ScopeMode.read(PROPERTY, mode, log);
        this.lines = lines;
    }

    /** In enforce mode the request then asks for the caller's own id; in the other modes it is left as sent. */
    public void apply(CustomUserDetails user, String instituteId, LearnerFolderListRequest request) {
        if (mode.off() || request == null) {
            return;
        }
        try {
            String caller = user == null ? null : user.getUserId();
            if (caller == null || AssessmentInstituteGuard.isSuperAdmin(user)) {
                return;
            }
            if (named(request.getUserIds()).stream().anyMatch(id -> !caller.equals(id))) {
                otherUserLine(caller, instituteId);
            }
            if (mode.enforces()) {
                request.setUserIds(List.of(caller));
            }
        } catch (RuntimeException e) {
            log.warn("Folder list scope check could not be made: {}", e.getClass().getSimpleName());
        }
    }

    /** A line that cannot be written decides nothing. */
    private void otherUserLine(String caller, String instituteId) {
        try {
            if (lines.first(OTHER_USER, ScopeLines.safe(caller))) {
                log.warn("LEARNER_FOLDER_LIST_OTHER_USER caller={} institute={} mode={} app={}",
                        ScopeLines.safe(caller), ScopeLines.safe(instituteId), mode, ScopeLines.app());
            }
        } catch (RuntimeException e) {
            log.warn("Folder list line could not be written: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * Writes that the count route was called. {@code own_user} says whether the user id the count's
     * by-user part reads ({@link CustomUserDetails#getId()}) is the caller's own id; the route takes
     * no user id from the request.
     */
    public void countCalled(CustomUserDetails user, String instituteId, List<String> batchIds) {
        if (mode.off()) {
            return;
        }
        try {
            String caller = user == null ? null : user.getUserId();
            if (!lines.first(COUNT_CALLED, ScopeLines.safe(caller))) {
                return;
            }
            log.info("LEARNER_TEST_COUNT_CALLED caller={} institute={} batches={} own_user={} mode={} app={}",
                    ScopeLines.safe(caller), ScopeLines.safe(instituteId), batchIds == null ? 0 : batchIds.size(),
                    caller != null && caller.equals(user.getId()), mode, ScopeLines.app());
        } catch (RuntimeException e) {
            log.warn("Test count line could not be written: {}", e.getClass().getSimpleName());
        }
    }

    /** The ids a list names: an app without one sends null, an empty list or a list holding null. */
    private static List<String> named(List<String> ids) {
        return ids == null ? List.of() : ids.stream().filter(StringUtils::hasText).toList();
    }
}
