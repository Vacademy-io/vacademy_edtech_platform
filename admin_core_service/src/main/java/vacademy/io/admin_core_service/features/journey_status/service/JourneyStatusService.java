package vacademy.io.admin_core_service.features.journey_status.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Journey status: where a learner stands in each of their batches (Learning, Temporary Break,
 * At Risk, Suspended, ...). One row per learner per batch in learner_journey_status; a
 * learner-in-batch without a row has the institute's default status. Every change is also written
 * to the learner's timeline as a JOURNEY_CASE event, the type imported journey cases use, so the
 * history reads as one list.
 *
 * <p>Off per institute ({@link JourneyStatusConfig}). Nothing here sends a message or fires a
 * workflow event: it is a status for staff, nothing more.
 */
@Slf4j
@Service
public class JourneyStatusService {

    public static final String TIMELINE_TYPE = "JOURNEY_CASE";
    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_AUTO_RISK = "AUTO_RISK";
    public static final String SOURCE_BREAK = "BREAK";
    public static final String SOURCE_IMPORT = "IMPORT";
    /** Set by the re-entry flow (staff, with extra classes / a bridge course). */
    public static final String SOURCE_REENTRY = "REENTRY";
    /** The daily job moved a Re-entry learner back to the default status after the re-entry date. */
    public static final String SOURCE_AUTO_RETURN = "AUTO_RETURN";
    public static final int MAX_BULK = 2000;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long TTL_MS = 60_000L;
    /** Current enrolments: what the list, the counts and the default status cover. */
    static final String CURRENT_ROWS = "m.status IN ('ACTIVE', 'INACTIVE') "
            + "AND (m.type IS NULL OR m.type NOT IN ('ABANDONED_CART', 'PAYMENT_FAILED'))";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    /** Lazy: JourneyBreakRules → EnrolmentBreakService → this. */
    @Autowired private org.springframework.beans.factory.ObjectProvider<JourneyBreakRules> breakRules;
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakGuard breakGuard;
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakSettings breakSettings;
    /** Tells other features (syllabus return check) about a change; they act only after commit. */
    @Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher events;

    /** Rule outcomes of a staff change on this thread (for the bulk result); set by setManualWithOutcomes. */
    private static final ThreadLocal<Map<String, Integer>> OUTCOMES = new ThreadLocal<>();

    private record Cached(JourneyStatusConfig config, long at) {}

    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ settings

    public JourneyStatusConfig config(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) return JourneyStatusConfig.off();
        Cached c = cache.get(instituteId);
        if (c != null && System.currentTimeMillis() - c.at() < TTL_MS) return c.config();
        JourneyStatusConfig fresh = read(instituteId);
        cache.put(instituteId, new Cached(fresh, System.currentTimeMillis()));
        return fresh;
    }

    public boolean isEnabled(String instituteId) {
        return config(instituteId).enabled();
    }

    /** Breaks and holds on for the institute (the status rules need it to start a break). */
    public boolean breaksEnabled(String instituteId) {
        return breakSettings != null && breakSettings.isEnabled(instituteId);
    }

    public void forget(String instituteId) {
        if (instituteId != null) cache.remove(instituteId);
    }

    private JourneyStatusConfig read(String instituteId) {
        try {
            List<String> json = jdbc.queryForList("SELECT setting_json FROM institutes WHERE id = ?", String.class, instituteId);
            if (json.isEmpty() || json.get(0) == null || json.get(0).isBlank()) return JourneyStatusConfig.off();
            return JourneyStatusConfig.from(MAPPER.readTree(json.get(0))
                    .path("setting").path(JourneyStatusConfig.SETTING_KEY).path("data"));
        } catch (Exception e) {
            log.warn("[journey-status] could not read setting for {}: {}", instituteId, e.getMessage());
            return JourneyStatusConfig.off();
        }
    }

    // ------------------------------------------------------------------ read

    /** One learner: their current batches with each status, and the journey history. */
    public Map<String, Object> learner(String instituteId, String userId) {
        JourneyStatusConfig cfg = config(instituteId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT DISTINCT ON (m.package_session_id)
                       m.package_session_id, m.status AS access_status,
                       p.package_name, l.level_name, s.session_name,
                       j.status_key, j.reason, j.reason_category, j.next_action_date, j.since, j.source, j.updated_by_name, j.updated_at,
                       EXISTS (SELECT 1 FROM enrolment_break b
                                WHERE b.institute_id = m.institute_id AND b.user_id = m.user_id
                                  AND b.kind = 'PAUSE' AND b.status = 'ACTIVE'
                                  AND (b.package_session_id IS NULL OR b.package_session_id = m.package_session_id)) AS on_pause,
                       (m.source = 'EXTRA_CLASS') AS extra_class
                  FROM student_session_institute_group_mapping m
                  JOIN package_session ps ON ps.id = m.package_session_id
                  LEFT JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                  LEFT JOIN learner_journey_status j
                         ON j.user_id = m.user_id AND j.package_session_id = m.package_session_id
                        AND j.institute_id = m.institute_id
                 WHERE m.user_id = ? AND m.institute_id = ?
                   AND %s
                 ORDER BY m.package_session_id, CASE WHEN m.status = 'ACTIVE' THEN 0 ELSE 1 END
                """.formatted(CURRENT_ROWS), userId, instituteId);
        List<Map<String, Object>> enrolments = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> e = new LinkedHashMap<>();
            String key = (String) r.get("status_key");
            e.put("package_session_id", r.get("package_session_id"));
            e.put("course_label", label((String) r.get("package_name"), (String) r.get("level_name"), (String) r.get("session_name")));
            e.put("access_status", r.get("access_status"));
            e.put("status_key", key != null ? key : cfg.defaultStatus());
            e.put("is_default", key == null);
            e.put("reason", r.get("reason"));
            e.put("reason_category", r.get("reason_category"));
            e.put("next_action_date", r.get("next_action_date") == null ? null : r.get("next_action_date").toString());
            e.put("since", iso(r.get("since")));
            e.put("source", r.get("source"));
            e.put("updated_by_name", r.get("updated_by_name"));
            e.put("on_pause", Boolean.TRUE.equals(r.get("on_pause")));
            e.put("extra_class", Boolean.TRUE.equals(r.get("extra_class")));
            enrolments.add(e);
        }
        Map<String, List<Map<String, Object>>> breaksByBatch = liveBreaksByBatch(instituteId, userId);
        for (Map<String, Object> e : enrolments) {
            List<Map<String, Object>> live = new ArrayList<>(breaksByBatch.getOrDefault((String) e.get("package_session_id"), List.of()));
            live.addAll(breaksByBatch.getOrDefault("", List.of()));
            Map<String, Object> journey = null;
            boolean staff = false;
            for (Map<String, Object> b : live) {
                if ("JOURNEY_STATUS".equals(b.get("source"))) journey = b; else staff = true;
            }
            e.put("journey_break", journey);
            e.put("staff_break", staff);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", cfg.enabled());
        out.put("config", cfg.toJson());
        out.put("breaks_enabled", breakSettings != null && breakSettings.isEnabled(instituteId));
        out.put("enrolments", enrolments);
        out.put("history", history(instituteId, userId));
        return out;
    }

    /** Running breaks of a learner keyed by batch ("" = all courses), with what each keeps. */
    private Map<String, List<Map<String, Object>>> liveBreaksByBatch(String instituteId, String userId) {
        Map<String, List<Map<String, Object>>> out = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("""
                SELECT id, kind, package_session_id, source, stop_class_reminders, stop_fee_reminders, remove_access,
                       materials_access, recordings_access, starts_on
                  FROM enrolment_break
                 WHERE institute_id = ? AND user_id = ? AND status = 'ACTIVE'
                """, instituteId, userId)) {
            Map<String, Object> b = new LinkedHashMap<>();
            boolean pause = "PAUSE".equals(r.get("kind"));
            boolean remove = Boolean.TRUE.equals(r.get("remove_access"));
            b.put("id", r.get("id"));
            b.put("kind", r.get("kind"));
            b.put("source", r.get("source"));
            b.put("stop_class_reminders", Boolean.TRUE.equals(r.get("stop_class_reminders")));
            b.put("stop_fee_reminders", Boolean.TRUE.equals(r.get("stop_fee_reminders")));
            b.put("materials", !pause ? "ALL" : r.get("materials_access") != null ? r.get("materials_access") : remove ? "NONE" : "ALL");
            b.put("recordings", !pause ? "ALL" : r.get("recordings_access") != null ? r.get("recordings_access") : remove ? "NONE" : "ALL");
            b.put("stop_billing", pause);
            b.put("starts_on", r.get("starts_on") == null ? null : r.get("starts_on").toString());
            String ps = (String) r.get("package_session_id");
            out.computeIfAbsent(ps == null ? "" : ps, k -> new ArrayList<>()).add(b);
        }
        return out;
    }

    /**
     * The learner's JOURNEY_CASE timeline events, newest first: imported cases and every change
     * made here. An imported case names its old-system enrolment; its batch is looked up through
     * the import's id map.
     */
    public List<Map<String, Object>> history(String instituteId, String userId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT te.id, te.action_type, te.actor_type, te.actor_name, te.title, te.description, te.created_at,
                       te.metadata_json->>'from_status' AS from_status,
                       te.metadata_json->>'to_status' AS to_status,
                       te.metadata_json->>'reason' AS reason,
                       te.metadata_json->>'reason_category' AS reason_category,
                       te.metadata_json->>'next_action_date' AS next_action_date,
                       te.metadata_json->>'case_status' AS case_status,
                       COALESCE(te.metadata_json->>'source', 'manual') AS source,
                       COALESCE(te.metadata_json->>'package_session_id', m.package_session_id) AS package_session_id
                  FROM timeline_event te
                  LEFT JOIN institute_import_ref r
                         ON r.institute_id = te.institute_id AND r.kind = 'ACCESS'
                        AND r.external_id = te.metadata_json->>'enrollment_id'
                  LEFT JOIN student_session_institute_group_mapping m ON m.id = r.internal_id
                 WHERE te.type = 'JOURNEY_CASE' AND te.type_id = ? AND te.institute_id = ?
                 ORDER BY te.created_at DESC
                 LIMIT 200
                """, userId, instituteId);
        rows.forEach(r -> r.put("created_at", iso(r.get("created_at"))));
        return rows;
    }

    /**
     * Statuses of a page of learners for the student list: every current batch of each learner,
     * with its status key (the default when the batch has no row). One indexed query by user id.
     */
    public Map<String, List<Map<String, Object>>> forUsers(String instituteId, Collection<String> userIds) {
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        if (userIds == null || userIds.isEmpty()) return out;
        JourneyStatusConfig cfg = config(instituteId);
        List<String> ids = userIds.stream().filter(s -> s != null && !s.isBlank()).distinct().limit(500).toList();
        if (ids.isEmpty()) return out;
        named().query("""
                SELECT DISTINCT m.user_id, m.package_session_id, j.status_key, j.since, j.source, j.reason, j.reason_category
                  FROM student_session_institute_group_mapping m
                  LEFT JOIN learner_journey_status j
                         ON j.user_id = m.user_id AND j.package_session_id = m.package_session_id
                        AND j.institute_id = m.institute_id
                 WHERE m.institute_id = :institute AND m.user_id IN (:users)
                   AND %s
                """.formatted(CURRENT_ROWS),
                new MapSqlParameterSource("institute", instituteId).addValue("users", ids), rs -> {
                    Map<String, Object> e = new LinkedHashMap<>();
                    String key = rs.getString("status_key");
                    e.put("package_session_id", rs.getString("package_session_id"));
                    e.put("status_key", key != null ? key : cfg.defaultStatus());
                    e.put("since", iso(rs.getTimestamp("since")));
                    e.put("source", rs.getString("source"));
                    e.put("reason", rs.getString("reason"));
                    e.put("reason_category", rs.getString("reason_category"));
                    out.computeIfAbsent(rs.getString("user_id"), k -> new ArrayList<>()).add(e);
                });
        return out;
    }

    /** Current enrolments per status (learner-in-batch pairs), optionally within some batches. */
    public Map<String, Object> counts(String instituteId, List<String> packageSessionIds) {
        JourneyStatusConfig cfg = config(instituteId);
        MapSqlParameterSource p = new MapSqlParameterSource("institute", instituteId).addValue("def", cfg.defaultStatus());
        String psClause = "";
        if (packageSessionIds != null && !packageSessionIds.isEmpty()) {
            psClause = " AND m.package_session_id IN (:ps)";
            p.addValue("ps", packageSessionIds);
        }
        Map<String, Object> counts = new LinkedHashMap<>();
        cfg.statuses().forEach(s -> counts.put(s.key(), 0L));
        long[] total = {0};
        named().query("""
                SELECT COALESCE(j.status_key, :def) AS status_key, COUNT(*) AS n
                  FROM (SELECT DISTINCT m.user_id, m.package_session_id
                          FROM student_session_institute_group_mapping m
                         WHERE m.institute_id = :institute AND %s%s) e
                  LEFT JOIN learner_journey_status j
                         ON j.user_id = e.user_id AND j.package_session_id = e.package_session_id
                        AND j.institute_id = :institute
                 GROUP BY 1
                """.formatted(CURRENT_ROWS, psClause), p, rs -> {
                    long n = rs.getLong("n");
                    counts.merge(rs.getString("status_key"), n, (a, b) -> ((Long) a) + ((Long) b));
                    total[0] += n;
                });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("counts", counts);
        out.put("total", total[0]);
        return out;
    }

    /**
     * Learners with at least one current batch (within {@code packageSessionIds} when given) on
     * one of these statuses. Feeds the student-list filter as a matched user-id set.
     */
    public Set<String> userIdsWithStatuses(String instituteId, List<String> statusKeys, List<String> packageSessionIds) {
        return userIdsWithStatuses(instituteId, statusKeys, null, packageSessionIds);
    }

    /**
     * As above, also narrowed to batches whose status was given one of these reasons from the list
     * ({@code reasons}; the same batch must match both). Either list may be empty, not both.
     */
    public Set<String> userIdsWithStatuses(String instituteId, List<String> statusKeys, List<String> reasons,
                                           List<String> packageSessionIds) {
        JourneyStatusConfig cfg = config(instituteId);
        Set<String> out = new LinkedHashSet<>();
        boolean byStatus = statusKeys != null && !statusKeys.isEmpty();
        boolean byReason = reasons != null && !reasons.isEmpty();
        if (!byStatus && !byReason) return out;
        MapSqlParameterSource p = new MapSqlParameterSource("institute", instituteId)
                .addValue("def", cfg.defaultStatus());
        String where = "";
        if (byStatus) {
            where += " AND COALESCE(j.status_key, :def) IN (:keys)";
            p.addValue("keys", statusKeys);
        }
        if (byReason) {
            where += " AND j.reason_category IN (:reasons)";
            p.addValue("reasons", reasons);
        }
        String psClause = "";
        if (packageSessionIds != null && !packageSessionIds.isEmpty()) {
            psClause = " AND m.package_session_id IN (:ps)";
            p.addValue("ps", packageSessionIds);
        }
        named().query("""
                SELECT DISTINCT m.user_id
                  FROM student_session_institute_group_mapping m
                  LEFT JOIN learner_journey_status j
                         ON j.user_id = m.user_id AND j.package_session_id = m.package_session_id
                        AND j.institute_id = m.institute_id
                 WHERE m.institute_id = :institute AND %s%s%s
                """.formatted(CURRENT_ROWS, psClause, where), p, rs -> {
                    out.add(rs.getString(1));
                });
        return out;
    }

    // ------------------------------------------------------------------ write

    /** One learner-in-batch to change. */
    public record Target(String userId, String packageSessionId) {}

    /**
     * Staff change: sets {@code statusKey} on each target (or on every current batch of each user
     * when a target has no batch). Only enrolments of this institute are touched. Returns how many
     * statuses changed.
     */
    public int setManual(String instituteId, List<Target> targets, String statusKey, String reason,
                         LocalDate nextActionDate, String actorId, String actorName) {
        return setManualWithOutcomes(instituteId, targets, statusKey, reason, null, nextActionDate, actorId, actorName).changed();
    }

    /**
     * How a staff change went: statuses changed, how often each rule outcome happened
     * (JourneyBreakRules.Outcome), and how many were left as they were because their current status
     * (the key) cannot move to the chosen one (next_statuses).
     */
    public record SetResult(int changed, Map<String, Integer> rules, Map<String, Integer> notAllowed) {}

    /**
     * {@code reasonCategory}: one of the status's reasons (status_reasons). Required when the status's
     * list says so; ignored for a status with no list. {@code reason} stays a free-text note.
     */
    public SetResult setManualWithOutcomes(String instituteId, List<Target> targets, String statusKey, String reason,
                                           String reasonCategory, LocalDate nextActionDate, String actorId, String actorName) {
        JourneyStatusConfig cfg = config(instituteId);
        if (!cfg.enabled()) throw new VacademyException("Journey status is switched off for this institute");
        String key = cfg.resolve(statusKey);
        if (key == null) throw new VacademyException("Unknown journey status '" + statusKey + "'");
        if (targets == null || targets.isEmpty()) throw new VacademyException("Choose at least one learner");
        List<Target> resolved = expand(instituteId, targets);
        if (resolved.isEmpty()) throw new VacademyException("None of these learners has a current batch in this institute");
        if (resolved.size() > MAX_BULK) throw new VacademyException("At most " + MAX_BULK + " enrolments at a time");
        String why = trimTo(reason, 500);
        String category = category(cfg, key, reasonCategory);
        LocalDate next = cfg.asksNextActionDate(key) ? nextActionDate : null;
        int changed = 0;
        Map<String, Integer> notAllowed = new LinkedHashMap<>();
        Map<String, Integer> outcomes = new LinkedHashMap<>();
        OUTCOMES.set(outcomes);
        try {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            for (Target t : resolved) {
                Boolean ok = tx.execute(s -> {
                    String from = currentKey(instituteId, cfg, t.userId(), t.packageSessionId());
                    if (!cfg.canMove(from, key)) {
                        if (resolved.size() == 1) throw new VacademyException(cfg.moveRefusal(from));
                        notAllowed.merge(from, 1, Integer::sum);
                        return false;
                    }
                    return apply(instituteId, cfg, t.userId(), t.packageSessionId(), key, why, category,
                            next, SOURCE_MANUAL, actorId, actorName, null, true, null, null);
                });
                if (Boolean.TRUE.equals(ok)) changed++;
            }
        } finally {
            OUTCOMES.remove();
        }
        return new SetResult(changed, outcomes, notAllowed);
    }

    /** The status a learner has in a batch now; the default when none is stored. */
    String currentKey(String instituteId, JourneyStatusConfig cfg, String userId, String packageSessionId) {
        Map<String, Object> cur = current(instituteId, userId, packageSessionId);
        return cur == null ? cfg.defaultStatus() : (String) cur.get("status_key");
    }

    /** The staff-chosen reason as written in the status's list; null when the status has none. */
    static String category(JourneyStatusConfig cfg, String key, String reasonCategory) {
        JourneyStatusConfig.Reasons list = cfg.reasonsFor(key);
        if (list == null) return null;
        String label = cfg.labelOf(key);
        if (reasonCategory == null || reasonCategory.isBlank()) {
            if (list.required()) throw new VacademyException("Choose a reason for " + label);
            return null;
        }
        String match = cfg.matchReason(key, reasonCategory);
        if (match == null) throw new VacademyException("'" + reasonCategory.trim() + "' is not one of the reasons for " + label);
        return match;
    }

    /**
     * Targets narrowed to this institute's enrolments: a target with a batch must be one of the
     * learner's batches here (any status); a target without one stands for all current batches.
     */
    List<Target> expand(String instituteId, List<Target> targets) {
        Set<String> users = new LinkedHashSet<>();
        targets.forEach(t -> { if (t.userId() != null && !t.userId().isBlank()) users.add(t.userId()); });
        if (users.isEmpty()) return List.of();
        Map<String, List<String[]>> byUser = new HashMap<>();
        named().query("""
                SELECT DISTINCT m.user_id, m.package_session_id, m.status
                  FROM student_session_institute_group_mapping m
                 WHERE m.institute_id = :institute AND m.user_id IN (:users)
                   AND (m.type IS NULL OR m.type NOT IN ('ABANDONED_CART', 'PAYMENT_FAILED'))
                """, new MapSqlParameterSource("institute", instituteId).addValue("users", new ArrayList<>(users)), rs -> {
                    byUser.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                            .add(new String[]{rs.getString(2), rs.getString(3)});
                });
        Set<Target> out = new LinkedHashSet<>();
        for (Target t : targets) {
            List<String[]> rows = byUser.getOrDefault(t.userId(), List.of());
            if (t.packageSessionId() == null || t.packageSessionId().isBlank()) {
                rows.stream().filter(r -> "ACTIVE".equals(r[1]) || "INACTIVE".equals(r[1]))
                        .forEach(r -> out.add(new Target(t.userId(), r[0])));
            } else if (rows.stream().anyMatch(r -> t.packageSessionId().equals(r[0]))) {
                out.add(new Target(t.userId(), t.packageSessionId()));
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * Sets one learner-in-batch's status. Returns false when nothing changed (same status, reason
     * and next action date). Writes a JOURNEY_CASE timeline event unless {@code logTimeline} is
     * false (the import, whose cases are on the timeline already). Runs in the caller's transaction.
     */
    public boolean apply(String instituteId, JourneyStatusConfig cfg, String userId, String packageSessionId, String toKey,
                         String reason, LocalDate nextActionDate, String source, String actorId, String actorName,
                         Timestamp since, boolean logTimeline) {
        return apply(instituteId, cfg, userId, packageSessionId, toKey, reason, null, nextActionDate, source, actorId,
                actorName, since, logTimeline, null, null);
    }

    /**
     * As {@link #apply(String, JourneyStatusConfig, String, String, String, String, LocalDate, String, String, String,
     * Timestamp, boolean)}, with more fields for the timeline event's metadata and more description
     * lines (the re-entry flow lists the batches it linked). With extra metadata the change is
     * always recorded, even when the status itself is unchanged.
     */
    public boolean apply(String instituteId, JourneyStatusConfig cfg, String userId, String packageSessionId, String toKey,
                         String reason, LocalDate nextActionDate, String source, String actorId, String actorName,
                         Timestamp since, boolean logTimeline, Map<String, Object> extraMeta, List<String> extraLines) {
        return apply(instituteId, cfg, userId, packageSessionId, toKey, reason, null, nextActionDate, source, actorId,
                actorName, since, logTimeline, extraMeta, extraLines);
    }

    /**
     * The full form: {@code reasonCategory} is the reason chosen from the status's list (or an
     * automatic change's reason from it); null = none. Stored on the row and in the timeline event.
     */
    public boolean apply(String instituteId, JourneyStatusConfig cfg, String userId, String packageSessionId, String toKey,
                         String reason, String reasonCategory, LocalDate nextActionDate, String source, String actorId,
                         String actorName, Timestamp since, boolean logTimeline, Map<String, Object> extraMeta,
                         List<String> extraLines) {
        Map<String, Object> current = current(instituteId, userId, packageSessionId);
        String fromKey = current == null ? cfg.defaultStatus() : (String) current.get("status_key");
        boolean forced = extraMeta != null && !extraMeta.isEmpty();
        if (!forced && current != null && toKey.equals(fromKey)
                && eq(reason, (String) current.get("reason"))
                && eq(reasonCategory, (String) current.get("reason_category"))
                && eq(nextActionDate == null ? null : nextActionDate.toString(),
                current.get("next_action_date") == null ? null : current.get("next_action_date").toString())) {
            return false;
        }
        if (!forced && current == null && toKey.equals(fromKey) && reason == null && reasonCategory == null
                && nextActionDate == null
                && !SOURCE_IMPORT.equals(source)) {
            return false; // already on the default status, nothing to record
        }
        Timestamp when = since != null ? since : new Timestamp(System.currentTimeMillis());
        int written = jdbc.update("""
                INSERT INTO learner_journey_status (id, institute_id, user_id, package_session_id, status_key, reason,
                                                    reason_category, next_action_date, since, updated_by_user_id,
                                                    updated_by_name, source, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                ON CONFLICT (institute_id, user_id, package_session_id) DO UPDATE
                   SET status_key = EXCLUDED.status_key,
                       reason = EXCLUDED.reason,
                       reason_category = EXCLUDED.reason_category,
                       next_action_date = EXCLUDED.next_action_date,
                       since = CASE WHEN learner_journey_status.status_key = EXCLUDED.status_key
                                    THEN learner_journey_status.since ELSE EXCLUDED.since END,
                       updated_by_user_id = EXCLUDED.updated_by_user_id,
                       updated_by_name = EXCLUDED.updated_by_name,
                       source = EXCLUDED.source,
                       updated_at = now()
                """, UUID.randomUUID().toString(), instituteId, userId, packageSessionId, toKey, reason, reasonCategory,
                nextActionDate == null ? null : Date.valueOf(nextActionDate), when, actorId, actorName, source);
        if (written == 0) return false;
        if (logTimeline) {
            timeline(instituteId, cfg, userId, packageSessionId, fromKey, toKey, reason, reasonCategory, nextActionDate, source,
                    actorId, actorName, extraMeta, extraLines);
        }
        enforceRules(instituteId, cfg, userId, packageSessionId, toKey, actorId);
        if (events != null && !toKey.equals(fromKey)) {
            events.publishEvent(new JourneyStatusChangedEvent(instituteId, userId, packageSessionId, fromKey,
                    cfg.kindOf(fromKey), toKey, cfg.kindOf(toKey), source));
        }
        return true;
    }

    /** "What each status keeps": start / keep / end the journey-owned break (JourneyBreakRules). */
    private void enforceRules(String instituteId, JourneyStatusConfig cfg, String userId, String packageSessionId,
                              String toKey, String actorId) {
        if (!cfg.rulesSet()) return; // rules never saved: behaviour exactly as before
        JourneyBreakRules rules = breakRules == null ? null : breakRules.getIfAvailable();
        if (rules == null) return;
        JourneyBreakRules.Outcome o = rules.reconcile(instituteId, cfg, userId, packageSessionId, toKey, actorId);
        Map<String, Integer> sink = OUTCOMES.get();
        if (sink != null) sink.merge(o.name(), 1, Integer::sum);
    }

    /** The stored row for a learner-in-batch, or null when they are on the default status. */
    public Map<String, Object> current(String instituteId, String userId, String packageSessionId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT status_key, reason, reason_category, next_action_date, source, since
                  FROM learner_journey_status
                 WHERE user_id = ? AND package_session_id = ? AND institute_id = ?
                """, userId, packageSessionId, instituteId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void timeline(String instituteId, JourneyStatusConfig cfg, String userId, String packageSessionId,
                          String fromKey, String toKey, String reason, String reasonCategory, LocalDate nextActionDate,
                          String source,
                          String actorId, String actorName, Map<String, Object> extraMeta, List<String> extraLines) {
        String course = courseLabel(packageSessionId);
        String from = cfg.labelOf(fromKey), to = cfg.labelOf(toKey);
        String title = "Journey status: " + (from != null && !from.equals(to) ? from + " → " : "") + to
                + (course != null ? " (" + course + ")" : "");
        List<String> lines = new ArrayList<>();
        if (reasonCategory != null) lines.add("Reason: " + reasonCategory);
        if (reason != null) lines.add((reasonCategory != null ? "Note: " : "Reason: ") + reason);
        if (nextActionDate != null) lines.add("Next action: " + nextActionDate);
        if (extraLines != null) lines.addAll(extraLines);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("from_status", from);
        meta.put("to_status", to);
        meta.put("from_key", fromKey);
        meta.put("to_key", toKey);
        meta.put("reason", reason);
        meta.put("reason_category", reasonCategory);
        meta.put("next_action_date", nextActionDate == null ? null : nextActionDate.toString());
        meta.put("package_session_id", packageSessionId);
        meta.put("course", course);
        meta.put("source", source.toLowerCase(java.util.Locale.ROOT));
        if (extraMeta != null) extraMeta.forEach(meta::putIfAbsent);
        String json;
        try {
            json = MAPPER.writeValueAsString(meta);
        } catch (Exception e) {
            json = null;
        }
        boolean staff = SOURCE_MANUAL.equals(source) || SOURCE_REENTRY.equals(source)
                || (SOURCE_BREAK.equals(source) && actorId != null);
        jdbc.update("""
                INSERT INTO timeline_event (id, type, type_id, action_type, actor_type, actor_id, actor_name, title, description,
                                            metadata_json, created_at, is_pinned, student_user_id, category, institute_id)
                VALUES (?, ?, ?, 'STATUS_CHANGED', ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, false, ?, 'ACTIVITY', ?)
                """, UUID.randomUUID().toString(), TIMELINE_TYPE, userId, staff ? "ADMIN" : "SYSTEM", actorId,
                actorName, title, lines.isEmpty() ? null : String.join("\n", lines), json,
                new Timestamp(System.currentTimeMillis()), userId, instituteId);
    }

    // ------------------------------------------------------------------ breaks link

    /**
     * A pause started (Breaks and holds): the batch moves to the institute's pause status, unless
     * it is on a stopped status. Runs after the break commits, in its own transaction, and never
     * fails the break. Nothing happens while the setting is off.
     */
    public void onPauseStarted(String instituteId, String userId, String packageSessionId, LocalDate startsOn,
                               LocalDate endsOn, String actorId, String actorName) {
        afterCommit(() -> {
            JourneyStatusConfig cfg = config(instituteId);
            if (!cfg.enabled() || packageSessionId == null) return;
            // Longer than long_break_days: the long-break status (Suspended) instead of the pause status.
            String target = cfg.statusForPause(startsOn, endsOn, today(instituteId));
            if (target == null) return;
            Map<String, Object> cur = current(instituteId, userId, packageSessionId);
            String key = cur == null ? cfg.defaultStatus() : (String) cur.get("status_key");
            if ("STOPPED".equals(cfg.kindOf(key)) || target.equals(key)) return;
            boolean isLong = !target.equals(cfg.statusOnPause());
            apply(instituteId, cfg, userId, packageSessionId, target,
                    isLong ? "Pause longer than " + cfg.longBreakDays() + " days" : "Pause started",
                    isLong ? cfg.autoReason("long_break", target) : null, null,
                    SOURCE_BREAK, actorId, actorName != null ? actorName : "Breaks and holds", null, true, null, null);
        });
    }

    /** A staff pause was extended (or made open ended): it may now be a long break. */
    public void onPauseChanged(String instituteId, String userId, String packageSessionId, LocalDate startsOn,
                               LocalDate endsOn, String actorId, String actorName) {
        afterCommit(() -> moveToLongBreak(instituteId, userId, packageSessionId, startsOn, endsOn, actorId, actorName));
    }

    /**
     * Moves a learner on a long staff pause to the long-break status when their status is a plain
     * break status (kind BREAK whose rule keeps all content: Break Plan, Temporary Break). A status
     * that already restricts content (Journey Pause) or of any other kind is left alone. Returns
     * true when the status changed. Runs in the caller's transaction.
     */
    boolean moveToLongBreak(String instituteId, String userId, String packageSessionId, LocalDate startsOn,
                            LocalDate endsOn, String actorId, String actorName) {
        JourneyStatusConfig cfg = config(instituteId);
        if (!cfg.enabled() || packageSessionId == null || cfg.statusOnLongBreak() == null
                || !JourneyStatusRules.isLongBreak(cfg.longBreakDays(), startsOn, endsOn, today(instituteId))) return false;
        Map<String, Object> cur = current(instituteId, userId, packageSessionId);
        String key = cur == null ? cfg.defaultStatus() : (String) cur.get("status_key");
        if (!longBreakApplies(cfg, key)) return false;
        return apply(instituteId, cfg, userId, packageSessionId, cfg.statusOnLongBreak(),
                "Pause longer than " + cfg.longBreakDays() + " days", cfg.autoReason("long_break", cfg.statusOnLongBreak()),
                null, SOURCE_BREAK, actorId, actorName != null ? actorName : "Breaks and holds", null, true, null, null);
    }

    /**
     * Which current statuses the long-break rule moves: the statuses listed in long_break_from when
     * set (Nrithya: Temporary Break only), else kind BREAK whose rule keeps all content.
     */
    public static boolean longBreakApplies(JourneyStatusConfig cfg, String currentKey) {
        if (currentKey == null || currentKey.equals(cfg.statusOnLongBreak())) return false;
        if (cfg.longBreakFrom() != null) return cfg.longBreakFrom().contains(currentKey);
        if (!"BREAK".equals(cfg.kindOf(currentKey))) return false;
        JourneyStatusRules.Rule r = cfg.ruleFor(currentKey);
        return r == null || !r.restrictsContent();
    }

    /**
     * Daily: staff pauses (open ended or extended) that have run past long_break_days move their
     * learner to the long-break status. Only institutes with journey status on and the rule set.
     * Returns how many moved. Sends nothing.
     */
    public int longBreakSweep() {
        int moved = 0;
        List<String> institutes = jdbc.queryForList(
                "SELECT DISTINCT institute_id FROM enrolment_break WHERE status = 'ACTIVE' AND kind = 'PAUSE' "
                        + "AND source IS DISTINCT FROM 'JOURNEY_STATUS'", String.class);
        for (String instituteId : institutes) {
            forget(instituteId);
            JourneyStatusConfig cfg = config(instituteId);
            if (!cfg.enabled() || cfg.longBreakDays() == null || cfg.statusOnLongBreak() == null) continue;
            List<Map<String, Object>> pauses = jdbc.queryForList("""
                    SELECT user_id, package_session_id, starts_on, ends_on FROM enrolment_break
                     WHERE institute_id = ? AND status = 'ACTIVE' AND kind = 'PAUSE' AND package_session_id IS NOT NULL
                       AND source IS DISTINCT FROM 'JOURNEY_STATUS'
                    """, instituteId);
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            for (Map<String, Object> p : pauses) {
                LocalDate start = ((Date) p.get("starts_on")).toLocalDate();
                LocalDate end = p.get("ends_on") == null ? null : ((Date) p.get("ends_on")).toLocalDate();
                try {
                    Boolean ok = tx.execute(s -> moveToLongBreak(instituteId, (String) p.get("user_id"),
                            (String) p.get("package_session_id"), start, end, null, null));
                    if (Boolean.TRUE.equals(ok)) moved++;
                } catch (Exception e) {
                    log.warn("[journey-status] long-break check failed for {}: {}", p.get("user_id"), e.getMessage());
                }
            }
        }
        return moved;
    }

    /**
     * Stored statuses with no reason from the list whose written reason is one of their status's
     * reasons (case and spacing ignored) get it as their reason from the list. Imported cases carry
     * the old system's category as text; this makes them filterable. Changes no status and writes
     * no timeline event. {@code dryRun} only counts, per status key.
     */
    public Map<String, Object> fillReasonsFromText(String instituteId, boolean dryRun) {
        JourneyStatusConfig cfg = config(instituteId);
        if (!cfg.enabled()) throw new VacademyException("Journey status is switched off for this institute");
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        int filled = 0;
        for (Map<String, Object> r : jdbc.queryForList("""
                SELECT id, status_key, reason FROM learner_journey_status
                 WHERE institute_id = ? AND reason_category IS NULL AND reason IS NOT NULL
                """, instituteId)) {
            String match = cfg.matchReason((String) r.get("status_key"), (String) r.get("reason"));
            if (match == null) continue;
            if (!dryRun && jdbc.update("""
                    UPDATE learner_journey_status SET reason_category = ?, updated_at = now()
                     WHERE id = ? AND reason_category IS NULL
                    """, match, r.get("id")) == 0) continue;
            byStatus.merge((String) r.get("status_key"), 1, Integer::sum);
            filled++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dry_run", dryRun);
        out.put("filled", filled);
        out.put("by_status", byStatus);
        return out;
    }

    /**
     * Applies "What each status keeps" to every stored status of the institute (rows changed before
     * the rules were saved). {@code dryRun} only counts what would happen per outcome. Rows on the
     * default status without a row need nothing (the default keeps everything unless its rule says
     * otherwise; those are counted under "default_rows_not_covered"). Sends nothing.
     */
    public Map<String, Object> applyRulesToExisting(String instituteId, boolean dryRun, String actorId) {
        JourneyStatusConfig cfg = config(instituteId);
        if (!cfg.enabled()) throw new VacademyException("Journey status is switched off for this institute");
        if (!cfg.rulesSet()) throw new VacademyException("Save \"What each status keeps\" first");
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT DISTINCT j.user_id, j.package_session_id, j.status_key
                  FROM learner_journey_status j
                  JOIN student_session_institute_group_mapping m
                    ON m.user_id = j.user_id AND m.package_session_id = j.package_session_id AND m.institute_id = j.institute_id
                 WHERE j.institute_id = ? AND m.status IN ('ACTIVE', 'INACTIVE')
                   AND (m.type IS NULL OR m.type NOT IN ('ABANDONED_CART', 'PAYMENT_FAILED'))
                """, instituteId);
        // Live breaks once for the whole institute: "user|batch" (and "user|" for all-course breaks).
        Map<String, List<Map<String, Object>>> live = new HashMap<>();
        for (Map<String, Object> b : jdbc.queryForList("""
                SELECT user_id, package_session_id, source, kind, stop_class_reminders, stop_fee_reminders, remove_access,
                       materials_access, recordings_access
                  FROM enrolment_break WHERE institute_id = ? AND status IN ('ACTIVE', 'SCHEDULED')
                """, instituteId)) {
            String ps = (String) b.get("package_session_id");
            live.computeIfAbsent(b.get("user_id") + "|" + (ps == null ? "" : ps), k -> new ArrayList<>()).add(b);
        }
        boolean breaksOn = breakSettings != null && breakSettings.isEnabled(instituteId);
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> byStatus = new LinkedHashMap<>();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        JourneyBreakRules rules = breakRules.getIfAvailable();
        for (Map<String, Object> r : rows) {
            String userId = (String) r.get("user_id"), ps = (String) r.get("package_session_id"), key = (String) r.get("status_key");
            String outcome;
            if (dryRun) {
                outcome = predict(cfg, key, live.getOrDefault(userId + "|" + ps, List.of()),
                        live.getOrDefault(userId + "|", List.of()), breaksOn);
            } else {
                try {
                    outcome = tx.execute(s -> rules.reconcile(instituteId, cfg, userId, ps, key, actorId)).name();
                } catch (Exception e) {
                    log.warn("[journey-status] rules not applied to {}|{}: {}", userId, ps, e.getMessage());
                    outcome = "FAILED";
                }
            }
            counts.merge(outcome, 1, Integer::sum);
            byStatus.computeIfAbsent(key, k -> new LinkedHashMap<>()).merge(outcome, 1, Integer::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dry_run", dryRun);
        out.put("rows", rows.size());
        out.put("outcomes", counts);
        out.put("by_status", byStatus);
        out.put("breaks_enabled", breaksOn);
        return out;
    }

    /** What reconcile would do, from the rows read up front (no writes). */
    static String predict(JourneyStatusConfig cfg, String key, List<Map<String, Object>> onBatch,
                          List<Map<String, Object>> allCourses, boolean breaksOn) {
        JourneyStatusRules.Effect want = JourneyStatusRules.effect(cfg.ruleFor(key));
        boolean staff = false, mine = false, match = false;
        List<Map<String, Object>> all = new ArrayList<>(onBatch);
        all.addAll(allCourses);
        for (Map<String, Object> b : all) {
            if (!"JOURNEY_STATUS".equals(b.get("source"))) { staff = true; continue; }
            mine = true;
            boolean pause = "PAUSE".equals(b.get("kind"));
            boolean remove = Boolean.TRUE.equals(b.get("remove_access"));
            String mat = !pause ? "ALL" : b.get("materials_access") != null ? (String) b.get("materials_access") : remove ? "NONE" : "ALL";
            String rec = !pause ? "ALL" : b.get("recordings_access") != null ? (String) b.get("recordings_access") : remove ? "NONE" : "ALL";
            if (!want.none() && want.kind().equals(b.get("kind"))
                    && want.stopClassReminders() == Boolean.TRUE.equals(b.get("stop_class_reminders"))
                    && want.stopFeeReminders() == Boolean.TRUE.equals(b.get("stop_fee_reminders"))
                    && want.removeAccess() == remove && want.materials().equals(mat) && want.recordings().equals(rec)) {
                match = true;
            }
        }
        if (want.none()) return mine ? "ENDED" : "NOTHING";
        if (match) return "KEPT";
        if (staff) return "STAFF_BREAK";
        if (!breaksOn) return "BREAKS_OFF";
        return "CREATED";
    }

    private LocalDate today(String instituteId) {
        return breakGuard != null ? breakGuard.today(instituteId) : LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
    }

    /** The pause ended: a batch still on a break status goes back to the resume status. */
    public void onPauseEnded(String instituteId, String userId, String packageSessionId, String actorId, String actorName) {
        afterCommit(() -> {
            JourneyStatusConfig cfg = config(instituteId);
            if (!cfg.enabled() || cfg.statusOnResume() == null || packageSessionId == null) return;
            Map<String, Object> cur = current(instituteId, userId, packageSessionId);
            if (cur == null || !"BREAK".equals(cfg.kindOf((String) cur.get("status_key")))) return;
            apply(instituteId, cfg, userId, packageSessionId, cfg.statusOnResume(), "Pause ended", null,
                    SOURCE_BREAK, actorId, actorName != null ? actorName : "Breaks and holds", null, true);
        });
    }

    private void afterCommit(Runnable work) {
        Runnable guarded = () -> {
            try {
                TransactionTemplate own = new TransactionTemplate(transactionManager);
                own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                own.executeWithoutResult(s -> work.run());
            } catch (Exception e) {
                log.warn("[journey-status] status update after a break failed: {}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    guarded.run();
                }
            });
        } else {
            guarded.run();
        }
    }

    // ------------------------------------------------------------------ helpers

    String courseLabel(String packageSessionId) {
        if (packageSessionId == null) return null;
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT p.package_name, l.level_name, s.session_name
                  FROM package_session ps
                  LEFT JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                 WHERE ps.id = ?
                """, packageSessionId);
        if (rows.isEmpty()) return null;
        Map<String, Object> r = rows.get(0);
        return label((String) r.get("package_name"), (String) r.get("level_name"), (String) r.get("session_name"));
    }

    static String label(String course, String level, String session) {
        List<String> parts = new ArrayList<>();
        for (String s : new String[]{course, level, session}) {
            if (s != null && !s.isBlank() && !"DEFAULT".equalsIgnoreCase(s.trim())) parts.add(s.trim());
        }
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    /** A stored timestamp (UTC wall clock, the JVM runs in UTC) as an ISO instant. */
    static String iso(Object ts) {
        return ts instanceof Timestamp t ? t.toInstant().toString() : ts == null ? null : ts.toString();
    }

    private NamedParameterJdbcTemplate named() {
        return new NamedParameterJdbcTemplate(jdbc);
    }

    static String trimTo(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
