package vacademy.io.assessment_service.features.learner_assessment.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentAssessmentFilter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A learner's test list is limited to that learner. The user ids of the filter are the caller's
 * own id. The institutes it names (the filter's institute ids and the {@code instituteId}
 * parameter) are the institute the caller is signed in to (the {@code clientId} header), where
 * they hold a role; the caller's authorities were read for that institute. Staff who open the
 * learner app get their own list by the same rule. A platform super admin is answered as asked.
 *
 * <p>{@code assessment.learner-list-scope.mode} (env ASSESSMENT_LEARNER_LIST_SCOPE_MODE):
 * {@code log} (default, and any unknown value) = write {@code LEARNER_TEST_LIST_OUT_OF_SCOPE} and
 * answer the filter as sent; {@code enforce} = the list is answered for the caller's own id in
 * their institute, and a request that names another institute, or comes without a role in the
 * institute, gets a 403. In log mode no error of the check reaches the caller. The line carries
 * ids only.
 */
@Slf4j
@Component
public class LearnerTestListScope {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final String mode;

    public LearnerTestListScope(@Value("${assessment.learner-list-scope.mode:log}") String mode) {
        String given = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = "enforce".equals(given) ? given : "log";
    }

    /**
     * Returns normally when the list may be answered; throws only in enforce mode. In enforce mode
     * the filter then asks for the caller's own id in the caller's institute; in log mode it is
     * left as sent.
     */
    public void apply(CustomUserDetails user, String clientId, String instituteId, StudentAssessmentFilter filter) {
        boolean otherUser = false;
        String notOwnInstitute;
        try {
            if (user != null && user.getUserId() != null && AssessmentInstituteGuard.isSuperAdmin(user)) {
                return;
            }
            otherUser = user != null && user.getUserId() != null
                    && named(filter.getUserIds()).stream().anyMatch(id -> !user.getUserId().equals(id));
            notOwnInstitute = instituteReason(user, clientId, instituteId, filter.getInstituteIds());
        } catch (RuntimeException e) {
            log.warn("Test list scope check could not be made: {}", e.getClass().getSimpleName());
            notOwnInstitute = "check_failed";
        }
        if (otherUser || notOwnInstitute != null) {
            log.warn("LEARNER_TEST_LIST_OUT_OF_SCOPE user={} institute={} mismatch={} reason={} named={} mode={}",
                    safe(user == null ? null : user.getUserId()), safe(clientId),
                    notOwnInstitute == null ? "user" : otherUser ? "user,institute" : "institute",
                    notOwnInstitute == null ? "other_user_named" : notOwnInstitute,
                    safe(notOwnInstitute == null ? null : otherInstitute(clientId, instituteId, filter)), mode);
        }
        if (!"enforce".equals(mode)) {
            return;
        }
        if (notOwnInstitute != null && !"no_institute_named".equals(notOwnInstitute)) {
            throw new ForbiddenException(switch (notOwnInstitute) {
                case "no_user" -> "Authentication is required";
                case "no_institute_context" -> "Institute context is required";
                case "other_institute_named" -> "This institute is not your active institute";
                case "no_role_in_institute" -> "You do not have a role in this institute";
                default -> "You do not have access to this in your institute";
            });
        }
        filter.setUserIds(List.of(user.getUserId()));
        filter.setInstituteIds(List.of(clientId));
    }

    /**
     * Null = the institutes named are the caller's own. {@code no_institute_named} = the filter
     * names none: enforce mode then answers for the caller's institute.
     */
    private static String instituteReason(CustomUserDetails user, String clientId, String instituteId,
                                          List<String> instituteIds) {
        if (user == null || user.getUserId() == null) {
            return "no_user";
        }
        if (clientId == null || clientId.isBlank()) {
            return "no_institute_context";
        }
        List<String> inFilter = named(instituteIds);
        if (!inFilter.stream().allMatch(clientId::equals)
                || StringUtils.hasText(instituteId) && !clientId.equals(instituteId)) {
            return "other_institute_named";
        }
        if (!holdsARole(user)) {
            return "no_role_in_institute";
        }
        return inFilter.isEmpty() ? "no_institute_named" : null;
    }

    /** The first institute the request names that is not the caller's; null when there is none. */
    private static String otherInstitute(String clientId, String instituteId, StudentAssessmentFilter filter) {
        List<String> all = new ArrayList<>(filter == null ? List.of() : named(filter.getInstituteIds()));
        if (StringUtils.hasText(instituteId)) {
            all.add(instituteId);
        }
        return all.stream().filter(id -> !id.equals(clientId)).findFirst().orElse(null);
    }

    /** The authorities were read for the institute in the clientId header: any of them is a role there. */
    private static boolean holdsARole(CustomUserDetails user) {
        if (user.getAuthorities() == null) {
            return false;
        }
        for (GrantedAuthority authority : user.getAuthorities()) {
            if (authority != null && StringUtils.hasText(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    /** The ids a list names: an app without one sends null, an empty list or a list holding null. */
    private static List<String> named(List<String> ids) {
        return ids == null ? List.of() : ids.stream().filter(StringUtils::hasText).toList();
    }

    private static String safe(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return ID.matcher(id).matches() ? id : "invalid";
    }
}
