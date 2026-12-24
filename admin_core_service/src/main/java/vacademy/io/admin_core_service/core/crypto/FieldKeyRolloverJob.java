package vacademy.io.admin_core_service.core.crypto;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Re-writes field values that were stored before {@code HR_FIELD_ENCRYPTION_KEY} was set, so
 * they are encrypted with the configured key like every new write.
 *
 * <p>Off unless {@code hr.field.rollover=on}. Runs once at start-up on its own thread. Each value
 * is changed only if the row still holds what was read, so several copies of the service can run
 * it at the same time. Plain SQL on purpose: an entity save does not write an attribute whose
 * value did not change.
 *
 * <p>No value, key or row content is logged: table, column and counts only.
 */
@Slf4j
@Component
public class FieldKeyRolloverJob {

    /** Every column written through {@link EncryptedStringConverter} or {@link EncryptedJsonMapConverter}. */
    static final List<String[]> COLUMNS = List.of(
            new String[] { "hr_employee_profile", "pan_number" },
            new String[] { "hr_employee_profile", "uan_number" },
            new String[] { "hr_employee_profile", "statutory_info" },
            new String[] { "hr_employee_bank_detail", "account_number" },
            new String[] { "catalogue_blog_destination", "hook_url" },
            new String[] { "catalogue_blog_destination", "hook_secret" });

    private static final int PAGE = 200;

    private final JdbcTemplate jdbc;
    private final HrFieldCipher cipher;
    private final boolean on;

    public FieldKeyRolloverJob(JdbcTemplate jdbc, HrFieldCipher cipher,
                               @Value("${hr.field.rollover:off}") String mode) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.on = "on".equalsIgnoreCase(mode == null ? "" : mode.trim());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!on) {
            return;
        }
        if (!cipher.isKeyConfigured()) {
            log.warn("FIELD_KEY_ROLLOVER not run: no key is configured");
            return;
        }
        Thread thread = new Thread(this::run, "field-key-rollover");
        thread.setDaemon(true);
        thread.start();
    }

    void run() {
        for (String[] column : COLUMNS) {
            try {
                rollOver(column[0], column[1]);
            } catch (RuntimeException e) {
                // The class only: a database message can quote the row.
                log.error("FIELD_KEY_ROLLOVER {}.{} stopped: {}", column[0], column[1], e.getClass().getSimpleName());
            }
        }
    }

    /** @return {rewritten, current, failed} */
    long[] rollOver(String table, String column) {
        long rewritten = 0;
        long current = 0;
        long failed = 0;
        String after = "";
        while (true) {
            List<String[]> rows = jdbc.query(
                    "SELECT id, " + column + " FROM " + table + " WHERE id > ? AND " + column + " IS NOT NULL AND "
                            + column + " <> '' ORDER BY id LIMIT " + PAGE,
                    (rs, i) -> new String[] { rs.getString(1), rs.getString(2) }, after);
            if (rows.isEmpty()) {
                break;
            }
            for (String[] row : rows) {
                if (cipher.isCurrent(row[1])) {
                    current++;
                    continue;
                }
                try {
                    String fresh = cipher.rollOver(row[1]);
                    rewritten += jdbc.update("UPDATE " + table + " SET " + column + " = ? WHERE id = ? AND "
                            + column + " = ?", fresh, row[0], row[1]);
                } catch (RuntimeException e) {
                    failed++;
                }
            }
            after = rows.get(rows.size() - 1)[0];
        }
        log.info("FIELD_KEY_ROLLOVER {}.{}: rewritten={} current={} failed={}", table, column, rewritten, current,
                failed);
        return new long[] { rewritten, current, failed };
    }
}
