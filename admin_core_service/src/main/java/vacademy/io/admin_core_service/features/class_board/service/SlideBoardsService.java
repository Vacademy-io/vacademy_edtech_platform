package vacademy.io.admin_core_service.features.class_board.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_board.dto.SlideBoardDTO;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesAccessGuard;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The boards a slide has been placed on, for the "Class boards" list under that slide. A board
 * names each slide it holds in its scene ({@code customData.vboard.slide_id} of an element), so
 * the scenes are searched for the id and every match is confirmed by reading the scene: a slide
 * that was placed and then removed does not count. Most recently used first.
 *
 * <p>Staff: admins of the institute see every board; other staff see the boards of the batches
 * they teach and the boards they made. Learners: the boards of their own batch that are shared.
 */
@Slf4j
@Service
public class SlideBoardsService {

    static final int MAX_BOARDS = 50;

    private final NamedParameterJdbcTemplate jdbc;
    private final ClassNotesAccessGuard accessGuard;
    private final ObjectMapper objectMapper;

    public SlideBoardsService(NamedParameterJdbcTemplate jdbc, ClassNotesAccessGuard accessGuard,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.accessGuard = accessGuard;
        this.objectMapper = objectMapper;
    }

    public List<SlideBoardDTO> forStaff(CustomUserDetails user, String instituteId, String slideId) {
        Set<String> batches = accessGuard.requireStaffTaughtBatches(user, instituteId);
        if (!StringUtils.hasText(slideId)) {
            return List.of();
        }
        MapSqlParameterSource params = params(slideId).addValue("instituteId", instituteId)
                .addValue("all", batches == null)
                .addValue("batches", batches == null || batches.isEmpty() ? List.of("") : List.copyOf(batches))
                .addValue("userId", user.getUserId());
        return find("""
                SELECT b.id, b.name, b.updated_at, b.package_session_id,
                       NULLIF(CONCAT_WS(' · ', p.package_name, NULLIF(l.level_name, 'DEFAULT'),
                                        NULLIF(se.session_name, 'DEFAULT')), '') AS batch_name,
                       s.scene_json
                  FROM class_board b
                  JOIN class_board_scene s ON s.board_id = b.id
                  LEFT JOIN package_session ps ON ps.id = b.package_session_id
                  LEFT JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session se ON se.id = ps.session_id
                 WHERE b.institute_id = :instituteId
                   AND b.status = 'ACTIVE'
                   AND (:all OR b.package_session_id IN (:batches) OR b.created_by = :userId)
                   AND STRPOS(s.scene_json, :needle) > 0
                 ORDER BY b.updated_at DESC, b.id
                """, params, slideId, true);
    }

    public List<SlideBoardDTO> forLearner(CustomUserDetails user, String packageSessionId, String slideId) {
        if (!StringUtils.hasText(slideId) || !StringUtils.hasText(packageSessionId)
                || !accessGuard.isEnrolledLearner(user, packageSessionId)) {
            return List.of();
        }
        return find("""
                SELECT b.id, b.name, b.updated_at, s.scene_json
                  FROM class_board b
                  JOIN class_board_scene s ON s.board_id = b.id
                 WHERE b.package_session_id = :packageSessionId
                   AND b.status = 'ACTIVE'
                   AND b.shared_with_learners
                   AND STRPOS(s.scene_json, :needle) > 0
                 ORDER BY b.updated_at DESC, b.id
                """, params(slideId).addValue("packageSessionId", packageSessionId), slideId, false);
    }

    private static MapSqlParameterSource params(String slideId) {
        return new MapSqlParameterSource("needle", slideId);
    }

    private List<SlideBoardDTO> find(String sql, MapSqlParameterSource params, String slideId, boolean staff) {
        List<SlideBoardDTO> out = new ArrayList<>();
        jdbc.query(sql, params, rs -> {
            if (out.size() >= MAX_BOARDS || !holdsSlide(rs.getString("scene_json"), slideId)) {
                return;
            }
            Timestamp updated = rs.getTimestamp("updated_at");
            out.add(new SlideBoardDTO(rs.getString("id"), rs.getString("name"),
                    updated == null ? null : updated.toInstant(),
                    staff ? rs.getString("package_session_id") : null,
                    staff ? rs.getString("batch_name") : null));
        });
        return out;
    }

    /** True when an element of the scene that is still on the board carries this slide. */
    boolean holdsSlide(String sceneJson, String slideId) {
        try {
            JsonNode elements = objectMapper.readTree(sceneJson).path("elements");
            for (JsonNode element : elements) {
                if (!element.path("isDeleted").asBoolean(false)
                        && slideId.equals(element.path("customData").path("vboard").path("slide_id").asText(null))) {
                    return true;
                }
            }
        } catch (Exception e) {
            log.warn("class_board.scene_unreadable: {}", e.getMessage());
        }
        return false;
    }
}
