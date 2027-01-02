package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D3: an interested reply goes to a counsellor (EngagementInterestHandover). */
class EngagementInterestHandoverTest {

    @Test
    void realRepliesThatWaitedInTheInboxShowInterest() {
        // Two cold-email replies of 2026-12-23 that waited as inbox tasks for 15 hours.
        assertTrue(EngagementReplyResponder.showsInterest("Hi Shreyash, Thank you for your email. Could you please "
                + "share your brochure and featured link so that I can evaluate them?"));
        assertTrue(EngagementReplyResponder.showsInterest("Hi, Will you please contact me on my cell no? "
                + "Pradeep Bapat 9820530065"));
    }

    @Test
    void pricingQuestionsAreInterestButDisputesAreNot() {
        assertTrue(EngagementReplyResponder.showsInterest("please share your pricing"));
        assertTrue(EngagementReplyResponder.showsInterest("fees kitna hai?"));
        assertTrue(EngagementReplyResponder.showsInterest("Interested, send details"));
        assertTrue(EngagementReplyResponder.showsInterest("demo chahiye"));
        assertFalse(EngagementReplyResponder.showsInterest("I want a refund"));
        assertFalse(EngagementReplyResponder.showsInterest("this is a scam"));
    }

    @Test
    void aStopOrAPlainNoIsNeverInterest() {
        assertFalse(EngagementReplyResponder.showsInterest("not interested"));
        assertFalse(EngagementReplyResponder.showsInterest("Not interested, please remove me"));
        assertFalse(EngagementReplyResponder.showsInterest("stop"));
        assertFalse(EngagementReplyResponder.showsInterest("don't call me, send details on email"));
        assertFalse(EngagementReplyResponder.showsInterest("ok thanks"));
        assertFalse(EngagementReplyResponder.showsInterest(null));
    }

    @Test
    void theSettingIsReadFromTheChannels() {
        EngagementEngine e = new EngagementEngine();
        e.setChannels("{\"exitOnMeetingBooked\":true,\"interestedListId\":\" aud-1 \"}");
        assertEquals("aud-1", EngagementInterestHandover.interestedListId(e));
        e.setChannels("{\"interestedListId\":\"\"}");
        assertNull(EngagementInterestHandover.interestedListId(e));
        e.setChannels("not json");
        assertNull(EngagementInterestHandover.interestedListId(e));
        assertNull(EngagementInterestHandover.interestedListId(null));
    }

    @Test
    void theAlertSaysWhereTheLeadWent() {
        assertEquals("Moved to \"Interested Leads\" and assigned to Nikita; the engine has stopped contacting them.",
                EngagementInterestHandover.describe(
                        new AudienceService.InterestHandover(true, "u1", "Nikita", "Interested Leads", null)));
        assertEquals("", EngagementInterestHandover.describe(null));
    }
}
