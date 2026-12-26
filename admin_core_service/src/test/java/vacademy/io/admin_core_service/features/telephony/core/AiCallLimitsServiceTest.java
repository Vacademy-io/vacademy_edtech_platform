package vacademy.io.admin_core_service.features.telephony.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.admin_core_service.features.telephony.core.AiCallLimitsService.CallLimitsUpdate;
import vacademy.io.admin_core_service.features.telephony.core.AiCallLimitsService.CallLimitsView;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiCallingSettingsPojo;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueDrainJob;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The daily-cap view reports a rolling window, and edits change only the two cap fields. */
class AiCallLimitsServiceTest {

    private final AiCallingSettingsService settings = mock(AiCallingSettingsService.class);
    private final AiCallingSettingsMutator mutator = mock(AiCallingSettingsMutator.class);
    private final TelephonyCallLogRepository logs = mock(TelephonyCallLogRepository.class);
    private final AiCallQueueItemRepository queue = mock(AiCallQueueItemRepository.class);
    private final AiCallLimitsService service = new AiCallLimitsService(settings, mutator, logs, queue);

    AiCallLimitsServiceTest() {
        ReflectionTestUtils.setField(service, "globalMaxCallsPerDay", 500);
    }

    private static AiCallingSettingsPojo pojo(int daily) {
        AiCallingSettingsPojo p = AiCallingSettingsPojo.defaults();
        p.setMaxCallsPerDay(daily);
        p.setProvider("VACADEMY_AI");
        return p;
    }

    @Test
    void aCappedInstituteIsToldWhenTheNextSlotFrees() {
        when(settings.get("inst-1")).thenReturn(pojo(6000));
        when(logs.countOutboundSince(eq("inst-1"), eq("VACADEMY_AI"), any())).thenReturn(6002L);
        Instant third = Instant.parse("2026-12-03T18:30:00Z");
        when(logs.findOutboundTimesSince(eq("inst-1"), eq("VACADEMY_AI"), any(), any()))
                .thenReturn(List.of(Timestamp.from(third)));

        CallLimitsView v = service.view("inst-1");

        assertTrue(v.isCapReached());
        assertEquals(6000, v.getEffectiveMaxCallsPerDay());
        // 6002 placed against 6000: three must age out, so wait for the 3rd oldest (offset 2).
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(logs).findOutboundTimesSince(any(), any(), any(), page.capture());
        assertEquals(PageRequest.of(2, 1), page.getValue());
        assertEquals(third.plus(Duration.ofHours(24)).toString(), v.getNextSlotFreesAt());
    }

    @Test
    void underTheCapThereIsNoWaitAndNoExtraQuery() {
        when(settings.get("inst-1")).thenReturn(pojo(0));
        when(logs.countOutboundSince(any(), any(), any())).thenReturn(10L);

        CallLimitsView v = service.view("inst-1");

        assertFalse(v.isCapReached());
        assertEquals(500, v.getEffectiveMaxCallsPerDay(), "0 falls back to the server default");
        assertNull(v.getNextSlotFreesAt());
        verify(logs, never()).findOutboundTimesSince(any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void anEditWritesOnlyTheFieldsSentAsAPlatformChange() {
        when(settings.get("inst-1")).thenReturn(pojo(8000));
        CallLimitsUpdate body = new CallLimitsUpdate();
        body.setMaxCallsPerDay(8000);

        service.update("inst-1", body, "staff-1");

        ArgumentCaptor<Consumer<ObjectNode>> change = ArgumentCaptor.forClass(Consumer.class);
        ArgumentCaptor<InstituteSettingWriter.Actor> actor = ArgumentCaptor.forClass(InstituteSettingWriter.Actor.class);
        verify(mutator).update(eq("inst-1"), change.capture(), actor.capture());
        ObjectNode data = new ObjectMapper().createObjectNode();
        data.put("maxCallsPerDayPerLead", 4);
        change.getValue().accept(data);
        assertEquals(8000, data.get("maxCallsPerDay").asInt());
        assertEquals(4, data.get("maxCallsPerDayPerLead").asInt(), "a field not sent is kept");
        assertEquals("staff-1", actor.getValue().userId());
    }

    @Test
    void aNewDailyCapReleasesTheHoldTheOldOnePutOnTheQueue() {
        when(settings.get("inst-1")).thenReturn(pojo(25000));
        CallLimitsUpdate body = new CallLimitsUpdate();
        body.setMaxCallsPerDay(25000);

        service.update("inst-1", body, "staff-1");

        verify(queue).releaseDailyCapHold("inst-1", AiCallQueueDrainJob.DAILY_CAP_HOLD_REASON);
    }

    @Test
    void aPerLeadChangeLeavesTheQueueAlone() {
        when(settings.get("inst-1")).thenReturn(pojo(8000));
        CallLimitsUpdate body = new CallLimitsUpdate();
        body.setMaxCallsPerDayPerLead(4);

        service.update("inst-1", body, "staff-1");

        verifyNoInteractions(queue);
    }

    @Test
    void aFailedReleaseDoesNotFailTheSavedChange() {
        when(settings.get("inst-1")).thenReturn(pojo(25000));
        when(queue.releaseDailyCapHold(any(), any())).thenThrow(new RuntimeException("db down"));
        CallLimitsUpdate body = new CallLimitsUpdate();
        body.setMaxCallsPerDay(25000);

        assertDoesNotThrow(() -> service.update("inst-1", body, "staff-1"));
    }

    @Test
    void outOfRangeValuesAreRefusedBeforeAnyWrite() {
        CallLimitsUpdate negative = new CallLimitsUpdate();
        negative.setMaxCallsPerDay(-1);
        CallLimitsUpdate zeroPerLead = new CallLimitsUpdate();
        zeroPerLead.setMaxCallsPerDayPerLead(0);

        assertThrows(VacademyException.class, () -> service.update("inst-1", negative, "s"));
        assertThrows(VacademyException.class, () -> service.update("inst-1", zeroPerLead, "s"));
        assertThrows(VacademyException.class, () -> service.update("inst-1", new CallLimitsUpdate(), "s"));
        verifyNoInteractions(mutator);
        verifyNoInteractions(queue);
    }
}
