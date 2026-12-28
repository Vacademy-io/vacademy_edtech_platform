package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import vacademy.io.notification_service.features.email_billing.EmailBillingClass;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** A mail with a login while no switch is set: what leaves, what is stored and what is counted. */
class LoginMailRowTest {

    @ParameterizedTest
    @EnumSource
    @DisplayName("the row holds the mail as it went out")
    void theRowHoldsTheMailAsItWentOut(LoginMail kind) throws Exception {
        MailRig rig = new MailRig();

        assertEquals("SENT", rig.send(kind.request));

        assertEquals(1, rig.sent.size());
        assertEquals(kind.text, rig.sent.get(0).text());
        assertTrue(rig.sent.get(0).message().contains("Subject: " + kind.subject));
        assertEquals(kind == LoginMail.ENROLMENT, rig.sent.get(0).message().contains("Bcc: " + MailRig.OFFICE));
        assertEquals(kind.row(kind.text), rig.row());
        assertTrue(rig.row().toString().contains(LoginMail.PASSWORD));
        verify(rig.usage).recordSent(MailRig.INST, kind.billed, kind == LoginMail.ENROLMENT ? 2 : 1);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("on a day that is full it waits, unless it has a file with it")
    void onAFullDayItWaits(LoginMail kind) throws Exception {
        MailRig rig = new MailRig().oneMailADay(true);

        String status = rig.send(kind.request);

        // Engine mail is not queued at the cap (Q3): the engine reschedules it itself.
        assertEquals(kind == LoginMail.PARTNER_WELCOME ? "SENT" : kind == LoginMail.ENGAGEMENT ? "CAPPED" : "DEFERRED", status);
        assertEquals(kind == LoginMail.PARTNER_WELCOME ? 1 : 0, rig.sent.size());
        assertEquals(rig.sent.size(), rig.rows.size());
    }

    @Test
    @DisplayName("the files of the mail are stored beside its row")
    void theFilesAreStoredBesideTheRow() throws Exception {
        MailRig rig = new MailRig();
        rig.send(LoginMail.PARTNER_WELCOME.request);
        verify(rig.files).save(any(), ArgumentMatchers.<Map<String, byte[]>>argThat(
                files -> files.keySet().equals(java.util.Set.of("certificate.pdf"))));
    }

    @Test
    @DisplayName("a staff member's login: a note in the row, and the mail never waits")
    void aStaffMembersLogin() throws Exception {
        MailRig rig = new MailRig().oneMailADay(true);
        String request = LoginMail.WELCOME.request.replace("\"source\"", "\"confidential\":true,\"source\"");

        assertEquals("SENT", rig.send(request));

        assertEquals(List.of(LoginMail.WELCOME.text), rig.sent.stream().map(MailRig.Sent::text).toList());
        Map<String, Object> row = LoginMail.WELCOME.row("<p>This email contained login details. Its text is not kept.</p>");
        row.put("senderBusinessChannelId", "school@example.com");
        assertEquals(row, rig.row());
        verify(rig.usage).recordSent(MailRig.INST, EmailBillingClass.FREE, 1);
        verify(rig.usage, never()).recordSent(any(), eq(EmailBillingClass.BILLABLE), ArgumentMatchers.anyInt());
    }
}
