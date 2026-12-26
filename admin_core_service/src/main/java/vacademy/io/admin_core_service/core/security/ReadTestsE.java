package vacademy.io.admin_core_service.core.security;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Tests of a signed-in caller for {@link ReadRule}, on routes that also answer without sign-in.
 * They only answer true or false and refuse nobody. A lookup that fails throws, so the rule can
 * tell a caller it does not allow from a caller it could not check.
 */
@Component
public class ReadTestsE {

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final GuardianLinkCacheService guardianLinks;

    public ReadTestsE(InstituteAccessValidator validator, RecordInstituteResolver records,
                      GuardianLinkCacheService guardianLinks) {
        this.validator = validator;
        this.records = records;
        this.guardianLinks = guardianLinks;
    }

    /**
     * Whether {@code caller} is someone the bills of the plan are for: the plan's owner, a parent
     * the owner is linked to, staff of the plan's institute (the one the request is made in), or
     * a platform super admin. True for a plan that does not exist: there is no bill to answer.
     *
     * <p>A platform super admin costs no lookup. Everyone else costs one statement for the plan's
     * owner and institute; the owner stops there. The parent's links are asked from auth_service
     * (kept for a minute once found) only for a caller who is neither the owner nor staff.
     */
    public boolean ownerParentOrStaffOfPlan(CustomUserDetails caller, String userPlanId) {
        if (caller == null) {
            return false;
        }
        if (validator.isPlatformSuperAdmin(caller)) {
            return true;
        }
        RecordInstituteResolver.PlanOwner plan = records.planOwner(userPlanId);
        if (plan == null) {
            return true;
        }
        String callerId = caller.getUserId();
        if (StringUtils.hasText(callerId) && callerId.equals(plan.userId())) {
            return true;
        }
        if (StringUtils.hasText(plan.instituteId()) && validator.isStaffOfInstitute(caller, plan.instituteId())) {
            return true;
        }
        return isLinkedParent(callerId, plan.userId());
    }

    /** Whether {@code childUserId} is one of the children {@code parentUserId} is linked to. */
    private boolean isLinkedParent(String parentUserId, String childUserId) {
        if (!StringUtils.hasText(parentUserId) || !StringUtils.hasText(childUserId)) {
            return false;
        }
        List<UserDTO> children = guardianLinks.childrenOf(parentUserId);
        return children != null
                && children.stream().anyMatch(child -> child != null && childUserId.equals(child.getId()));
    }
}
