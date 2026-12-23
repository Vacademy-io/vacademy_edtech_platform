package vacademy.io.notification_service.features.credential_text;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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
        MailRig rig = new MailRig(waiting,
                new BlockedEmailStore(jdbc, MailRig.JSON, mock(ApplicationEventPublisher.class)));
        rig.send.setCredentialMailText(new CredentialMailText(value));
        return rig;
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
        drain(new DeferredEmailDrainer(waiting, rig.deferred, rig.mail));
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
        return new EmailBillingService(mock(EmailBillingSettings.class), rig.gate, rig.usage,
                new BlockedEmailStore(jdbc, MailRig.JSON, mock(ApplicationEventPublisher.class)),
                mock(CreditLedgerClient.class), rig.mail, jdbc);
    }

    private static void credits(MailRig rig, boolean left) {
        when(rig.gate.allows(any(), eq(EmailBillingClass.BILLABLE), anyInt())).thenReturn(left);
    }

    private Map<String, Object> stopped() {
        return jdbc.queryForMap("SELECT id, status, subject, body FROM email_blocked");
    }

    @ParameterizedTest
    @EnumSource(names = {"ADMISSION", "APPLICATION", "ENQUIRY", "PARTNER_WELCOME", "AUTOMATION_FILLED_IN",
            "SENT_FROM_THE_PROFILE", "SENT_FROM_THE_PROFILE_BY_ANOTHER_TAG", "SENT_AGAIN"})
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
