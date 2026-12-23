package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.CreditLedgerClient;
import vacademy.io.notification_service.features.email_billing.EmailBillingClass;
import vacademy.io.notification_service.features.email_billing.EmailBillingService;
import vacademy.io.notification_service.features.email_billing.EmailBillingSettings;
import vacademy.io.notification_service.features.email_sending_controls.entity.DeferredEmail;
import vacademy.io.notification_service.features.email_sending_controls.repository.DeferredEmailRepository;
import vacademy.io.notification_service.features.email_sending_controls.service.DeferredEmailDrainer;
import vacademy.io.notification_service.features.email_sending_controls.service.DeferredEmailService;
import vacademy.io.notification_service.service.EmailService;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A mail with a login that cannot leave at once: the sender's day is full, or the institute is out of
 * credits. It waits with its text, goes out unchanged, and its text goes once nothing waits for it.
 */
@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:waitingmails;MODE=PostgreSQL",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@ContextConfiguration(classes = WaitingLoginMailTest.Config.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class WaitingLoginMailTest {

    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = DeferredEmail.class)
    @EnableJpaRepositories(basePackageClasses = DeferredEmailRepository.class)
    static class Config {
    }

    private static final String NOTE = EmailService.CONFIDENTIAL_NOTE;

    @Autowired
    private DeferredEmailRepository waiting;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    @BeforeEach
    void emptyTables() throws Exception {
        waiting.deleteAll();
        try (InputStream in = getClass().getResourceAsStream("/db/migration/V40__email_billing.sql")) {
            Matcher table = Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS email_blocked \\(.*?\\R\\);")
                    .matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertTrue(table.find());
            jdbc.execute(table.group());
        }
        jdbc.update("DELETE FROM email_blocked");
    }

    private MailRig rig(String value) throws Exception {
        return new MailRig(waiting, new BlockedEmailStore(jdbc, MailRig.JSON, mock(ApplicationEventPublisher.class)))
                .switchedTo(value);
    }

    private static String requestOf(LoginMail kind, String value) throws Exception {
        return "drop".equals(value) ? kind.marked() : kind.request;
    }

    // ==================== The sender's day is full ====================

    private DeferredEmail queued() {
        assertEquals(1, waiting.count());
        return waiting.findAll().get(0);
    }

    /** The next window opens, and the queue is worked through once. */
    private void drain(DeferredEmailDrainer drainer) {
        waiting.findAll().forEach(mail -> {
            mail.setSendAfter(LocalDateTime.now().minusMinutes(1));
            waiting.save(mail);
        });
        new TransactionTemplate(transactions).executeWithoutResult(tx -> drainer.drain());
    }

    private void drain(MailRig rig) {
        DeferredEmailDrainer drainer = new DeferredEmailDrainer(waiting, rig.deferred, rig.mail);
        drainer.setCredentialMailText(rig.text);
        drain(drainer);
    }

    @ParameterizedTest
    @EnumSource(mode = EXCLUDE, names = "PARTNER_WELCOME") // a mail with files does not wait for the day
    @DisplayName("a login mail waits for the next day with its text; with drop neither row holds it afterwards")
    void aLoginMailWaitsForTheNextDay(LoginMail kind) throws Exception {
        MailRig keep = rig("keep").oneMailADay(true);
        assertEquals("DEFERRED", keep.send(requestOf(kind, "keep")));
        assertEquals(kind.text, queued().getBody());
        assertEquals(List.of(), keep.sent);
        assertEquals(List.of(), keep.rows);
        keep.oneMailADay(false);
        drain(keep);
        assertEquals("SENT", queued().getStatus());
        assertEquals(kind.text, queued().getBody());
        assertEquals(kind.text, keep.row().get("body"));
        waiting.deleteAll();

        MailRig drop = rig("drop").oneMailADay(true);
        assertEquals("DEFERRED", drop.send(requestOf(kind, "drop")));
        assertEquals(kind.text, queued().getBody());
        assertEquals(List.of(), drop.sent);
        assertEquals(List.of(), drop.rows);
        drop.oneMailADay(false);
        drain(drop);
        assertEquals("SENT", queued().getStatus());
        assertEquals(NOTE, queued().getBody());
        assertEquals(kind.subject, queued().getSubject());
        assertFalse(MailRig.values(queued()).toString().contains(LoginMail.PASSWORD));

        assertEquals(1, drop.sent.size());
        assertEquals(kind.text, drop.sent.get(0).text());
        assertEquals(keep.sent, drop.sent);
        Map<String, Object> expected = keep.row();
        expected.put("body", NOTE);
        assertEquals(expected, drop.row());
        assertFalse(MailRig.values(drop.rows.get(0)).toString().contains(LoginMail.PASSWORD));
    }

    @Test
    @DisplayName("drop: a subject that shows the password waits like the text, and goes with it")
    void aSubjectThatShowsThePassword() throws Exception {
        MailRig drop = rig("drop").oneMailADay(true);
        drop.send("""
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com",
                  "variables":{"password":"kestrel-42"}}],
                 "options":{"emailSubject":"Login {{password}}","emailBody":"<p>Hi</p>","source":"WORKFLOW"}}""");
        assertEquals("Login kestrel-42", queued().getSubject());

        drop.oneMailADay(false);
        drain(drop);

        assertTrue(drop.sent.get(0).message().contains("Subject: Login kestrel-42"));
        assertEquals(List.of("Login details", NOTE), List.of(queued().getSubject(), queued().getBody()));
        assertEquals(Map.of("subject", "Login details"), drop.row().get("messagePayload"));
        assertEquals(NOTE, drop.row().get("body"));
    }

    /** Queued while the texts were kept; the switch has {@code value} by the time it leaves. */
    private MailRig queuedWithKeepAndSentWith(String value, String request) throws Exception {
        waiting.deleteAll();
        MailRig rig = rig("keep").oneMailADay(true);
        assertEquals("DEFERRED", rig.send(request));
        assertEquals(KeptText.FULL, KeptText.ofRowId(queued().getId()), "nothing in the row says what it is");
        drain(rig.switchedTo(value).oneMailADay(false));
        assertEquals("SENT", queued().getStatus());
        return rig;
    }

    @ParameterizedTest
    @EnumSource(names = {"ADMISSION", "APPLICATION", "ENQUIRY", "AUTOMATION", "SENT_FROM_THE_PROFILE_BY_ANOTHER_TAG",
            "SENT_AGAIN"})
    @DisplayName("a login mail queued with keep and sent with drop leaves a note: its own words say what it is")
    void aLoginMailQueuedBeforeTheSwitch(LoginMail kind) throws Exception {
        MailRig keep = queuedWithKeepAndSentWith("keep", kind.request);
        assertEquals(kind.text, queued().getBody());
        assertEquals(kind.text, keep.row().get("body"));

        MailRig drop = queuedWithKeepAndSentWith("drop", kind.request);
        assertEquals(kind.text, drop.sent.get(0).text());
        assertEquals(keep.sent, drop.sent);
        Map<String, Object> expected = keep.row();
        expected.put("body", NOTE);
        assertEquals(expected, drop.row());
        assertEquals(List.of(kind.subject, NOTE), List.of(queued().getSubject(), queued().getBody()));
        assertFalse(MailRig.values(queued()).toString().contains(LoginMail.PASSWORD));
        assertFalse(MailRig.values(drop.rows.get(0)).toString().contains(LoginMail.PASSWORD));
    }

    private static String fromAnAutomation(String subject, String text) throws Exception {
        return MailRig.JSON.writeValueAsString(Map.of("instituteId", MailRig.INST, "channel", "EMAIL",
                "recipients", List.of(Map.of("email", "learner@example.com")),
                "options", Map.of("emailSubject", subject, "emailBody", text, "source", "WORKFLOW")));
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("the same in every language of the dashboard")
    void aMailInEveryLanguageQueuedBeforeTheSwitch(SampleMail sample) throws Exception {
        String login = sample.html(LoginMail.PASSWORD);
        MailRig drop = queuedWithKeepAndSentWith("drop", fromAnAutomation("Welcome", login));
        assertEquals(login, drop.sent.get(0).text());
        assertEquals(List.of(NOTE, NOTE), List.of(queued().getBody(), drop.row().get("body")));

        drop = queuedWithKeepAndSentWith("drop", fromAnAutomation("Welcome", sample.noteHtml()));
        assertEquals(List.of(sample.noteHtml(), sample.noteHtml()), List.of(queued().getBody(), drop.row().get("body")));
    }

    @Test
    @DisplayName("a subject that shows the password goes too when the mail was queued with keep and sent with drop")
    void aSubjectQueuedBeforeTheSwitch() throws Exception {
        MailRig drop = queuedWithKeepAndSentWith("drop", fromAnAutomation("Your password: kestrel-42", "<p>Hi</p>"));
        assertTrue(drop.sent.get(0).message().contains("Subject: Your password: kestrel-42"));
        assertEquals(List.of("Login details", NOTE), List.of(queued().getSubject(), queued().getBody()));
        assertEquals(Map.of("subject", "Login details"), drop.row().get("messagePayload"));
        assertEquals(NOTE, drop.row().get("body"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<p>Class at 5</p>", "<p>Meeting password: 1234</p>", "<p>Forgot your password? Ask us.</p>",
            // The words name no password, and the row holds neither the sender nor the template.
            "<p>name-1 / kestrel-42</p>"})
    @DisplayName("a mail queued with keep whose words name no password of an account is stored as it was sent")
    void anotherMailQueuedBeforeTheSwitch(String text) throws Exception {
        MailRig drop = queuedWithKeepAndSentWith("drop", fromAnAutomation("Today", text));
        assertEquals(text, drop.sent.get(0).text());
        assertEquals(List.of(text, text), List.of(queued().getBody(), drop.row().get("body")));
    }

    @Test
    @DisplayName("drop: while the day stays full the mail keeps waiting with its text")
    void theDayStaysFull() throws Exception {
        MailRig drop = rig("drop").oneMailADay(true);
        drop.send(LoginMail.WELCOME.marked());

        drain(drop);

        assertEquals(List.of(), drop.sent);
        assertEquals("PENDING", queued().getStatus());
        assertEquals(LoginMail.WELCOME.text, queued().getBody());
        assertEquals(0, queued().getAttempts());
        assertTrue(queued().getSendAfter().isAfter(LocalDateTime.now()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("a mail given up after its fifth try no longer needs its text")
    void aMailGivenUp(String value) throws Exception {
        MailRig rig = rig(value).oneMailADay(true);
        rig.send(requestOf(LoginMail.WELCOME, value));
        EmailService failing = mock(EmailService.class);
        when(failing.sendDeferred(any(), any())).thenThrow(new IllegalStateException("no connection"));
        DeferredEmailDrainer drainer = new DeferredEmailDrainer(waiting, rig.deferred, failing);

        for (int attempt = 1; attempt < 5; attempt++) {
            drain(drainer);
            assertEquals("PENDING", queued().getStatus());
            assertEquals(attempt, queued().getAttempts());
            assertEquals(LoginMail.WELCOME.text, queued().getBody());
        }
        drain(drainer);

        assertEquals("FAILED", queued().getStatus());
        assertEquals("drop".equals(value) ? NOTE : LoginMail.WELCOME.text, queued().getBody());
    }

    @Test
    @DisplayName("a queue called off: the texts not kept go, every other mail stays as it is")
    void aQueueCalledOff() {
        DeferredEmailService queue = new DeferredEmailService(waiting, MailRig.JSON);
        for (KeptText kept : KeptText.values()) {
            for (String sender : List.of("sender-1", "sender-2")) {
                queue.defer(sender, LocalDateTime.now().plusDays(1), MailRig.INST, "UTILITY_EMAIL",
                        kept.name().toLowerCase() + "@example.com", "Subject", "Text", "unified-send", null, null,
                        null, null, List.of(), "BCC", kept);
            }
        }

        new TransactionTemplate(transactions).executeWithoutResult(tx ->
                assertEquals(3, queue.cancelPending("sender-1", null)));

        List<String> rows = waiting.findAll().stream().map(d -> String.join(" | ", d.getSenderKey(), d.getStatus(),
                d.getToEmail(), d.getSubject(), d.getBody())).sorted().toList();
        assertEquals(List.of(
                "sender-1 | CANCELLED | full@example.com | Subject | Text",
                "sender-1 | CANCELLED | note@example.com | Subject | " + NOTE,
                "sender-1 | CANCELLED | note_without_subject@example.com | Login details | " + NOTE,
                "sender-2 | PENDING | full@example.com | Subject | Text",
                "sender-2 | PENDING | note@example.com | Subject | Text",
                "sender-2 | PENDING | note_without_subject@example.com | Subject | Text"), rows);
    }

    // ==================== The institute is out of credits ====================

    private EmailBillingService billing(MailRig rig) {
        EmailBillingService billing = new EmailBillingService(mock(EmailBillingSettings.class), rig.gate, rig.usage,
                new BlockedEmailStore(jdbc, MailRig.JSON, mock(ApplicationEventPublisher.class)),
                mock(CreditLedgerClient.class), rig.mail, jdbc);
        billing.setCredentialMailText(rig.text);
        return billing;
    }

    private static void credits(MailRig rig, boolean left) {
        when(rig.gate.allows(any(), eq(EmailBillingClass.BILLABLE), anyInt())).thenReturn(left);
    }

    private Map<String, Object> stopped() {
        return jdbc.queryForMap("SELECT id, status, subject, body FROM email_blocked");
    }

    @ParameterizedTest
    @EnumSource(names = {"ADMISSION", "APPLICATION", "ENQUIRY", "PARTNER_WELCOME", "AUTOMATION_FILLED_IN",
            "AUTOMATION_BY_ANOTHER_TAG", "AUTOMATION_TYPED_IN", "SENT_FROM_THE_PROFILE",
            "SENT_FROM_THE_PROFILE_BY_ANOTHER_TAG", "SENT_AGAIN"})
    @DisplayName("a login mail stopped for credits goes out later unchanged; with drop no row holds its text then")
    void aLoginMailStoppedForCredits(LoginMail kind) throws Exception {
        MailRig keep = rig("keep");
        MailRig drop = rig("drop");
        for (String value : List.of("keep", "drop")) {
            MailRig rig = "keep".equals(value) ? keep : drop;
            jdbc.update("DELETE FROM email_blocked");
            credits(rig, false);
            assertEquals("BLOCKED_NO_CREDITS", rig.send(requestOf(kind, value)));
            assertEquals(List.of(), rig.sent);
            assertEquals(List.of(), rig.rows);
            assertEquals(kind.text, stopped().get("body"));

            Map<String, Object> shown = billing(rig).blocked(MailRig.INST, 0, 10);
            assertTrue(shown.toString().contains("subject=" + kind.subject));
            assertFalse(shown.toString().contains(LoginMail.PASSWORD));

            credits(rig, true);
            assertEquals(1, billing(rig).resend(MailRig.INST, null).resent());
            assertEquals("RESENT", stopped().get("status"));
            assertEquals(kind.subject, stopped().get("subject"));
            assertEquals("keep".equals(value) ? kind.text : NOTE, stopped().get("body"));
        }

        assertEquals(1, drop.sent.size());
        assertEquals(kind.text, drop.sent.get(0).text());
        assertEquals(keep.sent, drop.sent);
        assertEquals(kind.text, keep.row().get("body"));
        Map<String, Object> expected = keep.row();
        expected.put("body", NOTE);
        assertEquals(expected, drop.row());
    }

    /** Stopped while the texts were kept; the switch has {@code value} by the time it is sent again. */
    private MailRig stoppedWithKeepAndResentWith(String value, String request) throws Exception {
        jdbc.update("DELETE FROM email_blocked");
        MailRig rig = rig("keep");
        credits(rig, false);
        assertEquals("BLOCKED_NO_CREDITS", rig.send(request));
        assertEquals(KeptText.FULL, KeptText.ofRowId((String) stopped().get("id")), "nothing in the row says what it is");
        credits(rig.switchedTo(value), true);
        assertEquals(1, billing(rig).resend(MailRig.INST, null).resent());
        assertEquals("RESENT", stopped().get("status"));
        return rig;
    }

    @ParameterizedTest
    @EnumSource(names = {"ADMISSION", "APPLICATION", "ENQUIRY", "SENT_FROM_THE_PROFILE_BY_ANOTHER_TAG", "SENT_AGAIN"})
    @DisplayName("a login mail stopped with keep and sent again with drop leaves a note in both rows")
    void aLoginMailStoppedBeforeTheSwitch(LoginMail kind) throws Exception {
        MailRig keep = stoppedWithKeepAndResentWith("keep", kind.request);
        assertEquals(kind.text, stopped().get("body"));

        MailRig drop = stoppedWithKeepAndResentWith("drop", kind.request);
        assertEquals(kind.text, drop.sent.get(0).text());
        assertEquals(keep.sent, drop.sent);
        Map<String, Object> expected = keep.row();
        assertEquals(kind.text, expected.put("body", NOTE));
        assertEquals(expected, drop.row());
        assertEquals(List.of(kind.subject, NOTE), List.of(stopped().get("subject"), stopped().get("body")));
    }

    @Test
    @DisplayName("a mail with files, stopped with keep and sent again with drop, leaves a note and its files")
    void aLoginMailWithFilesStoppedBeforeTheSwitch() throws Exception {
        String request = LoginMail.PARTNER_WELCOME.request
                .replace("<p>name-3 / kestrel-42</p>", "<p>Username: name-3</p><p>Password: kestrel-42</p>");
        MailRig drop = stoppedWithKeepAndResentWith("drop", request);
        assertEquals("<p>Username: name-3</p><p>Password: kestrel-42</p>", drop.sent.get(0).text());
        assertEquals(List.of(NOTE, NOTE), List.of(stopped().get("body"), drop.row().get("body")));
        verify(drop.files).save(any(), ArgumentMatchers.<Map<String, byte[]>>argThat(
                files -> files.containsKey("certificate.pdf")));
    }

    @Test
    @DisplayName("another mail stopped with keep and sent again with drop is stored as it was sent")
    void anotherMailStoppedBeforeTheSwitch() throws Exception {
        MailRig drop = stoppedWithKeepAndResentWith("drop", fromAnAutomation("Today", "<p>Class at 5</p>"));
        assertEquals(List.of("<p>Class at 5</p>", "<p>Class at 5</p>"),
                List.of(stopped().get("body"), drop.row().get("body")));
    }

    @Test
    @DisplayName("the list of stopped mails: with drop the password of a subject written before the switch is left out")
    void aSubjectStoppedBeforeTheSwitch() throws Exception {
        MailRig rig = rig("keep");
        credits(rig, false);
        rig.send(fromAnAutomation("Your password: kestrel-42", "<p>Hi</p>"));
        assertTrue(billing(rig).blocked(MailRig.INST, 0, 10).toString().contains("subject=Your password: kestrel-42"));

        rig.switchedTo("drop");
        assertTrue(billing(rig).blocked(MailRig.INST, 0, 10).toString().contains("subject=Your password: [not kept]"));

        credits(rig, true);
        assertEquals(1, billing(rig).resend(MailRig.INST, null).resent());
        assertTrue(rig.sent.get(0).message().contains("Subject: Your password: kestrel-42"));
        assertEquals(List.of("Login details", NOTE), List.of(stopped().get("subject"), stopped().get("body")));
        assertEquals(Map.of("subject", "Login details"), rig.row().get("messagePayload"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a login mail that waits for the day and then meets an empty account leaves a note in all three rows")
    void aMailThatWaitsForTheDayAndThenForCredits(boolean queuedWithDrop) throws Exception {
        MailRig rig = rig(queuedWithDrop ? "drop" : "keep").oneMailADay(true);
        rig.send(LoginMail.ADMISSION.request);
        assertEquals(LoginMail.ADMISSION.text, queued().getBody());

        rig.switchedTo("drop").oneMailADay(false);
        credits(rig, false);
        drain(rig);
        assertEquals(List.of(), rig.sent);
        assertEquals(List.of("CANCELLED", NOTE), List.of(queued().getStatus(), queued().getBody()));
        assertEquals(List.of("BLOCKED", LoginMail.ADMISSION.text), List.of(stopped().get("status"), stopped().get("body")));

        credits(rig, true);
        assertEquals(1, billing(rig).resend(MailRig.INST, null).resent());
        assertEquals(LoginMail.ADMISSION.text, rig.sent.get(0).text());
        assertEquals(List.of("RESENT", NOTE), List.of(stopped().get("status"), stopped().get("body")));
        assertEquals(NOTE, rig.row().get("body"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("the list of stopped mails shows no password in a subject; one discarded no longer needs its text")
    void aStoppedMailIsListedAndDiscarded(String value) throws Exception {
        MailRig rig = rig(value);
        credits(rig, false);
        rig.send("""
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com",
                  "variables":{"guardian_password":"kestrel-42"}}],
                 "options":{"emailSubject":"Login {{guardian_password}}","emailBody":"<p>Hi</p>","source":"WORKFLOW"}}""");
        boolean drop = "drop".equals(value);
        assertEquals("Login kestrel-42", stopped().get("subject"));
        assertTrue(billing(rig).blocked(MailRig.INST, 0, 10).toString()
                .contains(drop ? "subject=Login details" : "subject=Login kestrel-42"));

        String id = (String) stopped().get("id");
        assertEquals(0, billing(rig).discard("inst-2", List.of(id)));
        assertEquals(List.of("BLOCKED", "Login kestrel-42", "<p>Hi</p>"), statusSubjectBody());

        assertEquals(1, billing(rig).discard(MailRig.INST, List.of(id)));
        assertEquals(drop ? List.of("DISCARDED", "Login details", NOTE)
                : List.of("DISCARDED", "Login kestrel-42", "<p>Hi</p>"), statusSubjectBody());
        assertEquals(List.of(), rig.sent);
    }

    private List<Object> statusSubjectBody() {
        Map<String, Object> row = stopped();
        return List.of(row.get("status"), row.get("subject"), row.get("body"));
    }
}
