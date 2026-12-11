package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.auth_service.service.OrganizationTeamAuthClient;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.counsellor_workbench.service.CounsellorScopeService;
import vacademy.io.common.auth.dto.organization.OrgTeamDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Shared RBAC scope resolution for every report endpoint under
 * {@code /v1/reports/**} (lead summary, counsellor performance, source
 * performance, calling, dispositions, follow-up aging, funnel velocity).
 *
 * <p>Extracted verbatim from {@code LeadReportService.resolveScopeUserIds}
 * (which now delegates here) so the newer report services can share one
 * implementation instead of three copies drifting apart. Mirrors
 * {@code SalesDashboardService.scopedUsers} with explicit narrowing on top.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportScopeResolver {

    private final CounsellorScopeService counsellorScopeService;
    private final OrganizationTeamAuthClient orgTeamClient;
    private final ReportCentreScope centreScope;

    /** {@code usersCsv}: counsellor ids, {@code centreCsv}: centres (see {@link ReportCentreSql}). Null = no limit. */
    public record Scope(String usersCsv, String centreCsv) {
    }

    /**
     * Scope for a report that can tell which centre a lead or an admission belongs to. Centre staff
     * are limited by that centre, so leads of their centre that nobody owns yet are theirs too. A
     * caller already limited to their own reporting line keeps exactly that.
     */
    public Scope resolveCentreScope(String instituteId, String callerUserId, String teamId,
                                    String counsellorUserId, List<String> requestedCentres) {
        boolean ownLineOnly = counsellorScopeService.isScopedCaller(instituteId, callerUserId);
        boolean asked = !CentreFilter.of(requestedCentres).isOff();
        String centreCsv = ownLineOnly && !asked ? null
                : centreScope.centreCsv(instituteId, callerUserId, requestedCentres);
        List<String> users = resolveScopeUserIds(instituteId, callerUserId, trimToNull(teamId),
                trimToNull(counsellorUserId), false);
        return new Scope(users == null ? null : String.join(",", users), centreCsv);
    }

    /**
     * The people whose figures the caller may see: their own reporting line for a counsellor, the
     * staff of their centres (and themselves) for centre staff. Null = everyone.
     */
    public Set<String> visibleUserIds(String instituteId, String callerUserId) {
        if (counsellorScopeService.isScopedCaller(instituteId, callerUserId)) {
            return new LinkedHashSet<>(counsellorScopeService.scopedCounsellorUserIds(instituteId, callerUserId));
        }
        return centreStaff(instituteId, callerUserId);
    }

    private Set<String> centreStaff(String instituteId, String callerUserId) {
        Set<String> centres = centreScope.callerCentres(instituteId, callerUserId);
        if (centres == null) {
            return null;
        }
        Set<String> staff = new LinkedHashSet<>(centreScope.staffOf(centres));
        staff.add(callerUserId);
        return staff;
    }

    /**
     * {@link #resolveScopeUsersCsv} without the centre-staff limit, for the Calls page: which
     * calls belong to a centre is decided there ({@code CallCentreScope}).
     */
    public String resolveReportingLineCsv(String instituteId, String callerUserId,
                                          String teamId, String counsellorUserId) {
        List<String> scope = resolveScopeUserIds(
                instituteId, callerUserId, trimToNull(teamId), trimToNull(counsellorUserId), false);
        return scope == null ? null : String.join(",", scope);
    }

    /**
     * RBAC scope for report queries, as the CSV the report SQL binds against
     * {@code (:csv IS NULL OR col = ANY(STRING_TO_ARRAY(:csv, ',')))}.
     *
     * @return CSV of counsellor user_ids; {@code ""} matches nothing (zeroed
     *         report — STRING_TO_ARRAY('', ',') is the empty array); {@code null}
     *         = no scope filter (admin setup mode). Mirrors LeadReportService's
     *         existing resolveScopeUserIds semantics. Centre staff get the staff of
     *         their own centres: these reports know who acted, not which centre a
     *         lead is in. See {@link #resolveCentreScope} for those that do.
     */
    public String resolveScopeUsersCsv(String instituteId, String callerUserId,
                                       String teamId, String counsellorUserId) {
        List<String> scope = resolveScopeUserIds(
                instituteId, callerUserId, trimToNull(teamId), trimToNull(counsellorUserId), true);
        return scope == null ? null : String.join(",", scope);
    }

    /**
     * Resolve the counsellor-user whitelist a report should aggregate over.
     *
     * Priority:
     *   1. Explicit {@code counsellorUserId} → that single counsellor. When the
     *      caller is hierarchy-scoped (COUNSELLOR role), the target must sit
     *      inside their scope — 403 otherwise.
     *   2. Explicit {@code teamId} → all users across that team, intersected
     *      with the caller's scope when the caller is scoped.
     *   3. Hierarchy-scoped caller → their scope (self + counsellor-role
     *      descendants). A leaf counsellor resolves to just themselves —
     *      self-scoped reports are the chosen product behavior.
     *   4. Centre staff (not an admin) → the staff of their centres.
     *   5. Pure admin → every COUNSELLOR-role user of the institute.
     *   6. Institute has no counsellor-role users yet → null = institute-wide
     *      (admin setup mode).
     *
     * Returns null for "no scope filter". A non-empty list MUST be applied; an
     * EMPTY list means "scoped to nothing" — the report comes back zeroed rather
     * than silently widening back to institute-wide.
     */
    private List<String> resolveScopeUserIds(String instituteId, String callerUserId,
                                             String teamId, String counsellorUserId,
                                             boolean limitToCentreStaff) {
        boolean callerScoped = counsellorScopeService.isScopedCaller(instituteId, callerUserId);
        List<String> callerScope = callerScoped
                ? counsellorScopeService.scopedCounsellorUserIds(instituteId, callerUserId)
                : Collections.emptyList();
        Set<String> centreStaff = !callerScoped && limitToCentreStaff
                ? centreStaff(instituteId, callerUserId) : null;

        if (counsellorUserId != null) {
            if ((callerScoped && !callerScope.contains(counsellorUserId))
                    || (centreStaff != null && !centreStaff.contains(counsellorUserId))) {
                throw new VacademyException(HttpStatus.FORBIDDEN,
                        "You are not allowed to view reports for this counsellor.");
            }
            return List.of(counsellorUserId);
        }

        if (teamId != null) {
            List<String> subtreeTeamIds = orgTeamClient.getSubtreeIncludingSelf(teamId).stream()
                    .map(OrgTeamDTO::getId).collect(Collectors.toList());
            List<String> teamUsers = counsellorScopeService.usersInTeams(subtreeTeamIds);
            if (callerScoped) {
                Set<String> allowed = new HashSet<>(callerScope);
                teamUsers = teamUsers.stream().filter(allowed::contains).collect(Collectors.toList());
            }
            if (centreStaff != null) {
                teamUsers = teamUsers.stream().filter(centreStaff::contains).collect(Collectors.toList());
            }
            return teamUsers; // possibly empty → zeroed report, never silently unscoped
        }

        if (callerScoped && !callerScope.isEmpty()) {
            return callerScope;
        }
        if (centreStaff != null) {
            return new ArrayList<>(centreStaff);
        }

        // Pure admin with no explicit counsellor/team filter: return null (no restriction).
        // Returning the counsellor-role list would silently drop changes made by admin users
        // who have ADMIN role but not COUNSELLOR role, causing those counsellors to always
        // show zero dispositions even when they manually changed lead statuses.
        return null;
    }

    private static String trimToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
