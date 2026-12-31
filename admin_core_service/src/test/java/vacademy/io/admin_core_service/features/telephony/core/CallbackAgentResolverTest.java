package vacademy.io.admin_core_service.features.telephony.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiAgent;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.IvrNode;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CallbackAgentResolverTest {

    private static final String INSTITUTE = "inst";
    private static final String CALLER = "919000000002";

    @Mock AiCallQueueItemRepository queueRepo;
    @Mock AiAgentService agentService;
    @InjectMocks CallbackAgentResolver resolver;

    @BeforeEach
    void admissionAgentCalledLast() {
        when(queueRepo.findLastDialledAgent(eq(INSTITUTE), eq("9000000002"), any()))
                .thenReturn(List.of("admission"));
        agent("admission", true);
    }

    @Test
    void callbackIsAnsweredByTheAgentThatCalledLast() {
        assertEquals("admission", resolver.agentFor(node(true), INSTITUTE, CALLER));
    }

    /** Existing menus have the switch off and must behave exactly as before. */
    @Test
    void switchOffKeepsTheMenuAgentWithoutALookup() {
        assertEquals("bihar", resolver.agentFor(node(false), INSTITUTE, CALLER));
        verifyNoInteractions(queueRepo);
    }

    @Test
    void someoneNobodyCalledGetsTheMenuAgent() {
        when(queueRepo.findLastDialledAgent(any(), any(), any())).thenReturn(List.of());

        assertEquals("bihar", resolver.agentFor(node(true), INSTITUTE, CALLER));
    }

    @Test
    void anAgentTurnedOffSinceTheCallIsSkipped() {
        agent("admission", false);

        assertEquals("bihar", resolver.agentFor(node(true), INSTITUTE, CALLER));
    }

    @Test
    void aHiddenNumberOrFailedLookupStillGetsAnswered() {
        assertEquals("bihar", resolver.agentFor(node(true), INSTITUTE, null));
        when(queueRepo.findLastDialledAgent(any(), any(), any())).thenThrow(new RuntimeException("db"));
        assertEquals("bihar", resolver.agentFor(node(true), INSTITUTE, CALLER));
    }

    private void agent(String id, boolean enabled) {
        AiAgent a = new AiAgent();
        a.setId(id);
        a.setEnabled(enabled);
        when(agentService.find(id, INSTITUTE)).thenReturn(Optional.of(a));
    }

    private static IvrNode node(boolean callbackToLastAgent) {
        return IvrNode.builder().id("n").nodeType("AI_AGENT").aiAgentId("bihar")
                .callbackToLastAgent(callbackToLastAgent).build();
    }
}
