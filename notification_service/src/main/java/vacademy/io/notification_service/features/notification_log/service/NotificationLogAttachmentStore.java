package vacademy.io.notification_service.features.notification_log.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.notification_service.features.email_billing.EmailUnits;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The files an outbound email carried, kept against its notification_log row so the student
 * timeline's Resend can send the email again with them. Before this, a resent email went out as
 * its HTML body alone: the log row kept only the subject and body.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationLogAttachmentStore {

    /** An email whose files add up to more than this keeps none; its resend goes without them. */
    static final long MAX_KEPT_BYTES = 10L * 1024 * 1024;

    private final JdbcTemplate jdbc;

    /** The original email's recipient and institute, with the files it carried (filename to bytes). */
    public record StoredAttachments(String recipient, String instituteId, Map<String, byte[]> files) {
    }

    /** Never throws: keeping the files must not turn a sent email into a failure. */
    public void save(String notificationLogId, Map<String, byte[]> attachments) {
        if (notificationLogId == null || attachments == null || attachments.isEmpty()) {
            return;
        }
        long bytes = EmailUnits.attachmentBytes(attachments);
        if (bytes > MAX_KEPT_BYTES) {
            log.info("Attachments of email log {} not kept for resend: {} bytes is over the limit",
                    notificationLogId, bytes);
            return;
        }
        try {
            List<Object[]> rows = attachments.entrySet().stream()
                    .filter(e -> e.getKey() != null && e.getValue() != null && e.getValue().length > 0)
                    .map(e -> new Object[] { UUID.randomUUID().toString(), notificationLogId, e.getKey(),
                            e.getValue(), (long) e.getValue().length })
                    .toList();
            if (rows.isEmpty()) {
                return;
            }
            jdbc.batchUpdate("""
                    INSERT INTO notification_log_attachment (id, notification_log_id, filename, content, size_bytes)
                    VALUES (?, ?, ?, ?, ?)
                    """, rows);
        } catch (Exception e) {
            log.error("Could not keep attachments of email log {}: {}", notificationLogId, e.getMessage());
        }
    }

    /**
     * The files kept for one email log row, with the row's
     * recipient and institute so the caller can check who may receive them. Empty files when none
     * were kept; null when there is no such EMAIL row.
     */
    public StoredAttachments load(String notificationLogId) {
        if (notificationLogId == null || notificationLogId.isBlank()) {
            return null;
        }
        List<String[]> owner = jdbc.query(
                "SELECT channel_id, institute_id FROM notification_log WHERE id = ? AND notification_type = 'EMAIL'",
                (rs, i) -> new String[] { rs.getString("channel_id"), rs.getString("institute_id") },
                notificationLogId);
        if (owner.isEmpty()) {
            return null;
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        jdbc.query("""
                SELECT filename, content FROM notification_log_attachment
                WHERE notification_log_id = ? ORDER BY created_at, id
                """,
                rs -> {
                    files.put(rs.getString("filename"), rs.getBytes("content"));
                },
                notificationLogId);
        return new StoredAttachments(owner.get(0)[0], owner.get(0)[1], files);
    }
}
