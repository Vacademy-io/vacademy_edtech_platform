package vacademy.io.notification_service.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Q1: the engagement engine's own outreach carries unsubscribe and honours the institute list. */
class EngineOutreachUnsubscribeTest {

    @Test
    void engineOutreachNeedsUnsubscribe() {
        assertTrue(EmailService.isEngineOutreach("ENGAGEMENT_ENGINE", null));
        assertTrue(EmailService.isEngineOutreach("ENGAGEMENT_ENGINE", " "));
    }

    @Test
    void anAnswerToTheirEmailDoesNot() {
        assertFalse(EmailService.isEngineOutreach("ENGAGEMENT_ENGINE", "<abc@mail.example.com>"));
    }

    @Test
    void otherSendersKeepTheirType() {
        assertFalse(EmailService.isEngineOutreach("ENGAGEMENT_TEAM_ALERT", null));
        assertFalse(EmailService.isEngineOutreach("WORKFLOW", null));
        assertFalse(EmailService.isEngineOutreach(null, null));
    }
}
