package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.notification_service.service.EmailService;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * {@code credential-mails.old-rows} (env CREDENTIAL_MAILS_OLD_ROWS): the mails the message history kept
 * before {@code credential-mails.text=drop}. Of such a mail only the row is left, so it is read by its
 * words, as {@link CredentialMailText} reads a mail that arrives filled in.
 * <ul>
 *   <li>{@code off} (default, and any other value): no row is read.</li>
 *   <li>{@code count}: every such mail is read and counted. Nothing is written.</li>
 *   <li>{@code note}: a mail that tells a person their login keeps the note in place of its text, and
 *       the fixed words in place of a subject that shows the password, as a new one does.</li>
 * </ul>
 * A mail tells a login when a password stands after a label in it and it names the login the password
 * is for: one of {@code credential-mails.old-rows.login-names} ("username", "login id", ...; {@code *}:
 * every mail that shows a password). A mail with only one of the two stays as it is and is counted; the
 * ids of a few such mails are written at the end of a pass, for a look by hand.
 * <p>
 * Only mails from before {@code credential-mails.old-rows.before} (an instant, as 2026-01-31T18:30:00Z)
 * are read; without it no row is. There is one pass for each start of the service, some minutes after
 * it, on a thread of its own: batches in the order of the ids, with a pause after each.
 * {@code credential-mails.old-rows.after-id} starts it after that id. One pod reads a batch at a time: a
 * transaction-scoped advisory lock (pgbouncer runs in transaction mode, where a session lock would
 * stay with the connection). What it writes to the log are counts and ids of rows, never a text.
 */
@Slf4j
@Component
public class OldLoginMails {

    static final long LOCK_KEY = 0x4F4C444C4F47494EL; // "OLDLOGIN"

    /**
     * A part of every word {@link PasswordLabel} knows, as the database finds it in a text in small
     * letters; in capitals too where the database may not know the small letter of a script. A row
     * without any of them, in its text and in its subject, has no label and its text is not sent here.
     */
    static final String A_WORD = "pass|pwd|ароль|АРОЛЬ|ұпиясөз|ҰПИЯСӨЗ|पासवर्ड|المرور|contrase";

    /** A longer text is read alone, after its batch. */
    static final int LONGEST_IN_A_BATCH = 100_000;

    /** What a mail calls the login it tells, when the setting names nothing else. */
    static final String NAMES_OF_A_LOGIN = "username,user name,user id,userid,login id,loginid";

    /** In place of the names: every mail that shows a password tells a login. */
    static final String ANY_MAIL = "*";

    /** Of each kind of mail that stays, so many ids are written at the end of a pass. */
    static final int MOST_IDS_FOR_A_LOOK = 40;

    private static final String SPACE_IN_A_NAME = "(?:\\s|\u00a0|&nbsp;|&#160;){1,3}";
    private static final int DEFAULT_BATCH = 200;
    private static final int LARGEST_BATCH = 1000;
    private static final long DEFAULT_PAUSE_MS = 1000;
    private static final long DEFAULT_START_AFTER_MS = 180_000;

    private static final int MOST_TRIES_FOR_THE_LOCK = 30;
    private static final int BATCHES_FOR_A_LINE = 25;

    private static final String BATCH = """
            SELECT id, with_a_word, CASE WHEN with_a_word AND characters <= ? THEN text END,
                   CASE WHEN with_a_word THEN message_payload END
            FROM (SELECT id, text, message_payload, length(text) AS characters,
                         lower(text) ~ '%1$s' OR lower(coalesce(message_payload, '')) ~ '%1$s' AS with_a_word
                  FROM (SELECT id, coalesce(body, '') || '' AS text, message_payload
                        FROM notification_log
                        WHERE id > ? AND notification_type = 'EMAIL' AND notification_date < CAST(? AS timestamp)
                        ORDER BY id
                        LIMIT ?) rows_of_the_batch
                  OFFSET 0) read_once
            ORDER BY id
            """.formatted(A_WORD);

    private static final String ONE_TEXT = "SELECT body FROM notification_log WHERE id = ?";

    private static final String NOTE =
            "UPDATE notification_log SET body = ? WHERE id = ? AND notification_type = 'EMAIL'";

    private static final String NOTE_AND_SUBJECT =
            "UPDATE notification_log SET body = ?, message_payload = ? WHERE id = ? AND notification_type = 'EMAIL'";

    enum Mode {
        OFF, COUNT, NOTE
    }

    /** A row of a batch: {@code text} is null when it has none of the words, or is read alone. */
    record Row(String id, boolean withAWord, String text, String payload) {
    }

    /**
     * What a pass has read. {@code named}: mails with a word that name a login; {@code withAValue}: mails
     * in which a password stands after a label; {@code loginMails}: those that do both, which
     * {@code note} changes; {@code subjects}: those of them whose subject shows the password;
     * {@code labelOnly}: mails with a label and no password after it. {@code changed} stays 0 with
     * {@code count}.
     */
    record Tally(long read, long withAWord, long named, long withAValue, long loginMails, long subjects,
            long labelOnly, long changed, String lastId) {

        private Tally plus(Tally batch) {
            return new Tally(read + batch.read, withAWord + batch.withAWord, named + batch.named,
                    withAValue + batch.withAValue, loginMails + batch.loginMails, subjects + batch.subjects,
                    labelOnly + batch.labelOnly, changed + batch.changed, batch.lastId);
        }
    }

    /** What a batch has read, and the ids of the first of its mails that stay with one of the two. */
    private record Batch(Tally counts, List<String> valuesWithoutAName, List<String> namesWithoutAValue) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Mode mode;
    /** The mails from before it are read: a time of day in UTC, as the rows have it. Null: none is. */
    private final String before;
    private final int batch;
    private final long pauseMs;
    private final long startAfterMs;
    private final String afterId;
    /** What a mail calls a login. Null: no name is asked for. */
    private final Pattern loginNames;

    private final AtomicBoolean started = new AtomicBoolean();
    private volatile boolean stopping;
    private volatile Thread thread;

    /** Of the pass that runs: the ids of the first mails that stay with one of the two. */
    private final List<String> valuesWithoutAName = new ArrayList<>();
    private final List<String> namesWithoutAValue = new ArrayList<>();

    /** The numbers come as they are written: one that is none must not keep the service from starting. */
    @Autowired
    public OldLoginMails(JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper json,
            @Value("${credential-mails.old-rows:off}") String mode,
            @Value("${credential-mails.old-rows.before:}") String before,
            @Value("${credential-mails.old-rows.batch:200}") String batch,
            @Value("${credential-mails.old-rows.pause-ms:1000}") String pauseMs,
            @Value("${credential-mails.old-rows.start-after-ms:180000}") String startAfterMs,
            @Value("${credential-mails.old-rows.after-id:}") String afterId,
            @Value("${credential-mails.old-rows.login-names:" + NAMES_OF_A_LOGIN + "}") String loginNames) {
        this(jdbc, tx, json, mode, before,
                (int) Math.max(1, Math.min(numberOf("batch", batch, DEFAULT_BATCH), LARGEST_BATCH)),
                numberOf("pause-ms", pauseMs, DEFAULT_PAUSE_MS),
                numberOf("start-after-ms", startAfterMs, DEFAULT_START_AFTER_MS), afterId, loginNames);
    }

    OldLoginMails(JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper json, String mode, String before,
            int batch, long pauseMs, long startAfterMs, String afterId, String loginNames) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.mode = modeOf(mode);
        this.before = timeOf(before);
        this.batch = Math.max(1, Math.min(batch, LARGEST_BATCH));
        this.pauseMs = Math.max(0, pauseMs);
        this.startAfterMs = Math.max(0, startAfterMs);
        this.afterId = afterId == null ? "" : afterId.trim();
        String names = namesOf(loginNames);
        this.loginNames = names == null ? null : Pattern.compile(names, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        log.info("credential-mails.old-rows={} before={} login-names={}", this.mode.name().toLowerCase(Locale.ROOT),
                this.before == null ? "(none)" : this.before + " UTC", names == null ? "(any mail)" : names);
    }

    private static Mode modeOf(String value) {
        String mode = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return "count".equals(mode) ? Mode.COUNT : "note".equals(mode) ? Mode.NOTE : Mode.OFF;
    }

    private static long numberOf(String name, String value, long otherwise) {
        try {
            return Long.parseLong(value.trim());
        } catch (RuntimeException e) {
            log.warn("credential-mails.old-rows.{} is not a number: {} is used", name, otherwise);
            return otherwise;
        }
    }

    /**
     * The names as one pattern, with any space between the words of a name; null for {@link #ANY_MAIL}.
     * A setting without a name is the one of {@link #NAMES_OF_A_LOGIN}.
     */
    private static String namesOf(String setting) {
        String written = setting == null ? "" : setting.trim();
        if (ANY_MAIL.equals(written)) return null;
        String names = Arrays.stream(written.split(",")).map(String::trim).filter(name -> !name.isEmpty())
                .map(name -> Arrays.stream(name.split("\\s+")).map(Pattern::quote)
                        .collect(Collectors.joining(SPACE_IN_A_NAME)))
                .collect(Collectors.joining("|"));
        return names.isEmpty() ? namesOf(NAMES_OF_A_LOGIN) : names;
    }

    private boolean namesALogin(String text) {
        return loginNames == null || text != null && loginNames.matcher(text).find();
    }

    /** The rows hold the time of a mail without a zone, in UTC. */
    private static String timeOf(String instant) {
        if (instant == null || instant.isBlank()) return null;
        try {
            return DateTimeFormatter.ISO_LOCAL_DATE_TIME
                    .format(LocalDateTime.ofInstant(Instant.parse(instant.trim()), ZoneOffset.UTC)).replace('T', ' ');
        } catch (RuntimeException e) {
            log.warn("credential-mails.old-rows.before is not an instant (as 2026-01-31T18:30:00Z): no row is read");
            return null;
        }
    }

    /** Whether a pass would read rows. */
    boolean reads() {
        return mode != Mode.OFF && before != null;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!reads() || !started.compareAndSet(false, true)) return;
        Thread pass = new Thread(() -> {
            if (pause(startAfterMs)) pass();
        }, "old-login-mails");
        pass.setDaemon(true);
        thread = pass;
        pass.start();
    }

    @PreDestroy
    public void stop() {
        stopping = true;
        Thread pass = thread;
        if (pass != null) pass.interrupt();
    }

    /** Whether the thread of a pass is alive. */
    boolean running() {
        Thread pass = thread;
        return pass != null && pass.isAlive();
    }

    /** Of the last pass: ids of the first mails that show a password and name no login. */
    List<String> valuesWithoutAName() {
        return List.copyOf(valuesWithoutAName);
    }

    /** Of the last pass: ids of the first mails that name a login and show no password. */
    List<String> namesWithoutAValue() {
        return List.copyOf(namesWithoutAValue);
    }

    /** One pass: to the last row, until the service stops, or to the first batch that fails. */
    Tally pass() {
        Tally tally = new Tally(0, 0, 0, 0, 0, 0, 0, 0, afterId);
        if (!reads()) return tally;
        valuesWithoutAName.clear();
        namesWithoutAValue.clear();
        log.info("Stored login mails: a pass starts (mode={} after_id={})", mode, afterId.isEmpty() ? "(start)" : afterId);
        tally = batchesFrom(tally);
        log.info("Stored login mails: for a look by hand, ids of mails with a password and no name of a login: {}; "
                + "with the name of a login and no password: {}", valuesWithoutAName, namesWithoutAValue);
        return tally;
    }

    private Tally batchesFrom(Tally tally) {
        int batches = 0;
        int triesForTheLock = 0;
        try {
            while (!stopping) {
                String after = tally.lastId();
                Batch read = tx.execute(status -> {
                    Boolean locked = jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, LOCK_KEY);
                    return Boolean.TRUE.equals(locked) ? batchAfter(after) : null;
                });
                if (read == null) {
                    if (++triesForTheLock >= MOST_TRIES_FOR_THE_LOCK) {
                        log.info("Stored login mails: another pod reads them; this pass ends ({})", line(tally));
                        return tally;
                    }
                } else if (read.counts().read() == 0) {
                    log.info("Stored login mails: the pass is done (mode={} {})", mode, line(tally));
                    return tally;
                } else {
                    triesForTheLock = 0;
                    tally = tally.plus(read.counts());
                    keepForALook(valuesWithoutAName, read.valuesWithoutAName());
                    keepForALook(namesWithoutAValue, read.namesWithoutAValue());
                    if (++batches % BATCHES_FOR_A_LINE == 0) {
                        log.info("Stored login mails: so far (mode={} {})", mode, line(tally));
                    }
                }
                if (!pause(pauseMs)) break;
            }
            log.info("Stored login mails: the pass stops with the service (mode={} {})", mode, line(tally));
        } catch (RuntimeException | Error e) {
            if (stopping) {
                // A statement that the stop of the service cut short.
                log.info("Stored login mails: the pass stops with the service (mode={} {})", mode, line(tally));
            } else {
                // The message of a failed statement can quote a row: only the kind of failure is written.
                log.warn("Stored login mails: the pass stops after a failure of kind {} (mode={} {})",
                        e.getClass().getSimpleName(), mode, line(tally));
            }
        }
        return tally;
    }

    private static void keepForALook(List<String> kept, List<String> ofABatch) {
        for (String id : ofABatch) {
            if (kept.size() < MOST_IDS_FOR_A_LOOK) kept.add(id);
        }
    }

    /** Inside the locked transaction: the rows after {@code after}, read and, with {@code note}, changed. */
    private Batch batchAfter(String after) {
        List<Row> rows = jdbc.query(BATCH,
                (rs, i) -> new Row(rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getString(4)),
                LONGEST_IN_A_BATCH, after, before, batch);
        long withAWord = 0, named = 0, withAValue = 0, loginMails = 0, subjects = 0, labelOnly = 0, changed = 0;
        List<String> values = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Row row : rows) {
            if (!row.withAWord()) continue;
            withAWord++;
            String text = row.text() != null ? row.text() : jdbc.queryForObject(ONE_TEXT, String.class, row.id());
            String subject = subjectOf(row.payload());
            boolean namesALogin = namesALogin(subject) || namesALogin(text);
            if (namesALogin) named++;
            KeptText kept = CredentialMailText.read(subject, text);
            if (kept == KeptText.FULL) {
                if (PasswordLabel.in(text)) labelOnly++;
                if (namesALogin && names.size() < MOST_IDS_FOR_A_LOOK) names.add(row.id());
                continue;
            }
            withAValue++;
            if (!namesALogin) {
                if (values.size() < MOST_IDS_FOR_A_LOOK) values.add(row.id());
                continue;
            }
            loginMails++;
            if (kept == KeptText.NOTE_WITHOUT_SUBJECT) subjects++;
            if (mode == Mode.NOTE) changed += note(row, kept);
        }
        return new Batch(new Tally(rows.size(), withAWord, named, withAValue, loginMails, subjects, labelOnly, changed,
                rows.isEmpty() ? after : rows.get(rows.size() - 1).id()), values, names);
    }

    private int note(Row row, KeptText kept) {
        String payload = kept == KeptText.NOTE_WITHOUT_SUBJECT ? withoutItsSubject(row.payload()) : null;
        return payload == null
                ? jdbc.update(NOTE, EmailService.CONFIDENTIAL_NOTE, row.id())
                : jdbc.update(NOTE_AND_SUBJECT, EmailService.CONFIDENTIAL_NOTE, payload, row.id());
    }

    /** The subject a row holds beside its text; null when it holds none. */
    private String subjectOf(String payload) {
        JsonNode subject = read(payload).path(EmailService.SUBJECT_PAYLOAD_KEY);
        return subject.isTextual() ? subject.asText() : null;
    }

    /** {@code payload} with the fixed words as its subject and all else as it was; null when it cannot be read. */
    private String withoutItsSubject(String payload) {
        JsonNode node = read(payload);
        if (!node.isObject()) return null;
        ((ObjectNode) node).put(EmailService.SUBJECT_PAYLOAD_KEY, KeptText.SUBJECT);
        try {
            return json.writeValueAsString(node);
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode read(String payload) {
        try {
            JsonNode node = payload == null || payload.isBlank() ? null : json.readTree(payload);
            return node == null ? json.nullNode() : node;
        } catch (Exception e) {
            return json.nullNode();
        }
    }

    private static String line(Tally tally) {
        return "read=" + tally.read() + " with_a_word=" + tally.withAWord() + " named=" + tally.named()
                + " with_a_value=" + tally.withAValue() + " login_mails=" + tally.loginMails()
                + " subjects=" + tally.subjects() + " label_only=" + tally.labelOnly() + " changed=" + tally.changed()
                + " last_id=" + (tally.lastId().isEmpty() ? "(none)" : tally.lastId());
    }

    /** False when the service stops while it waits. */
    private boolean pause(long ms) {
        if (stopping) return false;
        if (ms <= 0) return true;
        try {
            Thread.sleep(ms);
            return !stopping;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
