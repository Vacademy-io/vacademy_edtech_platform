package vacademy.io.admin_core_service.features.telephony.providers.plivo;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundEnvelope;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The no-IVR inbound {@code <Dial>} callbackUrl ({@code plivoEvent=inbound_dial_callback}).
 * Its hangup event is the only one Plivo sends DialBLegDuration with, so it is what bills an
 * answered inbound call. The outbound bridge's {@code dial_callback} must stay as it was:
 * its billed duration comes from the a-leg hangup.
 */
class PlivoInboundDialCallbackTest {

    private final PlivoCallWebhookHandler handler = new PlivoCallWebhookHandler();

    private NormalizedCallEvent parse(String... kv) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("corr", "c1");
        for (int i = 0; i < kv.length; i += 2) p.put(kv[i], kv[i + 1]);
        return handler.parse(InboundEnvelope.builder().params(p).build());
    }

    @Test
    void hangupOfAnAnsweredLegCarriesTheTalkTime() {
        NormalizedCallEvent ev = parse("plivoEvent", "inbound_dial_callback", "DialAction", "hangup",
                "DialBLegDuration", "42", "DialBLegBillDuration", "60",
                "DialBLegHangupCauseName", "Normal Hangup", "CallStatus", "in-progress");

        assertThat(ev.getStatus()).isEqualTo(CallStatus.COMPLETED);
        assertThat(ev.getDurationSeconds()).isEqualTo(42);
        assertThat(ev.getTerminationReason()).isEqualTo("Normal Hangup");
    }

    /** A leg that never connected has no talk time; /dial-next labels the miss. */
    @Test
    void hangupWithoutTalkTimeChangesNoStatus() {
        NormalizedCallEvent ev = parse("plivoEvent", "inbound_dial_callback", "DialAction", "hangup",
                "DialBLegDuration", "0", "DialBLegHangupCauseName", "No Answer");

        assertThat(ev.getStatus()).isNull();
        assertThat(ev.getDurationSeconds()).isNull();
        // Plivo's readable name, as the Call Log and the public inbound-call API show it.
        assertThat(ev.getTerminationReason()).isEqualTo("No Answer");
    }

    @Test
    void answerMovesTheCallToInProgressWithNoEndReason() {
        NormalizedCallEvent ev = parse("plivoEvent", "inbound_dial_callback", "DialAction", "answer",
                "DialBLegStatus", "answer", "CallStatus", "in-progress");

        assertThat(ev.getStatus()).isEqualTo(CallStatus.IN_PROGRESS);
        assertThat(ev.getDurationSeconds()).isNull();
        assertThat(ev.getTerminationReason()).isNull();
    }

    /** The explicit hint wins over a CallStatus that merely mentions ringing. */
    @Test
    void ringingCallStatusIsNotReadAsTheCounsellorRinging() {
        NormalizedCallEvent ev = parse("plivoEvent", "inbound_dial_callback", "DialAction", "answer",
                "CallStatus", "ringing");

        assertThat(ev.getStatus()).isEqualTo(CallStatus.IN_PROGRESS);
    }

    // ---- unchanged paths

    @Test
    void outboundBridgeDialCallbackHangupStillWritesNoDuration() {
        NormalizedCallEvent ev = parse("plivoEvent", "dial_callback", "DialAction", "hangup",
                "DialBLegStatus", "hangup", "DialBLegDuration", "42");

        assertThat(ev.getStatus()).isNull();
        assertThat(ev.getDurationSeconds()).isNull();
    }

    @Test
    void outboundHangupStillBillsTheCallDuration() {
        NormalizedCallEvent ev = parse("plivoEvent", "hangup", "CallStatus", "completed",
                "Duration", "60", "HangupCauseName", "Normal Hangup");

        assertThat(ev.getStatus()).isEqualTo(CallStatus.COMPLETED);
        assertThat(ev.getDurationSeconds()).isEqualTo(60);
        assertThat(ev.getTerminationReason()).isEqualTo("Normal Hangup");
    }
}
