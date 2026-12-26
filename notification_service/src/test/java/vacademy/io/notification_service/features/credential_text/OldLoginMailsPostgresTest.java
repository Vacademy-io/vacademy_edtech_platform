package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.notification_service.service.EmailService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The statements of {@link OldLoginMails} against a real Postgres with the schema of the service. Runs
 * only when OLD_LOGIN_MAILS_PG_URL points at a scratch database (e.g.
 * jdbc:postgresql://localhost:55433/notification_test); it empties notification_log and
 * notification_log_attachment there.
 */
class OldLoginMailsPostgresTest {

    private static final String BEFORE = "2026-06-01T00:00:00Z";
    private static final String EARLIER = "2026-05-31 23:59:59.999";
    private static final String AT_THE_INSTANT = "2026-06-01 00:00:00";

    private static final String LOGIN = "<table><tr><td>Username</td> <td> <span>name-1</span> </td></tr>"
            + "<tr><td>Temporary Password</td> <td> <span>kestrel-42</span> </td></tr></table>";
    private static final String ABOUT = "<p>Forgot your password? Ask us at the office.</p>";
    private static final String PLAIN = "<p>Class at 5 in room 12.</p>";

    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private DriverManagerDataSource database;

    @BeforeEach
    void setUp() {
        String url = System.getenv("OLD_LOGIN_MAILS_PG_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "OLD_LOGIN_MAILS_PG_URL not set");
        database = new DriverManagerDataSource(url, "postgres", "");
        jdbc = new JdbcTemplate(database);
        tx = new TransactionTemplate(new DataSourceTransactionManager(database));
        jdbc.execute("TRUNCATE notification_log, notification_log_attachment");
    }

    /** These are about the statements: every mail that shows a password counts, whatever it names. */
    private OldLoginMails mails(String mode, int batch) {
        return mails(mode, batch, OldLoginMails.ANY_MAIL);
    }

    private OldLoginMails mails(String mode, int batch, String loginNames) {
        return new OldLoginMails(jdbc, tx, new ObjectMapper(), mode, BEFORE, batch, 0, 0, "", loginNames);
    }

    private String add(String type, String date, String body, String payload) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO notification_log (id, notification_type, channel_id, body, source, notification_date,
                    message_payload, sender_name, institute_id)
                VALUES (?, ?, 'name-1@example.com', ?, 'unified-send', CAST(? AS timestamp), ?, 'School', 'inst-1')
                """, id, type, body, date, payload);
        return id;
    }

    private String mail(String body) {
        return add("EMAIL", EARLIER, body, "{\"subject\":\"Welcome\",\"templateName\":\"welcome\"}");
    }

    private String body(String id) {
        return jdbc.queryForObject("SELECT body FROM notification_log WHERE id = ?", String.class, id);
    }

    private String payload(String id) {
        return jdbc.queryForObject("SELECT message_payload FROM notification_log WHERE id = ?", String.class, id);
    }

    @Test
    @DisplayName("count reads every mail from before the instant and changes no row")
    void count() {
        String login = mail(LOGIN);
        mail(ABOUT);
        mail(PLAIN);
        add("EMAIL", EARLIER, PLAIN, "{\"subject\":\"Your password is kestrel-42\"}");
        add("EMAIL", AT_THE_INSTANT, LOGIN, null);
        add("WHATSAPP_MESSAGE_OUTGOING", EARLIER, "Password: kestrel-42", null);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM notification_log ORDER BY id");

        OldLoginMails.Tally tally = mails("count", 200).pass();

        assertEquals(4, tally.read());
        assertEquals(3, tally.withAWord());
        assertEquals(2, tally.loginMails());
        assertEquals(2, tally.withAValue());
        assertEquals(1, tally.subjects());
        assertEquals(0, tally.changed());
        assertEquals(rows, jdbc.queryForList("SELECT * FROM notification_log ORDER BY id"));
        assertEquals(LOGIN, body(login));
    }

    @Test
    @DisplayName("note changes the text of a login mail from before the instant, and nothing else of any row")
    void note() {
        String login = mail(LOGIN);
        String about = mail(ABOUT);
        String plain = mail(PLAIN);
        String subject = add("EMAIL", EARLIER, PLAIN, "{\"subject\":\"Your password is kestrel-42\",\"templateName\":\"w\"}");
        String noText = add("EMAIL", EARLIER, null, "{\"subject\":\"Password: kestrel-42\"}");
        String later = add("EMAIL", AT_THE_INSTANT, LOGIN, null);
        String whatsApp = add("WHATSAPP_MESSAGE_OUTGOING", EARLIER, "Password: kestrel-42", null);
        String event = add("EMAIL_EVENT", EARLIER, "Email Event: OPEN\nSubject: Password: kestrel-42", null);
        List<Map<String, Object>> others = jdbc.queryForList(
                "SELECT * FROM notification_log WHERE id IN (?, ?, ?, ?, ?) ORDER BY id", about, plain, later, whatsApp, event);
        List<Map<String, Object>> allButTheText = allButTheText();

        OldLoginMails.Tally tally = mails("note", 200).pass();

        assertEquals(5, tally.read());
        assertEquals(3, tally.loginMails());
        assertEquals(2, tally.subjects());
        assertEquals(3, tally.changed());
        assertEquals(EmailService.CONFIDENTIAL_NOTE, body(login));
        assertEquals("{\"subject\":\"Welcome\",\"templateName\":\"welcome\"}", payload(login));
        assertEquals(EmailService.CONFIDENTIAL_NOTE, body(subject));
        assertEquals("{\"subject\":\"" + KeptText.SUBJECT + "\",\"templateName\":\"w\"}", payload(subject));
        assertEquals(EmailService.CONFIDENTIAL_NOTE, body(noText));
        assertEquals("{\"subject\":\"" + KeptText.SUBJECT + "\"}", payload(noText));
        assertEquals(others, jdbc.queryForList(
                "SELECT * FROM notification_log WHERE id IN (?, ?, ?, ?, ?) ORDER BY id", about, plain, later, whatsApp, event));
        // Of a changed row too, every other column is as it was.
        assertEquals(allButTheText, allButTheText());

        // A second pass finds nothing left.
        OldLoginMails.Tally again = mails("note", 200).pass();
        assertEquals(5, again.read());
        assertEquals(0, again.loginMails());
        assertEquals(0, again.changed());
    }

    private List<Map<String, Object>> allButTheText() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM notification_log ORDER BY id");
        rows.forEach(row -> {
            row.remove("body");
            row.remove("message_payload");
        });
        return rows;
    }

    @Test
    @DisplayName("a mail that shows a password and names no login, and one with the link to a meeting, stay as they are")
    void mailsThatStay() {
        String login = mail(LOGIN);
        String unnamed = mail("<p>Password: kestrel-42</p>");
        String meeting = mail("<p>Class at 5: <a href=\"https://us02web.zoom.us/j/8123?pwd=AbC123xyz\">Join class</a></p>");
        String sentence = mail("<p>Username: name-1</p><p>If your password is not working, write to us.</p>");
        List<Map<String, Object>> others = jdbc.queryForList(
                "SELECT * FROM notification_log WHERE id IN (?, ?, ?) ORDER BY id", unnamed, meeting, sentence);
        OldLoginMails mails = mails("note", 200, OldLoginMails.NAMES_OF_A_LOGIN);

        OldLoginMails.Tally tally = mails.pass();

        assertEquals(4, tally.read());
        assertEquals(4, tally.withAWord());
        assertEquals(2, tally.named());
        assertEquals(2, tally.withAValue());
        assertEquals(1, tally.loginMails());
        assertEquals(1, tally.labelOnly());
        assertEquals(1, tally.changed());
        assertEquals(EmailService.CONFIDENTIAL_NOTE, body(login));
        assertEquals(others, jdbc.queryForList(
                "SELECT * FROM notification_log WHERE id IN (?, ?, ?) ORDER BY id", unnamed, meeting, sentence));
        assertEquals(List.of(unnamed), mails.valuesWithoutAName());
        assertEquals(List.of(sentence), mails.namesWithoutAValue());
    }

    @Test
    @DisplayName("the batches go through every row once, in the order of the ids")
    void batches() {
        List<String> logins = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            if (i % 3 == 0) logins.add(mail(LOGIN));
            else mail(i % 3 == 1 ? PLAIN : ABOUT);
        }
        add("EMAIL_EVENT", EARLIER, "Email Event: OPEN", null);

        OldLoginMails.Tally tally = mails("note", 4).pass();

        assertEquals(23, tally.read());
        assertEquals(8, tally.loginMails());
        assertEquals(8, tally.changed());
        assertEquals(jdbc.queryForObject("SELECT max(id) FROM notification_log WHERE notification_type = 'EMAIL'", String.class),
                tally.lastId());
        for (String id : logins) assertEquals(EmailService.CONFIDENTIAL_NOTE, body(id));
        assertEquals(8, jdbc.queryForObject("SELECT count(*) FROM notification_log WHERE body = ?", Integer.class,
                EmailService.CONFIDENTIAL_NOTE));
    }

    @Test
    @DisplayName("the database finds the word of a label in every language and in capitals")
    void theWordsTheDatabaseLooksFor() {
        List<String> ids = new ArrayList<>();
        for (String word : PasswordLabel.WORDS) {
            ids.add(mail("<p>" + word + ": kestrel-42</p>"));
            ids.add(mail("<p>" + word.toUpperCase(Locale.ROOT) + ": kestrel-42</p>"));
            ids.add(mail("<p>" + word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1) + ": kestrel-42</p>"));
        }
        String inTheSubjectOnly = add("EMAIL", EARLIER, PLAIN, "{\"subject\":\"ПАРОЛЬ: kestrel-42\"}");

        OldLoginMails.Tally tally = mails("note", 200).pass();

        assertEquals(ids.size() + 1, tally.withAWord());
        assertEquals(ids.size() + 1, tally.loginMails());
        for (String id : ids) assertEquals(EmailService.CONFIDENTIAL_NOTE, body(id), id);
        assertEquals("{\"subject\":\"" + KeptText.SUBJECT + "\"}", payload(inTheSubjectOnly));
    }

    @Test
    @DisplayName("a long text is read whole")
    void aLongText() {
        String filler = "<p>Class at 5 in room 12.</p>\n".repeat(OldLoginMails.LONGEST_IN_A_BATCH / 30 + 1);
        String login = mail(filler + LOGIN);
        String about = mail(filler + ABOUT);
        String plain = mail(filler);

        OldLoginMails.Tally tally = mails("note", 200).pass();

        assertEquals(3, tally.read());
        assertEquals(2, tally.withAWord());
        assertEquals(1, tally.changed());
        assertEquals(EmailService.CONFIDENTIAL_NOTE, body(login));
        assertEquals(filler + ABOUT, body(about));
        assertEquals(filler, body(plain));
    }

    @Test
    @DisplayName("a row without a text and without a subject is read and left")
    void anEmptyRow() {
        String empty = add("EMAIL", EARLIER, null, null);

        OldLoginMails.Tally tally = mails("note", 200).pass();

        assertEquals(1, tally.read());
        assertEquals(0, tally.withAWord());
        assertNull(body(empty));
    }

    @Test
    @DisplayName("while another transaction holds the lock no row is read")
    void theLockIsHeld() throws Exception {
        String login = mail(LOGIN);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        TransactionTemplate another = new TransactionTemplate(new DataSourceTransactionManager(database));
        Thread holder = new Thread(() -> another.execute(status -> {
            jdbc.execute("SELECT pg_advisory_xact_lock(" + OldLoginMails.LOCK_KEY + ")");
            held.countDown();
            try {
                done.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        holder.start();
        try {
            assertTrue(held.await(10, TimeUnit.SECONDS));

            OldLoginMails.Tally tally = mails("note", 200).pass();

            assertEquals(0, tally.read());
            assertEquals(LOGIN, body(login));
        } finally {
            done.countDown();
            holder.join(10_000);
        }
        // Once it is free, the pass reads.
        assertEquals(1, mails("note", 200).pass().changed());
    }
}
