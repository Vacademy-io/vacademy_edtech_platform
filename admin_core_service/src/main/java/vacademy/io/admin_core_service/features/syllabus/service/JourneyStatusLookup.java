package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.journey_status.service.JourneyStatusConfig;
import vacademy.io.admin_core_service.features.journey_status.service.JourneyStatusService;

import java.util.*;

/**
 * Students' journey status for the syllabus screens. Only non-default statuses come back, as
 * {@code "key|kind|label"}; an institute without journey status gets an empty map.
 */
@Service
@RequiredArgsConstructor
public class JourneyStatusLookup {

    private final NamedParameterJdbcTemplate jdbc;
    private final JourneyStatusService journeyStatusService;

    public Map<String, String> statuses(String instituteId, String packageSessionId, Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        JourneyStatusConfig cfg = journeyStatusService.config(instituteId);
        if (!cfg.enabled()) return Map.of();
        Map<String, String> out = new HashMap<>();
        jdbc.query("""
                SELECT user_id, status_key FROM learner_journey_status
                 WHERE institute_id = :inst AND package_session_id = :ps AND user_id IN (:ids)
                """, Map.of("inst", instituteId, "ps", packageSessionId, "ids", userIds), rs -> {
            String key = rs.getString("status_key");
            if (key == null || key.equals(cfg.defaultStatus())) return;
            out.put(rs.getString("user_id"), key + "|" + cfg.kindOf(key) + "|" + cfg.labelOf(key));
        });
        return out;
    }
}
