package vacademy.io.admin_core_service.features.workflow.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowTriggerRepository;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ABANDONED_CART is emitted with the invited package session as eventId. An automation scoped to an enroll
 * invite stores the invite's id instead, so it must be looked up by the invite id the emitter puts on the context.
 */
class WorkflowTriggerAbandonedCartInviteScopeTest {

    private static final String EVENT = "ABANDONED_CART";

    private WorkflowTriggerRepository repo;
    private WorkflowTriggerService service;

    @BeforeEach
    void setUp() {
        repo = mock(WorkflowTriggerRepository.class);
        when(repo.findSpecificTriggers(any(), any(), any(), anyList())).thenReturn(List.of());
        when(repo.findGlobalTriggers(any(), any(), anyList())).thenReturn(List.of());
        service = new WorkflowTriggerService();
        ReflectionTestUtils.setField(service, "workflowTriggerRepository", repo);
    }

    @Test
    void anInviteScopedLookupIsMadeWithTheInviteIdFromTheContext() {
        service.handleTriggerEvents(EVENT, "invited-ps", "inst-1", Map.of("enrollInviteId", "invite-1"));
        verify(repo).findSpecificTriggers(eq("inst-1"), eq("invited-ps"), eq(EVENT), anyList());
        verify(repo).findSpecificTriggers(eq("inst-1"), eq("invite-1"), eq(EVENT), anyList());
    }

    @Test
    void withoutAnInviteIdOnlyThePackageSessionAndGlobalLookupsRun() {
        service.handleTriggerEvents(EVENT, "invited-ps", "inst-1", Map.of("userId", "u1"));
        verify(repo).findSpecificTriggers(eq("inst-1"), eq("invited-ps"), eq(EVENT), anyList());
        verify(repo).findGlobalTriggers(eq("inst-1"), eq(EVENT), anyList());
        verify(repo, never()).findSpecificTriggers(any(), eq("invite-1"), any(), anyList());
    }

    @Test
    void otherEventsNeverLookUpByTheirEnrollInviteId() {
        service.handleTriggerEvents("PAYMENT_FAILED", "ps-1", "inst-1", Map.of("enrollInviteId", "invite-1"));
        verify(repo, never()).findSpecificTriggers(any(), eq("invite-1"), any(), anyList());
    }
}
