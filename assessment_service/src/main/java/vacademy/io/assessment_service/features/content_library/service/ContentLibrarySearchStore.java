package vacademy.io.assessment_service.features.content_library.service;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** SQL of the Content Library search. Every row it gives is checked against the caller's topics by the service. */
@Repository
public class ContentLibrarySearchStore {

    private final NamedParameterJdbcTemplate jdbc;

    public ContentLibrarySearchStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------ searching

    public record Match(String nodeId, String itemId, String kind, String language, String sameKey, int titleWords,
                        boolean forTeachers, long popularity, double rank) {
    }

    /** The best rows first, at most limit. */
    public List<Match> match(String tsQuery, int limit) {
        return jdbc.query("""
                SELECT s.node_id, s.item_id, s.kind, s.language, s.same_key, s.title_words, s.for_teachers, s.popularity,
                       ts_rank('{0.1, 0.3, 0.5, 1.0}', s.words, CAST(:query AS tsquery)) AS rank
                  FROM content_library_search s
                 WHERE s.words @@ CAST(:query AS tsquery)
                 ORDER BY rank DESC, s.popularity DESC, s.item_id
                 LIMIT :limit
                """, Map.of("query", tsQuery, "limit", limit),
                (rs, i) -> new Match(rs.getString(1), rs.getString(2), rs.getString(3).intern(), intern(rs.getString(4)),
                        rs.getString(5), rs.getInt(6), rs.getBoolean(7), rs.getLong(8), rs.getDouble(9)));
    }

    private static String intern(String value) {
        return value == null ? null : value.intern();
    }

    public Map<String, Integer> words() {
        Map<String, Integer> out = new HashMap<>();
        jdbc.query("SELECT word, uses FROM content_library_search_word", Map.of(),
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out.put(rs.getString(1), rs.getInt(2)));
        return out;
    }

    public void log(String instituteId, String query, long results) {
        jdbc.update("INSERT INTO content_library_search_log (institute_id, query, results) VALUES (:institute, :query, :results)",
                Map.of("institute", instituteId, "query", query.length() > 200 ? query.substring(0, 200) : query,
                        "results", (int) Math.min(results, Integer.MAX_VALUE)));
    }

    // ------------------------------------------------------------ keeping the index fresh

    /** True for the one server that gets to refresh now. It holds the turn for five minutes at a time. */
    public boolean claim() {
        return jdbc.update("""
                UPDATE content_library_search_state SET due_at = CURRENT_TIMESTAMP + INTERVAL '5 minutes'
                 WHERE id = 1 AND due_at <= CURRENT_TIMESTAMP
                """, Map.of()) == 1;
    }

    public void keepTurn() {
        jdbc.update("UPDATE content_library_search_state SET due_at = CURRENT_TIMESTAMP + INTERVAL '5 minutes' WHERE id = 1", Map.of());
    }

    /** Asks for a refresh soon: items or topics changed. One that is running is followed by another. */
    public void ask() {
        jdbc.update("UPDATE content_library_search_state SET asked_at = CURRENT_TIMESTAMP WHERE id = 1", Map.of());
        jdbc.update("""
                UPDATE content_library_search_state SET due_at = CURRENT_TIMESTAMP + INTERVAL '1 minute'
                 WHERE id = 1 AND due_at > CURRENT_TIMESTAMP + INTERVAL '5 minutes'
                """, Map.of());
    }

    public void finished(long secondsTaken) {
        jdbc.update("""
                UPDATE content_library_search_state
                   SET due_at = CASE WHEN asked_at > CURRENT_TIMESTAMP - make_interval(secs => :taken)
                                     THEN CURRENT_TIMESTAMP ELSE CURRENT_TIMESTAMP + INTERVAL '1 hour' END,
                       asked_at = NULL
                 WHERE id = 1
                """, Map.of("taken", (double) secondsTaken + 1));
    }

    /** An item whose search row is missing or old. text is the description, or the question itself. */
    public record Changed(String nodeId, String itemId, String kind, String title, String text, String language,
                          String sameKey, long popularity, String stamp) {
    }

    /** nodes and paths are the same length; a path is given as a hash, which is all the stamp needs. */
    public List<Changed> changedMaterials(String nodesCsv, String hashesCsv) {
        return jdbc.query("""
                SELECT * FROM (
                    SELECT n.id AS node_id, m.id AS item_id, m.kind, m.title, m.description, m.language,
                           md5(m.content_url) AS same_key, m.popularity,
                           md5(concat_ws('|', '1', n.hash, m.kind, m.title, m.description, m.language, m.popularity, m.content_url)) AS stamp
                      FROM unnest(string_to_array(:nodes, ','), string_to_array(:hashes, ',')) AS n(id, hash)
                      JOIN content_library_material_node p ON p.node_id = n.id
                      JOIN content_library_material m ON m.id = p.material_id AND m.status = 'ACTIVE') c
                 WHERE NOT EXISTS (SELECT 1 FROM content_library_search s
                                    WHERE s.node_id = c.node_id AND s.item_id = c.item_id AND s.stamp = c.stamp)
                """, Map.of("nodes", nodesCsv, "hashes", hashesCsv),
                (rs, i) -> new Changed(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getLong(8), rs.getString(9)));
    }

    /** The questions a library list would show: the newest wording, no deleted ones and no copies made for a test. */
    private static final String LIVE_QUESTION = """
            q.status IS DISTINCT FROM 'DELETED' AND q.source_type IS DISTINCT FROM 'LIBRARY_COPY'
            AND NOT EXISTS (SELECT 1 FROM question_library_version v WHERE v.old_question_id = q.id)
            """;

    public List<Changed> changedQuestions(String nodesCsv, String hashesCsv) {
        return jdbc.query("""
                SELECT * FROM (
                    SELECT n.id AS node_id, q.id AS item_id, left(t.content, 4000) AS content,
                           md5(concat_ws('|', '1', n.hash, t.content)) AS stamp
                      FROM unnest(string_to_array(:nodes, ','), string_to_array(:hashes, ',')) AS n(id, hash)
                      JOIN question_library_mapping p ON p.node_id = n.id
                      JOIN question q ON q.id = p.question_id
                      JOIN assessment_rich_text_data t ON t.id = q.text_id
                     WHERE\s""" + LIVE_QUESTION + """
                    ) c
                 WHERE NOT EXISTS (SELECT 1 FROM content_library_search s
                                    WHERE s.node_id = c.node_id AND s.item_id = c.item_id AND s.stamp = c.stamp)
                """, Map.of("nodes", nodesCsv, "hashes", hashesCsv),
                (rs, i) -> new Changed(rs.getString(1), rs.getString(2), "QUESTION", null, rs.getString(3), null,
                        rs.getString(2), 0, rs.getString(4)));
    }

    public record Row(Changed item, String language, int titleWords, boolean forTeachers, String words) {
    }

    public void save(List<Row> rows) {
        SqlParameterSource[] batch = rows.stream().map(r -> (SqlParameterSource) new MapSqlParameterSource()
                .addValue("node", r.item().nodeId()).addValue("item", r.item().itemId()).addValue("kind", r.item().kind())
                .addValue("language", r.language()).addValue("same", r.item().sameKey()).addValue("count", r.titleWords())
                .addValue("teachers", r.forTeachers()).addValue("popularity", r.item().popularity())
                .addValue("words", r.words()).addValue("stamp", r.item().stamp())).toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate("""
                INSERT INTO content_library_search (node_id, item_id, kind, language, same_key, title_words, for_teachers, popularity, words, stamp)
                VALUES (:node, :item, :kind, :language, :same, :count, :teachers, :popularity, CAST(:words AS tsvector), :stamp)
                ON CONFLICT (node_id, item_id) DO UPDATE SET kind = EXCLUDED.kind, language = EXCLUDED.language,
                       same_key = EXCLUDED.same_key, title_words = EXCLUDED.title_words, for_teachers = EXCLUDED.for_teachers,
                       popularity = EXCLUDED.popularity, words = EXCLUDED.words, stamp = EXCLUDED.stamp
                """, batch);
    }

    /** Takes out rows of these topics whose item was removed, moved away or replaced. */
    public int dropGone(String nodesCsv) {
        return jdbc.update("""
                DELETE FROM content_library_search s
                 WHERE s.node_id = ANY(string_to_array(:nodes, ','))
                   AND CASE WHEN s.kind = 'QUESTION' THEN NOT EXISTS (
                                SELECT 1 FROM question_library_mapping p JOIN question q ON q.id = p.question_id
                                 WHERE p.node_id = s.node_id AND p.question_id = s.item_id AND\s""" + LIVE_QUESTION + """
                            ) ELSE NOT EXISTS (
                                SELECT 1 FROM content_library_material_node p JOIN content_library_material m ON m.id = p.material_id
                                 WHERE p.node_id = s.node_id AND p.material_id = s.item_id AND m.status = 'ACTIVE') END
                """, Map.of("nodes", nodesCsv));
    }

    public int dropDeadTopics() {
        return jdbc.update("""
                DELETE FROM content_library_search s
                 WHERE NOT EXISTS (SELECT 1 FROM question_library_node n WHERE n.id = s.node_id AND n.status = 'ACTIVE')
                """, Map.of());
    }

    public void dropItems(Collection<String> ids) {
        jdbc.update("DELETE FROM content_library_search WHERE item_id = ANY(string_to_array(:ids, ','))",
                Map.of("ids", ContentLibraryStore.csv(ids)));
    }

    /** Counts every word again. Words of one or two rows are mostly typing mistakes, so they are left out. */
    public void countWords() {
        jdbc.update("""
                INSERT INTO content_library_search_word (word, uses)
                SELECT word, ndoc FROM ts_stat('SELECT words FROM content_library_search')
                 WHERE ndoc >= 3 AND length(word) BETWEEN 2 AND 40
                ON CONFLICT (word) DO UPDATE SET uses = EXCLUDED.uses
                 WHERE content_library_search_word.uses IS DISTINCT FROM EXCLUDED.uses
                """, Map.of());
    }
}
