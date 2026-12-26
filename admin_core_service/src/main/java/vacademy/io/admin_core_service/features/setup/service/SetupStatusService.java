package vacademy.io.admin_core_service.features.setup.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.intake.service.AdmissionSetup;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads what one institute has set up for admissions (a handful of counts) and returns the checklist.
 * Read only. A count that cannot be read is reported as unknown and its item is left out, so one
 * broken query never hides the rest.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SetupStatusService {

    private static final String BATCHES = """
            FROM package_session ps JOIN package_institute pi ON pi.package_id = ps.package_id
            WHERE pi.institute_id = :i AND ps.status = 'ACTIVE'
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final InstituteSettingService settings;
    private final AdmissionSetup admissionSetup;

    public Map<String, Object> status(String instituteId) {
        Map<?, ?> setup = setting(instituteId, AdmissionSetup.SETTING_KEY);
        String savedKind = setup.get("kind") instanceof String s && !s.isBlank() ? s : null;
        String type = text("SELECT type FROM institutes WHERE id = :i", instituteId);
        Map<?, ?> aiCalling = setting(instituteId, "AI_CALLING_SETTING");

        SetupChecklist.Facts facts = new SetupChecklist.Facts(
                savedKind, type,
                count("SELECT COUNT(DISTINCT ps.session_id) " + BATCHES, instituteId),
                text("SELECT string_agg(DISTINCT s.session_name, ', ') FROM session s WHERE s.id IN (SELECT ps.session_id "
                        + BATCHES + ")", instituteId),
                count("SELECT COUNT(DISTINCT ps.package_id) " + BATCHES, instituteId),
                count("SELECT COUNT(*) " + BATCHES, instituteId),
                count("""
                        SELECT COUNT(DISTINCT m.package_session_id)
                        FROM package_session_learner_invitation_to_payment_option m
                        JOIN payment_option po ON po.id = m.payment_option_id
                        JOIN package_session ps ON ps.id = m.package_session_id
                        JOIN package_institute pi ON pi.package_id = ps.package_id
                        WHERE pi.institute_id = :i AND ps.status = 'ACTIVE' AND m.status = 'ACTIVE'
                          AND (po.complex_payment_option_id IS NOT NULL OR po.type = 'CPO')
                        """, instituteId),
                count("""
                        SELECT COUNT(DISTINCT m.counselor_user_id) FROM counselor_pool_member m
                        JOIN counselor_pool p ON p.id = m.pool_id WHERE p.institute_id = :i
                        """, instituteId),
                count("SELECT COUNT(*) FROM lead_status WHERE institute_id = :i AND COALESCE(is_active, TRUE) "
                        + "AND deleted_at IS NULL", instituteId),
                count("""
                        SELECT COUNT(*) FROM lead_status WHERE institute_id = :i AND COALESCE(is_active, TRUE)
                          AND deleted_at IS NULL AND group_key IN ('CAMPUS_VISIT', 'FORM_GIVEN', 'OFFER_MADE',
                              'ADMISSION_OFFERED', 'TEST_OR_INTERVIEW', 'APPLICATION_STARTED',
                              'APPLICATION_SUBMITTED', 'INTERACTION_DONE', 'DEMO_CLASS')
                        """, instituteId),
                count("SELECT COUNT(*) FROM audience WHERE institute_id = :i AND COALESCE(status, 'ACTIVE') = 'ACTIVE'",
                        instituteId),
                count("SELECT COUNT(*) FROM intake WHERE institute_id = :i AND status = 'ACTIVE'", instituteId),
                count("""
                        SELECT COUNT(*) FROM intake WHERE institute_id = :i AND status = 'ACTIVE'
                          AND (opens_on IS NULL OR opens_on <= CURRENT_DATE)
                          AND (closes_on IS NULL OR closes_on >= CURRENT_DATE)
                        """, instituteId),
                count("SELECT COUNT(*) FROM intake WHERE institute_id = :i AND status = 'ACTIVE' "
                        + "AND application_flow_id IS NOT NULL", instituteId),
                Boolean.TRUE.equals(setup.get("ask_every_lead")),
                count("SELECT COUNT(*) FROM department_course WHERE institute_id = :i", instituteId),
                count("SELECT COUNT(*) FROM batch_elective_group WHERE institute_id = :i", instituteId),
                !setting(instituteId, "WHATSAPP_SETTING").isEmpty(),
                Boolean.TRUE.equals(aiCalling.get("enabled")),
                count("SELECT COUNT(*) FROM workflow WHERE institute_id = :i AND status = 'ACTIVE'", instituteId),
                leadsToAsk(instituteId));

        String kind = SetupChecklist.kindOf(savedKind, type);
        List<Map<String, Object>> items = SetupChecklist.items(facts);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", savedKind);
        out.put("suggested_kind", kind);
        out.put("institute_type", type);
        out.put("process_template", SetupChecklist.templateOf(kind));
        out.put("done", items.stream().filter(x -> SetupChecklist.DONE.equals(x.get("state"))).count());
        out.put("total", items.stream().filter(x -> !SetupChecklist.NOT_NEEDED.equals(x.get("state"))).count());
        out.put("items", items);
        return out;
    }

    private long leadsToAsk(String instituteId) {
        try {
            return admissionSetup.leadsWithoutInterest(instituteId);
        } catch (Exception e) {
            return 0;
        }
    }

    private Map<?, ?> setting(String instituteId, String key) {
        try {
            return settings.getSettingByInstituteIdAndKey(instituteId, key) instanceof Map<?, ?> map ? map : Map.of();
        } catch (Exception e) {
            log.debug("setup_status.setting_unreadable key={} instituteId={}: {}", key, instituteId, e.getMessage());
            return Map.of();
        }
    }

    private long count(String sql, String instituteId) {
        try {
            Long n = jdbc.queryForObject(sql, new MapSqlParameterSource("i", instituteId), Long.class);
            return n == null ? 0 : n;
        } catch (Exception e) {
            log.warn("setup_status.count_failed instituteId={}: {}", instituteId, e.getMessage());
            return -1;
        }
    }

    private String text(String sql, String instituteId) {
        try {
            return jdbc.queryForObject(sql, new MapSqlParameterSource("i", instituteId), String.class);
        } catch (Exception e) {
            return null;
        }
    }
}
