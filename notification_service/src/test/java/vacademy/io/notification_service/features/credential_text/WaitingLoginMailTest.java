package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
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
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.service.NotificationLogAttachmentStore;
import vacademy.io.notification_service.service.EmailService;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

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
    // A mail with files does not wait for the day; engine mail is not queued at all (Q3), the engine reschedules it.
    @EnumSource(mode = EXCLUDE, names = {"PARTNER_WELCOME", "ENGAGEMENT"})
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
        return from("WORKFLOW", subject, text);
    }

    private static String from(String source, String subject, String text) throws Exception {
        return MailRig.JSON.writeValueAsString(Map.of("instituteId", MailRig.INST, "channel", "EMAIL",
                "recipients", List.of(Map.of("email", "learner@example.com")),
                "options", Map.of("emailSubject", subject, "emailBody", text, "source", source)));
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
                assertEquals(4, queue.cancelPending("sender-1", null)));

        List<String> rows = waiting.findAll().stream().map(d -> String.join(" | ", d.getSenderKey(), d.getStatus(),
                d.getToEmail(), d.getSubject(), d.getBody())).sorted().toList();
        assertEquals(List.of(
                "sender-1 | CANCELLED | full@example.com | Subject | Text",
                "sender-1 | CANCELLED | full_decided@example.com | Subject | Text",
                "sender-1 | CANCELLED | note@example.com | Subject | " + NOTE,
                "sender-1 | CANCELLED | note_without_subject@example.com | Login details | " + NOTE,
                "sender-2 | PENDING | full@example.com | Subject | Text",
                "sender-2 | PENDING | full_decided@example.com | Subject | Text",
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

    // ==================== A mail without a login: decided once ====================

    /** The word stands in each of these, and none tells a person the password of an account. */
    static Stream<String> mailsThatNameAPassword() {
        return Stream.of("<p>To change your password: open Settings and choose Password.</p>",
                "<p>Wi-Fi: School-Guest, password: welcome2026</p>",
                "<p>Exam password: 4411</p>",
                "<p>Meeting ID: 123 456 / Password: 7788</p>");
    }

    /** A notice to a class: nothing about who sends it makes its words count. */
    private static String notice(String subject, String text) throws Exception {
        return from("announcement-service", subject, text);
    }

    /** An id that says nothing: a random one and no more. */
    private static void assertSaysNothing(String id) {
        assertEquals(id, UUID.fromString(id).toString());
        assertEquals(KeptText.FULL, KeptText.ofRowId(id));
    }

    @ParameterizedTest
    @MethodSource("mailsThatNameAPassword")
    @DisplayName("drop: such a mail is stored in full when it leaves at once, and the same when it waited for the next day")
    void anOrdinaryMailWaitsForTheNextDay(String text) throws Exception {
        MailRig atOnce = rig("drop").oneMailADay(false);
        assertEquals("SENT", atOnce.send(notice("Today", text)));
        assertEquals(text, atOnce.row().get("body"));

        MailRig keep = rig("keep").oneMailADay(true);
        assertEquals("DEFERRED", keep.send(notice("Today", text)));
        assertSaysNothing(queued().getId());
        drain(keep.oneMailADay(false));
        assertEquals(List.of("SENT", "Today", text), List.of(queued().getStatus(), queued().getSubject(), queued().getBody()));
        assertEquals(text, keep.sent.get(0).text());
        assertEquals(List.of(text, Map.of("subject", "Today")), List.of(keep.row().get("body"), keep.row().get("messagePayload")));
        waiting.deleteAll();

        MailRig drop = rig("drop").oneMailADay(true);
        assertEquals("DEFERRED", drop.send(notice("Today", text)));
        assertEquals(List.of(), drop.sent);
        drain(drop.oneMailADay(false));

        assertEquals(List.of("SENT", "Today", text), List.of(queued().getStatus(), queued().getSubject(), queued().getBody()));
        assertEquals(1, drop.sent.size());
        assertEquals(keep.sent, drop.sent);
        assertEquals(atOnce.sent, drop.sent);
        assertEquals(keep.row(), drop.row());
        assertEquals(atOnce.row(), drop.row());
    }

    @ParameterizedTest
    @MethodSource("mailsThatNameAPassword")
    @DisplayName("drop: such a mail is stored in full when it was stopped for credits and sent again, as when it leaves at once")
    void anOrdinaryMailStoppedForCredits(String text) throws Exception {
        MailRig atOnce = rig("drop");
        assertEquals("SENT", atOnce.send(notice("Today", text)));

        MailRig keep = rig("keep");
        credits(keep, false);
        assertEquals("BLOCKED_NO_CREDITS", keep.send(notice("Today", text)));
        assertSaysNothing((String) stopped().get("id"));
        credits(keep, true);
        assertEquals(1, billing(keep).resend(MailRig.INST, null).resent());
        assertEquals(List.of("RESENT", "Today", text), statusSubjectBody());
        assertEquals(text, keep.sent.get(0).text());
        assertEquals(List.of(text, Map.of("subject", "Today")), List.of(keep.row().get("body"), keep.row().get("messagePayload")));
        jdbc.update("DELETE FROM email_blocked");

        MailRig drop = rig("drop");
        credits(drop, false);
        assertEquals("BLOCKED_NO_CREDITS", drop.send(notice("Today", text)));
        assertTrue(billing(drop).blocked(MailRig.INST, 0, 10).toString().contains("subject=Today"));
        credits(drop, true);
        assertEquals(1, billing(drop).resend(MailRig.INST, null).resent());

        assertEquals(List.of("RESENT", "Today", text), statusSubjectBody());
        assertEquals(1, drop.sent.size());
        assertEquals(keep.sent, drop.sent);
        assertEquals(atOnce.sent, drop.sent);
        assertEquals(keep.row(), drop.row());
        assertEquals(atOnce.row(), drop.row());
    }

    @Test
    @DisplayName("drop: decided once also when the mail waits for the day and then meets an empty account")
    void anOrdinaryMailThatWaitsForTheDayAndThenForCredits() throws Exception {
        String text = "<p>Exam password: 4411</p>";
        MailRig rig = rig("drop").oneMailADay(true);
        rig.send(notice("Today", text));

        rig.oneMailADay(false);
        credits(rig, false);
        drain(rig);
        assertEquals(List.of(), rig.sent);
        assertEquals(List.of("CANCELLED", text), List.of(queued().getStatus(), queued().getBody()));
        assertEquals(List.of("BLOCKED", text), List.of(stopped().get("status"), stopped().get("body")));

        credits(rig, true);
        assertEquals(1, billing(rig).resend(MailRig.INST, null).resent());
        assertEquals(text, rig.sent.get(0).text());
        assertEquals(List.of("RESENT", "Today", text), statusSubjectBody());
        assertEquals(text, rig.row().get("body"));
    }

    @Test
    @DisplayName("a row that says its mail was decided is stored in full when the mail leaves with keep, too")
    void anOrdinaryMailQueuedWithDropAndSentWithKeep() throws Exception {
        String text = "<p>Exam password: 4411</p>";
        MailRig rig = rig("drop").oneMailADay(true);
        rig.send(notice("Today", text));

        drain(rig.switchedTo("keep").oneMailADay(false));

        assertEquals(text, rig.sent.get(0).text());
        assertEquals(List.of("SENT", text, text), List.of(queued().getStatus(), queued().getBody(), rig.row().get("body")));
    }

    @ParameterizedTest
    @MethodSource("mailsThatNameAPassword")
    @DisplayName("drop: a row whose id says nothing, as one queued with keep, is decided by the words of its mail")
    void anOrdinaryMailQueuedBeforeTheSwitch(String text) throws Exception {
        MailRig waited = queuedWithKeepAndSentWith("drop", notice("Today", text));
        assertEquals(text, waited.sent.get(0).text());
        assertEquals(List.of(NOTE, NOTE), List.of(queued().getBody(), waited.row().get("body")));

        MailRig stopped = stoppedWithKeepAndResentWith("drop", notice("Today", text));
        assertEquals(text, stopped.sent.get(0).text());
        assertEquals(List.of(NOTE, NOTE), List.of(stopped().get("body"), stopped.row().get("body")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("a mail handed to the mail service as it is waits in a row whose id says nothing, with either value")
    void aMailHandedOverAsItIs(String value) throws Exception {
        String text = "<p>Exam password: 4411</p>";
        MailRig rig = rig(value).oneMailADay(true);
        assertEquals(EmailService.SendOutcome.DEFERRED, rig.mail.sendHtmlEmail("learner@example.com", "Today",
                "invite", text, MailRig.INST, null, null, "UTILITY_EMAIL", null, null, List.of(), "BCC"));
        assertSaysNothing(queued().getId());

        drain(rig.oneMailADay(false));

        assertEquals(text, rig.sent.get(0).text());
        String stored = "drop".equals(value) ? NOTE : text;
        assertEquals(List.of(stored, stored), List.of(queued().getBody(), rig.row().get("body")));
    }

    @Test
    @DisplayName("drop: the list of stopped mails leaves the value after a label out of every subject; the rows have it")
    void theSubjectOfAnOrdinaryMailInTheList() throws Exception {
        MailRig rig = rig("drop");
        credits(rig, false);
        rig.send(notice("Exam password: 4411", "<p>Room 2</p>"));
        assertTrue(billing(rig).blocked(MailRig.INST, 0, 10).toString().contains("subject=Exam password: [not kept]"));

        credits(rig, true);
        assertEquals(1, billing(rig).resend(MailRig.INST, null).resent());
        assertTrue(rig.sent.get(0).message().contains("Subject: Exam password: 4411"));
        assertEquals(List.of("RESENT", "Exam password: 4411", "<p>Room 2</p>"), statusSubjectBody());
        assertEquals(Map.of("subject", "Exam password: 4411"), rig.row().get("messagePayload"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("the id of a row says what was decided of its mail as it was queued; with keep it says nothing")
    void theIdOfARowSaysWhatWasDecided(String value) throws Exception {
        boolean drop = "drop".equals(value);
        Map<String, KeptText> decided = new TreeMap<>();
        decided.put(notice("Today", "<p>Exam password: 4411</p>"), drop ? KeptText.FULL_DECIDED : KeptText.FULL);
        decided.put(notice("Today", "<p>Class at 5</p>"), drop ? KeptText.FULL_DECIDED : KeptText.FULL);
        decided.put(LoginMail.ADMISSION.request, drop ? KeptText.NOTE : KeptText.FULL);
        decided.put(fromAnAutomation("Your password: kestrel-42", "<p>Hi</p>"),
                drop ? KeptText.NOTE_WITHOUT_SUBJECT : KeptText.FULL);

        for (Map.Entry<String, KeptText> mail : decided.entrySet()) {
            waiting.deleteAll();
            jdbc.update("DELETE FROM email_blocked");
            assertEquals("DEFERRED", rig(value).oneMailADay(true).send(mail.getKey()));
            MailRig poor = rig(value);
            credits(poor, false);
            assertEquals("BLOCKED_NO_CREDITS", poor.send(mail.getKey()));

            for (String id : List.of(queued().getId(), (String) stopped().get("id"))) {
                assertEquals(mail.getValue(), KeptText.ofRowId(id), id);
                if (!drop) assertSaysNothing(id);
                // It ends with a random id, whatever stands in front.
                assertEquals(id.substring(id.length() - 36), UUID.fromString(id.substring(id.length() - 36)).toString());
                assertTrue(id.length() <= 42, id);
            }
        }
    }

    /** A mail without a login on each way a mail can take. */
    static Stream<String> waysOfAMail() {
        String options = "\"emailSubject\":\"Today\",\"emailBody\":\"<p>Exam password: 4411</p>\",\"emailType\":\"UTILITY_EMAIL\"";
        return Stream.of(
                // a plain send, with the name of its template and who sent it
                """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1"}],
                 "options":{%s,"source":"announcement-service","logTemplateName":"Exam",
                            "originType":"ADMIN_RESEND","originId":"a-1","originName":"Person Nine"}}""",
                // a send of the engine, and its answer to a mail
                """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1"}],
                 "options":{%s,"source":"ENGAGEMENT_ENGINE","sourceId":"action-1"}}""",
                """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1"}],
                 "options":{%s,"source":"ENGAGEMENT_ENGINE","sourceId":"action-1","inReplyTo":"<mail-1@example.com>"}}""",
                // with a file of its own, and with the files of the mail it sends again
                """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
                  "attachments":[{"filename":"paper.pdf","contentBase64":"JVBERi0="}]}],
                 "options":{%s,"source":"announcement-service","logTemplateName":"Exam"}}""",
                """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1"}],
                 "options":{%s,"source":"announcement-service","logTemplateName":"Exam",
                            "resendAttachmentsOfLogId":"log-1"}}""").map(request -> request.formatted(options));
    }

    @ParameterizedTest
    @MethodSource("waysOfAMail")
    @DisplayName("a mail without a login: the answer, the mail and every row are those of keep, at once, after the day and after credits")
    void everyWayOfAnOrdinaryMail(String request) throws Exception {
        List<Object> keep = lifeOf("keep", request);
        List<Object> drop = lifeOf("drop", request);
        for (int i = 0; i < keep.size(); i++) {
            assertEquals(keep.get(i), drop.get(i), "part " + i);
        }
        assertEquals(keep.size(), drop.size());
        assertTrue(keep.toString().contains("<p>Exam password: 4411</p>"));
        assertFalse(drop.toString().contains(NOTE));
    }

    /** All there is to see of one mail: sent at once, held by a full day and sent the next, stopped for credits and sent again. */
    private List<Object> lifeOf(String value, String request) throws Exception {
        List<Object> seen = new ArrayList<>();

        MailRig atOnce = withStoredFiles(rig(value));
        seen.add(atOnce.send(request));
        seen.addAll(List.of(atOnce.sent, rows(atOnce), calls(atOnce.usage), filesKept(atOnce)));

        waiting.deleteAll();
        MailRig day = withStoredFiles(rig(value)).oneMailADay(true);
        seen.add(day.send(request));
        seen.add(waitingRows());
        drain(day.oneMailADay(false));
        seen.addAll(List.of(day.sent, rows(day), waitingRows(), calls(day.usage), filesKept(day)));

        jdbc.update("DELETE FROM email_blocked");
        MailRig poor = withStoredFiles(rig(value));
        credits(poor, false);
        seen.add(poor.send(request));
        seen.add(stoppedRows());
        credits(poor, true);
        seen.add(billing(poor).resend(MailRig.INST, null));
        seen.addAll(List.of(poor.sent, rows(poor), stoppedRows(), calls(poor.usage), filesKept(poor)));
        return seen;
    }

    /** The mail with the id log-1 went to this reader with one file. */
    private static MailRig withStoredFiles(MailRig rig) {
        when(rig.files.load("log-1")).thenReturn(new NotificationLogAttachmentStore.StoredAttachments(
                "learner@example.com", MailRig.INST, Map.of("report.pdf", new byte[] {37, 80, 68, 70})));
        return rig;
    }

    private static List<Map<String, Object>> rows(MailRig rig) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (NotificationLog row : rig.rows) rows.add(MailRig.row(row));
        return rows;
    }

    /** The rows of the queue but for their ids and times. */
    private List<Map<String, Object>> waitingRows() {
        return waiting.findAll().stream().map(row -> {
            Map<String, Object> values = MailRig.values(row);
            values.keySet().removeAll(List.of("id", "sendAfter", "createdAt", "updatedAt"));
            return values;
        }).toList();
    }

    /** The rows of the stopped mails but for their ids and times. */
    private List<Map<String, Object>> stoppedRows() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM email_blocked");
        rows.forEach(row -> row.keySet().removeIf(column -> List.of("id", "created_at", "resolved_at")
                .contains(column.toLowerCase())));
        return rows;
    }

    private static List<String> calls(Object mock) {
        return Mockito.mockingDetails(mock).getInvocations().stream().map(Object::toString).toList();
    }

    /** The names of the files stored beside each row. */
    private static List<String> filesKept(MailRig rig) {
        return Mockito.mockingDetails(rig.files).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("save"))
                .map(call -> call.<Map<String, byte[]>>getArgument(1))
                .map(files -> new TreeMap<>(files).keySet().toString()).toList();
    }
}
