package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries.LiveMember;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiCallResult;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiCallResultRepository;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallCapacityService;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueDirectory;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueService;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueTxOps;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;

import vacademy.io.admin_core_service.features.telephony.core.AiCallingSettingsService;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallLaneRepository;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Engine-only call rules (G6 hand-over instead of an AI call-back, X4 re-dial of a broken call, cancelling
 * on hand-over) leave campaign and workflow calls exactly as they were before Stage 5.
 */
class EngagementEngineCallScopeTest {

    private EngagementReplyMemberQueries queries;
    private EngagementEngineRepository engines;
    private EngagementCallOutcomeService service;
    private final LiveMember member = mock(LiveMember.class);

    @BeforeEach
    void setUp() {
        queries = mock(EngagementReplyMemberQueries.class);
        engines = mock(EngagementEngineRepository.class);
        service = new EngagementCallOutcomeService(queries, engines, mock(EngagementMemberRepository.class),
                mock(EngagementLeadOutcomeService.class), mock(EngagementTeamAlertService.class),
                mock(AiCallResultRepository.class));
        ReflectionTestUtils.setField(service, "interestHandover", mock(EngagementInterestHandover.class));
        EngagementEngine handing = new EngagementEngine();
        handing.setId("e1");
        handing.setChannels("{\"interestedListId\":\"list-1\"}");
        when(engines.findById("e1")).thenReturn(Optional.of(handing));
        when(member.getEngineId()).thenReturn("e1");
    }

    private static AiCallResult interestedCall(String agent) {
        AiCallResult r = new AiCallResult();
        r.setId("r1");
        r.setDisposition("Interested");
        r.setCampaignId(agent);
        return r;
    }

    @Test
    @DisplayName("A campaign call keeps its AI call-back even when the lead sits in an engine that hands over")
    void campaignCallKeepsItsCallback() {
        // The lead is live in a handing engine, but that engine does not run this call's agent.
        when(queries.findLiveMembersOfLeadForAgent(eq("i1"), any(), any(), eq("campaign-agent"))).thenReturn(List.of());
        when(queries.findLiveMembersOfLead(eq("i1"), any(), any())).thenReturn(List.of(member));
        when(queries.lastMemberInHandingEngine(eq("i1"), any())).thenReturn(List.<Object[]>of(new Object[] {"m", "e1"}));
        assertFalse(service.handsOver(interestedCall("campaign-agent"), "lead1", "u1", "i1"));
        assertFalse(service.isEngineCall(interestedCall("campaign-agent"), "lead1", "u1", "i1"));
    }

    @Test
    @DisplayName("An engine's own call hands the lead over instead of an AI call-back")
    void engineCallHandsOver() {
        when(queries.findLiveMembersOfLeadForAgent(eq("i1"), any(), any(), eq("engine-agent"))).thenReturn(List.of(member));
        assertTrue(service.handsOver(interestedCall("engine-agent"), "lead1", "u1", "i1"));
        assertTrue(service.isEngineCall(interestedCall("engine-agent"), "lead1", "u1", "i1"));
    }

    @Test
    @DisplayName("A call with no agent or no lead is never an engine call")
    void noAgentNoEngine() {
        assertFalse(service.isEngineCall(interestedCall(null), "lead1", "u1", "i1"));
        assertFalse(service.isEngineCall(interestedCall("a"), null, null, "i1"));
        verifyNoInteractions(queries);
    }

    @Test
    @DisplayName("Hand-over cancels only the engine's queued calls, never call-backs campaigns scheduled")
    void cancelLeavesCallbacks() {
        AiCallQueueItemRepository repo = mock(AiCallQueueItemRepository.class);
        AiCallQueueService queue = new AiCallQueueService(repo, mock(AiCallLaneRepository.class),
                mock(AiCallQueueTxOps.class), mock(AiCallQueueDirectory.class), mock(AiCallCapacityService.class),
                mock(AiCallingSettingsService.class));
        queue.cancelEngineCallsAndCallbacks("i1", "lead1", "u1", "handed");
        verify(repo).cancelEngineCallsForLead("i1", "lead1", "u1", "handed");
        verify(repo, never()).cancelEngineCallsAndCallbacksForLead(any(), any(), any(), any());
    }
}
