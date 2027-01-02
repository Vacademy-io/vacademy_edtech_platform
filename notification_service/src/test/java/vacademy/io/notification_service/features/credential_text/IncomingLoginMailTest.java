package vacademy.io.notification_service.features.credential_text;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.S3Object;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.bounced_emails.service.BounceNoticeRecipients;
import vacademy.io.notification_service.features.bounced_emails.service.BouncedEmailService;
import vacademy.io.notification_service.features.email_inbox.service.InboundEmailContentService;
import vacademy.io.notification_service.features.notification_log.entity.EmailAddressMapping;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.EmailAddressMappingRepository;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.service.InboundEmailService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A mail that comes in and quotes a login mail, or is a copy of one: with {@code credential-mails.text=drop}
 * staff read all of it but the password, in the stored text and in its own layout.
 */
class IncomingLoginMailTest {

    private static final String NOT_KEPT = "[not kept]";
    private static final String OFFICE = "office@example.com";
    private static final String LEARNER = "learner@example.com";

    private final AmazonS3 s3 = mock(AmazonS3.class);
    private final NotificationLogRepository logs = mock(NotificationLogRepository.class);
    private final EmailAddressMappingRepository mailboxes = mock(EmailAddressMappingRepository.class);
    private final BouncedEmailService bounced = mock(BouncedEmailService.class);
    private final List<NotificationLog> rows = new ArrayList<>();

    @BeforeEach
    void anInstituteWithAMailbox() {
        EmailAddressMapping office = new EmailAddressMapping();
        office.setInstituteId(MailRig.INST);
        office.setEmailAddress(OFFICE);
        when(mailboxes.findAllByEmailAddressIgnoreCaseAndIsActiveTrue(OFFICE)).thenReturn(List.of(office));
        when(logs.save(any(NotificationLog.class))).thenAnswer(inv -> {
            rows.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
    }

    /** A mail with a plain and an HTML text, or with one of them. */
    private static byte[] mail(String from, String to, String cc, String subject, String plain, String html)
            throws Exception {
        MimeMessage mail = new MimeMessage(Session.getInstance(new Properties()));
        mail.setFrom(new InternetAddress(from));
        mail.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
        if (cc != null) mail.setRecipient(Message.RecipientType.CC, new InternetAddress(cc));
        mail.setSubject(subject, "UTF-8");
        MimeMultipart texts = new MimeMultipart("alternative");
        if (plain != null) {
            MimeBodyPart part = new MimeBodyPart();
            part.setText(plain, "UTF-8", "plain");
            texts.addBodyPart(part);
        }
        if (html != null) {
            MimeBodyPart part = new MimeBodyPart();
            part.setText(html, "UTF-8", "html");
            texts.addBodyPart(part);
        }
        mail.setContent(texts);
        return bytes(mail);
    }

    /** A mail that has another one in it as a part: "report" for a bounce, "mixed" for one that is forwarded. */
    private static byte[] mailWith(byte[] inner, String kind) throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeBodyPart note = new MimeBodyPart();
        note.setText("See below", "UTF-8");
        MimeBodyPart part = new MimeBodyPart();
        part.setContent(new MimeMessage(session, new ByteArrayInputStream(inner)), "message/rfc822");
        MimeMessage mail = new MimeMessage(session);
        mail.setFrom(new InternetAddress(LEARNER));
        mail.setRecipient(Message.RecipientType.TO, new InternetAddress(OFFICE));
        mail.setContent(new MimeMultipart(kind, note, part));
        return bytes(mail);
    }

    private static byte[] bytes(MimeMessage mail) throws Exception {
        mail.saveChanges();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        mail.writeTo(out);
        return out.toByteArray();
    }

    private void inStorage(byte[] mail) {
        when(s3.getObject(anyString(), eq("in-1"))).thenAnswer(inv -> {
            S3Object object = new S3Object();
            object.setObjectContent(new ByteArrayInputStream(mail));
            return object;
        });
    }

    /** The row the mail leaves. {@code value} null: the service as it is built without the switch. */
    private NotificationLog received(String value, byte[] mail) {
        inStorage(mail);
        InboundEmailService service = new InboundEmailService(s3, logs, mailboxes, MailRig.JSON);
        ReflectionTestUtils.setField(service, "bouncedEmailService", bounced);
        if (value != null) service.setCredentialMailText(new CredentialMailText(value));
        rows.clear();
        service.processInboundEmail("mails", "in-1");
        assertEquals(1, rows.size());
        assertEquals("INBOUND_EMAIL", rows.get(0).getNotificationType());
        assertEquals(MailRig.INST, rows.get(0).getInstituteId());
        return rows.get(0);
    }

    private InboundEmailContentService content(String value) {
        InboundEmailContentService content = new InboundEmailContentService(s3, logs, MailRig.JSON);
        ReflectionTestUtils.setField(content, "inboundBucket", "mails");
        if (value != null) content.setCredentialMailText(new CredentialMailText(value));
        return content;
    }

    /** What staff see when they open the mail in its own layout. */
    private String shown(String value, NotificationLog row) {
        return content(value).renderHtml(row).orElseThrow();
    }

    private static String textOf(NotificationLog row) throws Exception {
        return (String) ((Map<?, ?>) MailRig.row(row).get("messagePayload")).get("body");
    }

    /** The mail with drop: everything as with keep but for the password, in the row and on the screen. */
    private void onlyThePasswordIsLeftOut(byte[] mail, boolean hasHtml) throws Exception {
        NotificationLog without = received(null, mail);
        NotificationLog keep = received("keep", mail);
        assertEquals(MailRig.row(without), MailRig.row(keep));
        assertTrue(textOf(keep).contains(LoginMail.PASSWORD));

        NotificationLog drop = received("drop", mail);
        assertEquals(MailRig.JSON.writeValueAsString(MailRig.row(keep)).replace(LoginMail.PASSWORD, NOT_KEPT),
                MailRig.JSON.writeValueAsString(MailRig.row(drop)));
        assertFalse(MailRig.values(drop).toString().contains(LoginMail.PASSWORD));

        if (hasHtml) {
            String html = shown(null, keep);
            assertTrue(html.contains(LoginMail.PASSWORD));
            assertEquals(html, shown("keep", keep));
            assertEquals(html.replace(LoginMail.PASSWORD, NOT_KEPT), shown("drop", drop));
            // A mail that came in before the switch is shown the same way.
            assertEquals(html.replace(LoginMail.PASSWORD, NOT_KEPT), shown("drop", keep));
        }
    }

    @Test
    @DisplayName("a reply that quotes the login mail: staff read what the person wrote and the rest of the quote")
    void aReplyThatQuotesTheLoginMail() throws Exception {
        onlyThePasswordIsLeftOut(mail(LEARNER, OFFICE, null, "Re: Your login", """
                Hello, my password is not working. Please help.

                On Mon, 1 Jan 2026 at 10:00, School <office@example.com> wrote:
                > *Username:* name-1
                > *Password:* kestrel-42
                > Please change your password after first login.
                """, """
                <div dir="ltr">Hello, my password is not working. Please help.</div><br>
                <div class="gmail_quote"><blockquote style="margin:0 0 0 .8ex">
                <p style="margin:4px 0"><strong>Username:</strong> name-1</p>
                <p style="margin:4px 0"><strong>Password:</strong> <span class="x">kestrel-42</span></p>
                <p>Please change your password after first login.</p></blockquote></div>"""), true);
        assertTrue(textOf(rows.get(0)).startsWith("Hello, my password is not working. Please help."));
    }

    @Test
    @DisplayName("a reply without a plain text: the label and its value are told apart before the tags go")
    void aReplyInHtmlOnly() throws Exception {
        String html = """
                <p>Which of these do I use?</p>
                <table><tr><td class="label">Username</td><td>name-1</td></tr>
                <tr><td class="label">Password</td><td style="padding:4px">kestrel-42</td></tr></table>
                <p>Thank you</p>""";
        onlyThePasswordIsLeftOut(mail(LEARNER, OFFICE, null, "Re: Your login", null, html), true);
        assertEquals("Which of these do I use? Username name-1 Password [not kept] Thank you",
                textOf(received("drop", mail(LEARNER, OFFICE, null, "Re: Your login", null, html))));
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("the copy of a login mail that comes back to a mailbox of the institute, in every language")
    void aCopyThatComesBack(SampleMail sample) throws Exception {
        onlyThePasswordIsLeftOut(
                mail("school@example.com", LEARNER, OFFICE, "Welcome", null, sample.html(LoginMail.PASSWORD)), true);
        onlyThePasswordIsLeftOut(mail("school@example.com", LEARNER, OFFICE, "Welcome",
                sample.usernameLabel + " name-1\n" + sample.passwordLabel + " kestrel-42\n" + sample.note, null), false);
    }

    @Test
    @DisplayName("a subject that quotes the password is stored without it, in both places of the row")
    void aSubjectThatShowsThePassword() throws Exception {
        byte[] mail = mail(LEARNER, OFFICE, null, "Re: Your password: kestrel-42", "Password: kestrel-42", null);
        onlyThePasswordIsLeftOut(mail, false);
        Map<String, Object> row = MailRig.row(received("drop", mail));
        assertEquals("Re: Your password: [not kept]", row.get("body"));
        assertEquals("Re: Your password: [not kept]", ((Map<?, ?>) row.get("messagePayload")).get("subject"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<p>Class at 5? My <b>password</b> is not working.</p>",
            "<p>Meeting password: 1234</p><p>I forgot my password, please help</p>",
            "<p>I changed kestrel-42 to something else</p>"})
    @DisplayName("drop: a mail without the label of a password is stored and shown exactly as it came")
    void anotherMail(String html) throws Exception {
        String plain = html.replaceAll("<[^>]*>", " ").trim();
        for (byte[] mail : List.of(mail(LEARNER, OFFICE, null, "Hello", plain, html),
                mail(LEARNER, OFFICE, null, "Hello", null, html))) {
            NotificationLog without = received(null, mail);
            NotificationLog drop = received("drop", mail);
            assertEquals(MailRig.row(without), MailRig.row(drop));
            assertEquals(plain.replaceAll("\\s+", " "), textOf(drop).replaceAll("\\s+", " ").trim());
            assertEquals(html, shown("drop", drop));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"<", "<b", "< ", "<b> ", "&lt;", "password ", "Password: x<"})
    @DisplayName("a long HTML mail is stored and shown in a time that goes with its length, whatever it holds")
    void aLongMail(String part) throws Exception {
        byte[] mail = mail(LEARNER, OFFICE, null, "Hello", null,
                "<p>Password: kestrel-42</p>\n" + (part.repeat(20) + "\n").repeat(500_000 / (20 * part.length() + 1)));
        for (String value : List.of("keep", "drop")) {
            NotificationLog row = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
                NotificationLog stored = received(value, mail);
                shown(value, stored);
                return stored;
            });
            assertTrue(textOf(row).startsWith("Password: " + ("drop".equals(value) ? NOT_KEPT : LoginMail.PASSWORD)));
        }
    }

    @Test
    @DisplayName("drop: a bounce notice still blocks its address, whatever the returned mail says")
    void aBounceNotice() throws Exception {
        NotificationLog sent = new NotificationLog();
        sent.setId("log-1");
        sent.setNotificationDate(Instant.now());
        when(logs.findTopByChannelIdAndNotificationTypeOrderByNotificationDateDesc(LEARNER, "EMAIL"))
                .thenReturn(Optional.of(sent));

        NotificationLog row = received("drop", mail("mailer-daemon@ap-south-1.amazonses.com", OFFICE, null,
                "Delivery Status Notification (Failure)", "Password: kestrel-42\nAn error occurred while trying to deliver"
                        + " the mail to the following recipients:\n" + LEARNER + "\n", null));

        verify(bounced).addBouncedEmail(eq(LEARNER), eq(BounceNoticeRecipients.BOUNCE_TYPE),
                eq(BounceNoticeRecipients.BOUNCE_SUB_TYPE), anyString(), any(), eq("log-1"));
        assertTrue(textOf(row).startsWith("Password: [not kept]"));
    }

    @Test
    @DisplayName("drop: the copy of our mail in a bounce is not served; a mail that a person forwards is a file")
    void theCopyThatABounceReturns() throws Exception {
        byte[] login = mail("school@example.com", LEARNER, null, "Your login", "Password: kestrel-42", null);

        NotificationLog bounce = received("drop", mailWith(login, "report"));
        assertFalse(MailRig.values(bounce).toString().contains(LoginMail.PASSWORD));
        assertEquals(List.of(), ((Map<?, ?>) MailRig.row(bounce).get("messagePayload")).get("attachments"));
        for (String value : new String[] {null, "keep"}) {
            assertTrue(new String(content(value).readAttachment(bounce, "2").orElseThrow().bytes())
                    .contains(LoginMail.PASSWORD), value);
        }
        assertEquals(Optional.empty(), content("drop").readAttachment(bounce, "2"));

        NotificationLog forwarded = received("drop", mailWith(login, "mixed"));
        assertEquals("message/rfc822", content("drop").readAttachment(forwarded, "2").orElseThrow().contentType());
    }
}
