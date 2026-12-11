package vacademy.io.admin_core_service.features.onboarding.autostart;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.onboarding.autostart.OnboardingPersonFacts.Enrolment;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingAudienceRuleDTO;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingStartRuleDTO;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStartEvent;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OnboardingAutoStartTest {

    private static final Enrolment CLASS9_2025 = new Enrolment("cbse", "c9", "2025", "b1", null);
    private static final Enrolment CLASS10_2026 = new Enrolment("cbse", "c10", "2026", "b2", "kota");

    private static OnboardingPersonFacts person(boolean returning, Enrolment... e) {
        return new OnboardingPersonFacts(List.of(e), Set.of("list-1"), returning);
    }

    private static OnboardingFlow flow(String id, OnboardingAudienceRuleDTO who, long createdAt) {
        return OnboardingFlow.builder().id(id).audienceRule(OnboardingFlowRules.toJson(who))
                .createdAt(new Date(createdAt)).build();
    }

    @Test
    void emptyRuleIsForEveryone() {
        assertTrue(OnboardingAudienceMatcher.matches(null, person(false)));
        assertTrue(OnboardingAudienceMatcher.matches(new OnboardingAudienceRuleDTO(), person(false)));
    }

    @Test
    void courseLevelAndSessionMustHoldForTheSameBatch() {
        OnboardingPersonFacts both = person(true, CLASS9_2025, CLASS10_2026);
        OnboardingAudienceRuleDTO class9In2026 = OnboardingAudienceRuleDTO.builder()
                .levelIds(List.of("c9")).sessionIds(List.of("2026")).build();
        assertFalse(OnboardingAudienceMatcher.matches(class9In2026, both));
        OnboardingAudienceRuleDTO class9Or10In2026 = OnboardingAudienceRuleDTO.builder()
                .levelIds(List.of("c9", "c10")).sessionIds(List.of("2026")).build();
        assertTrue(OnboardingAudienceMatcher.matches(class9Or10In2026, both));
    }

    @Test
    void aFlowForABatchNeverMatchesSomeoneWithoutOne() {
        OnboardingAudienceRuleDTO kota = OnboardingAudienceRuleDTO.builder().subOrgIds(List.of("kota")).build();
        assertFalse(OnboardingAudienceMatcher.matches(kota, person(false)));
        assertFalse(OnboardingAudienceMatcher.matches(kota, person(false, CLASS9_2025)));
        assertTrue(OnboardingAudienceMatcher.matches(kota, person(false, CLASS10_2026)));
    }

    @Test
    void newAndReturningAndLeadListNarrow() {
        OnboardingAudienceRuleDTO newOnly = OnboardingAudienceRuleDTO.builder().learnerType("NEW").build();
        assertTrue(OnboardingAudienceMatcher.matches(newOnly, person(false)));
        assertFalse(OnboardingAudienceMatcher.matches(newOnly, person(true)));
        OnboardingAudienceRuleDTO otherList = OnboardingAudienceRuleDTO.builder().audienceIds(List.of("list-2")).build();
        assertFalse(OnboardingAudienceMatcher.matches(otherList, person(false)));
    }

    @Test
    void theMostSpecificFlowStartsAndTiesGoToTheOlderOne() {
        OnboardingFlow everyone = flow("everyone", null, 1);
        OnboardingFlow class10 = flow("class10", OnboardingAudienceRuleDTO.builder().levelIds(List.of("c10")).build(), 2);
        OnboardingFlow class10Copy = flow("copy", OnboardingAudienceRuleDTO.builder().levelIds(List.of("c10")).build(), 3);
        List<OnboardingFlow> all = List.of(class10Copy, everyone, class10);
        assertEquals("class10", OnboardingAutoStarter.mostSpecific(all, person(false, CLASS10_2026)).orElseThrow().getId());
        assertEquals("everyone", OnboardingAutoStarter.mostSpecific(all, person(false, CLASS9_2025)).orElseThrow().getId());
    }

    @Test
    void enrolmentEventCarriesPersonAndBatch() {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("user", UserDTO.builder().id("u1").build());
        ctx.put("packageSessionIds", "b1");
        OnboardingStartSignal s = OnboardingStartSignal
                .from("LEARNER_BATCH_ENROLLMENT", "b1", "inst", ctx, false).orElseThrow();
        assertEquals(OnboardingStartEvent.ENROLLED, s.event());
        assertEquals("u1", s.userId());
        assertEquals(List.of("b1"), s.packageSessionIds());
        assertEquals("b1", s.causeId());
    }

    @Test
    void eventsThatNameNobodyOrStartNothingAreIgnored() {
        assertTrue(OnboardingStartSignal.from("LEARNER_BATCH_ENROLLMENT", "b1", "inst", Map.of(), false).isEmpty());
        assertTrue(OnboardingStartSignal.from("LEARNER_BATCH_ENROLLMENT", "b1", "inst", null, false).isEmpty());
        assertTrue(OnboardingStartSignal.from("ONBOARDING_FLOW_STARTED", "f", "inst", Map.of("userId", "u"), false).isEmpty());
    }

    @Test
    void leadStatusHasToBeOneOfTheChosenOnes() {
        OnboardingStartSignal admitted = OnboardingStartSignal.from("LEAD_STATUS_CHANGED", "lead-1", "inst",
                Map.of("userId", "u1", "leadId", "lead-1", "newStatus", "ADMITTED"), false).orElseThrow();
        OnboardingStartRuleDTO onAdmitted = new OnboardingStartRuleDTO("LEAD_STATUS_CHANGED", List.of("ADMITTED"));
        OnboardingStartRuleDTO onLost = new OnboardingStartRuleDTO("LEAD_STATUS_CHANGED", List.of("LOST"));
        assertTrue(OnboardingAutoStarter.waitsFor(onAdmitted, null, admitted));
        assertFalse(OnboardingAutoStarter.waitsFor(onLost, null, admitted));
        assertFalse(OnboardingAutoStarter.waitsFor(null, null, admitted));
    }

    @Test
    void coldLeadsNeedTheirOwnListNamed() {
        OnboardingStartSignal cold = OnboardingStartSignal.from("AUDIENCE_LEAD_SUBMISSION", "list-1", "inst",
                Map.of("userId", "u1"), true).orElseThrow();
        OnboardingStartRuleDTO onLead = new OnboardingStartRuleDTO("LEAD_RECEIVED", null);
        assertFalse(OnboardingAutoStarter.waitsFor(onLead, null, cold));
        assertTrue(OnboardingAutoStarter.waitsFor(onLead,
                OnboardingAudienceRuleDTO.builder().audienceIds(List.of("list-1")).build(), cold));
    }

    @Test
    void rulesRoundTripAndBadOnesAreRefused() {
        assertNull(OnboardingFlowRules.toJson(new OnboardingAudienceRuleDTO()));
        assertNull(OnboardingFlowRules.toJson(new OnboardingStartRuleDTO()));
        String json = OnboardingFlowRules.toJson(new OnboardingStartRuleDTO("ENROLLED", List.of("X")));
        assertEquals("{\"on\":\"ENROLLED\"}", json);
        assertThrows(VacademyException.class,
                () -> OnboardingFlowRules.toJson(new OnboardingStartRuleDTO("LEAD_STATUS_CHANGED", List.of())));
        assertThrows(VacademyException.class,
                () -> OnboardingFlowRules.toJson(new OnboardingStartRuleDTO("SOMETHING", null)));
    }

    @Test
    void anUnreadableRuleMatchesNobody() {
        OnboardingFlow broken = OnboardingFlow.builder().id("f").audienceRule("{not json").build();
        assertFalse(OnboardingAudienceMatcher.matches(OnboardingFlowRules.audience(broken), person(false, CLASS9_2025)));
    }
}
