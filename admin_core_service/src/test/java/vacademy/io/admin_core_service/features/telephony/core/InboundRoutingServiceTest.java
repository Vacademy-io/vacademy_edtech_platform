package vacademy.io.admin_core_service.features.telephony.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyProviderNumber;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyProviderNumberRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundRouteDecision;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundRouteRequest;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InboundRoutingServiceTest {

    private static final String DIALLED = "918000000001";
    private static final String CALLER = "919000000002";

    private final TelephonyProviderNumberRepository numberRepo = mock(TelephonyProviderNumberRepository.class);
    private final SharedNumberCallbackResolver resolver = mock(SharedNumberCallbackResolver.class);
    private final InboundRoutingService.InboundCallLogPersister persister =
            mock(InboundRoutingService.InboundCallLogPersister.class);
    private final InboundRoutingService service = new InboundRoutingService(List.of());

    @BeforeEach
    void wire() {
        ReflectionTestUtils.setField(service, "configCache", mock(TelephonyConfigCache.class));
        ReflectionTestUtils.setField(service, "numberRepo", numberRepo);
        ReflectionTestUtils.setField(service, "callbackResolver", resolver);
        ReflectionTestUtils.setField(service, "persister", persister);
        when(numberRepo.findEnabledByPhoneNumber(DIALLED)).thenReturn(List.of(
                row("n-first", "first", "menu-first"), row("n-second", "second", "menu-second")));
        when(persister.persistInitiated(any(), any(), any())).thenReturn("call-1");
    }

    @Test
    void withoutACallbackTheFirstNumberRowOwnsTheCall() {
        when(resolver.lastCaller(any(), any(), any())).thenReturn(Optional.empty());

        var routed = service.route("PLIVO", CALLER, DIALLED, "uuid");

        assertEquals("first", routed.getInstituteId());
        assertEquals("menu-first", routed.getPreferredIvrMenuId());
    }

    @Test
    void aCallbackMovesTheCallAndItsMenuWithoutPickingALead() {
        when(resolver.lastCaller(any(), eq(DIALLED), eq(CALLER))).thenReturn(Optional.of("second"));

        var routed = service.route("PLIVO", CALLER, DIALLED, "uuid");

        assertEquals("second", routed.getInstituteId());
        assertEquals("menu-second", routed.getPreferredIvrMenuId());
        assertNull(routed.getDecision().getAttributedLeadUserId());
        assertNull(routed.getDecision().getAttributedResponseId());
    }

    @Test
    void anInstituteOnlyOnItsAiLineBorrowsNoOtherNumberRow() {
        when(resolver.lastCaller(any(), any(), any())).thenReturn(Optional.of("ai-only"));
        ArgumentCaptor<InboundRouteRequest> request = ArgumentCaptor.forClass(InboundRouteRequest.class);

        var routed = service.route("PLIVO", CALLER, DIALLED, "uuid");

        verify(persister).persistInitiated(any(), request.capture(), any(InboundRouteDecision.class));
        assertEquals("ai-only", request.getValue().getInstituteId());
        assertNull(request.getValue().getDialledNumber().getId());
        assertNull(routed.getPreferredIvrMenuId());
    }

    @Test
    void aFailedCallbackLookupDoesNotDropTheCall() {
        when(resolver.lastCaller(any(), any(), any())).thenThrow(new IllegalStateException("db down"));

        assertEquals("first", service.route("PLIVO", CALLER, DIALLED, "uuid").getInstituteId());
    }

    @Test
    void exotelIsNeverRerouted() {
        assertEquals("first", service.route("EXOTEL", CALLER, DIALLED, "uuid").getInstituteId());
        verify(resolver, never()).lastCaller(any(), any(), any());
    }

    private static TelephonyProviderNumber row(String id, String instituteId, String menuId) {
        return TelephonyProviderNumber.builder()
                .id(id).instituteId(instituteId).phoneNumber("+918000000001")
                .inboundIvrMenuId(menuId).build();
    }
}
