package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Stage 6b, N2.6: a lead with a demo belongs to sales, and the engines leave it alone. */
class EngagementDemoBlockTest {

    @Test
    @DisplayName("N2.6: a lead with a demo is held back from engines, after opt-out, exit and outcomes")
    void demoBlocksLead() {
        EngagementReadDao dao = mock(EngagementReadDao.class);
        PolicyGate gate = new PolicyGate(dao, mock(EngagementActionRepository.class));
        when(dao.leadConsentRows(eq("i1"), anyCollection())).thenReturn(List.of(
                new Object[] {"r-demo", null, "ACTIVE", null, false, true},
                new Object[] {"r-demo-lost", null, "ACTIVE", "LOST", false, true},
                new Object[] {"r-demo-optout", "OPTED_OUT", "ACTIVE", null, false, true},
                new Object[] {"r-free", null, "ACTIVE", null, false, false}));
        Map<String, PolicyGate.LeadBlock> blocked =
                gate.blockedLeads("i1", List.of("r-demo", "r-demo-lost", "r-demo-optout", "r-free"));
        assertEquals(PolicyGate.LeadBlock.DEMO, blocked.get("r-demo"));
        assertEquals(PolicyGate.LeadBlock.LOST, blocked.get("r-demo-lost"));
        assertEquals(PolicyGate.LeadBlock.OPTED_OUT, blocked.get("r-demo-optout"));
        assertFalse(blocked.containsKey("r-free"));
    }

    @Test
    @DisplayName("N2.6: the demo block is an outcome, so a learner engine still reaches an enrolled person")
    void demoIsAnOutcome() {
        assertTrue(PolicyGate.isLeadOutcome(PolicyGate.LeadBlock.DEMO));
    }

    @Test
    @DisplayName("N2.6: an engine set on purpose to keep leads after a meeting keeps leads with a demo")
    void explicitKeepOverridesDemoBlock() {
        vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine keep =
                new vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine();
        keep.setChannels("{\"exitOnMeetingBooked\":false}");
        vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine unset =
                new vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine();
        unset.setChannels("{}");
        unset.setAudience("[{\"type\":\"AUDIENCE\",\"id\":\"a1\"}]");
        keep.setAudience(unset.getAudience());
        vacademy.io.admin_core_service.features.engagement.entity.EngagementMember m =
                new vacademy.io.admin_core_service.features.engagement.entity.EngagementMember();
        assertTrue(PolicyGate.keepsLeadsWithMeetings(keep));
        assertFalse(PolicyGate.keepsLeadsWithMeetings(unset));
        assertNull(PolicyGate.effectiveLeadBlock(PolicyGate.LeadBlock.DEMO, keep, m));
        assertEquals(PolicyGate.LeadBlock.DEMO, PolicyGate.effectiveLeadBlock(PolicyGate.LeadBlock.DEMO, unset, m));
        assertEquals(PolicyGate.LeadBlock.LOST, PolicyGate.effectiveLeadBlock(PolicyGate.LeadBlock.LOST, keep, m),
                "keeping demo leads does not keep lost ones");
    }
}
