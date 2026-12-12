package vacademy.io.admin_core_service.features.telephony.providers.plivo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.admin_core_service.features.telephony.core.CallLogService;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * AI-call handoff to a human, tried number by number. Call a6515d47 (2026-12-07): the
 * only handoff number rejected the call, and the caller was dropped with Plivo's
 * "Invalid Action XML" because the Dial action pointed at the JSON status webhook.
 */
@ExtendWith(MockitoExtension.class)
class PlivoAiHandoffFallbackTest {

    private static final String CORR = "a6515d47-3951-4ac5-a368-16535700b202";

    @Mock private TelephonyCallLogRepository callLogRepo;
    @Mock private TelephonyConfigCache configCache;
    @Mock private CallLogService callLogService;
    @InjectMocks private PlivoCallbackController controller;

    private TelephonyCallLog row;

    @BeforeEach
    void setUp() {
        row = new TelephonyCallLog();
        row.setId(CORR);
        row.setInstituteId("inst-1");
        row.setProviderType(ProviderType.VACADEMY_AI);
        row.setCallerId("+918035374489");
        lenient().when(callLogRepo.findById(CORR)).thenReturn(Optional.of(row));
        // Null webhook token = open mode, as on an institute that configured none.
        lenient().when(configCache.forCallProvider(any(), any())).thenReturn(Optional.of(
                TelephonyConfigCache.Resolved.builder().enabledNumbers(List.of()).build()));
    }

    private void targets(String json) {
        row.setAiHandoffTarget(json);
    }

    private static MockHttpServletRequest dialResult(String dialStatus, String blegSecs) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addParameter("DialStatus", dialStatus);
        if (blegSecs != null) req.addParameter("DialBLegDuration", blegSecs);
        return req;
    }

    @Test
    void aiNextDialsTheFirstNumberWithAnXmlActionThatCarriesTheIndex() {
        targets("{\"number\":\"+919993336616\",\"numbers\":[\"+919993336616\",\"9876543210\"]}");

        String xml = controller.aiNext(CORR, null).getBody();

        assertThat(xml).contains("<Number>919993336616</Number>")
                .doesNotContain("9876543210")
                .contains("/plivo/ai-handoff-next?corr=" + CORR + "&amp;idx=0")
                .contains("timeout=\"25\"")
                // The JSON status webhook is only the live-status callback now, never the action.
                .doesNotContain("plivoEvent=dial_action");
    }

    @Test
    void aRejectedFirstNumberRingsTheSecond() {
        targets("{\"number\":\"+919993336616\",\"numbers\":[\"+919993336616\",\"9876543210\"]}");

        String xml = controller.aiHandoffNext(CORR, "0", null, dialResult("busy", "0")).getBody();

        // The bare national number gets its country code from PlivoNumbers.dial.
        assertThat(xml).contains("<Number>919876543210</Number>")
                .contains("&amp;idx=1");
    }

    @Test
    void noAnswerIsNotMistakenForAnAnswer() {
        targets("{\"numbers\":[\"+919993336616\",\"+919876543210\"]}");

        String xml = controller.aiHandoffNext(CORR, "0", null, dialResult("no-answer", null)).getBody();

        assertThat(xml).contains("<Number>919876543210</Number>");
    }

    @Test
    void whenEveryNumberIsMissedTheCallerHearsACallbackLineNotASilentDrop() {
        targets("{\"numbers\":[\"+919993336616\",\"+919876543210\"]}");

        String xml = controller.aiHandoffNext(CORR, "1", null, dialResult("busy", "0")).getBody();

        assertThat(xml).contains("<Speak>").contains("call you back").contains("<Hangup/>")
                .doesNotContain("<Dial");
    }

    @Test
    void anAnsweredHandoffEndsWithoutRingingAnyoneElseOrTouchingTheCallLog() {
        targets("{\"numbers\":[\"+919993336616\",\"+919876543210\"]}");

        String xml = controller.aiHandoffNext(CORR, "0", null, dialResult("completed", "42")).getBody();

        assertThat(xml).contains("<Hangup/>").doesNotContain("<Dial");
        // The row is the AI conversation, already COMPLETED and billed on its own.
        verifyNoInteractions(callLogService);
    }

    @Test
    void aMissedHandoffNeverRelabelsTheAiCall() {
        targets("{\"numbers\":[\"+919993336616\"]}");

        controller.aiHandoffNext(CORR, "0", null, dialResult("busy", "0"));

        verifyNoInteractions(callLogService);
    }

    @Test
    void aRowWrittenBeforeFallbacksIsReadAsOneNumber() {
        assertThat(PlivoCallbackController.parseHandoffNumbers("{\"number\":\"+919993336616\"}"))
                .containsExactly("+919993336616");
        targets("{\"number\":\"+919993336616\"}");

        String xml = controller.aiHandoffNext(CORR, "0", null, dialResult("busy", "0")).getBody();

        assertThat(xml).contains("call you back");
    }

    @Test
    void parseHandoffNumbersKeepsOrderAndDropsBlanksAndDuplicates() {
        assertThat(PlivoCallbackController.parseHandoffNumbers(
                "{\"number\":\"+911\",\"numbers\":[\"+911\",\" \",\"+912\",\"+911\",\"+913\"]}"))
                .containsExactly("+911", "+912", "+913");
        assertThat(PlivoCallbackController.parseHandoffNumbers(null)).isEmpty();
        assertThat(PlivoCallbackController.parseHandoffNumbers("not json")).isEmpty();
    }
}
