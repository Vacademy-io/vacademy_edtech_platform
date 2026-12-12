package vacademy.io.admin_core_service.features.class_timetable.planner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.*;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Saved planner drafts of an institute. */
@Service
@RequiredArgsConstructor
public class ClassPlanService {

    private static final int MAX_PLANS = 200;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public List<SavedPlanSummary> list(String instituteId) {
        return jdbc.query("""
                        SELECT id, name, status, updated_at, published_at FROM class_plan
                        WHERE institute_id = :i AND status <> 'DELETED' ORDER BY updated_at DESC LIMIT 100""",
                new MapSqlParameterSource("i", instituteId),
                (rs, n) -> new SavedPlanSummary(rs.getString("id"), rs.getString("name"), rs.getString("status"),
                        instant(rs.getTimestamp("updated_at")), instant(rs.getTimestamp("published_at"))));
    }

    public SavedPlan get(String instituteId, String planId) {
        List<SavedPlan> found = jdbc.query("""
                        SELECT id, name, status, input_json::text AS input, result_json::text AS result,
                               session_ids::text AS sessions, updated_at, published_at
                        FROM class_plan WHERE id = :id AND institute_id = :i AND status <> 'DELETED'""",
                new MapSqlParameterSource("id", planId).addValue("i", instituteId),
                (rs, n) -> new SavedPlan(rs.getString("id"), rs.getString("name"), rs.getString("status"),
                        read(rs.getString("input"), new TypeReference<PlanInput>() { }),
                        read(rs.getString("result"), new TypeReference<PlanResult>() { }),
                        instant(rs.getTimestamp("updated_at")), instant(rs.getTimestamp("published_at")),
                        read(rs.getString("sessions"), new TypeReference<List<String>>() { })));
        if (found.isEmpty()) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Plan not found");
        }
        return found.get(0);
    }

    /** Creates a draft when {@code planId} is null, else replaces the draft's name, input and result. */
    public SavedPlan save(String planId, SavePlanRequest request, String by) {
        if (request == null || !StringUtils.hasText(request.name()) || request.input() == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Give the plan a name");
        }
        String name = request.name().trim();
        name = name.length() > 255 ? name.substring(0, 255) : name;
        MapSqlParameterSource p = new MapSqlParameterSource("i", request.instituteId())
                .addValue("name", name).addValue("by", by)
                .addValue("input", write(request.input())).addValue("result", write(request.result()));
        if (planId == null) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM class_plan WHERE institute_id = :i AND status <> 'DELETED'", p,
                    Integer.class);
            if (count != null && count >= MAX_PLANS) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Delete some old plans first");
            }
            planId = UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO class_plan (id, institute_id, name, input_json, result_json, created_by, updated_by)
                    VALUES (:id, :i, :name, CAST(:input AS jsonb), CAST(:result AS jsonb), :by, :by)""",
                    p.addValue("id", planId));
        } else {
            int updated = jdbc.update("""
                    UPDATE class_plan SET name = :name, input_json = CAST(:input AS jsonb),
                           result_json = CAST(:result AS jsonb), updated_by = :by, updated_at = NOW()
                    WHERE id = :id AND institute_id = :i AND status <> 'DELETED'""", p.addValue("id", planId));
            if (updated == 0) {
                throw new VacademyException(HttpStatus.NOT_FOUND, "Plan not found");
            }
        }
        return get(request.instituteId(), planId);
    }

    public void delete(String instituteId, String planId) {
        jdbc.update("""
                UPDATE class_plan SET status = 'DELETED', updated_at = NOW()
                WHERE id = :id AND institute_id = :i""",
                new MapSqlParameterSource("id", planId).addValue("i", instituteId));
    }

    /** Records the classes publishing created. The plan stays editable; publishing again adds more classes. */
    public SavedPlan markPublished(String planId, PublishedRequest request, String by) {
        List<String> ids = request.sessionIds() == null ? List.of() : request.sessionIds().stream()
                .filter(StringUtils::hasText).limit(5000).toList();
        int updated = jdbc.update("""
                UPDATE class_plan SET status = 'PUBLISHED', published_at = NOW(), updated_at = NOW(),
                       updated_by = :by,
                       session_ids = COALESCE(session_ids, '[]'::jsonb) || CAST(:ids AS jsonb)
                WHERE id = :id AND institute_id = :i AND status <> 'DELETED'""",
                new MapSqlParameterSource("id", planId).addValue("i", request.instituteId())
                        .addValue("by", by).addValue("ids", write(ids)));
        if (updated == 0) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Plan not found");
        }
        return get(request.instituteId(), planId);
    }

    private String write(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The plan could not be saved");
        }
    }

    private <T> T read(String json, TypeReference<T> type) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            // A draft saved by an older planner: open it without the part that no longer reads.
            return null;
        }
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
