package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * SQL for the connector. Every write touches only its own columns, so the token refresh, the
 * polling pass and an admin saving settings can never write back each other's stale values.
 */
@Repository
@RequiredArgsConstructor
public class ZohoCrmStore {

    /** One record the connector picked up, and how far writing its result back has got. */
    record CallRow(String id, String instituteId, String orgId, String module, String recordId, String recordName,
                   String callId, String state, String reason, String stepsDone, int attempts, Instant createdAt) {
    }

    record Settings(String module, String agentId, String countryCode, boolean autoCall, boolean testMode,
                    int dailyLimit, boolean createTasks, Map<String, String> variableMap,
                    Map<String, String> statusMap, String newLeadFlow, Map<String, String> resultFlows,
                    Map<String, String> answerMap) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    // ── Connection ───────────────────────────────────────────────────────────────

    Optional<ZohoCrmConnection> connection(String instituteId) {
        return jdbc.query("SELECT * FROM zoho_crm_connection WHERE institute_id = ?", connectionMapper(), instituteId)
                .stream().findFirst();
    }

    /** Accounts whose new records we act on: called, messaged on WhatsApp, or both. */
    List<ZohoCrmConnection> watched() {
        return jdbc.query("""
                SELECT * FROM zoho_crm_connection
                 WHERE status = 'CONNECTED'
                   AND ((auto_call AND agent_id IS NOT NULL) OR wa_new_lead_flow IS NOT NULL)
                 ORDER BY last_polled_at ASC NULLS FIRST LIMIT 200
                """, connectionMapper());
    }

    /**
     * Save a sign-in. The same Zoho account keeps its settings; a different one starts again
     * with automatic calling off, because its fields and lead statuses are not the same.
     */
    void connect(String instituteId, String orgId, String orgName, String accountsServer, String apiDomain,
                 String refreshEnc, String accessEnc, Instant accessExpiresAt, String userId) {
        jdbc.update("DELETE FROM zoho_crm_connection WHERE institute_id = ? AND org_id <> ?", instituteId, orgId);
        jdbc.update("""
                INSERT INTO zoho_crm_connection (institute_id, status, org_id, org_name, accounts_server, api_domain,
                        refresh_token_enc, access_token_enc, access_expires_at, connected_by)
                VALUES (?, 'CONNECTED', ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (institute_id) DO UPDATE SET status = 'CONNECTED', org_name = EXCLUDED.org_name,
                        accounts_server = EXCLUDED.accounts_server, api_domain = EXCLUDED.api_domain,
                        refresh_token_enc = EXCLUDED.refresh_token_enc, access_token_enc = EXCLUDED.access_token_enc,
                        access_expires_at = EXCLUDED.access_expires_at, connected_by = EXCLUDED.connected_by,
                        last_error = NULL, updated_at = now()
                """, instituteId, orgId, orgName, accountsServer, apiDomain, refreshEnc, accessEnc,
                ts(accessExpiresAt), userId);
    }

    void disconnect(String instituteId) {
        jdbc.update("DELETE FROM zoho_crm_connection WHERE institute_id = ?", instituteId);
    }

    /**
     * Turning automatic calling or the new-lead message on (or changing the module) starts from
     * now: older records are never contacted.
     */
    void saveSettings(String instituteId, Settings s) {
        jdbc.update("""
                UPDATE zoho_crm_connection
                   SET auto_call_since = CASE WHEN ? AND (NOT auto_call OR module <> ? OR auto_call_since IS NULL)
                                              THEN now() ELSE auto_call_since END,
                       wa_new_lead_since = CASE WHEN ?::text IS NULL THEN NULL
                                                WHEN wa_new_lead_flow IS NULL OR module <> ? OR wa_new_lead_since IS NULL
                                                THEN now() ELSE wa_new_lead_since END,
                       wa_new_lead_flow = ?, wa_result_flows = ?, wa_answer_map = ?,
                       cursor_at = CASE WHEN ? AND (NOT auto_call OR module <> ?) THEN NULL ELSE cursor_at END,
                       module = ?, agent_id = ?, country_code = ?, auto_call = ?, test_mode = ?, daily_limit = ?,
                       create_tasks = ?, variable_map = ?, status_map = ?, updated_at = now()
                 WHERE institute_id = ?
                """, s.autoCall(), s.module(), s.newLeadFlow(), s.module(), s.newLeadFlow(), write(s.resultFlows()),
                write(s.answerMap()), s.autoCall(), s.module(), s.module(), s.agentId(), s.countryCode(),
                s.autoCall(), s.testMode(), s.dailyLimit(), s.createTasks(), write(s.variableMap()),
                write(s.statusMap()), instituteId);
    }

    void saveAccessToken(String instituteId, String accessEnc, Instant expiresAt) {
        jdbc.update("UPDATE zoho_crm_connection SET access_token_enc = ?, access_expires_at = ? WHERE institute_id = ?",
                accessEnc, ts(expiresAt), instituteId);
    }

    void markReconnect(String instituteId, String refreshEnc, String error) {
        // Only if the sign-in that failed is still the saved one: an admin may just have reconnected.
        jdbc.update("""
                UPDATE zoho_crm_connection SET status = 'RECONNECT', last_error = ?, updated_at = now()
                 WHERE institute_id = ? AND refresh_token_enc = ?
                """, ZohoCrmMapping.cut(error, 480), instituteId, refreshEnc);
    }

    void recordPoll(String instituteId, Instant cursor, String error) {
        jdbc.update("""
                UPDATE zoho_crm_connection
                   SET last_polled_at = now(), last_error = ?, cursor_at = COALESCE(?::timestamptz, cursor_at)
                 WHERE institute_id = ?
                """, ZohoCrmMapping.cut(error, 480), ts(cursor), instituteId);
    }

    // ── Calls ────────────────────────────────────────────────────────────────────

    /** Claim a record. Empty when it was claimed before, which is what prevents a second call. */
    Optional<String> claim(ZohoCrmConnection c, String recordId, String recordName) {
        String id = UUID.randomUUID().toString();
        int n = jdbc.update("""
                INSERT INTO zoho_crm_call (id, institute_id, org_id, module, record_id, record_name, state)
                VALUES (?, ?, ?, ?, ?, ?, 'NEW') ON CONFLICT DO NOTHING
                """, id, c.instituteId(), c.orgId(), c.module(), recordId, ZohoCrmMapping.cut(recordName, 250));
        return n == 1 ? Optional.of(id) : Optional.empty();
    }

    void release(String id) {
        jdbc.update("DELETE FROM zoho_crm_call WHERE id = ? AND state = 'NEW'", id);
    }

    /** Claims a crash left behind. Their idempotency key makes calling again safe, so they are freed. */
    int releaseStale() {
        return jdbc.update("DELETE FROM zoho_crm_call WHERE state = 'NEW' AND created_at < now() - interval '10 minutes'");
    }

    void placed(String id, String callId) {
        jdbc.update("UPDATE zoho_crm_call SET state = 'CALLING', call_id = ?, updated_at = now() WHERE id = ?", callId, id);
    }

    void finish(String id, String state, String reason) {
        jdbc.update("UPDATE zoho_crm_call SET state = ?, reason = ?, updated_at = now() WHERE id = ?",
                state, ZohoCrmMapping.cut(reason, 480), id);
    }

    void stepDone(String id, String stepsDone) {
        jdbc.update("UPDATE zoho_crm_call SET steps_done = ?, updated_at = now() WHERE id = ?", stepsDone, id);
    }

    void retryAt(String id, int attempts, Instant at, String reason) {
        jdbc.update("UPDATE zoho_crm_call SET attempts = ?, next_at = ?, reason = ?, updated_at = now() WHERE id = ?",
                attempts, ts(at), ZohoCrmMapping.cut(reason, 480), id);
    }

    int placedSince(String instituteId, Instant since) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM zoho_crm_call WHERE institute_id = ? AND call_id IS NOT NULL AND created_at >= ?
                """, Integer.class, instituteId, ts(since));
        return n == null ? 0 : n;
    }

    /** Finished calls whose result is not in Zoho yet, for accounts whose sign-in still works. */
    List<CallRow> dueForWriteBack() {
        return jdbc.query("""
                SELECT z.* FROM zoho_crm_call z
                  JOIN ai_call_api_call a ON a.id = z.call_id AND a.finalized_at IS NOT NULL
                  JOIN zoho_crm_connection c ON c.institute_id = z.institute_id AND c.org_id = z.org_id
                                            AND c.status = 'CONNECTED'
                 WHERE z.state = 'CALLING' AND z.next_at <= now()
                 ORDER BY z.next_at LIMIT 100
                """, CALL);
    }

    List<CallRow> recent(String instituteId, int limit) {
        return jdbc.query("SELECT * FROM zoho_crm_call WHERE institute_id = ? ORDER BY created_at DESC LIMIT ?",
                CALL, instituteId, limit);
    }

    // ── Rows ─────────────────────────────────────────────────────────────────────

    private static final RowMapper<CallRow> CALL = (r, i) -> new CallRow(r.getString("id"), r.getString("institute_id"),
            r.getString("org_id"), r.getString("module"), r.getString("record_id"), r.getString("record_name"),
            r.getString("call_id"), r.getString("state"), r.getString("reason"), r.getString("steps_done"),
            r.getInt("attempts"), at(r, "created_at"));

    private RowMapper<ZohoCrmConnection> connectionMapper() {
        return (r, i) -> new ZohoCrmConnection(r.getString("institute_id"), r.getString("status"), r.getString("org_id"),
                r.getString("org_name"), r.getString("accounts_server"), r.getString("api_domain"),
                r.getString("refresh_token_enc"), r.getString("access_token_enc"), at(r, "access_expires_at"),
                r.getString("module"), r.getString("agent_id"), r.getString("country_code"), r.getBoolean("auto_call"),
                at(r, "auto_call_since"), r.getBoolean("test_mode"), r.getInt("daily_limit"),
                r.getBoolean("create_tasks"), read(r.getString("variable_map")), read(r.getString("status_map")),
                at(r, "cursor_at"), at(r, "last_polled_at"), r.getString("last_error"), r.getString("connected_by"),
                r.getString("wa_new_lead_flow"), at(r, "wa_new_lead_since"), read(r.getString("wa_result_flows")),
                read(r.getString("wa_answer_map")));
    }

    static Instant at(ResultSet r, String column) throws SQLException {
        Timestamp t = r.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    String write(Map<String, String> m) {
        try {
            return json.writeValueAsString(m == null ? Map.of() : m);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Map<String, String> read(String s) {
        try {
            return s == null || s.isBlank() ? Map.of() : json.readValue(s, new TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (Exception e) {
            return Map.of();
        }
    }
}
