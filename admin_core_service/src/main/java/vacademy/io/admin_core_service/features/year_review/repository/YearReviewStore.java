package vacademy.io.admin_core_service.features.year_review.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** The two year-review tables (V875). The rows are written by the one-time run, not by the app. */
@Repository
@RequiredArgsConstructor
public class YearReviewStore {

    private final JdbcTemplate db;

    public record InstituteRow(String payloadJson, String themeJson, String sampleJson, boolean adminVisible,
                               boolean learnerOn, Instant learnerFrom, Instant learnerUntil, String closingMessage) {

        /** Learners see their story now: switched on, and inside its dates. No dates, no story. */
        public boolean openToLearnersAt(Instant now) {
            return learnerOn && learnerFrom != null && learnerUntil != null
                    && !now.isBefore(learnerFrom) && now.isBefore(learnerUntil);
        }
    }

    public Optional<InstituteRow> institute(String instituteId, int year) {
        return db.query("SELECT payload_json, theme_json, sample_json, admin_visible, learner_on, learner_from, "
                        + "learner_until, closing_message FROM year_review_institute "
                        + "WHERE institute_id = ? AND review_year = ?",
                YearReviewStore::instituteRow, instituteId, year).stream().findFirst();
    }

    /** Institutes with the learner switch on, whatever their dates. */
    public Set<String> institutesSwitchedOnForLearners(int year) {
        List<String> ids = db.queryForList(
                "SELECT institute_id FROM year_review_institute WHERE review_year = ? AND learner_on = TRUE",
                String.class, year);
        return ids.stream().collect(Collectors.toUnmodifiableSet());
    }

    public Optional<String> story(String instituteId, int year, String userId) {
        return db.queryForList("SELECT story_json FROM year_review_learner "
                        + "WHERE institute_id = ? AND review_year = ? AND user_id = ?",
                String.class, instituteId, year, userId).stream().findFirst();
    }

    public long stories(String instituteId, int year, boolean openedOnly) {
        Long count = db.queryForObject("SELECT COUNT(*) FROM year_review_learner "
                        + "WHERE institute_id = ? AND review_year = ?"
                        + (openedOnly ? " AND first_opened_at IS NOT NULL" : ""),
                Long.class, instituteId, year);
        return count == null ? 0 : count;
    }

    /**
     * Only a review the admins can see can be changed by them. A null leaves that setting as it
     * is; an empty closing message clears it.
     */
    public void saveLearnerSettings(String instituteId, int year, Boolean on, String closingMessage, String userId,
                                    Instant now) {
        db.update("UPDATE year_review_institute SET learner_on = COALESCE(?, learner_on), "
                        + "closing_message = NULLIF(COALESCE(?, closing_message), ''), changed_by = ?, changed_at = ? "
                        + "WHERE institute_id = ? AND review_year = ? AND admin_visible = TRUE",
                on, closingMessage, userId, Timestamp.from(now), instituteId, year);
    }

    public void markOpened(String instituteId, int year, String userId, Instant now) {
        db.update("UPDATE year_review_learner SET first_opened_at = ? "
                        + "WHERE institute_id = ? AND review_year = ? AND user_id = ? AND first_opened_at IS NULL",
                Timestamp.from(now), instituteId, year, userId);
    }

    private static InstituteRow instituteRow(ResultSet row, int index) throws SQLException {
        return new InstituteRow(row.getString("payload_json"), row.getString("theme_json"),
                row.getString("sample_json"), row.getBoolean("admin_visible"), row.getBoolean("learner_on"),
                instant(row, "learner_from"), instant(row, "learner_until"), row.getString("closing_message"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp value = row.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
