package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * P3 (2026-12-24): a wrong number does not end a Lead Agent lead while research found another phone for
 * it. The Lead Agent delivers one phone (its best) but keeps every contact it found on the candidate
 * (lead_candidate.lead_json, reached through lead_agent_intake, as LeadResearchDataPointProvider reads
 * it). On a wrong number the lead's phone moves to the next one, best tier first, never one a call
 * already found wrong; the engine keeps working the lead on it. A front desk's wrong line no longer
 * loses the owner's mobile that was on file.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementContactRotation {

    static final Set<String> PHONE_KINDS = Set.of("institute_phone", "whatsapp");
    static final Map<String, Integer> TIER = Map.of("direct", 0, "likely", 1, "general", 2);

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String LEAD_SQL = """
            SELECT ar.parent_mobile AS phone, CAST(c.lead_json AS text) AS lead_json
              FROM audience_response ar
              JOIN lead_agent_intake i ON i.response_id = ar.id AND i.institute_id = :inst
              JOIN lead_candidate c ON c.id = i.external_id AND c.institute_id = i.institute_id
             WHERE ar.id = :rid
            """;

    /** Numbers of this lead a call found wrong (as EngagementCoordinationDao.doNotCall reads a wrong number). */
    private static final String WRONG_SQL = """
            SELECT DISTINCT RIGHT(REGEXP_REPLACE(COALESCE(l.to_number, ''), '[^0-9]', '', 'g'), 10)
              FROM telephony_call_log l
              LEFT JOIN ai_call_result r ON r.call_log_id = l.id
             WHERE l.institute_id = :inst AND l.response_id = :rid
               AND (l.disposition_key = 'WRONG_NUMBER'
                    OR (r.diag_health IS DISTINCT FROM 'RED'
                        AND UPPER(REGEXP_REPLACE(COALESCE(r.disposition, ''), '[^A-Za-z]', '', 'g')) = 'WRONGNUMBER'))
            """;

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Moves the lead to its next phone after a wrong number. Returns the new phone, or empty when the lead
     * is not a Lead Agent lead, research found no other usable phone, or the phone changed meanwhile.
     */
    public Optional<String> rotateAfterWrongNumber(String instituteId, String responseId) {
        if (instituteId == null || responseId == null) return Optional.empty();
        try {
            MapSqlParameterSource p = new MapSqlParameterSource().addValue("inst", instituteId).addValue("rid", responseId);
            List<Map<String, Object>> rows = jdbc.queryForList(LEAD_SQL, p);
            if (rows.isEmpty()) return Optional.empty();
            String current = (String) rows.get(0).get("phone");
            String leadJson = (String) rows.get(0).get("lead_json");
            Set<String> tried = new HashSet<>(jdbc.queryForList(WRONG_SQL, p, String.class));
            String cur10 = last10(current);
            if (cur10 != null) tried.add(cur10);
            Optional<String> next = nextPhone(leadJson, tried);
            if (next.isEmpty()) return Optional.empty();
            int changed = jdbc.update("UPDATE audience_response SET parent_mobile = :next "
                            + "WHERE id = :rid AND parent_mobile IS NOT DISTINCT FROM :cur",
                    p.addValue("next", next.get()).addValue("cur", current));
            if (changed == 0) return Optional.empty();
            log.info("Lead {}: wrong number {}, moved to the next number research found", responseId, mask(current));
            return next;
        } catch (RuntimeException e) {
            log.warn("Lead {}: next number not found after a wrong number: {}", responseId, e.getMessage());
            return Optional.empty();
        }
    }

    /** The best usable phone in the research's contacts whose last 10 digits are not in {@code tried}. */
    static Optional<String> nextPhone(String leadJson, Set<String> tried) {
        if (leadJson == null || leadJson.isBlank()) return Optional.empty();
        JsonNode lead;
        try {
            lead = JSON.readTree(leadJson);
        } catch (Exception e) {
            return Optional.empty();
        }
        String region = lead.path("phone_region").asText("IN");
        List<JsonNode> phones = new ArrayList<>();
        for (JsonNode c : lead.path("contacts")) {
            if (!PHONE_KINDS.contains(c.path("kind").asText())) continue;
            if ("avoid".equals(c.path("quality").asText())) continue;
            String ten = last10(c.path("value").asText(null));
            if (ten == null || ten.length() < 10 || tried.contains(ten)) continue;
            phones.add(c);
        }
        phones.sort(Comparator.comparingInt(c -> TIER.getOrDefault(c.path("quality").asText(), 3)));
        return phones.stream().map(c -> e164(c.path("value").asText(), region)).filter(v -> v != null).findFirst();
    }

    /** As the Lead Agent delivers a phone (delivery.e164): +country digits; a bare 10-digit Indian number gets +91. */
    static String e164(String value, String region) {
        if (value == null) return null;
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return null;
        if (value.trim().startsWith("+")) return "+" + digits;
        if (digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
        if (digits.length() == 10 && (region == null || region.isBlank() || "IN".equalsIgnoreCase(region))) {
            return "+91" + digits;
        }
        return digits.length() > 10 ? "+" + digits : digits;
    }

    static String last10(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("[^0-9]", "");
        if (d.isEmpty()) return null;
        return d.length() <= 10 ? d : d.substring(d.length() - 10);
    }

    private static String mask(String phone) {
        String d = last10(phone);
        return d == null ? "?" : "…" + d.substring(Math.max(0, d.length() - 3));
    }
}
