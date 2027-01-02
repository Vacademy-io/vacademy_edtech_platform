package vacademy.io.admin_core_service.features.zoho_crm;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** SQL for the WhatsApp chats the connector starts (zoho_crm_chat). */
@Repository
@RequiredArgsConstructor
class ZohoCrmChatStore {

    record ChatRow(String id, String instituteId, String orgId, String module, String recordId, String recordName,
                   String moment, String flowId, String phone, Map<String, String> variables, String sessionId,
                   String state, String reason, String stepsDone, int notedMessages, Instant startedAt,
                   Instant createdAt) {
    }

    private final JdbcTemplate jdbc;
    private final ZohoCrmStore base;

    /** Queue a chat. Does nothing when this record already had one for the same reason. */
    void queue(ZohoCrmConnection c, String module, String recordId, String name, String moment, String flowId,
               String phone, Map<String, String> variables) {
        jdbc.update("""
                INSERT INTO zoho_crm_chat (id, institute_id, org_id, module, record_id, record_name, moment, flow_id,
                                           phone, variables, state)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'NEW') ON CONFLICT DO NOTHING
                """, UUID.randomUUID().toString(), c.instituteId(), c.orgId(), module, recordId,
                ZohoCrmMapping.cut(name, 250), moment, flowId, phone, base.write(variables));
    }

    /** Chats in this state whose turn has come, for accounts whose Zoho sign-in still works. */
    List<ChatRow> due(String state) {
        return jdbc.query("""
                SELECT z.* FROM zoho_crm_chat z
                  JOIN zoho_crm_connection c ON c.institute_id = z.institute_id AND c.org_id = z.org_id
                                            AND c.status = 'CONNECTED'
                 WHERE z.state = ? AND z.next_at <= now() ORDER BY z.next_at LIMIT 100
                """, mapper(), state);
    }

    void started(String id, String sessionId, Duration checkAfter) {
        jdbc.update("""
                UPDATE zoho_crm_chat SET state = 'CHATTING', session_id = ?, started_at = now(), reason = NULL,
                       next_at = ?, updated_at = now() WHERE id = ?
                """, sessionId, ZohoCrmStore.ts(Instant.now().plus(checkAfter)), id);
    }

    void later(String id, Duration wait, String reason) {
        jdbc.update("UPDATE zoho_crm_chat SET next_at = ?, reason = ?, updated_at = now() WHERE id = ?",
                ZohoCrmStore.ts(Instant.now().plus(wait)), ZohoCrmMapping.cut(reason, 480), id);
    }

    void finish(String id, String state, String reason) {
        jdbc.update("UPDATE zoho_crm_chat SET state = ?, reason = ?, updated_at = now() WHERE id = ?",
                state, ZohoCrmMapping.cut(reason, 480), id);
    }

    void stepDone(String id, String stepsDone) {
        jdbc.update("UPDATE zoho_crm_chat SET steps_done = ?, updated_at = now() WHERE id = ?", stepsDone, id);
    }

    void noted(String id, int messages) {
        jdbc.update("UPDATE zoho_crm_chat SET noted_messages = ?, updated_at = now() WHERE id = ?", messages, id);
    }

    int startedSince(String instituteId, Instant since) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM zoho_crm_chat WHERE institute_id = ? AND started_at >= ?",
                Integer.class, instituteId, ZohoCrmStore.ts(since));
        return n == null ? 0 : n;
    }

    List<ChatRow> recent(String instituteId, int limit) {
        return jdbc.query("SELECT * FROM zoho_crm_chat WHERE institute_id = ? ORDER BY created_at DESC LIMIT ?",
                mapper(), instituteId, limit);
    }

    private RowMapper<ChatRow> mapper() {
        return (r, i) -> new ChatRow(r.getString("id"), r.getString("institute_id"), r.getString("org_id"),
                r.getString("module"), r.getString("record_id"), r.getString("record_name"), r.getString("moment"),
                r.getString("flow_id"), r.getString("phone"), base.read(r.getString("variables")),
                r.getString("session_id"), r.getString("state"), r.getString("reason"), r.getString("steps_done"),
                r.getInt("noted_messages"), ZohoCrmStore.at(r, "started_at"), ZohoCrmStore.at(r, "created_at"));
    }
}
