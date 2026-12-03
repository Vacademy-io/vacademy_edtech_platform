package vacademy.io.admin_core_service.features.learner_profile.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.learner_profile.dto.LearnerHabitsDto;
import vacademy.io.admin_core_service.features.learner_profile.dto.LearnerProfileSignalDto;

import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Read side of the learner profile: what the Student AI noticed about a learner
 * (ai_service learner_profile poller writes learner_profile_signal). Every query is
 * scoped to the caller's institute.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LearnerProfileService {

    private static final int MAX_SIGNALS = 200;
    private static final int MAX_MOMENTS = 1000;
    /** Institutes whose staff see habit levels (pilot). JSON list, "*" for all; default none. */
    static final String HABITS_VISIBLE_KEY = "learner_profile.habits_visible_institutes";
    private static final long SETTING_TTL_MILLIS = 60_000L;
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String COLUMNS = """
            SELECT id, source, kind, topic, detail, confidence, stated, evidence_quote,
                   evidence_session_id, status, observed_at, dimension, polarity
              FROM learner_profile_signal
            """;

    private static final RowMapper<LearnerProfileSignalDto> ROW = (rs, i) -> {
        Timestamp observed = rs.getTimestamp("observed_at");
        Number confidence = (Number) rs.getObject("confidence");
        Number polarity = (Number) rs.getObject("polarity");
        return LearnerProfileSignalDto.builder()
                .id(rs.getLong("id"))
                .source(rs.getString("source"))
                .kind(rs.getString("kind"))
                .topic(rs.getString("topic"))
                .detail(rs.getString("detail"))
                .confidence(confidence == null ? null : confidence.doubleValue())
                .stated(rs.getBoolean("stated"))
                .evidenceQuote(rs.getString("evidence_quote"))
                .evidenceSessionId(rs.getString("evidence_session_id"))
                .status(rs.getString("status"))
                .observedAt(observed == null ? null : observed.getTime())
                .dimension(rs.getString("dimension"))
                .polarity(polarity == null ? null : polarity.intValue())
                .build();
    };

    private final NamedParameterJdbcTemplate jdbc;
    private final AtomicReference<Object[]> visibleCache = new AtomicReference<>();

    /** Subject notes (goals, strengths, weaknesses...). Habit moments are read through {@link #habits}. */
    public List<LearnerProfileSignalDto> signals(String instituteId, String userId, boolean includeDismissed) {
        String sql = COLUMNS + """
                 WHERE institute_id = :instituteId AND user_id = :userId AND kind <> 'DISPOSITION'
                """ + (includeDismissed ? "" : " AND status = 'ACTIVE' ") + """
                 ORDER BY observed_at DESC, id DESC
                 LIMIT :limit
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("instituteId", instituteId)
                .addValue("userId", userId)
                .addValue("limit", MAX_SIGNALS);
        return jdbc.query(sql, params, ROW);
    }

    /**
     * Learning habits and learning emotions, levelled from the last WINDOW_DAYS of habit
     * moments. Not visible (and nothing read) unless the institute is in the pilot.
     */
    public LearnerHabitsDto habits(String instituteId, String userId) {
        LearnerHabitsDto.LearnerHabitsDtoBuilder out = LearnerHabitsDto.builder()
                .windowDays(LearnerHabitScorer.WINDOW_DAYS)
                .minMoments(LearnerHabitScorer.MIN_MOMENTS)
                .minChats(LearnerHabitScorer.MIN_CHATS);
        if (!habitsVisible(instituteId)) {
            return out.visible(false).habits(List.of()).build();
        }
        List<LearnerProfileSignalDto> moments = jdbc.query(COLUMNS + """
                 WHERE institute_id = :instituteId AND user_id = :userId
                   AND kind = 'DISPOSITION' AND status = 'ACTIVE'
                   AND observed_at > (now() AT TIME ZONE 'UTC') - make_interval(days => :days)
                 ORDER BY observed_at DESC, id DESC
                 LIMIT :limit
                """, new MapSqlParameterSource()
                .addValue("instituteId", instituteId)
                .addValue("userId", userId)
                .addValue("days", LearnerHabitScorer.WINDOW_DAYS)
                .addValue("limit", MAX_MOMENTS), ROW);
        return out.visible(true).habits(LearnerHabitScorer.score(moments)).build();
    }

    /** Hide a wrong observation (a note or a habit moment). False when no such signal exists in this institute. */
    public boolean dismiss(String instituteId, long signalId, String dismissedBy) {
        int updated = jdbc.update("""
                UPDATE learner_profile_signal
                   SET status = 'DISMISSED', dismissed_by = :by, dismissed_at = now()
                 WHERE id = :id AND institute_id = :instituteId
                """, new MapSqlParameterSource()
                .addValue("id", signalId)
                .addValue("instituteId", instituteId)
                .addValue("by", dismissedBy));
        return updated > 0;
    }

    boolean habitsVisible(String instituteId) {
        Object[] cached = visibleCache.get();
        long now = System.currentTimeMillis();
        if (cached == null || now - (long) cached[0] > SETTING_TTL_MILLIS) {
            cached = new Object[]{now, readVisible()};
            visibleCache.set(cached);
        }
        @SuppressWarnings("unchecked")
        Set<String> allowed = (Set<String>) cached[1];
        return allowed.contains("*") || allowed.contains(instituteId);
    }

    private Set<String> readVisible() {
        try {
            List<String> rows = jdbc.queryForList(
                    "SELECT CAST(setting_value AS text) FROM ai_platform_settings WHERE setting_key = :key",
                    new MapSqlParameterSource("key", HABITS_VISIBLE_KEY), String.class);
            return rows.isEmpty() ? Set.of() : parseAllowlist(rows.get(0));
        } catch (Exception e) {
            log.warn("learner-profile: could not read {}: {}", HABITS_VISIBLE_KEY, e.getMessage());
            return Set.of(); // a settings outage reads as off
        }
    }

    /**
     * ai_platform_settings values are jsonb, and lists are often saved as a JSON string
     * holding the list ("[\"a\"]"), so unwrap a string once before reading it.
     */
    static Set<String> parseAllowlist(String raw) {
        Set<String> out = new HashSet<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        try {
            JsonNode node = JSON.readTree(raw);
            if (node.isTextual()) {
                String inner = node.asText().trim();
                node = inner.startsWith("[") ? JSON.readTree(inner) : node;
            }
            if (node.isArray()) {
                node.forEach(n -> {
                    if (n.isTextual() && !n.asText().isBlank()) {
                        out.add(n.asText().trim());
                    }
                });
            } else if (node.isTextual() && !node.asText().isBlank()) {
                out.add(node.asText().trim());
            }
        } catch (Exception e) {
            log.warn("learner-profile: unreadable {}: {}", HABITS_VISIBLE_KEY, raw);
        }
        return out;
    }
}
