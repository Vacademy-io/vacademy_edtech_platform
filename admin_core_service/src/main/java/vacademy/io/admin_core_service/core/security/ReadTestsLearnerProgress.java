package vacademy.io.admin_core_service.core.security;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.function.Predicate;

/**
 * Whose learning progress a caller reads where a route names the learner by user id: their own,
 * that of a child linked to them as a parent, and as staff that of the institute the request is
 * made in. A platform super admin reads anyone's.
 *
 * <p>These only answer; {@link ReadRule} decides what a route does with the answer. A lookup that
 * fails is thrown on, so that the rule refuses nobody for it. Staff means
 * {@link InstituteAccessValidator#isStaffOfInstitute} for the institute of the {@code clientId}
 * header: a role held in another institute, or only named in the token, does not count.
 */
@Component
@RequiredArgsConstructor
public class ReadTestsLearnerProgress {

    private static final String PARENT_ROLE = "PARENT";

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final GuardianLinkCacheService guardianLinks;

    /**
     * The learner, a parent linked to the learner, or staff of the institute in use where the batch
     * belongs to it. With no batch named: staff of the institute in use. One lookup of the batch's
     * institutes, for staff only.
     */
    public boolean ownParentOrStaffOfBatch(CustomUserDetails user, String learnerUserId, String packageSessionId) {
        return ownOrParent(user, learnerUserId)
                || staffWhere(user, institute -> !StringUtils.hasText(packageSessionId)
                        || records.ofPackageSessions(List.of(packageSessionId)).contains(institute));
    }

    /**
     * The learner, a parent linked to the learner, or staff of the institute in use where the learner
     * is on record in it (an enrolment of any status or a form response, else a lead profile). For
     * someone on record nowhere: staff of the institute in use. One lookup of the learner's
     * institutes, for staff only.
     */
    public boolean ownParentOrStaffOfLearner(CustomUserDetails user, String learnerUserId) {
        return ownOrParent(user, learnerUserId) || staffWhere(user, institute -> {
            List<String> theirs = records.ofPerson(learnerUserId);
            return theirs.isEmpty() || theirs.contains(institute);
        });
    }

    /** No learner named means the caller's own. Nothing is looked up unless the caller is a parent. */
    private boolean ownOrParent(CustomUserDetails user, String learnerUserId) {
        if (user == null) {
            return false;
        }
        if (!StringUtils.hasText(learnerUserId) || learnerUserId.equals(user.getUserId())) {
            return true;
        }
        return validator.isPlatformSuperAdmin(user) || isParentOf(user, learnerUserId);
    }

    /** The link as auth_service has it (cached); the local copy of it is not read. */
    private boolean isParentOf(CustomUserDetails user, String learnerUserId) {
        if (!holds(user, PARENT_ROLE)) {
            return false;
        }
        List<UserDTO> children = guardianLinks.childrenOf(user.getUserId());
        return children != null && children.stream()
                .anyMatch(child -> child != null && learnerUserId.equals(child.getId()));
    }

    private boolean staffWhere(CustomUserDetails user, Predicate<String> recordIsOf) {
        String inUse = validator.clientInstituteId();
        return StringUtils.hasText(inUse) && validator.isStaffOfInstitute(user, inUse) && recordIsOf.test(inUse);
    }

    private static boolean holds(CustomUserDetails user, String role) {
        return user.getAuthorities() != null && user.getAuthorities().stream()
                .anyMatch(authority -> authority != null && role.equalsIgnoreCase(authority.getAuthority()));
    }
}
