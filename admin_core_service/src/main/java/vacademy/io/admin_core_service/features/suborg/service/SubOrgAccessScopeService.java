package vacademy.io.admin_core_service.features.suborg.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves <b>which</b> sub-orgs (channel partners) a caller is allowed to see.
 *
 * <p>Two kinds of caller reach the sub-org surfaces:
 * <ul>
 *   <li><b>Unrestricted</b> — the platform root user and a true parent-institute
 *       ADMIN. They see every sub-org under the institute.</li>
 *   <li><b>Assignment-scoped</b> — everyone else. They see only the sub-orgs assigned
 *       to them, never the institute's full network.</li>
 * </ul>
 *
 * <p>An assignment can come from either of two places, and they UNION:
 * <ol>
 *   <li><b>Per-user</b> — an ACTIVE {@code SUB_ORG}-linked
 *       {@code FacultySubjectPackageSessionMapping} row, created by adding the person to
 *       a sub-org's team. This is also how sub-org admins are wired up.</li>
 *   <li><b>Per-role</b> — {@code ROLE_DISPLAY_SETTINGS.<roleId>.subOrganizations
 *       .assignedSubOrgIds}, set from Settings → Display Settings. Covers a whole team
 *       (e.g. a regional sales role) in one place, including people added to the role
 *       later, instead of wiring each member by hand.</li>
 * </ol>
 *
 * <p>Why FSPSSM and not a role check: a sub-org admin is <i>also</i> granted the
 * parent institute's {@code ADMIN} role (see {@code SubOrgTeamService
 * .ensureCallerCanAccessSubOrg}), so by role they are indistinguishable from a
 * true institute admin. The presence of SUB_ORG-linked FSPSSM rows is the only
 * reliable fingerprint — the same signal {@link SubOrgLeadScopeService} uses for
 * lead visibility.
 *
 * <p>It <b>fails closed</b>: a caller who is neither root, nor an institute ADMIN,
 * nor assigned to any sub-org gets an EMPTY scope (no rows), not the full list.
 * The Display Settings toggle only controls whether the module is reachable in the
 * UI; it never widens what the API returns.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubOrgAccessScopeService {

    private static final String ROLE_NAME_ADMIN = "ADMIN";

    /** Institute-setting key the frontend persists role display config under (plural — the
     *  Java enum spells it singular, so the literal is hardcoded to match what is stored). */
    private static final String ROLE_DISPLAY_SETTINGS_KEY = "ROLE_DISPLAY_SETTINGS";
    private static final String SUB_ORG_SECTION = "subOrganizations";
    private static final String ASSIGNED_IDS_FIELD = "assignedSubOrgIds";
    private static final String PERMISSIONS_FIELD = "permissions";

    /** Capability keys mirrored from the frontend SubOrgModulePermissions. Reads default
     *  ON, writes default OFF, so a role granted the module but never configured further
     *  is read-only. */
    public static final String PERM_CREATE = "canCreate";
    public static final String PERM_EDIT_CONFIG = "canEditConfig";
    public static final String PERM_MANAGE_TEAM = "canManageTeam";
    public static final String PERM_VIEW_FINANCE = "canViewFinance";
    public static final String PERM_MANAGE_FINANCE = "canManageFinance";
    public static final String PERM_EXPORT = "canExport";
    private static final Set<String> READ_PERMISSIONS =
            Set.of(PERM_VIEW_FINANCE, PERM_EXPORT);

    /**
     * Institute setting {@code BRANCH_ACCESS_SETTING}: {@code {"staffSeeOnlyAssignedBranches": true}}
     * makes the root flag stop granting the whole branch network. Staff then see the branches
     * assigned to them (per user or per role); institute ADMINs still see every branch.
     * Absent or false: as before.
     */
    public static final String BRANCH_ACCESS_SETTING_KEY = "BRANCH_ACCESS_SETTING";
    public static final String STAFF_SEE_ONLY_ASSIGNED_BRANCHES = "staffSeeOnlyAssignedBranches";
    private static final long BRANCH_SETTING_CACHE_MS = 60_000L;
    private final java.util.concurrent.ConcurrentHashMap<String, long[]> branchSettingCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    private final SubOrgLeadScopeService subOrgLeadScopeService;
    /** Roles live in auth_service's DB — admin_core has no user_role table. */
    private final InstituteRoleUserClient instituteRoleUserClient;
    private final InstituteSubOrgRepository instituteSubOrgRepository;
    private final InstituteSettingService instituteSettingService;

    /**
     * The sub-org ids this caller may see under {@code parentInstituteId}.
     *
     * @return {@code null} when the caller is unrestricted (root / true institute
     *         admin) — callers must treat null as "no filter, return everything".
     *         Otherwise the (possibly EMPTY) list of assigned sub-org ids; an empty
     *         list means the caller sees nothing.
     */
    public List<String> resolveVisibleSubOrgIds(CustomUserDetails user, String parentInstituteId) {
        // No authenticated principal (internal/HMAC callers) — behave exactly as
        // before this scoping existed; the endpoint's own guard decides access.
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            return null;
        }
        if (user.isRootUser() && rootFlagSeesAllBranches(user, parentInstituteId)
                && rootFlagCoversInstitute(user, parentInstituteId)
                && !belongsToSubOrg(user, parentInstituteId, null)) {
            logRootFlagDecision("subOrgScope.visibleSubOrgs", user, parentInstituteId, null, false, false);
            return null;
        }

        // Precedence matters — see isTrueInstituteAdmin's javadoc for why this exact order.
        List<String> perUser = subOrgLeadScopeService.callerSubOrgIds(user.getUserId());
        if (!perUser.isEmpty()) {
            return unionWithRoleGrants(perUser, user.getUserId(), parentInstituteId);
        }

        if (isTrueInstituteAdmin(user.getUserId(), parentInstituteId)) {
            return null;
        }

        List<String> viaRole = roleAssignedSubOrgIds(user.getUserId(), parentInstituteId);
        return viaRole.isEmpty() ? Collections.emptyList() : viaRole;
    }

    /**
     * Why the order is per-user assignment → ADMIN role → role grant, and not something
     * simpler:
     *
     * <ul>
     *   <li><b>Per-user first.</b> A sub-org admin is ALSO granted the parent institute's
     *       ADMIN role, so checking ADMIN first would hand them the whole network. Their
     *       SUB_ORG-linked FSPSSM rows are the only thing that distinguishes them.</li>
     *   <li><b>ADMIN before role grants.</b> A real institute admin must never be scoped
     *       DOWN by a role that happens to list a few partners — that would quietly shrink
     *       an admin's view (and could lock them out of partners they own) the moment
     *       someone configured the ADMIN role's card. Admins keep full visibility.</li>
     *   <li><b>Role grant last.</b> It is a way to GRANT access to non-admins, never a way
     *       to restrict anyone who already had more.</li>
     * </ul>
     */
    private boolean isTrueInstituteAdmin(String userId, String parentInstituteId) {
        if (!StringUtils.hasText(parentInstituteId)) {
            return false;
        }
        // A failed lookup is "not admin" — falls through to the role-grant scope, never widens.
        Optional<Set<String>> roles = instituteRoleUserClient.findRolesOfUser(parentInstituteId, userId);
        return roles.isPresent() && roles.get().contains(ROLE_NAME_ADMIN);
    }

    private List<String> unionWithRoleGrants(List<String> base, String userId, String instituteId) {
        LinkedHashSet<String> ids = new LinkedHashSet<>(base);
        ids.addAll(roleAssignedSubOrgIds(userId, instituteId));
        return new ArrayList<>(ids);
    }

    /**
     * Sub-orgs granted to this caller by any ACTIVE role they hold in the institute.
     *
     * <p>Role display settings are keyed by role UUID while the JWT only carries role names,
     * so the caller's role ids are resolved from auth_service first. Fails closed on any
     * error — a malformed settings blob must never widen visibility.
     */
    @SuppressWarnings("unchecked")
    private List<String> roleAssignedSubOrgIds(String userId, String parentInstituteId) {
        if (!StringUtils.hasText(parentInstituteId)) {
            return Collections.emptyList();
        }
        try {
            Set<String> roleIds = instituteRoleUserClient
                    .findRoleIdsOfUser(parentInstituteId, userId).orElse(Set.of());
            if (roleIds.isEmpty()) {
                return Collections.emptyList();
            }
            Object data = instituteSettingService
                    .getSettingByInstituteIdAndKey(parentInstituteId, ROLE_DISPLAY_SETTINGS_KEY);
            if (!(data instanceof Map)) {
                return Collections.emptyList();
            }
            Map<String, Object> byRole = (Map<String, Object>) data;
            LinkedHashSet<String> out = new LinkedHashSet<>();
            for (String roleId : roleIds) {
                if (roleId == null) continue;
                Object roleCfg = byRole.get(roleId);
                if (!(roleCfg instanceof Map)) continue;
                Object section = ((Map<String, Object>) roleCfg).get(SUB_ORG_SECTION);
                if (!(section instanceof Map)) continue;
                Object list = ((Map<String, Object>) section).get(ASSIGNED_IDS_FIELD);
                if (!(list instanceof List)) continue;
                for (Object o : (List<Object>) list) {
                    if (o != null && StringUtils.hasText(String.valueOf(o))) {
                        out.add(String.valueOf(o));
                    }
                }
            }
            return new ArrayList<>(out);
        } catch (Exception e) {
            log.warn("roleAssignedSubOrgIds({}, {}) failed, treating as no role grant: {}",
                    userId, parentInstituteId, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Guard for the Sub-Organizations module's own per-sub-org endpoints (finance
     * detail, seat usage, scoped invites, subscription status, the config PATCHes).
     * An assignment-scoped caller may only touch a sub-org assigned to them; a
     * caller with no assignments must be a true ADMIN of the sub-org's parent
     * institute. So an unassigned channel partner is unreachable through the API
     * even with a hand-crafted request.
     *
     * <p>Use {@link #assertNotCrossSubOrg} instead on endpoints outside this module
     * that non-admin staff legitimately hit today — this one denies them.
     *
     * @param parentInstituteId may be null — resolved from the sub-org linkage when absent.
     */
    public void assertCanAccessSubOrg(CustomUserDetails user, String subOrgId, String parentInstituteId) {
        if (!StringUtils.hasText(subOrgId)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "subOrgId is required");
        }
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            return;
        }
        String instituteId = StringUtils.hasText(parentInstituteId)
                ? parentInstituteId
                : resolveParentInstituteId(subOrgId);

        if (user.isRootUser() && rootFlagSeesAllBranches(user, instituteId)
                && rootFlagCoversInstitute(user, instituteId)
                && !belongsToSubOrg(user, instituteId, subOrgId)) {
            logRootFlagDecision("subOrgScope.canAccessSubOrg", user, parentInstituteId, subOrgId, false, false);
            return;
        }

        // Same precedence as resolveVisibleSubOrgIds — keep the two in step or a caller
        // could be listed a sub-org they are then refused when opening it.
        List<String> perUser = subOrgLeadScopeService.callerSubOrgIds(user.getUserId());
        if (!perUser.isEmpty()) {
            requireAssigned(unionWithRoleGrants(perUser, user.getUserId(), instituteId), subOrgId);
            return;
        }

        if (!StringUtils.hasText(instituteId)) {
            // Orphaned sub-org (no institute_suborg linkage row) — there is no institute
            // to check the ADMIN role against, so there is no decision to make here.
            // Fall through rather than deny, preserving pre-scoping behaviour for what
            // is a data anomaly, not a permission question.
            return;
        }
        if (isTrueInstituteAdmin(user.getUserId(), instituteId)) {
            return;
        }
        requireAssigned(roleAssignedSubOrgIds(user.getUserId(), instituteId), subOrgId);
    }

    /**
     * Lenient guard for sub-org-keyed endpoints OUTSIDE the Sub-Organizations module
     * — e.g. the learner side-view's Sub-Org tab, which plain teachers/staff have
     * always been able to open.
     *
     * <p>It restricts only callers who ARE assignment-scoped: they must not read
     * across into a channel partner that isn't theirs. Callers with no sub-org
     * assignments keep the access they had before scoping existed, so this can
     * never revoke an existing non-admin flow.
     */
    public void assertNotCrossSubOrg(CustomUserDetails user, String subOrgId) {
        if (user == null || !StringUtils.hasText(user.getUserId()) || !StringUtils.hasText(subOrgId)) {
            return;
        }
        if (user.isRootUser() && !belongsToSubOrg(user, null, subOrgId)) {
            logRootFlagDecision("subOrgScope.notCrossSubOrg", user, null, subOrgId, false, true);
            return;
        }
        List<String> assigned = subOrgLeadScopeService.callerSubOrgIds(user.getUserId());
        if (assigned.isEmpty()) {
            return;
        }
        requireAssigned(assigned, subOrgId);
    }

    /**
     * Guard for a capability inside the Sub-Organizations module (edit config, manage
     * team, manage finances…). Refuses the call server-side so the Display Settings
     * toggles are real authorization rather than a hidden button.
     *
     * <p>Constrains ONLY role-granted callers. Deliberately passes:
     * <ul>
     *   <li>the root flag where it stands for this institute ({@link #rootFlagCoversInstitute})
     *       and true institute ADMINs — unrestricted by design;</li>
     *   <li><b>sub-org admins</b> (any caller with SUB_ORG-linked FSPSSM rows), for their own
     *       institute — they already have their own permission model (FSPSSM
     *       {@code access_permission}, ALLOWED_TEAM_ROLES). Their own institute is: none named
     *       in the request, one of their sub-organisations, or the parent of one of them
     *       ({@code institute_suborg}).</li>
     * </ul>
     *
     * <p>For any other institute {@code security.sub-org-permission-institute.mode} decides what
     * a caller with a sub-organisation gets: {@code off} passes them as for their own;
     * {@code log} (default) passes them too and writes {@code SUB_ORG_PERMISSION_WOULD_REFUSE}
     * when {@code enforce} would refuse; {@code enforce} decides them like a caller without a
     * sub-organisation, by the two checks that follow (ADMIN of the institute, permission of a
     * role), and writes the same line when it refuses.
     *
     * <p>Creating a sub-organisation and editing one's configuration (seat limit, courses,
     * permissions) are head office's. {@code security.sub-org-own-config.mode} decides what a
     * sub-organisation's own admin or team gets for them in their own institute; see
     * {@link #checkSubOrgConfig}.
     */
    public void assertRolePermission(CustomUserDetails user, String instituteId, String permissionKey) {
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            return;
        }
        boolean headOfficeOnly = PERM_CREATE.equals(permissionKey) || PERM_EDIT_CONFIG.equals(permissionKey);
        boolean subOrgMember = (user.isRootUser() || (headOfficeOnly && subOrgConfigMode != RuleMode.OFF))
                && belongsToSubOrg(user, instituteId, null);
        if (headOfficeOnly && subOrgMember) {
            checkSubOrgConfig(user, instituteId, permissionKey);
        }
        if (user.isRootUser() && !subOrgMember && rootFlagCoversInstitute(user, instituteId)) {
            if (!READ_PERMISSIONS.contains(permissionKey)) {
                logRootFlagDecision("subOrgScope.rolePermission", user, instituteId, null, true, false);
            }
            return;
        }
        List<String> ownSubOrgs = subOrgLeadScopeService.callerSubOrgIds(user.getUserId());
        RuleMode mode = permissionInstituteMode;
        boolean ofAnotherInstitute = false;
        if (!ownSubOrgs.isEmpty()) {
            if (mode == RuleMode.OFF || isOwnInstitute(user, ownSubOrgs, instituteId)) {
                return;
            }
            if (mode != RuleMode.ENFORCE) {
                logIfEnforceWouldRefuse(user, instituteId, permissionKey, mode);
                return;
            }
            ofAnotherInstitute = true;
        }
        if (isTrueInstituteAdmin(user.getUserId(), instituteId)) {
            return;
        }
        if (!hasRolePermission(user.getUserId(), instituteId, permissionKey)) {
            if (ofAnotherInstitute) {
                logOtherInstitute(user, instituteId, permissionKey, mode);
            }
            throw new VacademyException(HttpStatus.FORBIDDEN,
                    "Access denied: your role is not permitted to perform this action");
        }
    }

    /**
     * Whether the caller is an admin or team member of a sub-org of this institute (or, when a
     * sub-org is named, of any institute it is linked to). Such a person carries the root flag and
     * often the parent's ADMIN role like head office does, so neither may open the other sub-orgs
     * to them.
     */
    public boolean belongsToSubOrg(CustomUserDetails user, String instituteId, String subOrgId) {
        if (user == null || isPlatformSuperAdmin(user)) {
            return false;
        }
        Set<String> own = subOrgLeadScopeService.subOrgMemberInstituteIds(user.getUserId());
        if (own.isEmpty()) {
            return false;
        }
        if (StringUtils.hasText(instituteId) && own.contains(instituteId)) {
            return !wasAdminBefore(user.getUserId(), instituteId);
        }
        if (StringUtils.hasText(subOrgId)) {
            return instituteSubOrgRepository.findBySuborgId(subOrgId).stream()
                    .anyMatch(link -> own.contains(link.getInstituteId())
                            && !wasAdminBefore(user.getUserId(), link.getInstituteId()));
        }
        return !StringUtils.hasText(instituteId);
    }

    /** Absent in tests that build this class by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SubOrgRoleAccessService subOrgRoleAccessService;

    private final Cache<String, Boolean> adminBefore = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5)).maximumSize(10_000).build();

    /**
     * An owner or admin of the institute who set up a sub-org with their own account stays head
     * office. Without a clear answer they count as the sub-org's.
     */
    private boolean wasAdminBefore(String userId, String instituteId) {
        if (subOrgRoleAccessService == null) {
            return false;
        }
        String key = userId + '|' + instituteId;
        Boolean known = adminBefore.getIfPresent(key);
        if (known == null) {
            try {
                known = subOrgRoleAccessService.wasAdminBefore(instituteId, userId);
            } catch (RuntimeException e) {
                log.warn("Could not read since when a sub-org member is an admin of institute {}: {}",
                        InstituteStaffCheck.logId(instituteId), e.getMessage());
                return false;
            }
            adminBefore.put(key, known);
        }
        return known;
    }

    /** {@code security.sub-org-own-config.mode}; see {@link #checkSubOrgConfig}. */
    public static final String OWN_CONFIG_PROPERTY = "security.sub-org-own-config.mode";

    private RuleMode subOrgConfigMode = RuleMode.LOG;

    /** Env SECURITY_SUB_ORG_OWN_CONFIG_MODE: off, log (default) or enforce; any other value is log. */
    @Value("${" + OWN_CONFIG_PROPERTY + ":log}")
    void setSubOrgConfigMode(String value) {
        subOrgConfigMode = RuleMode.of(value);
        log.info("A sub-organisation's own people and its configuration: {}={}.", OWN_CONFIG_PROPERTY, subOrgConfigMode);
    }

    /**
     * A sub-org's own person asks to create a sub-org or edit a configuration. A role that has the
     * permission on its card passes. For anyone else {@code log} writes
     * {@code SUB_ORG_OWN_CONFIG_WOULD_REFUSE} and passes, {@code enforce} writes it and refuses.
     */
    private void checkSubOrgConfig(CustomUserDetails user, String instituteId, String permissionKey) {
        RuleMode mode = subOrgConfigMode;
        if (mode == RuleMode.OFF || hasRolePermission(user.getUserId(), instituteId, permissionKey)) {
            return;
        }
        log.warn("SUB_ORG_OWN_CONFIG_WOULD_REFUSE user={} institute={} permission={} mode={}",
                InstituteStaffCheck.logId(user.getUserId()), InstituteStaffCheck.logId(instituteId),
                permissionKey, mode);
        if (mode == RuleMode.ENFORCE) {
            throw new VacademyException(HttpStatus.FORBIDDEN,
                    "Only the parent institute can create a sub-organization or change its configuration");
        }
    }

    /** {@code security.sub-org-permission-institute.mode}; see {@link #assertRolePermission}. */
    public static final String PERMISSION_INSTITUTE_PROPERTY = "security.sub-org-permission-institute.mode";

    private RuleMode permissionInstituteMode = RuleMode.LOG;

    /** Caller, institute and permission of each SUB_ORG_PERMISSION_WOULD_REFUSE line of the last ten minutes. */
    private final Cache<String, Boolean> permissionLinesWritten = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10)).maximumSize(20_000).build();

    /** Env SECURITY_SUB_ORG_PERMISSION_INSTITUTE_MODE: off, log (default) or enforce; any other value is log. */
    @Value("${" + PERMISSION_INSTITUTE_PROPERTY + ":log}")
    void setPermissionInstituteMode(String value) {
        permissionInstituteMode = RuleMode.of(value);
        log.info("A caller with a sub-organisation passes the permission checks of the module for their own institute: {}={}.",
                PERMISSION_INSTITUTE_PROPERTY, permissionInstituteMode);
    }

    /**
     * Whether {@code instituteId} is the caller's own: the request names none, or it is one of
     * the caller's sub-organisations, or the parent of one of them. The parent is read with one
     * statement; when that fails the caller passes as for their own institute and
     * {@code SUB_ORG_PERMISSION_LOOKUP_FAILED} is written.
     */
    private boolean isOwnInstitute(CustomUserDetails user, List<String> ownSubOrgs, String instituteId) {
        if (!StringUtils.hasText(instituteId) || ownSubOrgs.contains(instituteId)) {
            return true;
        }
        try {
            return !instituteSubOrgRepository.findByInstituteIdAndSuborgIdIn(instituteId, ownSubOrgs).isEmpty();
        } catch (RuntimeException e) {
            log.warn("SUB_ORG_PERMISSION_LOOKUP_FAILED user={} institute={} error={}",
                    InstituteStaffCheck.logId(user.getUserId()), InstituteStaffCheck.logId(instituteId),
                    e.getClass().getSimpleName());
            return true;
        }
    }

    /**
     * Log mode, another institute: writes the line when the two checks of a caller without a
     * sub-organisation would refuse. They are not asked again while the line of this caller,
     * institute and permission is not ten minutes old. Never throws.
     */
    private void logIfEnforceWouldRefuse(CustomUserDetails user, String instituteId, String permissionKey,
                                         RuleMode mode) {
        try {
            if (permissionLinesWritten.getIfPresent(lineKey(user, instituteId, permissionKey)) == null
                    && !isTrueInstituteAdmin(user.getUserId(), instituteId)
                    && !hasRolePermission(user.getUserId(), instituteId, permissionKey)) {
                logOtherInstitute(user, instituteId, permissionKey, mode);
            }
        } catch (RuntimeException e) {
            // logging only
        }
    }

    /** At most once per caller, institute and permission in ten minutes. */
    private void logOtherInstitute(CustomUserDetails user, String instituteId, String permissionKey, RuleMode mode) {
        if (permissionLinesWritten.asMap().putIfAbsent(lineKey(user, instituteId, permissionKey), Boolean.TRUE) == null) {
            log.warn("SUB_ORG_PERMISSION_WOULD_REFUSE user={} institute={} permission={} reason=other_institute mode={}",
                    InstituteStaffCheck.logId(user.getUserId()), InstituteStaffCheck.logId(instituteId),
                    permissionKey, mode);
        }
    }

    private static String lineKey(CustomUserDetails user, String instituteId, String permissionKey) {
        return InstituteStaffCheck.logId(user.getUserId()) + '|' + InstituteStaffCheck.logId(instituteId)
                + '|' + permissionKey;
    }

    /** Resolve one capability flag across every ACTIVE role the caller holds (any grant wins). */
    @SuppressWarnings("unchecked")
    private boolean hasRolePermission(String userId, String instituteId, String permissionKey) {
        boolean defaultValue = READ_PERMISSIONS.contains(permissionKey);
        if (!StringUtils.hasText(instituteId)) {
            return defaultValue;
        }
        try {
            Set<String> roleIds = instituteRoleUserClient
                    .findRoleIdsOfUser(instituteId, userId).orElse(Set.of());
            if (roleIds.isEmpty()) return defaultValue;
            Object data = instituteSettingService
                    .getSettingByInstituteIdAndKey(instituteId, ROLE_DISPLAY_SETTINGS_KEY);
            if (!(data instanceof Map)) return defaultValue;
            Map<String, Object> byRole = (Map<String, Object>) data;
            boolean sawExplicit = false;
            for (String roleId : roleIds) {
                if (roleId == null) continue;
                Object roleCfg = byRole.get(roleId);
                if (!(roleCfg instanceof Map)) continue;
                Object section = ((Map<String, Object>) roleCfg).get(SUB_ORG_SECTION);
                if (!(section instanceof Map)) continue;
                Object perms = ((Map<String, Object>) section).get(PERMISSIONS_FIELD);
                if (!(perms instanceof Map)) continue;
                Object v = ((Map<String, Object>) perms).get(permissionKey);
                if (v instanceof Boolean b) {
                    if (Boolean.TRUE.equals(b)) return true;   // any role granting it wins
                    sawExplicit = true;
                }
            }
            return sawExplicit ? false : defaultValue;
        } catch (Exception e) {
            log.warn("hasRolePermission({}, {}, {}) failed, falling back to default: {}",
                    userId, instituteId, permissionKey, e.getMessage());
            return defaultValue;
        }
    }

    /** Bounded lookups for the log-only evaluation below; absent in tests that build this class by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.core.security.RecordInstituteResolver recordInstituteResolver;

    /**
     * Log-only, for a caller the root flag decides for: evaluates the assignment part of the
     * decision other callers get and logs {@code INSTITUTE_GUARD_WOULD_REFUSE} when it differs.
     * Reads the ADMIN authority from the principal; the caller's sub-org assignments are looked
     * up (once per request, through the bounded lookup pool) only when the answer depends on
     * them. Role grants of Display Settings are not consulted. Never throws.
     *
     * @param subOrgId          the sub-org being opened, or null for an institute-wide decision
     * @param assignedAllowed   whether a caller with any assignment is allowed whatever the sub-org
     * @param unassignedAllowed whether a caller with no assignment is allowed without being ADMIN
     */
    @SuppressWarnings("unchecked")
    private void logRootFlagDecision(String route, CustomUserDetails user, String instituteId, String subOrgId,
                                     boolean assignedAllowed, boolean unassignedAllowed) {
        try {
            boolean unassignedOk = unassignedAllowed || (StringUtils.hasText(instituteId)
                    ? vacademy.io.admin_core_service.core.security.InstituteAccessValidator.isAdminPrincipalOf(user, instituteId)
                    : vacademy.io.admin_core_service.core.security.InstituteAccessValidator.hasAnyAuthority(user, "ADMIN"));
            boolean allowed;
            if (!assignedAllowed && subOrgId == null && !unassignedOk) {
                // Differs whether or not the caller is assigned: no lookup needed.
                allowed = false;
            } else if (assignedAllowed && unassignedOk) {
                allowed = true;
            } else {
                if (recordInstituteResolver == null) {
                    return;
                }
                org.springframework.web.context.request.RequestAttributes attributes =
                        org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
                List<String> assigned = attributes == null ? null : (List<String>) attributes.getAttribute(
                        "subOrgScope.assigned", org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST);
                if (assigned == null) {
                    assigned = recordInstituteResolver.subOrgsAssignedTo(user.getUserId());
                    if (attributes != null) {
                        attributes.setAttribute("subOrgScope.assigned", assigned,
                                org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST);
                    }
                }
                allowed = assigned.isEmpty() ? unassignedOk
                        : assignedAllowed || (subOrgId != null && assigned.contains(subOrgId));
            }
            vacademy.io.admin_core_service.core.security.InstituteAccessValidator.logRootFlagOnly(route, user, allowed,
                    "root_flag_branch_scope");
        } catch (RuntimeException e) {
            // logging only
        }
    }

    private void requireAssigned(List<String> assigned, String subOrgId) {
        if (!assigned.contains(subOrgId)) {
            throw new VacademyException(HttpStatus.FORBIDDEN,
                    "Access denied: this sub-organization is not assigned to you");
        }
    }

    /** Parent institute of a sub-org, via the institute_suborg linkage. Null when unlinked. */
    private String resolveParentInstituteId(String subOrgId) {
        try {
            List<InstituteSubOrg> links = instituteSubOrgRepository.findBySuborgId(subOrgId);
            for (InstituteSubOrg link : links) {
                if (link != null && StringUtils.hasText(link.getInstituteId())) {
                    return link.getInstituteId();
                }
            }
        } catch (Exception e) {
            log.warn("resolveParentInstituteId({}) failed: {}", subOrgId, e.getMessage());
        }
        return null;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.core.security.InstituteAccessValidator instituteAccessValidator;

    /**
     * Whether the root flag may stand in for an institute-level decision about
     * {@code instituteId}: the caller is staff of that institute (the request is made in it and
     * the caller holds a staff role there), or {@code security.root-flag.enforce} is still off
     * for it (logged as {@code INSTITUTE_GUARD_WOULD_REFUSE reason=root_flag_other_institute}).
     * When false the caller is decided like a caller without the flag. True when the validator
     * is absent (tests that build this class by hand).
     */
    public boolean rootFlagCoversInstitute(CustomUserDetails user, String instituteId) {
        if (instituteAccessValidator == null || isPlatformSuperAdmin(user)) {
            return true;
        }
        if (StringUtils.hasText(instituteId) && instituteAccessValidator.isStaffOfInstitute(user, instituteId)) {
            return true;
        }
        return instituteAccessValidator.rootFlagAllows(user, instituteId, "root_flag_other_institute");
    }

    /** Whether the root flag still grants every branch of {@code instituteId} to this caller. */
    private boolean rootFlagSeesAllBranches(CustomUserDetails user, String instituteId) {
        if (isPlatformSuperAdmin(user)) {
            return true;
        }
        return !staffSeeOnlyAssignedBranches(instituteId);
    }

    /** The institute's BRANCH_ACCESS_SETTING switch; read at most once a minute per institute. */
    boolean staffSeeOnlyAssignedBranches(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return false;
        }
        long now = System.currentTimeMillis();
        long[] cached = branchSettingCache.get(instituteId);
        if (cached != null && now - cached[0] < BRANCH_SETTING_CACHE_MS) {
            return cached[1] == 1L;
        }
        boolean on = false;
        try {
            Object data = instituteSettingService.getSettingByInstituteIdAndKey(instituteId, BRANCH_ACCESS_SETTING_KEY);
            if (data instanceof Map<?, ?> map) {
                Object value = map.get(STAFF_SEE_ONLY_ASSIGNED_BRANCHES);
                on = Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value));
            }
        } catch (Exception e) {
            log.warn("Branch access setting unreadable for institute {}: {}", instituteId, e.getMessage());
            if (cached != null) {
                return cached[1] == 1L;
            }
        }
        branchSettingCache.put(instituteId, new long[]{now, on ? 1L : 0L});
        return on;
    }

    private static boolean isPlatformSuperAdmin(CustomUserDetails user) {
        if (user == null || !vacademy.io.common.auth.util.SuperAdminAuthUtil.isSuperAdminUserId(user.getUserId())) {
            return false;
        }
        try {
            vacademy.io.common.auth.util.SuperAdminAuthUtil.requireSuperAdmin(user);
            return true;
        } catch (VacademyException e) {
            return false;
        }
    }
}
