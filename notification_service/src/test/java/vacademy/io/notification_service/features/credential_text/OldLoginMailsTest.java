package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.notification_service.service.EmailService;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The mails the history kept before it stopped keeping the text of a login mail: which of them a pass
 * counts, which it changes, and what it leaves alone. The table stands here as a list; the statements
 * themselves run in {@link OldLoginMailsPostgresTest}.
 */
class OldLoginMailsTest {

    private static final String BEFORE = "2026-06-01T00:00:00Z";
    private static final String EARLIER = "2026-05-01 10:00:00";
    private static final String LATER = "2026-06-01 00:00:00";

    private static final String LOGIN = "<table><tr><td>Username</td> <td> <span>name-1</span> </td></tr>"
            + "<tr><td>Temporary Password</td> <td> <span>kestrel-42</span> </td></tr></table>";
    private static final String ABOUT = "<p>Forgot your password? Ask us at the office.</p>";
    private static final String PLAIN = "<p>Class at 5 in room 12.</p>";

    /** A row of the table. */
    private static final class Stored {
        final String id;
        final String type;
        final String date;
        String body;
        String payload;

        Stored(String id, String type, String date, String body, String payload) {
            this.id = id;
            this.type = type;
            this.date = date;
            this.body = body;
            this.payload = payload;
        }
    }

    /** The table as a list, answering the statements of a pass as the database does. */
    private static final class Table extends JdbcTemplate {
        final List<Stored> rows = new ArrayList<>();
        final List<String> batchesAfter = new ArrayList<>();
        final List<String> readAlone = new ArrayList<>();
        int changes;
        boolean lockIsFree = true;
        int failAtBatch = -1;

        Stored add(String id, String type, String date, String body, String payload) {
            Stored row = new Stored(id, type, date, body, payload);
            rows.add(row);
            return row;
        }

        Stored mail(String id, String body) {
            return add(id, "EMAIL", EARLIER, body, "{\"subject\":\"Welcome\",\"templateName\":\"welcome\"}");
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T queryForObject(String sql, Class<T> type, Object... args) {
            if (sql.startsWith("SELECT pg_try_advisory_xact_lock")) {
                assertEquals(OldLoginMails.LOCK_KEY, args[0]);
                return (T) Boolean.valueOf(lockIsFree);
            }
            assertTrue(sql.startsWith("SELECT body FROM notification_log WHERE id = ?"), sql);
            readAlone.add((String) args[0]);
            return (T) row((String) args[0]).body;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            assertTrue(sql.contains("FROM notification_log") && sql.contains("notification_type = 'EMAIL'"), sql);
            int longest = (Integer) args[0];
            String after = (String) args[1];
            String before = (String) args[2];
            int limit = (Integer) args[3];
            batchesAfter.add(after);
            if (batchesAfter.size() == failAtBatch) throw new DataAccessResourceFailureException("no connection");
            Pattern aWord = Pattern.compile(OldLoginMails.A_WORD);
            List<T> batch = new ArrayList<>();
            rows.stream().filter(row -> row.id.compareTo(after) > 0 && "EMAIL".equals(row.type)
                            && row.date != null && row.date.compareTo(before) < 0)
                    .sorted(Comparator.comparing(row -> row.id)).limit(limit).forEach(row -> {
                        String text = row.body == null ? "" : row.body;
                        boolean withAWord = aWord.matcher(text.toLowerCase(Locale.ROOT)).find() || aWord
                                .matcher(row.payload == null ? "" : row.payload.toLowerCase(Locale.ROOT)).find();
                        batch.add((T) new OldLoginMails.Row(row.id, withAWord,
                                withAWord && text.length() <= longest ? text : null, withAWord ? row.payload : null));
                    });
            return batch;
        }

        @Override
        public int update(String sql, Object... args) {
            assertTrue(sql.startsWith("UPDATE notification_log SET body = ?")
                    && sql.endsWith("WHERE id = ? AND notification_type = 'EMAIL'"), sql);
            Stored row = row((String) args[args.length - 1]);
            if (!"EMAIL".equals(row.type)) return 0;
            row.body = (String) args[0];
            if (args.length == 3) row.payload = (String) args[1];
            changes++;
            return 1;
        }

        Stored row(String id) {
            return rows.stream().filter(row -> row.id.equals(id)).findFirst().orElseThrow();
        }
    }

    private final Table table = new Table();

    /** What a mail has to call its login; {@link OldLoginMails#ANY_MAIL} where a test is about the password alone. */
    private String loginNames = OldLoginMails.NAMES_OF_A_LOGIN;

    /** The transaction of this batch (the first is 1) does not arrive: all of it is undone. */
    private int commitFailsAtBatch = -1;

    private TransactionTemplate transactions() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        AtomicInteger batches = new AtomicInteger();
        when(tx.execute(any())).thenAnswer(call -> {
            Object read = ((TransactionCallback<?>) call.getArgument(0)).doInTransaction(null);
            if (batches.incrementAndGet() == commitFailsAtBatch) throw new TransactionSystemException("no commit");
            return read;
        });
        return tx;
    }

    private OldLoginMails pass(String mode, String before, int batch, String afterId) {
        return new OldLoginMails(table, transactions(), new ObjectMapper(), mode, before, batch, 0, 0, afterId, loginNames);
    }

    private OldLoginMails pass(String mode) {
        return pass(mode, BEFORE, 200, "");
    }

    /** One row of each kind; the ids are in the order they are added. */
    private void oneOfEach() {
        table.mail("a1", LOGIN);
        table.mail("a2", ABOUT);
        table.mail("a3", PLAIN);
        table.add("a4", "EMAIL", EARLIER, PLAIN,
                "{\"subject\":\"Your username is name-1 and your password is kestrel-42\",\"templateName\":\"w\"}");
        table.mail("a5", EmailService.CONFIDENTIAL_NOTE);
        table.add("a6", "WHATSAPP_MESSAGE_OUTGOING", EARLIER, "Password: kestrel-42", null);
        table.add("a7", "EMAIL", LATER, LOGIN, null);
        table.add("a8", "EMAIL", null, LOGIN, null);
    }

    // ==================== The switch ====================

    @ParameterizedTest
    @ValueSource(strings = {"off", "", "  ", "keep", "drop", "yes", "counting", "notes"})
    @DisplayName("off, and every value that is none of the three, reads no row")
    void off(String mode) {
        oneOfEach();
        OldLoginMails mails = pass(mode);

        assertFalse(mails.reads());
        assertEquals(new OldLoginMails.Tally(0, 0, 0, 0, 0, 0, 0, 0, ""), mails.pass());
        mails.start();
        assertFalse(mails.running());
        assertTrue(table.batchesAfter.isEmpty());
        assertEquals(0, table.changes);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "2026-06-01", "2026-06-01 00:00:00", "yesterday", "1767225600"})
    @DisplayName("without an instant to read up to, no row is read, whatever the mode")
    void withoutAnInstant(String before) {
        oneOfEach();
        for (String mode : List.of("count", "note")) {
            OldLoginMails mails = pass(mode, before, 200, "");
            assertFalse(mails.reads());
            mails.pass();
        }
        assertFalse(pass("note", null, 200, "").reads());
        assertTrue(table.batchesAfter.isEmpty());
        assertEquals(0, table.changes);
    }

    @ParameterizedTest
    @ValueSource(strings = {"count", "COUNT", " Count ", "note", "NOTE", " note "})
    @DisplayName("a mode counts however it is written")
    void howAModeIsWritten(String mode) {
        assertTrue(pass(mode).reads());
    }

    // ==================== What a pass counts and changes ====================

    @Test
    @DisplayName("count reads every mail from before the instant and writes nothing")
    void count() {
        oneOfEach();

        OldLoginMails.Tally tally = pass("count").pass();

        // a1..a5 are mails from before the instant; a1, a2 and a4 have a word; a1 and a4 tell a login.
        assertEquals(new OldLoginMails.Tally(5, 3, 2, 2, 2, 1, 0, 0, "a5"), tally);
        assertEquals(0, table.changes);
        assertEquals(LOGIN, table.row("a1").body);
        assertEquals(List.of("", "a5"), table.batchesAfter);
    }

    @Test
    @DisplayName("note leaves the note in place of the text of a login mail, and of nothing else")
    void note() throws Exception {
        oneOfEach();

        OldLoginMails.Tally tally = pass("note").pass();

        assertEquals(new OldLoginMails.Tally(5, 3, 2, 2, 2, 1, 0, 2, "a5"), tally);
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("a1").body);
        assertEquals("{\"subject\":\"Welcome\",\"templateName\":\"welcome\"}", table.row("a1").payload);
        assertEquals(ABOUT, table.row("a2").body);
        assertEquals(PLAIN, table.row("a3").body);
        // A subject that shows the password: the fixed words, where a later event of the mail looks for them.
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("a4").body);
        assertTrue(table.row("a4").payload.contains("\"subject\":\"" + KeptText.SUBJECT + "\""), table.row("a4").payload);
        JsonNode payload = new ObjectMapper().readTree(table.row("a4").payload);
        assertEquals("w", payload.get("templateName").asText());
        assertEquals(2, payload.size());
        // Another kind of message, a mail from the instant on, and one without a date.
        assertEquals("Password: kestrel-42", table.row("a6").body);
        assertEquals(LOGIN, table.row("a7").body);
        assertEquals(LOGIN, table.row("a8").body);
        assertEquals(2, table.changes);
    }

    @Test
    @DisplayName("a second pass finds nothing left to change")
    void aSecondPass() {
        oneOfEach();
        pass("note").pass();

        OldLoginMails.Tally again = pass("note").pass();

        // The subject of a1 has no word, and a4 now has neither a word in its text nor in its subject.
        assertEquals(new OldLoginMails.Tally(5, 1, 0, 0, 0, 0, 0, 0, "a5"), again);
        assertEquals(2, table.changes);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<p><strong>Password:</strong> <span class=\"highlight\">kestrel-42</span></p>",
            "<div><span>Password</span>kestrel-42</div> </div> <p> <a href=\"https://learn.example.com\">Log in</a></p>",
            "<tr><td>Password</td></tr><tr><td>kestrel-42</td></tr></table>",
            "<tr> <td>Password</td> <td>kestrel-42</td> </tr>",
            "<td style=\"color:#555\">Temporary Password</td> <td> <span style=\"font-weight:600\">kestrel-42</span> </td>",
            // a row of a mail builder: each cell in tables of its own
            "<td><div>Temporary Password:</div></td></tr></tbody></table></td></tr></tbody></table></div>"
                    + "<!--[if mso]></td><td width=\"290\"><![endif]--><div><table><tbody><tr><td><table><tbody><tr><td><div><strong>kestrel-42</strong></div></td></tr></tbody></table>",
            "Username: name-1\nPassword: kestrel-42\n", "ПАРОЛЬ: kestrel-42", "Құпиясөз: kestrel-42",
            "CONTRASEÑA: kestrel-42", "पासवर्ड: kestrel-42", "كلمة المرور: kestrel-42", "Mot de passe : kestrel-42",
            "PWD: kestrel-42", "Passwd = kestrel-42"})
    @DisplayName("a login mail is one however it lays its password out, in every language of the labels")
    void aLoginMail(String text) {
        loginNames = OldLoginMails.ANY_MAIL;
        table.mail("m1", text);

        assertEquals(new OldLoginMails.Tally(1, 1, 1, 1, 1, 0, 0, 1, "m1"), pass("note").pass());
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("m1").body);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<p>Forgot your password? <a href=\"https://learner.example.com/r\">Reset</a></p>",
            "<a href=\"https://learner.example.com/r\">Reset password</a>", "Choose a password when you first sign in.",
            "<p>Meeting password: 4411</p>", "<p>Passcode: 4411</p>", "Use the passage on page 12.", "",
            // a label and no password after it
            "<p>If your password is not working, write to us.</p>", "<p>Your password is the same as before.</p>",
            "<a href=\"https://learner.example.com/p\">Password</a>", "<p>Username: name-1</p><p>Password: ********</p>",
            // the link to a meeting
            "<p>Class at 5: <a href=\"https://us02web.zoom.us/j/8123?pwd=AbC123xyz\">Join class</a></p>",
            "Join the class: https://us02web.zoom.us/j/8123?pwd=AbC123xyz\nSee you there",
            // the name of a link, a heading, words in bold
            "<a href=\"https://learner.example.com/p\">New password</a>", "Set a <b>new password</b> at the first login.",
            "<h2>Your password</h2><p>Reset it here.</p>",
            // a row of a mail builder whose next cell holds no password
            "<td><div>Temporary Password:</div></td></tr></tbody></table></td></tr></tbody></table></div>"
                    + "<!--[if mso]></td><td width=\"290\"><![endif]--><div><table><tbody><tr><td><table><tbody><tr><td><div><strong>Sent by text message</strong></div></td></tr></tbody></table>"})
    @DisplayName("a mail that only writes about passwords stays as it is, whatever it has to name")
    void notALoginMail(String text) {
        loginNames = OldLoginMails.ANY_MAIL;
        table.mail("m1", text);

        OldLoginMails.Tally tally = pass("note").pass();

        assertEquals(0, tally.withAValue());
        assertEquals(0, tally.loginMails());
        assertEquals(text, table.row("m1").body);
        assertEquals(0, table.changes);
    }

    // ==================== The login a password is for ====================

    /** A password without the name of a login, the name without a password, both, and a label alone. */
    private void someWithAName() {
        table.mail("n1", "<p>Password: kestrel-42</p>");
        table.mail("n2", "<p>Username: name-1</p><p>Forgot your password? Ask us at the office.</p>");
        table.mail("n3", "<p>Login ID: name-1</p><p>Password: kestrel-42</p>");
        table.mail("n4", "<td>USER&nbsp;NAME</td><td>name-1</td></tr><tr><td>Password</td><td>kestrel-42</td>");
        table.mail("n5", "<p>Username: name-1</p><p>If your password is not working, write to us.</p>");
    }

    @Test
    @DisplayName("a mail is changed when it shows a password and names the login; one with either alone is counted and stays")
    void aPasswordAndTheNameOfItsLogin() {
        someWithAName();
        OldLoginMails mails = pass("note");

        OldLoginMails.Tally tally = mails.pass();

        assertEquals(new OldLoginMails.Tally(5, 5, 4, 3, 2, 0, 1, 2, "n5"), tally);
        assertEquals("<p>Password: kestrel-42</p>", table.row("n1").body);
        assertTrue(table.row("n2").body.startsWith("<p>Username: name-1</p>"));
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("n3").body);
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("n4").body);
        assertTrue(table.row("n5").body.startsWith("<p>Username: name-1</p>"));
        // For a look by hand: the ids of those that stay with one of the two.
        assertEquals(List.of("n1"), mails.valuesWithoutAName());
        assertEquals(List.of("n2", "n5"), mails.namesWithoutAValue());
    }

    @Test
    @DisplayName("count gives the same counts and the same ids, and writes nothing")
    void countWithNames() {
        someWithAName();
        OldLoginMails mails = pass("count");

        assertEquals(new OldLoginMails.Tally(5, 5, 4, 3, 2, 0, 1, 0, "n5"), mails.pass());
        assertEquals(List.of("n1"), mails.valuesWithoutAName());
        assertEquals(List.of("n2", "n5"), mails.namesWithoutAValue());
        assertEquals(0, table.changes);
    }

    @Test
    @DisplayName("with * for the names every mail that shows a password is changed")
    void everyMailThatShowsAPassword() {
        loginNames = " * ";
        someWithAName();
        OldLoginMails mails = pass("note");

        assertEquals(new OldLoginMails.Tally(5, 5, 5, 3, 3, 0, 1, 3, "n5"), mails.pass());
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("n1").body);
        assertTrue(table.row("n5").body.startsWith("<p>Username: name-1</p>"));
        assertEquals(List.of(), mails.valuesWithoutAName());
        assertEquals(List.of("n2", "n5"), mails.namesWithoutAValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", ",", " , ,"})
    @DisplayName("a setting without a name is the one of the usual names")
    void noNameInTheSetting(String names) {
        loginNames = names;
        someWithAName();

        assertEquals(new OldLoginMails.Tally(5, 5, 4, 3, 2, 0, 1, 2, "n5"), pass("note").pass());
    }

    @Test
    @DisplayName("the setting can name other words for a login, however they are spaced and written")
    void otherNames() {
        loginNames = "roll number , E-mail (login)";
        table.mail("r1", "<p>Roll&nbsp;&nbsp;NUMBER: 12</p><p>Password: kestrel-42</p>");
        table.mail("r2", "<p>e-mail (login): name-1@example.com</p><p>Password: kestrel-42</p>");
        table.mail("r3", "<p>Username: name-1</p><p>Password: kestrel-42</p>");
        table.mail("r4", "<p>Enrollment number: 12</p><p>Password: kestrel-42</p>");
        OldLoginMails mails = pass("note");

        assertEquals(new OldLoginMails.Tally(4, 4, 2, 4, 2, 0, 0, 2, "r4"), mails.pass());
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("r1").body);
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("r2").body);
        assertEquals(List.of("r3", "r4"), mails.valuesWithoutAName());
    }

    @Test
    @DisplayName("the name of a login counts in the subject as in the text")
    void theNameInTheSubject() {
        table.add("s1", "EMAIL", EARLIER, "<p>Password: kestrel-42</p>", "{\"subject\":\"Your username: name-1\"}");

        assertEquals(new OldLoginMails.Tally(1, 1, 1, 1, 1, 0, 0, 1, "s1"), pass("note").pass());
        assertEquals("{\"subject\":\"Your username: name-1\"}", table.row("s1").payload);
    }

    @Test
    @DisplayName("of each kind that stays only the first ids are kept for a look")
    void theFirstIds() {
        for (int i = 100; i < 100 + OldLoginMails.MOST_IDS_FOR_A_LOOK + 15; i++) {
            table.mail("v" + i, "<p>Password: kestrel-42</p>");
            table.mail("w" + i, "<p>Username: name-1</p>" + ABOUT);
        }
        OldLoginMails mails = pass("count", BEFORE, 7, "");

        mails.pass();

        assertEquals(OldLoginMails.MOST_IDS_FOR_A_LOOK, mails.valuesWithoutAName().size());
        assertEquals("v100", mails.valuesWithoutAName().get(0));
        assertEquals(OldLoginMails.MOST_IDS_FOR_A_LOOK, mails.namesWithoutAValue().size());
        assertEquals("w100", mails.namesWithoutAValue().get(0));
    }

    @Test
    @DisplayName("a row without a text, or with a subject that cannot be read, is read like any other")
    void rowsThatLackAPart() {
        loginNames = OldLoginMails.ANY_MAIL;
        table.add("b1", "EMAIL", EARLIER, null, null);
        table.add("b2", "EMAIL", EARLIER, null, "{\"subject\":\"Password: kestrel-42\"}");
        table.add("b3", "EMAIL", EARLIER, LOGIN, "not json, password");
        table.add("b4", "EMAIL", EARLIER, LOGIN, "[\"password\"]");
        table.add("b5", "EMAIL", EARLIER, PLAIN, "{\"subject\":{\"password\":\"x\"}}");

        OldLoginMails.Tally tally = pass("note").pass();

        assertEquals(new OldLoginMails.Tally(5, 4, 4, 3, 3, 1, 0, 3, "b5"), tally);
        assertNull(table.row("b1").body);
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("b2").body);
        assertEquals("{\"subject\":\"" + KeptText.SUBJECT + "\"}", table.row("b2").payload);
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("b3").body);
        assertEquals("not json, password", table.row("b3").payload);
        assertEquals("[\"password\"]", table.row("b4").payload);
        assertEquals(PLAIN, table.row("b5").body);
    }

    @Test
    @DisplayName("a long text is read alone, and read whole")
    void aLongText() {
        String filler = "<p>Class at 5 in room 12.</p>\n".repeat(OldLoginMails.LONGEST_IN_A_BATCH / 30 + 1);
        table.mail("c1", filler + LOGIN);
        table.mail("c2", filler);
        table.mail("c3", filler + ABOUT);
        table.mail("c4", LOGIN);

        OldLoginMails.Tally tally = pass("note").pass();

        assertEquals(new OldLoginMails.Tally(4, 3, 2, 2, 2, 0, 0, 2, "c4"), tally);
        // Only the long ones that have a word are asked for again.
        assertEquals(List.of("c1", "c3"), table.readAlone);
        assertEquals(EmailService.CONFIDENTIAL_NOTE, table.row("c1").body);
        assertEquals(filler + ABOUT, table.row("c3").body);
    }

    // ==================== How a pass goes through the rows ====================

    @Test
    @DisplayName("the batches follow each other by id until one comes back empty")
    void batches() {
        for (int i = 1; i <= 7; i++) table.mail("d" + i, i % 2 == 0 ? LOGIN : PLAIN);

        OldLoginMails.Tally tally = pass("note", BEFORE, 3, "").pass();

        assertEquals(List.of("", "d3", "d6", "d7"), table.batchesAfter);
        assertEquals(new OldLoginMails.Tally(7, 3, 3, 3, 3, 0, 0, 3, "d7"), tally);
    }

    @Test
    @DisplayName("a pass can start after an id")
    void afterAnId() {
        for (int i = 1; i <= 5; i++) table.mail("d" + i, LOGIN);

        OldLoginMails.Tally tally = pass("note", BEFORE, 2, " d3 ").pass();

        assertEquals(List.of("d3", "d5"), table.batchesAfter);
        assertEquals(new OldLoginMails.Tally(2, 2, 2, 2, 2, 0, 0, 2, "d5"), tally);
        assertEquals(LOGIN, table.row("d3").body);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -5, 1})
    @DisplayName("a batch has at least one row")
    void theSmallestBatch(int batch) {
        for (int i = 1; i <= 3; i++) table.mail("d" + i, LOGIN);

        assertEquals(3, pass("count", BEFORE, batch, "").pass().read());
        assertEquals(List.of("", "d1", "d2", "d3"), table.batchesAfter);
    }

    @Test
    @DisplayName("while another pod holds the lock nothing is read, and the pass ends")
    void theLockIsHeld() {
        oneOfEach();
        table.lockIsFree = false;

        assertEquals(new OldLoginMails.Tally(0, 0, 0, 0, 0, 0, 0, 0, ""), pass("note").pass());
        assertTrue(table.batchesAfter.isEmpty());
        assertEquals(0, table.changes);
    }

    @Test
    @DisplayName("a batch that fails ends the pass; what was done before it stays")
    void aBatchFails() {
        for (int i = 1; i <= 6; i++) table.mail("d" + i, LOGIN);
        table.failAtBatch = 2;

        OldLoginMails.Tally tally = pass("note", BEFORE, 2, "").pass();

        assertEquals(new OldLoginMails.Tally(2, 2, 2, 2, 2, 0, 0, 2, "d2"), tally);
        assertEquals(List.of("", "d2"), table.batchesAfter);
        assertEquals(LOGIN, table.row("d3").body);
    }

    @Test
    @DisplayName("a batch whose transaction does not arrive is not counted: the pass ends at the batch before it")
    void aCommitFails() {
        table.mail("d1", LOGIN);
        table.mail("d2", LOGIN);
        table.mail("d3", "<p>Password: kestrel-42</p>");
        table.mail("d4", LOGIN);
        table.mail("d5", LOGIN);
        commitFailsAtBatch = 2;
        OldLoginMails mails = pass("note", BEFORE, 2, "");

        OldLoginMails.Tally tally = mails.pass();

        assertEquals(new OldLoginMails.Tally(2, 2, 2, 2, 2, 0, 0, 2, "d2"), tally);
        assertEquals(List.of("", "d2"), table.batchesAfter);
        // Nor are the ids of its rows kept: the database has undone what the batch did.
        assertEquals(List.of(), mails.valuesWithoutAName());
    }

    @Test
    @DisplayName("a number in the settings that is none does not keep the service from starting: the usual one is used")
    void aNumberThatIsNone() {
        for (int i = 1; i <= 3; i++) table.mail("d" + i, LOGIN);

        OldLoginMails mails = new OldLoginMails(table, transactions(), new ObjectMapper(), "count", BEFORE,
                "abc", "0", "0", "", OldLoginMails.NAMES_OF_A_LOGIN);
        assertEquals(3, mails.pass().read());
        assertEquals(List.of("", "d3"), table.batchesAfter);

        for (String number : new String[]{"", " ", "1.5", "1e3", "ten", null}) {
            assertTrue(new OldLoginMails(table, transactions(), new ObjectMapper(), "count", BEFORE,
                    number, number, number, "", null).reads(), String.valueOf(number));
        }
        // One that is a number counts as it is written, within what a batch can be.
        table.batchesAfter.clear();
        new OldLoginMails(table, transactions(), new ObjectMapper(), "count", BEFORE, " 1 ", "0", "0", "", "").pass();
        assertEquals(List.of("", "d1", "d2", "d3"), table.batchesAfter);
        table.batchesAfter.clear();
        new OldLoginMails(table, transactions(), new ObjectMapper(), "count", BEFORE, "-7", "-1", "-1", "", "").pass();
        assertEquals(List.of("", "d1", "d2", "d3"), table.batchesAfter);
    }

    @Test
    @DisplayName("once the service stops, no further batch is read")
    void theServiceStops() {
        oneOfEach();
        OldLoginMails mails = pass("note");
        mails.stop();

        assertEquals(new OldLoginMails.Tally(0, 0, 0, 0, 0, 0, 0, 0, ""), mails.pass());
        assertTrue(table.batchesAfter.isEmpty());
    }

    @Test
    @DisplayName("a stop of the service ends a pass that waits between two batches")
    void aStopDuringThePause() throws Exception {
        for (int i = 1; i <= 5; i++) table.mail("d" + i, LOGIN);
        OldLoginMails mails = new OldLoginMails(table, transactions(), new ObjectMapper(), "note", BEFORE, 1, 60_000, 0, "",
                loginNames);

        mails.start();
        long until = System.currentTimeMillis() + 10_000;
        while (table.batchesAfter.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(10);
        Thread.sleep(100);
        assertTrue(mails.running());
        mails.stop();
        while (mails.running() && System.currentTimeMillis() < until) Thread.sleep(10);

        assertFalse(mails.running());
        assertEquals(List.of(""), table.batchesAfter);
        assertEquals(1, table.changes);
    }

    @Test
    @DisplayName("a start of the service starts one pass, on a thread of its own")
    void oneStartOnePass() throws Exception {
        oneOfEach();
        OldLoginMails mails = pass("note");

        mails.start();
        mails.start();

        long until = System.currentTimeMillis() + 10_000;
        while (table.batchesAfter.size() < 2 && System.currentTimeMillis() < until) Thread.sleep(10);
        Thread.sleep(100);
        assertEquals(List.of("", "a5"), table.batchesAfter);
        assertEquals(2, table.changes);
    }

    // ==================== The words the database looks for ====================

    @Test
    @DisplayName("every word of a label has a part the database looks for, in capitals too")
    void everyWordOfALabel() {
        Pattern aWord = Pattern.compile(OldLoginMails.A_WORD);
        for (String word : PasswordLabel.WORDS) {
            String capital = word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
            for (String written : List.of(word, word.toUpperCase(Locale.ROOT), capital)) {
                // As a database that knows the script makes small letters of it, and as one that only knows a to z.
                assertTrue(aWord.matcher(written.toLowerCase(Locale.ROOT)).find(), written);
                assertTrue(aWord.matcher(smallLettersAToZ(written)).find(), written);
                assertTrue(PasswordLabel.in(written + ": kestrel-42"), written);
            }
        }
    }

    private static String smallLettersAToZ(String text) {
        StringBuilder small = new StringBuilder();
        for (char c : text.toCharArray()) small.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
        return small.toString();
    }
}
