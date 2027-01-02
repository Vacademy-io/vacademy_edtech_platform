package vacademy.io.admin_core_service.features.timeline.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;

import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The journey of a lead holds the call outcomes of the institute that asks. */
class LeadJourneyCallsOfOneInstituteTest {

    @Test
    void onlyTheCallsOfTheInstituteThatAsksAreAdded() {
        TimelineEventService events = mock(TimelineEventService.class);
        when(events.getJourneyBatch(anyList())).thenAnswer(call -> new HashMap<>());
        TelephonyCallLogRepository calls = mock(TelephonyCallLogRepository.class);
        TelephonyCallLog call = mock(TelephonyCallLog.class);
        when(call.getId()).thenReturn("call-1");
        when(call.getUserId()).thenReturn("lead-1");
        when(call.getDispositionKey()).thenReturn("INTERESTED");
        when(calls.findByInstituteIdAndUserIdInAndDispositionKeyIsNotNull("inst-1", List.of("lead-1")))
                .thenReturn(List.of(call));
        LeadJourneyBatchService journeys = new LeadJourneyBatchService(events,
                mock(LeadJourneyFollowupService.class), calls, mock(AuthService.class));

        assertEquals(1, journeys.journeyBatch("inst-1", List.of("lead-1")).get("lead-1").size());
        assertNull(journeys.journeyBatch("inst-2", List.of("lead-1")).get("lead-1"));
    }
}
