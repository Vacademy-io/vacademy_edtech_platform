package vacademy.io.assessment_service.features.open_evaluation.paper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * {@code api_exam_paper_read} (V81): the question-paper read behind an exam made by
 * {@code POST /exams/from-paper}. Every read is scoped by institute. The two state changes
 * ({@link #markReady}, {@link #markFailed}) only act on a row that is still {@code reading},
 * so whoever runs first wins and a second finisher changes nothing.
 */
@Repository
public class PaperReadStore {

    public static final String READING = "reading";
    public static final String READY = "ready";
    public static final String FAILED = "failed";

    public record PaperReadRow(String assessmentId, String instituteId, String keyId, String taskId,
            String paperUploadId, String answerKeyUploadId, String status, Integer pages, BigDecimal quotedCredits,
            BigDecimal creditsCharged, int questionsImported, String warningsJson, String errorCode,
            String errorMessage, Instant startedAt, Instant completedAt) {

        public boolean isReading() {
            return READING.equals(status);
        }
    }

    private static final String COLUMNS = "assessment_id, institute_id, key_id, task_id, paper_upload_id, "
            + "answer_key_upload_id, status, pages, quoted_credits, credits_charged, questions_imported, "
            + "warnings::text AS warnings, error_code, error_message, started_at, completed_at";

    private static final RowMapper<PaperReadRow> ROW = PaperReadStore::map;

    private final NamedParameterJdbcTemplate jdbc;

    @Autowired
    public PaperReadStore(JdbcTemplate jdbcTemplate) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    PaperReadStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String assessmentId, String instituteId, String keyId, String taskId, String paperUploadId,
            String answerKeyUploadId, Integer pages, BigDecimal quotedCredits) {
        jdbc.update("""
                INSERT INTO api_exam_paper_read (assessment_id, institute_id, key_id, task_id, paper_upload_id,
                                                 answer_key_upload_id, status, pages, quoted_credits,
                                                 started_at, created_at, updated_at)
                VALUES (:exam, :inst, :key, :task, :paper, :answerKey, 'reading', :pages, :quote, now(), now(), now())
                """, new MapSqlParameterSource()
                .addValue("exam", assessmentId)
                .addValue("inst", instituteId)
                .addValue("key", keyId)
                .addValue("task", taskId)
                .addValue("paper", paperUploadId)
                .addValue("answerKey", answerKeyUploadId)
                .addValue("pages", pages)
                .addValue("quote", quotedCredits));
    }

    public Optional<PaperReadRow> find(String instituteId, String examId) {
        return query(instituteId, examId, false);
    }

    /** Locks the row for the rest of the transaction (the import). */
    public Optional<PaperReadRow> findForUpdate(String instituteId, String examId) {
        return query(instituteId, examId, true);
    }

    /** Reads of these uploads that are still reading or ready (a failed read frees its uploads). */
    public List<PaperReadRow> findActiveByUploads(String instituteId, Collection<String> uploadIds) {
        if (uploadIds == null || uploadIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM api_exam_paper_read WHERE institute_id = :inst "
                        + "AND status <> 'failed' AND (paper_upload_id IN (:ids) OR answer_key_upload_id IN (:ids))",
                new MapSqlParameterSource().addValue("inst", instituteId).addValue("ids", uploadIds), ROW);
    }

    /** Records the ai_service task once its start answered (the row is claimed with a placeholder first). */
    public int setTask(String examId, String taskId, Integer pages, BigDecimal quotedCredits) {
        return jdbc.update("""
                UPDATE api_exam_paper_read SET task_id = :task, pages = COALESCE(:pages, pages),
                       quoted_credits = COALESCE(:quote, quoted_credits), updated_at = now()
                WHERE assessment_id = :exam AND status = 'reading'
                """, new MapSqlParameterSource()
                .addValue("exam", examId)
                .addValue("task", taskId)
                .addValue("pages", pages)
                .addValue("quote", quotedCredits));
    }

    /** reading to ready; 0 when the row is not reading any more. */
    public int markReady(String examId, int questionsImported, String warningsJson, BigDecimal creditsCharged) {
        return jdbc.update("""
                UPDATE api_exam_paper_read SET status = 'ready', questions_imported = :n,
                       warnings = CAST(:warnings AS jsonb), credits_charged = :charged, error_code = NULL,
                       error_message = NULL, completed_at = now(), updated_at = now()
                WHERE assessment_id = :exam AND status = 'reading'
                """, new MapSqlParameterSource()
                .addValue("exam", examId)
                .addValue("n", questionsImported)
                .addValue("warnings", warningsJson)
                .addValue("charged", creditsCharged));
    }

    /** reading to failed; 0 when the row is not reading any more. */
    public int markFailed(String examId, String code, String message, String warningsJson) {
        return jdbc.update("""
                UPDATE api_exam_paper_read SET status = 'failed', error_code = :code, error_message = :message,
                       warnings = CAST(:warnings AS jsonb), completed_at = now(), updated_at = now()
                WHERE assessment_id = :exam AND status = 'reading'
                """, new MapSqlParameterSource()
                .addValue("exam", examId)
                .addValue("code", code)
                .addValue("message", message)
                .addValue("warnings", warningsJson));
    }

    /** Takes the row back out (the start failed after the exam was made, or the exam is cleaned up). */
    public int delete(String examId) {
        return jdbc.update("DELETE FROM api_exam_paper_read WHERE assessment_id = :exam",
                new MapSqlParameterSource("exam", examId));
    }

    private Optional<PaperReadRow> query(String instituteId, String examId, boolean lock) {
        if (instituteId == null || examId == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM api_exam_paper_read WHERE institute_id = :inst "
                        + "AND assessment_id = :exam" + (lock ? " FOR UPDATE" : ""),
                new MapSqlParameterSource().addValue("inst", instituteId).addValue("exam", examId), ROW)
                .stream().findFirst();
    }

    private static PaperReadRow map(ResultSet rs, int i) throws SQLException {
        return new PaperReadRow(rs.getString("assessment_id"), rs.getString("institute_id"), rs.getString("key_id"),
                rs.getString("task_id"), rs.getString("paper_upload_id"), rs.getString("answer_key_upload_id"),
                rs.getString("status"), (Integer) rs.getObject("pages"), rs.getBigDecimal("quoted_credits"),
                rs.getBigDecimal("credits_charged"), rs.getInt("questions_imported"), rs.getString("warnings"),
                rs.getString("error_code"), rs.getString("error_message"), instant(rs, "started_at"),
                instant(rs, "completed_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
