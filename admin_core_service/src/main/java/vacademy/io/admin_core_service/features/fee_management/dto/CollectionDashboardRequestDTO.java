package vacademy.io.admin_core_service.features.fee_management.dto;

import lombok.Data;

import java.util.List;

@Data
public class CollectionDashboardRequestDTO {
    private String instituteId;
    private String sessionId;          // nullable – if null, all sessions in the institute
    private List<String> feeTypeIds;   // nullable / empty – if empty, all fee types; MUST be fee type UUIDs, not names
    /**
     * Optional centre filter (CentreFilter): centre ids, and/or "NONE" for bills with no centre.
     * Absent or empty = every centre, as before. Accepts sub_org_ids or subOrgIds.
     */
    @com.fasterxml.jackson.annotation.JsonAlias({"sub_org_ids"})
    private List<String> subOrgIds;
}
