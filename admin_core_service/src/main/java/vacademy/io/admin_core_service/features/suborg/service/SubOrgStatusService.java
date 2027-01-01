package vacademy.io.admin_core_service.features.suborg.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Marks a sub-org INACTIVE or ACTIVE from the parent institute's side.
 *
 * <p>Deactivating switches off everything that gives people access through the sub-org:
 * its learners' enrolments (SSIGM rows stamped with the sub-org), its team's sub-org
 * grants (SUB_ORG-linked FSPSSM rows), the learner-to-sub-org links, and the sub-org's
 * invites. Each row switched off is recorded in {@code sub_org_deactivated_row} with the
 * status it had, so activating restores exactly those rows, and only the ones still in
 * the status the deactivation set. A row someone changed in between (terminated,
 * re-enrolled) is left as it is.
 *
 * <p>The team's roles at the parent institute follow their access: whoever has no other
 * sub-org left has the role that came with it paused, and activating gives it back
 * ({@link SubOrgRoleAccessService}). User accounts are not touched.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubOrgStatusService {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_INACTIVE = "INACTIVE";

    /**
     * One kind of row a deactivation switches off. Table and filter are constants, never
     * request input. The filter selects the sub-org's rows in alias {@code m}.
     */
    private record Target(String entityType, String table, String filter) {
    }

    private static final List<Target> TARGETS = List.of(
            new Target("SSIGM", "student_session_institute_group_mapping",
                    "m.sub_org_id = :subOrgId AND m.institute_id = :instituteId"),
            new Target("FSPSSM", "faculty_subject_package_session_mapping",
                    "m.suborg_id = :subOrgId AND m.linkage_type = 'SUB_ORG'"),
            new Target("STUDENT_SUB_ORG", "student_sub_org",
                    "m.sub_org_id = :subOrgId"),
            new Target("ENROLL_INVITE", "enroll_invite",
                    "m.sub_org_id = :subOrgId AND m.institute_id = :instituteId"));

    private final InstituteSubOrgRepository instituteSubOrgRepository;
    private final SubOrgAccessScopeService subOrgAccessScopeService;
    private final SubOrgLeadScopeService subOrgLeadScopeService;
    private final SubOrgRoleAccessService subOrgRoleAccessService;

    @PersistenceContext
    private EntityManager entityManager;

    /** Switch the sub-org off. Returns the new status and how many rows of each kind went off. */
    @Transactional
    public Map<String, Object> deactivate(String subOrgId, String parentInstituteId, CustomUserDetails user) {
        assertCanChangeStatus(user, subOrgId, parentInstituteId);
        InstituteSubOrg link = findLink(subOrgId, parentInstituteId);
        if (!STATUS_ACTIVE.equalsIgnoreCase(link.getStatus())) {
            throw new VacademyException(HttpStatus.CONFLICT, "This sub-organization is already inactive");
        }

        Map<String, Integer> switchedOff = new LinkedHashMap<>();
        for (Target target : TARGETS) {
            run(snapshotSql(target), subOrgId, parentInstituteId);
            switchedOff.put(target.entityType(), run(switchOffSql(target), subOrgId, parentInstituteId));
        }

        link.setStatus(STATUS_INACTIVE);
        instituteSubOrgRepository.save(link);
        subOrgRoleAccessService.accessEnded(parentInstituteId, subOrgId,
                switchedTeam(subOrgId, parentInstituteId), "SUB_ORG_DEACTIVATED");
        log.info("Sub-org {} (institute {}) deactivated by {}: {}", subOrgId, parentInstituteId,
                user.getUserId(), switchedOff);
        return result(subOrgId, STATUS_INACTIVE, "switched_off", switchedOff);
    }

    /** Switch the sub-org back on, restoring the rows its deactivation switched off. */
    @Transactional
    public Map<String, Object> activate(String subOrgId, String parentInstituteId, CustomUserDetails user) {
        assertCanChangeStatus(user, subOrgId, parentInstituteId);
        InstituteSubOrg link = findLink(subOrgId, parentInstituteId);
        if (STATUS_ACTIVE.equalsIgnoreCase(link.getStatus())) {
            throw new VacademyException(HttpStatus.CONFLICT, "This sub-organization is already active");
        }

        Map<String, Integer> restored = new LinkedHashMap<>();
        for (Target target : TARGETS) {
            restored.put(target.entityType(), run(restoreSql(target), subOrgId, parentInstituteId));
        }
        List<String> team = switchedTeam(subOrgId, parentInstituteId);
        run("DELETE FROM sub_org_deactivated_row WHERE sub_org_id = :subOrgId AND institute_id = :instituteId",
                subOrgId, parentInstituteId);

        link.setStatus(STATUS_ACTIVE);
        instituteSubOrgRepository.save(link);
        subOrgRoleAccessService.accessGranted(subOrgId, team, null, true);
        log.info("Sub-org {} (institute {}) activated by {}: {}", subOrgId, parentInstituteId,
                user.getUserId(), restored);
        return result(subOrgId, STATUS_ACTIVE, "restored", restored);
    }

    /**
     * A parent-side action: the caller must be able to open the sub-org and hold the
     * edit-config capability. Sub-org members (admins, teachers) are refused outright —
     * assertRolePermission lets them through for their own sub-org, and they must not be
     * able to switch off the sub-org their own access hangs on.
     */
    private void assertCanChangeStatus(CustomUserDetails user, String subOrgId, String parentInstituteId) {
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "User authentication required");
        }
        if (!StringUtils.hasText(subOrgId) || !StringUtils.hasText(parentInstituteId)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "subOrgId and parentInstituteId are required");
        }
        subOrgAccessScopeService.assertCanAccessSubOrg(user, subOrgId, parentInstituteId);
        if (subOrgAccessScopeService.belongsToSubOrg(user, parentInstituteId, subOrgId)
                || (!user.isRootUser() && subOrgLeadScopeService.isSubOrgAdmin(user.getUserId()))) {
            throw new VacademyException(HttpStatus.FORBIDDEN,
                    "Only the parent institute can change a sub-organization's status");
        }
        subOrgAccessScopeService.assertRolePermission(user, parentInstituteId,
                SubOrgAccessScopeService.PERM_EDIT_CONFIG);
    }

    private InstituteSubOrg findLink(String subOrgId, String parentInstituteId) {
        return instituteSubOrgRepository.findBySuborgId(subOrgId).stream()
                .filter(link -> parentInstituteId.equals(link.getInstituteId()))
                .findFirst()
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND,
                        "Sub-organization not found under this institute"));
    }

    private static String snapshotSql(Target t) {
        return "INSERT INTO sub_org_deactivated_row "
                + "(id, sub_org_id, institute_id, entity_type, row_id, previous_status) "
                + "SELECT CAST(gen_random_uuid() AS VARCHAR), :subOrgId, :instituteId, '" + t.entityType()
                + "', m.id, m.status FROM " + t.table() + " m WHERE " + t.filter()
                + " AND m.status = '" + STATUS_ACTIVE + "'";
    }

    private static String switchOffSql(Target t) {
        return "UPDATE " + t.table() + " m SET status = '" + STATUS_INACTIVE + "', updated_at = CURRENT_TIMESTAMP "
                + "FROM sub_org_deactivated_row r " + snapshotJoin(t)
                + " AND m.status = '" + STATUS_ACTIVE + "'";
    }

    private static String restoreSql(Target t) {
        return "UPDATE " + t.table() + " m SET status = r.previous_status, updated_at = CURRENT_TIMESTAMP "
                + "FROM sub_org_deactivated_row r " + snapshotJoin(t)
                + " AND m.status = '" + STATUS_INACTIVE + "'";
    }

    private static String snapshotJoin(Target t) {
        return "WHERE r.sub_org_id = :subOrgId AND r.institute_id = :instituteId AND r.entity_type = '"
                + t.entityType() + "' AND m.id = r.row_id";
    }

    /** Whose access rows this deactivation switched off. */
    @SuppressWarnings("unchecked")
    private List<String> switchedTeam(String subOrgId, String instituteId) {
        return entityManager.createNativeQuery("SELECT DISTINCT m.user_id "
                        + "FROM faculty_subject_package_session_mapping m "
                        + "JOIN sub_org_deactivated_row r ON r.row_id = m.id AND r.entity_type = 'FSPSSM' "
                        + "WHERE r.sub_org_id = :subOrgId AND r.institute_id = :instituteId "
                        + "AND m.user_id IS NOT NULL")
                .setParameter("subOrgId", subOrgId)
                .setParameter("instituteId", instituteId)
                .getResultList();
    }

    private int run(String sql, String subOrgId, String instituteId) {
        return entityManager.createNativeQuery(sql)
                .setParameter("subOrgId", subOrgId)
                .setParameter("instituteId", instituteId)
                .executeUpdate();
    }

    private static Map<String, Object> result(String subOrgId, String status, String countsKey,
                                              Map<String, Integer> counts) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sub_org_id", subOrgId);
        out.put("status", status);
        out.put(countsKey, counts);
        return out;
    }
}
