package vacademy.io.auth_service.core.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.crypto.StoredPasswordCipher;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts existing rows of {@code users.password_hash} in small batches after start-up.
 * {@code auth.stored-password.convert}: {@code off} (default), {@code encrypt}, or {@code decrypt}
 * (the way back). {@code auth.stored-password.convert-institute} limits it to one institute's people.
 *
 * <p>Each row is changed only if it still holds the value that was read, so a password changed
 * meanwhile, or another copy of the service doing the same work, is never overwritten. It can be
 * stopped and started again at any time.
 */
@Component
public class StoredPasswordConversionJob {

    private static final Logger log = LoggerFactory.getLogger(StoredPasswordConversionJob.class);

    private final JdbcTemplate jdbc;
    private final String mode;
    private final String instituteId;
    private final int batchSize;
    private final long pauseMillis;

    public StoredPasswordConversionJob(JdbcTemplate jdbc,
            @Value("${auth.stored-password.convert:off}") String mode,
            @Value("${auth.stored-password.convert-institute:}") String instituteId,
            @Value("${auth.stored-password.convert-batch:200}") int batchSize,
            @Value("${auth.stored-password.convert-pause-ms:500}") long pauseMillis) {
        this.jdbc = jdbc;
        this.mode = mode == null ? "off" : mode.trim().toLowerCase();
        this.instituteId = instituteId;
        this.batchSize = Math.max(1, batchSize);
        this.pauseMillis = Math.max(0, pauseMillis);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        boolean encrypt = "encrypt".equals(mode);
        if (!encrypt && !"decrypt".equals(mode)) {
            return;
        }
        StoredPasswordCipher cipher = StoredPasswordCipher.current();
        // Against the write switch the rows would change back on their next save.
        if (!cipher.hasKey() || cipher.writesEncrypted() != encrypt) {
            log.error("STORED_PASSWORD_CONVERT not started: mode={} key={} encryptWrites={}",
                    mode, cipher.hasKey(), cipher.writesEncrypted());
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                run(encrypt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                // The class only: a database message can quote the row.
                log.error("STORED_PASSWORD_CONVERT stopped: {}", e.getClass().getSimpleName());
            }
        }, "stored-password-convert");
        worker.setDaemon(true);
        worker.start();
    }

    /** @return how many rows were changed */
    long run(boolean encrypt) throws InterruptedException {
        StoredPasswordCipher cipher = StoredPasswordCipher.current();
        boolean oneInstitute = StringUtils.hasText(instituteId);
        String select = "SELECT u.id, u.password_hash FROM users u WHERE u.id > ? AND u.password_hash "
                + (encrypt ? "NOT LIKE" : "LIKE") + " '" + StoredPasswordCipher.PREFIX + "%'"
                + (oneInstitute
                        ? " AND EXISTS (SELECT 1 FROM user_role r WHERE r.user_id = u.id AND r.institute_id = ?)"
                        : "")
                + " ORDER BY u.id LIMIT " + batchSize;
        String after = "";
        long changed = 0;
        long failed = 0;
        long batches = 0;
        log.info("STORED_PASSWORD_CONVERT started: mode={} oneInstitute={}", mode, oneInstitute);
        while (true) {
            List<String[]> rows = jdbc.query(select,
                    (rs, i) -> new String[] { rs.getString(1), rs.getString(2) },
                    oneInstitute ? new Object[] { after, instituteId.trim() } : new Object[] { after });
            if (rows.isEmpty()) {
                break;
            }
            List<Object[]> updates = new ArrayList<>(rows.size());
            for (String[] row : rows) {
                try {
                    String next = encrypt ? cipher.encrypt(row[1]) : cipher.fromStored(row[1]);
                    if (encrypt && !row[1].equals(cipher.fromStored(next))) {
                        throw new IllegalStateException("round trip");
                    }
                    updates.add(new Object[] { next, row[0], row[1] });
                } catch (RuntimeException e) {
                    failed++;
                    log.warn("STORED_PASSWORD_CONVERT skipped user {}", row[0]);
                }
            }
            for (int n : jdbc.batchUpdate(
                    "UPDATE users SET password_hash = ? WHERE id = ? AND password_hash = ?", updates)) {
                changed += Math.max(0, n);
            }
            after = rows.get(rows.size() - 1)[0];
            if (++batches % 100 == 0) {
                log.info("STORED_PASSWORD_CONVERT progress: changed={} failed={}", changed, failed);
            }
            Thread.sleep(pauseMillis);
        }
        log.info("STORED_PASSWORD_CONVERT finished: mode={} changed={} failed={}", mode, changed, failed);
        return changed;
    }
}
