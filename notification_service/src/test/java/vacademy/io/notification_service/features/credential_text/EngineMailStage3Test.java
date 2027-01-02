package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.email_sending_controls.repository.DeferredEmailRepository;
import vacademy.io.notification_service.service.EngineReplyAddress;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Stage 3 on the real send path: engine mail at the sender's daily cap (Q3), and its Reply-To (D1). */
class EngineMailStage3Test {

    private static String request(String source) {
        return """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"lead@example.com","userId":"u1"}],
                 "options":{"emailSubject":"A seat is open","emailBody":"<p>Hello</p>","source":"%s",
                            "sourceId":"action-1"}}""".formatted(source);
    }

    @Test
    @DisplayName("Q3: engine mail at the sender's cap is CAPPED and not queued; other mail still waits in the queue")
    void engineMailIsNotQueued() throws Exception {
        DeferredEmailRepository waiting = mock(DeferredEmailRepository.class);
        MailRig rig = new MailRig(waiting, mock(BlockedEmailStore.class)).oneMailADay(true);

        assertEquals("CAPPED", rig.send(request("ENGAGEMENT_ENGINE")));
        assertEquals(List.of(), rig.sent);
        verify(waiting, never()).save(any());

        assertEquals("DEFERRED", rig.send(request("WORKFLOW")));
        verify(waiting).save(any());
    }

    @Test
    @DisplayName("D1: with a reply domain, engine mail carries the institute's Reply-To; the From is unchanged")
    void replyTo() throws Exception {
        MailRig rig = new MailRig().oneMailADay(false);
        rig.mail.setEngineReplyAddress(new EngineReplyAddress("reply.example.com", "replies"));

        assertEquals("SENT", rig.send(request("ENGAGEMENT_ENGINE")));
        String message = rig.sent.get(0).message();
        assertTrue(message.contains("Reply-To: replies+inst-1@reply.example.com"), message);
        assertTrue(message.contains("From: School <school@example.com>"), message);
    }

    @Test
    @DisplayName("D1: other mail, and engine mail with no reply domain, has no Reply-To")
    void noReplyToOtherwise() throws Exception {
        MailRig on = new MailRig().oneMailADay(false);
        on.mail.setEngineReplyAddress(new EngineReplyAddress("reply.example.com", "replies"));
        assertEquals("SENT", on.send(request("WORKFLOW")));
        assertFalse(on.sent.get(0).message().contains("Reply-To:"));

        MailRig off = new MailRig().oneMailADay(false);
        off.mail.setEngineReplyAddress(new EngineReplyAddress("", "replies"));
        assertEquals("SENT", off.send(request("ENGAGEMENT_ENGINE")));
        assertFalse(off.sent.get(0).message().contains("Reply-To:"));
    }
}
