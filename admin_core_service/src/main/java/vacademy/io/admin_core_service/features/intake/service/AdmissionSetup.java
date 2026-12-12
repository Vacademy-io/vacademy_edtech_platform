package vacademy.io.admin_core_service.features.intake.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

/**
 * The institute's admission set-up (setting ADMISSION_SETUP): what kind of institute it is and whether
 * every new lead is asked which session and course they want. Asking never means requiring: a lead who
 * does not know yet is taken as it is and simply shows up as having no session or course.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdmissionSetup {

    public static final String SETTING_KEY = "ADMISSION_SETUP";

    private final InstituteSettingService settings;
    private final NamedParameterJdbcTemplate jdbc;

    /** Off unless the institute switched it on; a setting that cannot be read counts as off. */
    public boolean asksEveryLead(String instituteId) {
        try {
            Object data = settings.getSettingByInstituteIdAndKey(instituteId, SETTING_KEY);
            return data instanceof Map<?, ?> map && Boolean.TRUE.equals(map.get("ask_every_lead"));
        } catch (Exception e) {
            log.debug("admission_setup.unreadable instituteId={}: {}", instituteId, e.getMessage());
            return false;
        }
    }

    /**
     * The intake a lead list with no intake of its own asks about: the institute-wide one that is open
     * today, newest first. Empty when none is open, and then nothing is asked.
     */
    public Optional<String> openIntake(String instituteId) {
        return jdbc.query("""
                SELECT id FROM intake
                WHERE institute_id = :instituteId AND status = 'ACTIVE' AND sub_org_id IS NULL
                  AND (opens_on IS NULL OR opens_on <= :today) AND (closes_on IS NULL OR closes_on >= :today)
                ORDER BY created_at DESC LIMIT 1
                """, new MapSqlParameterSource("instituteId", instituteId).addValue("today", LocalDate.now()),
                (rs, n) -> rs.getString("id")).stream().findFirst();
    }

    /** How many of these leads of the institute carry no session or course. Ids of other institutes count as none. */
    public long withoutInterest(String instituteId, java.util.Collection<String> responseIds) {
        if (responseIds == null || responseIds.isEmpty()) return 0;
        Long found = jdbc.queryForObject("""
                SELECT COUNT(*) FROM audience_response r JOIN audience a ON a.id = r.audience_id
                WHERE a.institute_id = :instituteId AND r.id IN (:ids)
                  AND NOT EXISTS (SELECT 1 FROM lead_interest li WHERE li.response_id = r.id)
                """, new MapSqlParameterSource("instituteId", instituteId).addValue("ids", responseIds), Long.class);
        return found == null ? 0 : found;
    }

    /** Leads of the last 90 days that carry no session or course: the ones somebody should ask. */
    public long leadsWithoutInterest(String instituteId) {
        Long found = jdbc.queryForObject("""
                SELECT COUNT(*) FROM audience_response r JOIN audience a ON a.id = r.audience_id
                WHERE a.institute_id = :instituteId AND r.created_at > now() - interval '90 days'
                  AND NOT EXISTS (SELECT 1 FROM lead_interest li WHERE li.response_id = r.id)
                """, new MapSqlParameterSource("instituteId", instituteId), Long.class);
        return found == null ? 0 : found;
    }
}
