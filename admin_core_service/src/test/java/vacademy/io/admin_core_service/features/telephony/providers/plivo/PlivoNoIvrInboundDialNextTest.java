package vacademy.io.admin_core_service.features.telephony.providers.plivo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.ivr.IvrMenuService;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.InstituteTelephonyConfig;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

/**
 * The no-IVR inbound {@code <Dial>} (an institute with a Plivo number and no IVR menu) now
 * uses {@code /plivo/dial-next} without a nodeId as its action. Before, that Dial had no
 * action, so a missed callback was never labelled and an answered one never got past
 * the recording callback.
 */
@ExtendWith(MockitoExtension.class)
class PlivoNoIvrInboundDialNextTest {

    private static final String CORR = "7c1d2e4a-0b3f-4f5e-9a8d-1e2f3a4b5c6d";
    private static final String HANGUP =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Hangup/></Response>";

    @Mock private TelephonyCallLogRepository callLogRepo;
    @Mock private TelephonyConfigCache configCache;
    @Mock private CallLogService callLogService;
    @Mock private IvrMenuService ivrMenuService;
    @InjectMocks private PlivoCallbackController controller;

    @BeforeEach
    void setUp() {
        TelephonyCallLog row = new TelephonyCallLog();
        row.setId(CORR);
        row.setInstituteId("inst-1");
        row.setProviderType(ProviderType.PLIVO);
        row.setDirection("INBOUND");
        lenient().when(callLogRepo.findById(CORR)).thenReturn(Optional.of(row));
        // Null webhook token = open mode, as on an institute that configured none.
        lenient().when(configCache.get("inst-1")).thenReturn(Optional.of(
                TelephonyConfigCache.Resolved.builder()
                        .config(new InstituteTelephonyConfig())
                        .enabledNumbers(List.of())
                        .build()));
    }

    private static MockHttpServletRequest dialResult(String dialStatus, String blegSecs) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addParameter("DialStatus", dialStatus);
        if (blegSecs != null) req.addParameter("DialBLegDuration", blegSecs);
        return req;
    }

    private NormalizedCallEvent appliedEvent() {
        ArgumentCaptor<NormalizedCallEvent> ev = ArgumentCaptor.forClass(NormalizedCallEvent.class);
        verify(callLogService).applyEvent(any(TelephonyCallLog.class), ev.capture());
        return ev.getValue();
    }

    /** Plivo's Dial action carries DialStatus, not the talk time (that comes on the callbackUrl). */
    @Test
    void answeredCallbackIsMarkedCompletedAndHangsUp() {
        String xml = controller.dialNext(CORR, null, null, null, dialResult("completed", null)).getBody();

        NormalizedCallEvent ev = appliedEvent();
        assertThat(ev.getStatus()).isEqualTo(CallStatus.COMPLETED);
        assertThat(ev.getDurationSeconds()).isNull();
        assertThat(xml).isEqualTo(HANGUP);
    }

    @Test
    void missedCallbackIsLabelledAndHangsUpWithoutAMessage() {
        String xml = controller.dialNext(CORR, null, null, null, dialResult("no-answer", null)).getBody();

        assertThat(appliedEvent().getStatus()).isEqualTo(CallStatus.NO_ANSWER);
        assertThat(xml).isEqualTo(HANGUP);
    }

    @Test
    void busyCounsellorIsLabelledBusy() {
        controller.dialNext(CORR, null, null, null, dialResult("busy", null));

        assertThat(appliedEvent().getStatus()).isEqualTo(CallStatus.BUSY);
    }

    /** An IVR DIAL node with no fallback still tells the caller the team will call back. */
    @Test
    void ivrNodeWithoutFallbackKeepsItsMessage() {
        String xml = controller.dialNext(CORR, "node-1", null, null, dialResult("no-answer", null)).getBody();

        verify(callLogService).applyEvent(any(TelephonyCallLog.class), any(NormalizedCallEvent.class));
        verify(ivrMenuService).getNode(eq("node-1"));
        assertThat(xml).contains("<Speak>Sorry, no one is available right now.");
    }
}
