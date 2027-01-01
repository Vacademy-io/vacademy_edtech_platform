package vacademy.io.admin_core_service.features.enrollment_policy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.enrollment_policy.processor.FinalExpiryProcessor;
import vacademy.io.admin_core_service.features.institute_learner.entity.StudentSessionInstituteGroupMapping;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Only the plan a sub-org bought for itself closes the sub-org's invites when it ends. */
class SubOrgPlanExpiryScopeTest {

    private static boolean ownPlan(String planHolder, String member, String orgRoles) {
        UserPlan plan = new UserPlan();
        plan.setUserId(planHolder);
        StudentSessionInstituteGroupMapping mapping = new StudentSessionInstituteGroupMapping();
        mapping.setUserId(member);
        mapping.setCommaSeparatedOrgRoles(orgRoles);
        return Boolean.TRUE.equals(ReflectionTestUtils.invokeMethod(
                FinalExpiryProcessor.class, "isSubOrgsOwnPlan", List.of(mapping), plan));
    }

    @Test
    @DisplayName("the ROOT_ADMIN's plan is the sub-org's; a learner's or a second admin's is their own")
    void whosePlan() {
        assertEquals(true, ownPlan("partner", "partner", "ROOT_ADMIN"));
        assertEquals(false, ownPlan("learner", "learner", "LEARNER"));
        assertEquals(false, ownPlan("learner", "learner", null));
        assertEquals(false, ownPlan("second", "second", "ADMIN"));
        assertEquals(false, ownPlan("learner", "partner", "ROOT_ADMIN"));
    }
}
