package vacademy.io.admin_core_service.features.telephony.queue;

import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A call whose final webhook never arrived must stop reading as on a call once it is older
 * than the stuck-call grace, the same moment it stops holding a capacity slot.
 */
class AiCallQueueDirectoryLiveTest {

    private static final Instant NOW = Instant.parse("2026-12-07T08:00:00Z");
    private static final Timestamp LIVE_SINCE = Timestamp.from(NOW.minus(Duration.ofMinutes(12)));

    private static Timestamp ago(Duration d) {
        return Timestamp.from(NOW.minus(d));
    }

    @Test
    void anOpenCallInsideTheGraceIsLive() {
        assertTrue(AiCallQueueDirectory.isLive("QUEUED", ago(Duration.ofMinutes(2)), LIVE_SINCE));
        assertTrue(AiCallQueueDirectory.isLive("IN_PROGRESS", ago(Duration.ofMinutes(11)), LIVE_SINCE));
    }

    @Test
    void anOpenCallOlderThanTheGraceLostItsWebhookAndIsNotLive() {
        // Kashi, 2026-12-04: still QUEUED three days later, shown as On call at the top of the queue.
        assertFalse(AiCallQueueDirectory.isLive("QUEUED", ago(Duration.ofDays(3)), LIVE_SINCE));
        assertFalse(AiCallQueueDirectory.isLive("IN_PROGRESS", ago(Duration.ofMinutes(13)), LIVE_SINCE));
    }

    @Test
    void aFinishedCallIsNeverLive() {
        assertFalse(AiCallQueueDirectory.isLive("COMPLETED", ago(Duration.ofMinutes(1)), LIVE_SINCE));
        assertFalse(AiCallQueueDirectory.isLive("NO_ANSWER", ago(Duration.ofSeconds(5)), LIVE_SINCE));
    }

    @Test
    void withoutATimeToJudgeByAnOpenCallStaysLive() {
        assertTrue(AiCallQueueDirectory.isLive("QUEUED", null, LIVE_SINCE));
        assertTrue(AiCallQueueDirectory.isLive("QUEUED", ago(Duration.ofDays(3)), null));
    }
}
