package vacademy.io.notification_service.features.send.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UnifiedSendPushThresholdTest {
    @Test
    void pushIsQueuedForMoreThanAHandfulOfPeopleAndOtherChannelsAreUnchanged() {
        assertEquals(10, UnifiedSendService.syncThreshold("push"));
        assertEquals(10, UnifiedSendService.syncThreshold("SYSTEM_ALERT"));
        assertEquals(100, UnifiedSendService.syncThreshold("EMAIL"));
        assertEquals(100, UnifiedSendService.syncThreshold("WHATSAPP"));
    }
}
