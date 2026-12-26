package vacademy.io.assessment_service.features.content_library.service;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportItem;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Interest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Material;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * SQL of the Content Library materials. Callers pass the topics the institute may see, so no
 * method here decides visibility. Lists go over as comma-separated strings expanded with
 * string_to_array, so an empty list is never bound into an IN clause.
 */
@Repository
public class ContentLibraryStore {

    static final int MAX_COPY_ATTEMPTS = 5;

    /** What each reader may see. Items imported for review wait in REVIEW, where only the owner sees them. */
    static final String APPROVED = "ACTIVE";
    static final String WAITING = "REVIEW";
    static final String APPROVED_AND_WAITING = APPROVED + "," + WAITING;

    private static final String COLUMNS = """
            m.id, m.kind, m.delivery, m.title, m.description, m.language, m.source, m.source_page_url,
            m.content_url, m.thumbnail_url, m.size_bytes, m.licence, m.credit, m.file_id, m.copy_status, m.status
            """;

    private static final RowMapper<Material> MATERIAL = (rs, i) -> new Material(
            rs.getString("id"), rs.getString("kind"), rs.getString("delivery"), rs.getString("title"),
            rs.getString("description"), rs.getString("language"), rs.getString("source"),
            rs.getString("source_page_url"), rs.getString("content_url"), rs.getString("thumbnail_url"),
            rs.getObject("size_bytes", Long.class), rs.getString("licence"), rs.getString("credit"),
            rs.getString("file_id"), rs.getString("copy_status"), rs.getString("status"));

    private final NamedParameterJdbcTemplate jdbc;

    public ContentLibraryStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One row of the direct placements: topic, material, kind. */
    public record Placement(String nodeId, String materialId, String kind) {
    }

    public record CopyJob(String id, String fileId, String contentUrl, String kind, int attempts) {
    }

    public List<Placement> placements(Collection<String> nodeIds, String statuses) {
        return jdbc.query("""
                SELECT p.node_id, m.id, m.kind
                  FROM content_library_material_node p
                  JOIN content_library_material m ON m.id = p.material_id AND m.status = ANY(string_to_array(:statuses, ','))
                 WHERE p.node_id = ANY(string_to_array(:nodes, ','))
                """, Map.of("nodes", csv(nodeIds), "statuses", statuses),
                (rs, i) -> new Placement(rs.getString(1), rs.getString(2), rs.getString(3)));
    }

    public List<String> languages(String ownerId, String statuses) {
        return jdbc.queryForList("""
                SELECT DISTINCT language FROM content_library_material
                 WHERE institute_id = :owner AND status = ANY(string_to_array(:statuses, ',')) AND language IS NOT NULL
                 ORDER BY language
                """, Map.of("owner", ownerId, "statuses", statuses), String.class);
    }

    public long count(Collection<String> nodeIds, List<String> kinds, List<String> languages, String search,
                      String statuses) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM content_library_material m " + WHERE,
                filter(nodeIds, kinds, languages, search, statuses), Long.class);
        return n == null ? 0 : n;
    }

    public List<Material> page(Collection<String> nodeIds, List<String> kinds, List<String> languages, String search,
                               String statuses, int page, int size) {
        MapSqlParameterSource params = filter(nodeIds, kinds, languages, search, statuses)
                .addValue("limit", size).addValue("offset", (long) page * size);
        return jdbc.query("SELECT " + COLUMNS + " FROM content_library_material m " + WHERE
                + " ORDER BY m.popularity DESC, m.title, m.id LIMIT :limit OFFSET :offset", params, MATERIAL);
    }

    private static final String WHERE = """
            WHERE m.status = ANY(string_to_array(:statuses, ','))
              AND EXISTS (SELECT 1 FROM content_library_material_node p
                           WHERE p.material_id = m.id AND p.node_id = ANY(string_to_array(:nodes, ',')))
              AND (:kinds = '' OR m.kind = ANY(string_to_array(:kinds, ',')))
              AND (:languages = '' OR m.language = ANY(string_to_array(:languages, ',')))
              AND NOT EXISTS (SELECT 1 FROM unnest(string_to_array(:words, ' ')) AS w(word)
                               WHERE m.title NOT ILIKE '%' || w.word || '%')
            """;

    private static MapSqlParameterSource filter(Collection<String> nodeIds, List<String> kinds, List<String> languages,
                                                String search, String statuses) {
        // Every word has to be in the title, in any order. No words means no rows to check.
        String words = search == null ? "" : search.trim().replaceAll("\\s+", " ")
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return new MapSqlParameterSource()
                .addValue("statuses", statuses)
                .addValue("nodes", csv(nodeIds))
                .addValue("kinds", csv(kinds))
                .addValue("languages", csv(languages))
                .addValue("words", words);
    }

    /** The best items of one kind for a chapter and what is below it. */
    public List<Material> best(Collection<String> nodeIds, String kind, List<String> languages, String statuses, int limit) {
        return page(nodeIds, List.of(kind), languages, null, statuses, 0, limit);
    }

    /** Only the ids that sit on a topic the caller sees. */
    public List<Material> byIds(Collection<String> ids, Collection<String> visibleNodes, String statuses) {
        return jdbc.query("SELECT " + COLUMNS + """
                 FROM content_library_material m
                 WHERE m.status = ANY(string_to_array(:statuses, ',')) AND m.id = ANY(string_to_array(:ids, ','))
                   AND EXISTS (SELECT 1 FROM content_library_material_node p
                                WHERE p.material_id = m.id AND p.node_id = ANY(string_to_array(:nodes, ',')))
                """, Map.of("ids", csv(ids), "nodes", csv(visibleNodes), "statuses", statuses), MATERIAL);
    }

    /** Items by id. The caller has already checked that the institute may see them. */
    public List<Material> active(Collection<String> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query("SELECT " + COLUMNS + " FROM content_library_material m "
                + "WHERE m.status = 'ACTIVE' AND m.id = ANY(string_to_array(:ids, ','))", Map.of("ids", csv(ids)), MATERIAL);
    }

    // ------------------------------------------------------------ import

    /** Adds the item with this status, or refreshes one imported before: its status and stored file are kept. */
    public String upsert(String ownerId, ImportItem item, String status) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID().toString()).addValue("owner", ownerId)
                .addValue("kind", item.kind()).addValue("delivery", item.delivery())
                .addValue("title", item.title()).addValue("description", item.description())
                .addValue("language", item.language()).addValue("source", item.source())
                .addValue("ref", item.sourceRef()).addValue("page", item.sourcePageUrl())
                .addValue("url", item.contentUrl()).addValue("thumb", item.thumbnailUrl())
                .addValue("size", item.sizeBytes()).addValue("licence", item.licence())
                .addValue("credit", item.credit()).addValue("status", status)
                .addValue("popularity", item.popularity() == null ? 0L : item.popularity());
        return jdbc.queryForObject("""
                INSERT INTO content_library_material (id, institute_id, kind, delivery, title, description, language,
                       source, source_ref, source_page_url, content_url, thumbnail_url, size_bytes, licence, credit, popularity, status)
                VALUES (:id, :owner, :kind, :delivery, :title, :description, :language,
                       :source, :ref, :page, :url, :thumb, :size, :licence, :credit, :popularity, :status)
                ON CONFLICT (institute_id, source, source_ref) DO UPDATE SET
                       title = EXCLUDED.title, description = EXCLUDED.description, language = EXCLUDED.language,
                       source_page_url = EXCLUDED.source_page_url, content_url = EXCLUDED.content_url,
                       thumbnail_url = EXCLUDED.thumbnail_url, size_bytes = EXCLUDED.size_bytes,
                       licence = EXCLUDED.licence, credit = EXCLUDED.credit, popularity = EXCLUDED.popularity,
                       updated_at = CURRENT_TIMESTAMP
                RETURNING id
                """, p, String.class);
    }

    public void place(String nodeId, String materialId, int order) {
        jdbc.update("""
                INSERT INTO content_library_material_node (node_id, material_id, display_order)
                VALUES (:node, :material, :order)
                ON CONFLICT (node_id, material_id) DO UPDATE SET display_order = EXCLUDED.display_order
                """, Map.of("node", nodeId, "material", materialId, "order", order));
    }

    /** Shows reviewed items to every institute. */
    public int approve(String ownerId, Collection<String> ids) {
        return jdbc.update("""
                UPDATE content_library_material SET status = 'ACTIVE', updated_at = CURRENT_TIMESTAMP
                 WHERE institute_id = :owner AND status = 'REVIEW' AND id = ANY(string_to_array(:ids, ','))
                """, Map.of("owner", ownerId, "ids", csv(ids)));
    }

    /** Takes items out of the library. Courses that already use them keep working. */
    public int remove(String ownerId, Collection<String> ids) {
        return jdbc.update("""
                UPDATE content_library_material SET status = 'DELETED', updated_at = CURRENT_TIMESTAMP
                 WHERE institute_id = :owner AND status IN ('ACTIVE', 'REVIEW') AND id = ANY(string_to_array(:ids, ','))
                """, Map.of("owner", ownerId, "ids", csv(ids)));
    }

    // ------------------------------------------------------------ copying files

    /** Sets the reserved file and queues the copy. False when somebody else reserved one first. */
    public boolean reserveFile(String materialId, String fileId) {
        return jdbc.update("""
                UPDATE content_library_material
                   SET file_id = :file, copy_status = 'PENDING', copy_attempts = 0, copy_error = NULL
                 WHERE id = :id AND file_id IS NULL
                """, Map.of("id", materialId, "file", fileId)) == 1;
    }

    /** A failed copy somebody asks for again gets a fresh set of attempts under the same file. */
    public void retryFailed(String materialId) {
        jdbc.update("""
                UPDATE content_library_material SET copy_status = 'PENDING', copy_attempts = 0
                 WHERE id = :id AND copy_status = 'FAILED'
                """, Map.of("id", materialId));
    }

    /**
     * Takes the next file to copy. SKIP LOCKED lets pods share the queue. A copy still marked
     * COPYING after two hours belongs to a pod that was restarted, so it is taken again.
     */
    public Optional<CopyJob> claimCopy() {
        return jdbc.query("""
                UPDATE content_library_material m
                   SET copy_status = 'COPYING', copy_started_at = CURRENT_TIMESTAMP, copy_attempts = m.copy_attempts + 1
                 WHERE m.id = (SELECT c.id FROM content_library_material c
                                WHERE c.file_id IS NOT NULL
                                  AND ((c.copy_status = 'PENDING'
                                        AND (c.copy_started_at IS NULL OR c.copy_attempts = 0
                                             OR c.copy_started_at < CURRENT_TIMESTAMP - INTERVAL '2 minutes'))
                                       OR (c.copy_status = 'COPYING'
                                           AND c.copy_started_at < CURRENT_TIMESTAMP - INTERVAL '2 hours'))
                                ORDER BY c.copy_attempts, c.size_bytes NULLS LAST
                                LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING m.id, m.file_id, m.content_url, m.kind, m.copy_attempts
                """, Map.of(), (rs, i) -> new CopyJob(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getInt(5))).stream().findFirst();
    }

    public void copyDone(String id, long bytes) {
        jdbc.update("""
                UPDATE content_library_material SET copy_status = 'READY', copy_error = NULL, size_bytes = :bytes
                 WHERE id = :id
                """, Map.of("id", id, "bytes", bytes));
    }

    public void copyFailed(String id, String error) {
        jdbc.update("""
                UPDATE content_library_material
                   SET copy_status = CASE WHEN copy_attempts >= :max THEN 'FAILED' ELSE 'PENDING' END, copy_error = :error
                 WHERE id = :id
                """, Map.of("id", id, "max", MAX_COPY_ATTEMPTS, "error", error == null ? "unknown" : error));
    }

    // ------------------------------------------------------------ what an institute teaches

    public Interest interest(String instituteId) {
        return jdbc.query("SELECT node_ids, languages FROM content_library_interest WHERE institute_id = :id",
                        Map.of("id", instituteId),
                        (rs, i) -> new Interest(true, split(rs.getString(1)), split(rs.getString(2))))
                .stream().findFirst().orElse(new Interest(false, List.of(), List.of()));
    }

    public void saveInterest(String instituteId, List<String> nodeIds, List<String> languages, String userId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", instituteId);
        p.put("nodes", csv(nodeIds));
        p.put("languages", csv(languages));
        p.put("user", userId);
        jdbc.update("""
                INSERT INTO content_library_interest (institute_id, node_ids, languages, updated_by)
                VALUES (:id, :nodes, :languages, :user)
                ON CONFLICT (institute_id) DO UPDATE SET node_ids = EXCLUDED.node_ids,
                       languages = EXCLUDED.languages, updated_by = EXCLUDED.updated_by, updated_at = CURRENT_TIMESTAMP
                """, p);
    }

    private static List<String> split(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return new ArrayList<>(Arrays.asList(csv.split(",")));
    }

    /** A value holding a comma cannot be a real id, kind or language here, so it is dropped. */
    static String csv(Collection<String> values) {
        if (values == null) return "";
        return String.join(",", values.stream()
                .filter(v -> v != null && !v.isBlank() && !v.contains(",")).map(String::trim).distinct().toList());
    }
}
