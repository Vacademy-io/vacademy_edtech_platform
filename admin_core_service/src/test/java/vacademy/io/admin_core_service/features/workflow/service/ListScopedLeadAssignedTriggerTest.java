package vacademy.io.admin_core_service.features.workflow.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowTrigger;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowTriggerRepository;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A "lead assigned" workflow set to one lead list is found by the list, not by the lead. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ListScopedLeadAssignedTriggerTest {

    private static final String EVENT = "LEAD_ASSIGNED_TO_COUNSELOR";

    @Mock private WorkflowTriggerRepository workflowTriggerRepository;
    @InjectMocks private WorkflowTriggerService service;

    @Test
    void theListsWorkflowIsUsedInsteadOfTheInstituteWideOnes() {
        when(workflowTriggerRepository.findSpecificTriggers(eq("i"), eq("list"), eq(EVENT), any()))
                .thenReturn(List.of(mock(WorkflowTrigger.class)));
        service.runTriggers(EVENT, "lead", "i", Map.of("audienceId", "list"));
        verify(workflowTriggerRepository).findSpecificTriggers(eq("i"), eq("list"), eq(EVENT), any());
        verify(workflowTriggerRepository, never()).findGlobalTriggers(any(), any(), any());
    }

    @Test
    void withoutOneTheInstituteWideOnesStillRun() {
        service.runTriggers(EVENT, "lead", "i", Map.of("audienceId", "list"));
        verify(workflowTriggerRepository).findGlobalTriggers(any(), any(), any());
    }

    @Test
    void otherEventsAreNotLookedUpByList() {
        service.runTriggers("LEAD_STATUS_CHANGED", "lead", "i", Map.of("audienceId", "list"));
        verify(workflowTriggerRepository, never()).findSpecificTriggers(any(), eq("list"), any(), any());
    }
}
