package vacademy.io.admin_core_service.features.telephony.queue;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Kashi, 2026-12-21: the provider ran out of balance and every waiting lead spent its retries. */
class AiCallQueueProviderBalanceTest {

    @Test
    void theProvidersOutOfBalanceReplyIsRecognised() {
        assertTrue(AiCallQueueDrainJob.isProviderOutOfBalance(
                "AI call failed: 402 Payment Required: \"{\n  \"api_id\": \"x\",\n  \"error\": \"Insufficient balance\"\n}\n\""));
        assertTrue(AiCallQueueDrainJob.isProviderOutOfBalance("Insufficient Balance"));
        assertTrue(AiCallQueueDrainJob.isProviderOutOfBalance("402 Payment Required"));
    }

    @Test
    void ordinaryFailuresStillCountAsFailedDials() {
        assertFalse(AiCallQueueDrainJob.isProviderOutOfBalance(null));
        assertFalse(AiCallQueueDrainJob.isProviderOutOfBalance("Invalid Destination Address"));
        assertFalse(AiCallQueueDrainJob.isProviderOutOfBalance("The provider refused the call."));
        assertFalse(AiCallQueueDrainJob.isProviderOutOfBalance("AI call failed: 503 Service Unavailable"));
    }
}
