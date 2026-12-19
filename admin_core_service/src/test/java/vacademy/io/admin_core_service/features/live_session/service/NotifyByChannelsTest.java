package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionByIdResponseDTO;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotifyByChannelsTest {

    @Test
    @DisplayName("A multi-channel row keeps every tick when the class is reopened")
    void multiChannelRowKeepsAllTicks() {
        GetSessionByIdResponseDTO.NotifyBy notifyBy =
                GetSessionByIdService.notifyByFromChannels("EMAIL,WHATSAPP,PUSH_NOTIFICATION");
        assertTrue(notifyBy.isMail());
        assertTrue(notifyBy.isWhatsapp());
        assertTrue(notifyBy.isPushNotification());
        assertFalse(notifyBy.isSystemNotification());
    }

    @Test
    @DisplayName("Legacy single values and BOTH still read as before")
    void legacyValues() {
        assertTrue(GetSessionByIdService.notifyByFromChannels("EMAIL").isMail());
        assertFalse(GetSessionByIdService.notifyByFromChannels("EMAIL").isWhatsapp());
        GetSessionByIdResponseDTO.NotifyBy both = GetSessionByIdService.notifyByFromChannels("BOTH");
        assertTrue(both.isMail());
        assertTrue(both.isWhatsapp());
        assertFalse(GetSessionByIdService.notifyByFromChannels(null).isMail());
    }
}
