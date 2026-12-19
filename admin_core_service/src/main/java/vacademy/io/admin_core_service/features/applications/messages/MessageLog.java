package vacademy.io.admin_core_service.features.applications.messages;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;
import java.util.UUID;

/** What was sent to whom, and who is left alone. */
@Repository
@RequiredArgsConstructor
public class MessageLog {

    static final String STAFF = "STAFF";

    private final NamedParameterJdbcTemplate jdbc;

    /** The right to send this, given once. Null when somebody has it already. Commits by itself, before the send. */
    public String claim(MessagePlan plan, String messageId, Moment moment, String subjectKey, String userId, String title) {
        String id = UUID.randomUUID().toString();
        int made = jdbc.update("""
                INSERT INTO admission_message_delivery (id, institute_id, flow_id, message_id, moment, subject_key, user_id, status, title)
                VALUES (:id, :instituteId, :flowId, :messageId, :moment, :subjectKey, :userId, 'SENDING', :title)
                ON CONFLICT (message_id, subject_key) DO NOTHING
                """, new MapSqlParameterSource("id", id).addValue("instituteId", plan.getInstituteId())
                .addValue("flowId", plan.getFlowId()).addValue("messageId", messageId).addValue("moment", moment.name())
                .addValue("subjectKey", subjectKey).addValue("userId", userId).addValue("title", title));
        return made == 1 ? id : null;
    }

    /** The subject as this family reads it, for staff looking at what was sent. */
    void titled(String id, String title) {
        jdbc.update("UPDATE admission_message_delivery SET title = LEFT(:title, 255) WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("title", title));
    }

    void done(String id, MessageSender.Result result) {
        String error = result.error();
        jdbc.update("UPDATE admission_message_delivery SET status = :status, channel = :channel, error = :error WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("status", result.sent() ? "SENT" : "FAILED")
                        .addValue("channel", result.channel())
                        .addValue("error", error == null || error.length() <= 500 ? error : error.substring(0, 500)));
    }

    public record Sent(String title, String channel, String status, Date at) {
    }

    public List<Sent> ofPerson(String flowId, String userId) {
        return jdbc.query("""
                SELECT title, channel, status, created_at FROM admission_message_delivery
                WHERE flow_id = :flowId AND user_id = :userId ORDER BY created_at DESC LIMIT 50
                """, new MapSqlParameterSource("flowId", flowId).addValue("userId", userId), (rs, n) -> new Sent(
                rs.getString("title"), rs.getString("channel"), rs.getString("status"), rs.getTimestamp("created_at")));
    }

    public record Count(String messageId, long sent, long failed) {
    }

    public List<Count> counts(String flowId) {
        return jdbc.query("""
                SELECT message_id, COUNT(*) FILTER (WHERE status = 'SENT') AS sent, COUNT(*) FILTER (WHERE status = 'FAILED') AS failed
                FROM admission_message_delivery WHERE flow_id = :flowId GROUP BY message_id
                """, new MapSqlParameterSource("flowId", flowId),
                (rs, n) -> new Count(rs.getString("message_id"), rs.getLong("sent"), rs.getLong("failed")));
    }

    public boolean isPaused(String flowId, String userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM admission_message_pause WHERE flow_id = :flowId AND user_id = :userId)",
                new MapSqlParameterSource("flowId", flowId).addValue("userId", userId), Boolean.class));
    }

    public void pause(String flowId, String userId, boolean paused, String byUserId) {
        jdbc.update(paused ? "INSERT INTO admission_message_pause (flow_id, user_id, paused_by_user_id) VALUES (:flowId, :userId, :by) ON CONFLICT DO NOTHING"
                        : "DELETE FROM admission_message_pause WHERE flow_id = :flowId AND user_id = :userId",
                new MapSqlParameterSource("flowId", flowId).addValue("userId", userId).addValue("by", byUserId));
    }
}
