package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCounsellorEndpoint;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCounsellorEndpointRepository;

import java.util.List;
import java.util.Map;

/**
 * Sticky agent: before MCUBE connects an incoming call, it asks which agent should take
 * it. The answer is the MCUBE agent number of the counsellor who owns the caller's lead,
 * when the caller's latest lead is active and not Discarded (status group LOST). Any other
 * case (no lead, Discarded, no owner, owner without an MCUBE agent number) answers no
 * number, and MCUBE routes the call through its round-robin group as before.
 */
@Service
public class McubeStickyAgentService {

    private static final Logger log = LoggerFactory.getLogger(McubeStickyAgentService.class);

    /** The caller's newest active, non-duplicate lead in the institute: owner + status group. */
    static final String LATEST_LEAD_SQL = """
            SELECT ulp.assigned_counselor_id AS owner,
                   UPPER(COALESCE(ls.group_key, ulp.conversion_status, '')) AS status_group
            FROM audience_response ar
            JOIN audience a ON a.id = ar.audience_id
            LEFT JOIN user_lead_profile ulp ON ulp.user_id = ar.user_id AND ulp.institute_id = a.institute_id
            LEFT JOIN lead_status ls ON ls.id = ar.lead_status_id
            WHERE a.institute_id = ?
              AND ar.parent_mobile IS NOT NULL
              AND RIGHT(regexp_replace(ar.parent_mobile, '[^0-9]', '', 'g'), 10) = ?
              AND (ar.is_duplicate IS NULL OR ar.is_duplicate = false)
              AND (ar.overall_status IS NULL OR ar.overall_status != 'OPTED_OUT')
              AND ar.audience_status = 'ACTIVE'
            ORDER BY ar.created_at DESC
            LIMIT 1
            """;

    /** Why no agent was returned, or that one was; for the reply message and the log. */
    public record Decision(String agentNo, String reason) {}

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TelephonyCounsellorEndpointRepository endpointRepo;

    public Decision agentFor(String instituteId, String customerNumber) {
        String c10 = McubeNumbers.last10(customerNumber);
        if (c10 == null) return new Decision(null, "No caller number");

        List<Map<String, Object>> rows = jdbc.queryForList(LATEST_LEAD_SQL, instituteId, c10);
        if (rows.isEmpty()) return new Decision(null, "No lead for this caller");
        Object owner = rows.get(0).get("owner");
        String group = String.valueOf(rows.get(0).get("status_group"));
        if ("LOST".equals(group)) return new Decision(null, "Lead is discarded");
        if (owner == null || owner.toString().isBlank()) return new Decision(null, "Lead has no counsellor");

        String counsellor = owner.toString();
        for (TelephonyCounsellorEndpoint e : endpointRepo.findByInstituteIdAndProviderType(instituteId, ProviderType.MCUBE)) {
            if (Boolean.TRUE.equals(e.getEnabled()) && counsellor.equals(e.getCounsellorUserId())) {
                String agent = McubeNumbers.dialable(e.getExtension());
                if (agent != null) return new Decision(agent, "Assigned counsellor");
            }
        }
        return new Decision(null, "Counsellor has no MCUBE agent number");
    }
}
