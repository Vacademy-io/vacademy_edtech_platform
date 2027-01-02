package vacademy.io.admin_core_service.features.suborg.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.common.institute.entity.Institute;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SubOrgSeatCapResolverTest {

    private final EnrollInviteRepository repository = mock(EnrollInviteRepository.class);
    private final InstituteRepository instituteRepository = mock(InstituteRepository.class);
    private final SubOrgSeatCapResolver resolver = new SubOrgSeatCapResolver(repository, instituteRepository);

    /** The invites-loaded overload, for a sub-org whose institute row carries no seat limit. */
    private Integer resolveInvites(List<EnrollInvite> invites, PaymentPlan plan) {
        return resolver.resolve(invites, null, plan);
    }

    private static Institute subOrgInstitute(String settingJson) {
        Institute institute = new Institute();
        institute.setId("sub");
        institute.setSetting(settingJson);
        return institute;
    }

    private static String instituteSeatLimit(int memberCount) {
        return "{\"institute_id\":\"sub\",\"setting\":{\"SUB_ORG_SEAT_LIMIT\":{\"key\":\"SUB_ORG_SEAT_LIMIT\","
                + "\"name\":\"Sub Org Seat Limit\",\"data\":{\"member_count\":" + memberCount + "}}}}";
    }

    private static PaymentPlan plan(Integer memberCount) {
        PaymentPlan plan = new PaymentPlan();
        plan.setMemberCount(memberCount);
        return plan;
    }

    private static EnrollInvite invite(String status, long createdAt, String settingJson) {
        EnrollInvite invite = new EnrollInvite();
        invite.setStatus(status);
        invite.setCreatedAt(new Timestamp(createdAt));
        invite.setSettingJson(settingJson);
        return invite;
    }

    private static String setting(int memberCount) {
        return "{\"setting\":{\"SUB_ORG_SETTING\":{\"MEMBER_COUNT\":" + memberCount + "}}}";
    }

    @Test
    void settingBeatsSharedPlanValue() {
        assertEquals(500, resolveInvites(List.of(invite("ACTIVE", 1, setting(500))), plan(1)));
    }

    @Test
    void fallsBackToPlanWhenNoSetting() {
        assertEquals(20, resolveInvites(List.of(invite("ACTIVE", 1, null)), plan(20)));
    }

    @Test
    void nullWhenNothingConfigured() {
        assertNull(resolveInvites(List.of(invite("ACTIVE", 1, null)), plan(null)));
        assertNull(resolveInvites(List.of(), null));
    }

    @Test
    void prefersActiveInviteThenOldest() {
        assertEquals(30, resolveInvites(List.of(
                invite("DELETED", 1, setting(10)),
                invite("ACTIVE", 3, setting(40)),
                invite("ACTIVE", 2, setting(30))), null));
    }

    @Test
    void malformedSettingFallsThrough() {
        assertEquals(7, resolveInvites(List.of(
                invite("ACTIVE", 1, "not json"),
                invite("ACTIVE", 2, setting(7))), plan(1)));
    }

    @Test
    void loadsInvitesForTheSubOrg() {
        when(repository.findBySubOrgIdAndInstituteId(eq("sub"), eq("parent"), any()))
                .thenReturn(List.of(invite("ACTIVE", 1, setting(500))));
        assertEquals(500, resolver.resolve("sub", "parent", plan(1)));
    }

    @Test
    void blankIdsUsePlanWithoutQuerying() {
        assertEquals(5, resolver.resolve("sub", null, plan(5)));
    }

    @Test
    void instituteSeatLimitBeatsPlanWhenNoInviteSetting() {
        assertEquals(8, resolver.resolve(List.of(), subOrgInstitute(instituteSeatLimit(8)), plan(5)));
    }

    @Test
    void inviteSettingBeatsInstituteSeatLimit() {
        assertEquals(40, resolver.resolve(List.of(invite("ACTIVE", 1, setting(40))),
                subOrgInstitute(instituteSeatLimit(8)), plan(5)));
    }

    @Test
    void instituteWithoutSeatLimitFallsBackToPlan() {
        assertEquals(5, resolver.resolve(List.of(),
                subOrgInstitute("{\"setting\":{\"NAMING_SETTING\":{\"data\":{}}}}"), plan(5)));
        assertEquals(5, resolver.resolve(List.of(), subOrgInstitute("not json"), plan(5)));
    }

    @Test
    void loadsInstituteSeatLimitWhenSubOrgHasNoInvites() {
        when(repository.findBySubOrgIdAndInstituteId(eq("sub"), eq("parent"), any())).thenReturn(List.of());
        when(instituteRepository.findById("sub")).thenReturn(Optional.of(subOrgInstitute(instituteSeatLimit(12))));
        assertEquals(12, resolver.resolve("sub", "parent", null));
    }
}
