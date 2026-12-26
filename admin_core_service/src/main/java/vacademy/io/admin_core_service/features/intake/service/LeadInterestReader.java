package vacademy.io.admin_core_service.features.intake.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.common.service.CustomFieldListFilterResolver.Resolution;
import vacademy.io.admin_core_service.features.intake.dto.LeadIntakeFilterDTO;
import vacademy.io.admin_core_service.features.intake.dto.LeadInterestDTO;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads what leads asked about: for the lists, one person, the list filter and the intake counts. */
@Service
@RequiredArgsConstructor
public class LeadInterestReader {

    private static final String SELECT = """
            SELECT li.response_id, li.intake_id, i.name AS intake_name, li.programme_id, p.package_name, l.level_name
            FROM lead_interest li
            JOIN intake i ON i.id = li.intake_id
            LEFT JOIN intake_programme ip ON ip.id = li.programme_id
            LEFT JOIN package p ON p.id = ip.package_id
            LEFT JOIN level l ON l.id = ip.level_id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public Map<String, LeadInterestDTO> byLead(Collection<String> responseIds) {
        if (responseIds.isEmpty()) return Map.of();
        return read(SELECT + "WHERE li.response_id IN (:ids) ORDER BY li.preference", new MapSqlParameterSource("ids", responseIds));
    }

    /** One entry per lead of this person, newest first. */
    public List<LeadInterestDTO> ofPerson(String instituteId, String userId) {
        return List.copyOf(read(SELECT + """
                JOIN audience_response r ON r.id = li.response_id
                WHERE li.institute_id = :instituteId AND (r.user_id = :userId OR r.student_user_id = :userId)
                ORDER BY r.created_at DESC, li.preference
                """, new MapSqlParameterSource("instituteId", instituteId).addValue("userId", userId)).values());
    }

    private Map<String, LeadInterestDTO> read(String sql, MapSqlParameterSource params) {
        Map<String, LeadInterestDTO> out = new LinkedHashMap<>();
        jdbc.query(sql, params, rs -> {
            LeadInterestDTO dto = out.get(rs.getString("response_id"));
            if (dto == null) {
                dto = new LeadInterestDTO(rs.getString("response_id"), rs.getString("intake_id"),
                        rs.getString("intake_name"), new ArrayList<>());
                out.put(dto.responseId(), dto);
            }
            if (rs.getString("programme_id") != null) {
                dto.programmes().add(new LeadInterestDTO.Programme(rs.getString("programme_id"),
                        rs.getString("package_name"), rs.getString("level_name")));
            }
        });
        return out;
    }

    /** The matching lead ids, in the shape the leads list combines with its other filters. */
    public Resolution filter(String instituteId, LeadIntakeFilterDTO filter) {
        if (filter == null || !filter.hasAny()) return new Resolution(null, null);
        if (Boolean.TRUE.equals(filter.getWithoutIntake())) {
            // Said as an exclusion: every lead except the ones that carry a session or course.
            return new Resolution(null, new HashSet<>(jdbc.queryForList(
                    "SELECT DISTINCT response_id FROM lead_interest WHERE institute_id = :instituteId",
                    new MapSqlParameterSource("instituteId", instituteId), String.class)));
        }
        return new Resolution(new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT li.response_id FROM lead_interest li
                WHERE li.institute_id = :instituteId
                  AND (li.intake_id IN (:intakeIds) OR li.programme_id IN (:programmeIds)
                       OR (li.programme_id IS NULL AND li.intake_id IN (:undecidedIntakeIds)))
                """, new MapSqlParameterSource("instituteId", instituteId)
                .addValue("intakeIds", orNone(filter.getIntakeIds()))
                .addValue("programmeIds", orNone(filter.getProgrammeIds()))
                .addValue("undecidedIntakeIds", orNone(filter.getUndecidedIntakeIds())), String.class)), null);
    }

    /** IN () is not valid SQL; no id is blank, so this matches nothing. */
    private static List<String> orNone(List<String> ids) {
        return ids == null || ids.isEmpty() ? List.of("") : ids;
    }

    /** People (not leads) per intake, total and per programme. A null programme id is the undecided ones. */
    public record Count(String intakeId, boolean total, String programmeId, long people) {
    }

    public List<Count> counts(String instituteId) {
        return jdbc.query("""
                SELECT li.intake_id, GROUPING(li.programme_id) = 1 AS total, li.programme_id,
                       COUNT(DISTINCT COALESCE(r.student_user_id, r.user_id, r.id)) AS people
                FROM lead_interest li
                JOIN audience_response r ON r.id = li.response_id
                WHERE li.institute_id = :instituteId AND r.audience_status = 'ACTIVE'
                  AND r.overall_status IS DISTINCT FROM 'OPTED_OUT'
                GROUP BY GROUPING SETS ((li.intake_id), (li.intake_id, li.programme_id))
                """, new MapSqlParameterSource("instituteId", instituteId), (rs, n) -> new Count(
                rs.getString("intake_id"), rs.getBoolean("total"), rs.getString("programme_id"), rs.getLong("people")));
    }

    public record ListCount(String audienceId, String intakeId, String programmeId, long people) {
    }

    /** People per lead list and what they asked about. programmeId null = only the intake is known. */
    public List<ListCount> countsByList(String instituteId) {
        return jdbc.query("""
                SELECT r.audience_id, li.intake_id, li.programme_id,
                       COUNT(DISTINCT COALESCE(r.student_user_id, r.user_id, r.id)) AS people
                FROM lead_interest li
                JOIN audience_response r ON r.id = li.response_id
                WHERE li.institute_id = :instituteId AND r.audience_status = 'ACTIVE'
                  AND r.overall_status IS DISTINCT FROM 'OPTED_OUT'
                GROUP BY r.audience_id, li.intake_id, li.programme_id
                """, new MapSqlParameterSource("instituteId", instituteId), (rs, n) -> new ListCount(
                rs.getString("audience_id"), rs.getString("intake_id"), rs.getString("programme_id"), rs.getLong("people")));
    }
}
