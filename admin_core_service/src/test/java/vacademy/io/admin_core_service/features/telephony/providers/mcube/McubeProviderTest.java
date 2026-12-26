package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundEnvelope;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderSecrets;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** MCUBE adapter: payload parsing, status mapping, number formats, URL guard, API replies. */
class McubeProviderTest {

    /** The sample from MCUBE's Inbound API document. */
    private static final String DOC_SAMPLE = """
            {
                "starttime": "2023-10-12 11:49:57",
                "callid": "80889767291697091597",
                "emp_phone": "8767316316",
                "clicktocalldid": "8035053336",
                "callto": "7816999444",
                "dialstatus": "ANSWER",
                "filename": "https://s3.ap-south-1.amazonaws.com/app.mcube.com/recordings/2023/10/6011/87673163161697091597.wav",
                "direction": "inbound",
                "endtime": "2023-10-12 11:50:28",
                "disconnectedby": "Customer",
                "answeredtime": "00:00:04",
                "groupname": "Integration",
                "agentname": "Test"
            }""";

    private static InboundEnvelope env(String body, Map<String, String> params) {
        return InboundEnvelope.builder().headers(Map.of()).params(params).rawBody(body).build();
    }

    @Test
    void parsesTheDocumentedHangupEvent() {
        NormalizedCallEvent ev = new McubeCallWebhookHandler().parse(env(DOC_SAMPLE, Map.of()));
        assertThat(ev.getProviderCallId()).isEqualTo("80889767291697091597");
        assertThat(ev.getStatus()).isEqualTo(CallStatus.COMPLETED);
        assertThat(ev.isTerminal()).isTrue();
        assertThat(ev.getDurationSeconds()).isEqualTo(4);
        // IST wall clock → UTC instant.
        assertThat(ev.getStartTime().toInstant()).isEqualTo(Instant.parse("2023-10-12T06:19:57Z"));
        assertThat(ev.getEndTime().toInstant()).isEqualTo(Instant.parse("2023-10-12T06:20:28Z"));
        assertThat(ev.getRecordingUrl()).startsWith("https://s3.ap-south-1.amazonaws.com/app.mcube.com/");
        assertThat(ev.getTerminationReason()).isEqualTo("Customer hung up");
        assertThat(ev.getCorrelationId()).isNull();
    }

    @Test
    void onCallEventWithoutEndTimeIsLiveNotTerminal() {
        Map<String, String> f = new HashMap<>();
        f.put("callid", "1");
        f.put("starttime", "2026-12-09 10:00:00");
        f.put("dialstatus", "ANSWER");
        NormalizedCallEvent ev = McubeCallWebhookHandler.toEvent(f, null, null);
        assertThat(ev.getStatus()).isEqualTo(CallStatus.IN_PROGRESS);
        assertThat(ev.isTerminal()).isFalse();
        assertThat(ev.getRecordingUrl()).isNull();
    }

    @Test
    void mapsEveryDocumentedDialStatus() {
        assertThat(McubeCallWebhookHandler.terminal("ANSWER")).isEqualTo(CallStatus.COMPLETED);
        assertThat(McubeCallWebhookHandler.terminal("CANCEL")).isEqualTo(CallStatus.CANCELLED);
        assertThat(McubeCallWebhookHandler.terminal("Executive Busy")).isEqualTo(CallStatus.BUSY);
        assertThat(McubeCallWebhookHandler.terminal("Busy")).isEqualTo(CallStatus.BUSY);
        assertThat(McubeCallWebhookHandler.terminal("NoAnswer")).isEqualTo(CallStatus.NO_ANSWER);
        assertThat(McubeCallWebhookHandler.terminal("something else")).isEqualTo(CallStatus.FAILED);
    }

    @Test
    void unansweredCallHasNoDurationAndNoRecordingCopy() {
        Map<String, String> f = new HashMap<>();
        f.put("callid", "2");
        f.put("starttime", "2026-12-09 10:00:00");
        f.put("endtime", "2026-12-09 10:00:30");
        f.put("dialstatus", "NoAnswer");
        f.put("answeredtime", "00:00:00");
        NormalizedCallEvent ev = McubeCallWebhookHandler.toEvent(f, null, null);
        assertThat(ev.getStatus()).isEqualTo(CallStatus.NO_ANSWER);
        assertThat(ev.getDurationSeconds()).isNull();
        assertThat(ev.getTerminationReason()).isEqualTo("NoAnswer");
    }

    @Test
    void correlationComesFromCorrParamElseRefid() {
        Map<String, String> f = new HashMap<>(Map.of("callid", "3", "refid", "row-from-refid"));
        assertThat(McubeCallWebhookHandler.toEvent(f, "row-from-url", null).getCorrelationId())
                .isEqualTo("row-from-url");
        assertThat(McubeCallWebhookHandler.toEvent(f, null, null).getCorrelationId())
                .isEqualTo("row-from-refid");
    }

    @Test
    void formEncodedFieldsAreReadToo() {
        Map<String, String> params = new HashMap<>();
        params.put("callid", "4");
        params.put("dialstatus", "Busy");
        params.put("endtime", "2026-12-09 10:00:30");
        params.put("key", "secret-must-not-be-kept");
        Map<String, String> f = McubeCallWebhookHandler.fields(env(null, params));
        assertThat(f).doesNotContainKey("key");
        assertThat(McubeCallWebhookHandler.toEvent(f, null, null).getStatus()).isEqualTo(CallStatus.BUSY);
    }

    @Test
    void verifyNeedsTheSecretUnlessTheCallbackCarriesOurCallId() {
        McubeCallWebhookHandler h = new McubeCallWebhookHandler();
        ProviderSecrets s = ProviderSecrets.builder().secrets(Map.of("webhookSecret", "s3cret")).build();
        assertThat(h.verify(env(null, Map.of("key", "s3cret")), s)).isTrue();
        assertThat(h.verify(env(null, Map.of("key", "wrong")), s)).isFalse();
        assertThat(h.verify(env(null, Map.of()), s)).isFalse();
        assertThat(h.verify(env(null, Map.of("corr", "9b2f-uuid")), s)).isTrue();
    }

    @Test
    void numbersGoToMcubeAsTenDigits() {
        assertThat(McubeNumbers.dialable("+91 98765 43210")).isEqualTo("9876543210");
        assertThat(McubeNumbers.dialable("09876543210")).isEqualTo("9876543210");
        assertThat(McubeNumbers.dialable("9876543210.0")).isEqualTo("9876543210");
        assertThat(McubeNumbers.dialable("+14155550100")).isEqualTo("14155550100");
        assertThat(McubeNumbers.dialable("")).isNull();
        assertThat(McubeNumbers.last10("+91-98765-43210")).isEqualTo("9876543210");
        assertThat(McubeNumbers.last10("12345")).isNull();
    }

    @Test
    void recordingsAreOnlyFetchedFromMcubeHosts() {
        assertThat(McubeRecordingFetcher.isMcubeRecordingUrl(
                "https://s3.ap-south-1.amazonaws.com/app.mcube.com/recordings/2023/10/1.wav")).isTrue();
        assertThat(McubeRecordingFetcher.isMcubeRecordingUrl(
                "https://app.mcube.com.s3.ap-south-1.amazonaws.com/recordings/1.wav")).isTrue();
        assertThat(McubeRecordingFetcher.isMcubeRecordingUrl("https://recordings.mcube.com/1.wav")).isTrue();
        assertThat(McubeRecordingFetcher.isMcubeRecordingUrl(
                "https://s3.ap-south-1.amazonaws.com/someone-else/1.wav")).isFalse();
        assertThat(McubeRecordingFetcher.isMcubeRecordingUrl("http://s3.amazonaws.com/app.mcube.com/1.wav")).isFalse();
        assertThat(McubeRecordingFetcher.isMcubeRecordingUrl("https://169.254.169.254/latest")).isFalse();
        assertThat(McubeRecordingFetcher.isMcubeRecordingUrl("https://evilmcube.com/1.wav")).isFalse();
    }

    @Test
    void apiRepliesAsProbedOnTheLiveApi() {
        assertThat(McubeHttpClient.parseCallId(
                "{\"status\":\"succ\",\"msg\":\"Call Initiated Sucessfully\",\"callid\":\"62059193111709118101\"}"))
                .isEqualTo("62059193111709118101");
        assertThatThrownBy(() -> McubeHttpClient.parseCallId(
                "{\"status\":false,\"msg\":\"Invalid Request or Executive is not opted for Outbound Calls or agent is in oncall\"}"))
                .isInstanceOf(VacademyException.class)
                .hasMessageContaining("not opted for Outbound");
        assertThatThrownBy(() -> McubeHttpClient.parseCallId(""))
                .hasMessageContaining("unauthorized");
    }

    @Test
    void outboundErrorsBecomeReadableMessages() {
        McubeOutboundCallInitiator i = new McubeOutboundCallInitiator();
        assertThat(i.translateError(new VacademyException(
                "MCUBE: Invalid Request or Executive is not opted for Outbound Calls or agent is in oncall"))
                .getUserMessage()).contains("not an MCUBE agent");
        assertThat(i.translateError(new VacademyException("MCUBE rejected the API token (unauthorized)"))
                .getUserMessage()).contains("API token");
    }
}
