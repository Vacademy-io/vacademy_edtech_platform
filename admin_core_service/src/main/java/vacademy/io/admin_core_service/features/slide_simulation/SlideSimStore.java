package vacademy.io.admin_core_service.features.slide_simulation;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Optional;

/**
 * The SQL of the simulation record (V865, V867): attempts and their events. Each method is
 * one statement and none opens a transaction, so all of it runs on the primary: an attempt
 * written a moment ago is always found. (A read-only transaction would be sent to the
 * replica; the one transaction a caller opens here, to hold an attempt limit, is
 * read-write.) Times are set by the caller, never by the database, so what is written and
 * what is read back use one clock.
 */
@Repository
public class SlideSimStore {

    /** Marks that count as a flagged step. */
    static final String FLAGGED_MARKS = "'unsafe','late','missed'";

    /**
     * What kind of slide this is. Its content comes along only for a Simulation slide, where
     * it is a small manifest (an HTML page can be hundreds of KB).
     */
    public record SlideKind(String status, String sourceType, String documentType, String data,
                            String publishedData) {

        /** Learners can see it. UNSYNC is a published slide with a newer draft. */
        public boolean published() {
            return "PUBLISHED".equals(status) || "UNSYNC".equals(status);
        }

        public boolean simulation() {
            return "DOCUMENT".equals(sourceType) && SimulationManifest.KIND.equals(documentType);
        }

        /** The manifest in use: the published one once the slide is published, the draft until then. */
        public SimulationManifest manifest() {
            return SimulationManifest.parse(published() ? publishedData : data);
        }
    }

    /**
     * @param chapterId where the learner's progress goes when the attempt ends; null on rows from before V867
     * @param mode      PRACTICE or ASSESSMENT, as the slide said when the attempt started
     * @param preview   a play by staff, or of a slide that was not published: recorded, never counted
     * @param counted   false once staff gave the attempt back to the learner
     */
    public record Attempt(String id, String slideId, String instituteId, String packageSessionId, String userId,
                          String clientKey, String simVersion, String part, String partLabel, String status,
                          String outcome, String outcomeLabel, int eventCount, int stepCount, int flaggedCount,
                          Long activeMs, Timestamp startedAt, Timestamp lastEventAt, Timestamp finishedAt,
                          String chapterId, String mode, boolean preview, boolean counted) {
    }

    /** An attempt as it starts. */
    public record NewAttempt(String id, String slideId, String instituteId, String packageSessionId,
                             String chapterId, String userId, String clientKey, String simVersion, String part,
                             String partLabel, String mode, boolean preview, Timestamp startedAt) {
    }

    public record Event(int seq, Long atMs, String block, String action, String target, String label,
                        String valueJson, String stateJson, String mark, Timestamp createdAt) {
    }

    /** One step as a class did it: how many learners, how many times, how many times flagged. */
    public record Step(String part, String block, String action, String target, String label, long learners,
                       long times, long flagged) {
    }

    public record Part(String part, String partLabel, long learners, long attempts, long finished) {
    }

    public record Totals(long learners, long attempts) {
    }

    /**
     * One learner on one part of a slide, from attempts that are counted and are not previews.
     *
     * @param part     "" for attempts that named no part
     * @param used     assessment attempts: what an attempt limit is measured against
     * @param finished attempts played to the end, in either mode
     */
    public record PartUse(String part, long used, long finished) {
    }

    private final JdbcTemplate jdbc;

    public SlideSimStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ the slide

    public Optional<SlideKind> slideKind(String slideId) {
        return jdbc.query("SELECT s.status, s.source_type, d.type AS document_type, "
                        + "CASE WHEN d.type = 'SIMULATION' THEN d.data END AS data, "
                        + "CASE WHEN d.type = 'SIMULATION' THEN d.published_data END AS published_data "
                        + "FROM slide s LEFT JOIN document_slide d ON d.id = s.source_id WHERE s.id = ?",
                (rs, i) -> new SlideKind(rs.getString("status"), rs.getString("source_type"),
                        rs.getString("document_type"), rs.getString("data"), rs.getString("published_data")),
                slideId).stream().findFirst();
    }

    /** The kind of a stored document row ("" when it names none); empty when there is no such row. */
    public Optional<String> documentKind(String documentId) {
        return jdbc.query("SELECT COALESCE(type, '') FROM document_slide WHERE id = ?",
                (rs, i) -> rs.getString(1), documentId).stream().findFirst();
    }

    /** The same for the document a stored slide shows; "" when it shows something else. */
    public Optional<String> documentKindOfSlide(String slideId) {
        return jdbc.query("SELECT COALESCE(d.type, '') FROM slide s LEFT JOIN document_slide d "
                        + "ON d.id = s.source_id AND s.source_type = 'DOCUMENT' WHERE s.id = ?",
                (rs, i) -> rs.getString(1), slideId).stream().findFirst();
    }

    /** Whether learners can see a slide that shows this document row. One row can sit behind several slides. */
    public boolean documentIsLive(String documentId) {
        Boolean live = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM slide WHERE source_id = ? "
                + "AND source_type = 'DOCUMENT' AND status IN ('PUBLISHED', 'UNSYNC'))", Boolean.class, documentId);
        return Boolean.TRUE.equals(live);
    }

    // ------------------------------------------------------------------ attempts

    private static final String ATTEMPT_COLUMNS = "id, slide_id, institute_id, package_session_id, user_id, "
            + "client_key, sim_version, part, part_label, status, outcome, outcome_label, event_count, step_count, "
            + "flagged_count, active_ms, started_at, last_event_at, finished_at, chapter_id, mode, preview, counted";

    private static final RowMapper<Attempt> ATTEMPT = SlideSimStore::attempt;

    private static Attempt attempt(ResultSet rs, int i) throws SQLException {
        long activeMs = rs.getLong("active_ms");
        Long active = rs.wasNull() ? null : activeMs;
        return new Attempt(rs.getString("id"), rs.getString("slide_id"), rs.getString("institute_id"),
                rs.getString("package_session_id"), rs.getString("user_id"), rs.getString("client_key"),
                rs.getString("sim_version"), rs.getString("part"), rs.getString("part_label"),
                rs.getString("status"), rs.getString("outcome"), rs.getString("outcome_label"),
                rs.getInt("event_count"), rs.getInt("step_count"), rs.getInt("flagged_count"), active,
                rs.getTimestamp("started_at"), rs.getTimestamp("last_event_at"), rs.getTimestamp("finished_at"),
                rs.getString("chapter_id"), rs.getString("mode"), rs.getBoolean("preview"),
                rs.getBoolean("counted"));
    }

    public Optional<Attempt> findAttempt(String userId, String slideId, String clientKey) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + " FROM slide_sim_attempt "
                + "WHERE user_id = ? AND slide_id = ? AND client_key = ?", ATTEMPT, userId, slideId, clientKey)
                .stream().findFirst();
    }

    public Optional<Attempt> findAttemptById(String id) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + " FROM slide_sim_attempt WHERE id = ?", ATTEMPT, id)
                .stream().findFirst();
    }

    /** Attempts this learner started on this slide since {@code since}. */
    public int attemptsSince(String userId, String slideId, Timestamp since) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM slide_sim_attempt "
                + "WHERE user_id = ? AND slide_id = ? AND started_at > ?", Integer.class, userId, slideId, since);
        return n == null ? 0 : n;
    }

    /** Events this learner has saved, on any slide, in attempts started since {@code since}. */
    public long eventsSince(String userId, Timestamp since) {
        Long n = jdbc.queryForObject("SELECT COALESCE(sum(event_count), 0) FROM slide_sim_attempt "
                + "WHERE user_id = ? AND started_at > ?", Long.class, userId, since);
        return n == null ? 0 : n;
    }

    /** A new attempt; the same learner, slide and key again writes nothing. 1 when new. */
    public int insertAttempt(NewAttempt a) {
        return jdbc.update("INSERT INTO slide_sim_attempt (id, slide_id, institute_id, package_session_id, "
                        + "chapter_id, user_id, client_key, sim_version, part, part_label, mode, preview, "
                        + "started_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (user_id, slide_id, client_key) DO NOTHING",
                a.id(), a.slideId(), a.instituteId(), a.packageSessionId(), a.chapterId(), a.userId(),
                a.clientKey(), a.simVersion(), a.part(), a.partLabel(), a.mode(), a.preview(), a.startedAt());
    }

    /**
     * Makes this learner's starts on this slide take turns until the transaction ends. Only
     * of use inside a transaction: two first batches that arrive together are then counted
     * one after the other.
     */
    public void lockLearnerOnSlide(String userId, String slideId) {
        jdbc.query("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null,
                "sim-attempt|" + userId + "|" + slideId);
    }

    /**
     * Attempts that use up this learner's allowance on this slide: assessment attempts that
     * are counted and are not previews. {@code part} "" (never null) means every part.
     */
    public int countedAttempts(String userId, String slideId, String part) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM slide_sim_attempt "
                + "WHERE user_id = ? AND slide_id = ? AND mode = 'ASSESSMENT' AND counted AND NOT preview "
                + "AND (? = '' OR part = ?)", Integer.class, userId, slideId, part, part);
        return n == null ? 0 : n;
    }

    /** What this learner has used and finished on this slide, one row per part value. */
    public List<PartUse> useOfLearner(String userId, String slideId) {
        return jdbc.query("SELECT COALESCE(part, '') AS part, "
                        + "count(*) FILTER (WHERE mode = 'ASSESSMENT') AS used, "
                        + "count(*) FILTER (WHERE status = 'FINISHED') AS finished "
                        + "FROM slide_sim_attempt WHERE user_id = ? AND slide_id = ? AND counted AND NOT preview "
                        + "GROUP BY COALESCE(part, '')",
                (rs, i) -> new PartUse(rs.getString("part"), rs.getLong("used"), rs.getLong("finished")), userId,
                slideId);
    }

    /** This learner's attempts on this slide, newest first; previews only when asked for. */
    public List<Attempt> attemptsOfLearner(String userId, String slideId, boolean withPreviews, int limit) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + " FROM slide_sim_attempt "
                        + "WHERE user_id = ? AND slide_id = ? AND (? OR NOT preview) "
                        + "ORDER BY started_at DESC, id LIMIT ?", ATTEMPT, userId, slideId, withPreviews, limit);
    }

    /** Whether the attempt counts, and who said so. An attempt that already says so is left as it is. */
    public void setCounted(String attemptId, boolean counted, String by, Timestamp now) {
        jdbc.update("UPDATE slide_sim_attempt SET counted = ?, counted_changed_by = ?, counted_changed_at = ? "
                + "WHERE id = ? AND counted <> ?", counted, by, now, attemptId, counted);
    }

    /** Version, part and its title, the first time the page names them. */
    public void describe(String attemptId, String simVersion, String part, String partLabel) {
        jdbc.update("UPDATE slide_sim_attempt SET sim_version = COALESCE(sim_version, ?), "
                        + "part = COALESCE(part, ?), part_label = COALESCE(part_label, ?) WHERE id = ?",
                new Object[] {simVersion, part, partLabel, attemptId},
                new int[] {Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR});
    }

    /** The counts on the attempt row, from its events as they stand. */
    public void refreshCounts(String attemptId, Timestamp now) {
        jdbc.update("UPDATE slide_sim_attempt a SET event_count = CAST(s.n AS integer), "
                + "step_count = CAST(s.steps AS integer), flagged_count = CAST(s.flagged AS integer), "
                + "active_ms = s.max_ms, last_event_at = ? "
                + "FROM (SELECT count(*) AS n, count(*) FILTER (WHERE block <> 'system') AS steps, "
                + "count(*) FILTER (WHERE mark IN (" + FLAGGED_MARKS + ")) AS flagged, max(at_ms) AS max_ms "
                + "FROM slide_sim_event WHERE attempt_id = ?) s WHERE a.id = ?", now, attemptId, attemptId);
    }

    public void finish(String attemptId, String outcome, String outcomeLabel, Timestamp now) {
        jdbc.update("UPDATE slide_sim_attempt SET status = 'FINISHED', outcome = COALESCE(?, outcome), "
                        + "outcome_label = COALESCE(?, outcome_label), finished_at = COALESCE(finished_at, ?) "
                        + "WHERE id = ?",
                new Object[] {outcome, outcomeLabel, now, attemptId},
                new int[] {Types.VARCHAR, Types.VARCHAR, Types.TIMESTAMP, Types.VARCHAR});
    }

    // ------------------------------------------------------------------ events

    /** Adds the events; a sequence number the attempt already holds is left as it is. */
    public void insertEvents(String attemptId, List<Event> events, Timestamp now) {
        if (events.isEmpty()) return;
        jdbc.batchUpdate("INSERT INTO slide_sim_event (attempt_id, seq, at_ms, block, action, target, label, "
                        + "value_json, state_json, mark, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (attempt_id, seq) DO NOTHING",
                events, 100, (ps, e) -> {
                    ps.setString(1, attemptId);
                    ps.setInt(2, e.seq());
                    if (e.atMs() == null) ps.setNull(3, Types.BIGINT);
                    else ps.setLong(3, e.atMs());
                    ps.setString(4, e.block());
                    ps.setString(5, e.action());
                    ps.setString(6, e.target());
                    ps.setString(7, e.label());
                    ps.setString(8, e.valueJson());
                    ps.setString(9, e.stateJson());
                    ps.setString(10, e.mark());
                    ps.setTimestamp(11, now);
                });
    }

    public List<Event> eventsOfAttempt(String attemptId, int limit) {
        return jdbc.query("SELECT seq, at_ms, block, action, target, label, value_json, state_json, mark, "
                + "created_at FROM slide_sim_event WHERE attempt_id = ? ORDER BY seq LIMIT ?", (rs, i) -> {
            long at = rs.getLong("at_ms");
            Long atMs = rs.wasNull() ? null : at;
            return new Event(rs.getInt("seq"), atMs, rs.getString("block"), rs.getString("action"),
                    rs.getString("target"), rs.getString("label"), rs.getString("value_json"),
                    rs.getString("state_json"), rs.getString("mark"), rs.getTimestamp("created_at"));
        }, attemptId, limit);
    }

    // ------------------------------------------------------------------ staff: one slide

    private static final String OF_SLIDE = "slide_id = ? AND institute_id = ? "
            + "AND (? = '' OR package_session_id = ?)";

    /** What the class did. A preview is somebody trying the slide out, so it is not in these numbers. */
    private static final String OF_CLASS = OF_SLIDE + " AND NOT preview";

    /** Newest first, previews too. {@code packageSessionId} "" (never null) means every batch. */
    public List<Attempt> attemptsOfSlide(String slideId, String instituteId, String packageSessionId, int limit) {
        return jdbc.query("SELECT " + ATTEMPT_COLUMNS + " FROM slide_sim_attempt WHERE " + OF_SLIDE
                + " ORDER BY started_at DESC, id LIMIT ?", ATTEMPT, slideId, instituteId, packageSessionId,
                packageSessionId, limit);
    }

    public Totals totalsOfSlide(String slideId, String instituteId, String packageSessionId) {
        return jdbc.queryForObject("SELECT count(DISTINCT user_id) AS learners, count(*) AS attempts "
                        + "FROM slide_sim_attempt WHERE " + OF_CLASS,
                (rs, i) -> new Totals(rs.getLong("learners"), rs.getLong("attempts")), slideId, instituteId,
                packageSessionId, packageSessionId);
    }

    public List<Part> partsOfSlide(String slideId, String instituteId, String packageSessionId) {
        return jdbc.query("SELECT COALESCE(part, '') AS part, max(part_label) AS part_label, "
                        + "count(DISTINCT user_id) AS learners, count(*) AS attempts, "
                        + "count(*) FILTER (WHERE status = 'FINISHED') AS finished "
                        + "FROM slide_sim_attempt WHERE " + OF_CLASS
                        + " GROUP BY COALESCE(part, '') ORDER BY min(started_at)",
                (rs, i) -> new Part(rs.getString("part"), rs.getString("part_label"), rs.getLong("learners"),
                        rs.getLong("attempts"), rs.getLong("finished")), slideId, instituteId, packageSessionId,
                packageSessionId);
    }

    /**
     * What the class did, one row per part and step, most learners first. Reads the newest
     * {@code attemptLimit} attempts only and leaves out what the simulation itself did. A step
     * is named by the wording its events used most often.
     */
    public List<Step> stepsOfSlide(String slideId, String instituteId, String packageSessionId, int attemptLimit,
                                   int limit) {
        return jdbc.query("WITH a AS (SELECT id, user_id, COALESCE(part, '') AS part FROM slide_sim_attempt "
                        + "WHERE " + OF_CLASS + " ORDER BY started_at DESC LIMIT ?) "
                        + "SELECT a.part, e.block, e.action, COALESCE(e.target, '') AS target, "
                        + "mode() WITHIN GROUP (ORDER BY e.label) AS label, "
                        + "count(DISTINCT a.user_id) AS learners, count(*) AS times, "
                        + "count(*) FILTER (WHERE e.mark IN (" + FLAGGED_MARKS + ")) AS flagged "
                        + "FROM a JOIN slide_sim_event e ON e.attempt_id = a.id WHERE e.block <> 'system' "
                        + "GROUP BY a.part, e.block, e.action, COALESCE(e.target, '') "
                        + "ORDER BY a.part, learners DESC, times DESC, e.action, target LIMIT ?",
                (rs, i) -> new Step(rs.getString("part"), rs.getString("block"), rs.getString("action"),
                        rs.getString("target"), rs.getString("label"), rs.getLong("learners"),
                        rs.getLong("times"), rs.getLong("flagged")), slideId, instituteId, packageSessionId,
                packageSessionId, attemptLimit, limit);
    }
}
