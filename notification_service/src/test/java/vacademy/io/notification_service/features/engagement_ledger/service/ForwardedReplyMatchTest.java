package vacademy.io.notification_service.features.engagement_ledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForwardedReplyMatchTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The real reply of 31 Dec 2026: the lead forwarded our email to a colleague, who answered it. */
    private static final String BODY = "Hello Shreyash,\r\nThis is regarding your email to Unsiec Publication.\r\n"
            + "We can schedule a Zoom meeting next week. Will 5th Jan 11:30 AM work for\r\nyou?\r\n\r\nThanks\r\n\r\n"
            + "On Thu, Dec 31, 2026 at 11:55 AM Unisec publication <\r\nsales@unisecpublication.com> wrote:\r\n\r\n"
            + "> ---------- Forwarded message ---------\r\n> From: Shreyash from Vacademy <shreyash@vacademy.ai>\r\n"
            + "> Date: Thu, 31 Dec 2026 at 11:00\r\n> Subject: A digital layer for your language series\r\n"
            + "> To: <sales@unisecpublication.com>\r\n";

    @Test
    @DisplayName("the topic drops Re:/Fwd: prefixes, case and extra spaces")
    void topic() {
        assertEquals("a digital layer for your language series",
                ForwardedReplyMatch.topic("Re: Fwd:  A digital   layer for your language series"));
        assertEquals("", ForwardedReplyMatch.topic("RE: "));
        assertEquals("", ForwardedReplyMatch.topic(null));
    }

    @Test
    @DisplayName("the quoted addresses leave out the writer and our own mailbox")
    void quotedAddresses() {
        List<String> a = ForwardedReplyMatch.quotedAddresses(BODY, "President@prayatnaeducationalsociety.com",
                "shreyash@vacademy.ai");
        assertEquals(List.of("sales@unisecpublication.com"), a);
        assertTrue(ForwardedReplyMatch.quotedAddresses(null, "x@y.com", null).isEmpty());
        assertEquals(List.of("Sales@Unisec.com", "sales@unisec.com"),
                ForwardedReplyMatch.quotedAddresses("To: Sales@Unisec.com.", "x@y.com", null));
    }

    @Test
    @DisplayName("the newest engine email with the reply's subject is the one answered; another subject is not")
    void pick() {
        List<ForwardedReplyMatch.Sent> sent = List.of(
                new ForwardedReplyMatch.Sent("act-new", "{\"subject\":\"A digital layer for your language series\"}"),
                new ForwardedReplyMatch.Sent("act-old", "{\"subject\":\"Your books as digital courses and tests\"}"));
        String topic = ForwardedReplyMatch.topic("Re: A digital layer for your language series");
        assertEquals("act-new", ForwardedReplyMatch.pick(sent, topic, JSON));
        assertEquals("act-old", ForwardedReplyMatch.pick(sent,
                ForwardedReplyMatch.topic("FW: Your books as digital courses and tests"), JSON));
        assertNull(ForwardedReplyMatch.pick(sent, ForwardedReplyMatch.topic("Re: something else"), JSON));
        assertNull(ForwardedReplyMatch.pick(List.of(new ForwardedReplyMatch.Sent("a", "not json")), topic, JSON));
        assertFalse(ForwardedReplyMatch.pick(sent, "", JSON) != null);
    }
}
