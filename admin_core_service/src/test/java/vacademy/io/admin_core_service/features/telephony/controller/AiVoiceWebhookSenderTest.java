package vacademy.io.admin_core_service.features.telephony.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import vacademy.io.admin_core_service.features.telephony.core.AiCallOutcomeProcessor;
import vacademy.io.admin_core_service.features.telephony.core.AiCallingConfigService;
import vacademy.io.admin_core_service.features.telephony.core.AiVoiceWebhookService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The end-of-call report webhook: which senders are accepted in log and enforce mode. */
class AiVoiceWebhookSenderTest {

    private static final String INSTITUTE = "inst-1";
    private static final String SECRET = "s3cret";

    private final AiVoiceWebhookService service = mock(AiVoiceWebhookService.class);
    private final AiCallOutcomeProcessor processor = mock(AiCallOutcomeProcessor.class);
    private final AiCallingConfigService config = mock(AiCallingConfigService.class);
    private final AiVoiceWebhookController controller =
            new AiVoiceWebhookController(service, processor, config);

    @BeforeEach
    void setUp() {
        when(service.ingest(anyString(), anyString(), anyString()))
                .thenReturn(new AiVoiceWebhookService.IngestResult(1, 0, 0, List.of("r1")));
    }

    private int post(String token, String header) {
        ResponseEntity<?> r = controller.generic("vacademy_ai", INSTITUTE, token, header, "{}");
        return r.getStatusCode().value();
    }

    @Test
    void logMode_noSecret_acceptsAsUnverified() {
        controller.mode = "log";
        assertEquals(200, post(null, null));
        verify(processor).process("r1", false);
    }

    @Test
    void logMode_globalSecret_missingTokenAcceptedAsUnverified_goodTokenVerified() {
        controller.mode = "log";
        when(config.getEffectiveWebhookSecret(INSTITUTE)).thenReturn(SECRET);
        assertEquals(200, post(null, null));
        verify(processor).process("r1", false);
        assertEquals(200, post(SECRET, null));
        assertEquals(200, post(null, SECRET));
        verify(processor, org.mockito.Mockito.times(2)).process("r1", true);
    }

    @Test
    void wrongTokenIsRefusedInEveryMode() {
        controller.mode = "log";
        when(config.getEffectiveWebhookSecret(INSTITUTE)).thenReturn(SECRET);
        assertEquals(401, post("nope", null));
        controller.mode = "enforce";
        assertEquals(401, post("nope", null));
        verify(service, never()).ingest(any(), any(), any());
    }

    @Test
    void ownSecret_missingTokenIsRefusedEvenInLogMode() {
        controller.mode = "log";
        when(config.getEffectiveWebhookSecret(INSTITUTE)).thenReturn(SECRET);
        when(config.hasOwnWebhookSecret(INSTITUTE)).thenReturn(true);
        assertEquals(401, post(null, null));
    }

    @Test
    void enforce_refusesUnsigned_acceptsGoodToken() {
        controller.mode = "enforce";
        assertEquals(401, post(null, null));
        when(config.getEffectiveWebhookSecret(INSTITUTE)).thenReturn(SECRET);
        assertEquals(401, post(null, null));
        assertEquals(200, post(SECRET, null));
    }
}
