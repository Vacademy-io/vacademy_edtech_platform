package vacademy.io.admin_core_service.features.student_fees.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Who may open the Student Fees page, and whose fees they see there.
 *
 * <p><b>May open it:</b> an institute ADMIN, and any staff member one of whose roles has the page
 * switched on in Display Settings (the Membership tab visible and its Student Fees entry not
 * switched off). The role cards are read the way the admin app reads them: the cards of the
 * caller's own roles when there are any, else the teacher card. Those settings are writable by
 * ADMINs only, so a role cannot grant itself. A card that does not mention the tab, or a lookup
 * that fails, means no. The menu shows the page by the same switches, so the server allows what
 * the screen offers.
 *
 * <p><b>Whose fees:</b> an ADMIN, and staff tied to no centre, see the whole institute. Staff
 * assigned to centres see those centres only, always: unlike the older payment routes this does
 * not wait for {@code CENTRE_SETTING.scopeFinanceToCentre}. An assignment is a person's place in
 * a centre's team, or the centres their role is given in Display Settings.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StudentFeesAccess {

    static final String TAB = "membership-management";
    static final String PAGE = "student-fees-sub";
    private static final String ROLE_SETTINGS_KEY = "ROLE_DISPLAY_SETTINGS";
    private static final String TEACHER_SETTINGS_KEY = "TEACHER_DISPLAY_SETTINGS";

    private final InstituteAccessValidator instituteAccessValidator;
    private final BranchScope branchScope;
    private final CentreScopeGuard centreScopeGuard;
    private final InstituteRoleUserClient roleClient;
    private final InstituteSettingService settingService;

    /** {@code centres} null: the whole institute. Never an empty set. */
    public record Scope(boolean allowed, Set<String> centres) {
        static final Scope REFUSED = new Scope(false, null);
    }

    public Scope scopeOf(CustomUserDetails user, String instituteId) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        if (branchScope.isAdminIn(user, instituteId) || instituteAccessValidator.isPlatformSuperAdmin(user)) {
            return new Scope(true, null);
        }
        List<Object> cards = roleCards(user.getUserId(), instituteId);
        if (cards == null || cards.stream().noneMatch(StudentFeesAccess::showsPage)) {
            return Scope.REFUSED;
        }
        Set<String> centres = new LinkedHashSet<>();
        Set<String> own = centreScopeGuard.assignedCentres(user, instituteId);
        if (own != null) {
            centres.addAll(own);
        }
        cards.forEach(card -> centres.addAll(assignedCentres(card)));
        return new Scope(true, centres.isEmpty() ? null : centres);
    }

    /**
     * The centre filter to run with. Centre staff get their own centres, or the part of what
     * they asked for that lies inside them; asking only for others matches nothing.
     */
    public List<String> requireCentres(CustomUserDetails user, String instituteId, List<String> requested) {
        Scope scope = scopeOf(user, instituteId);
        if (!scope.allowed()) {
            throw new ForbiddenException("Student fees are not switched on for your role. An admin can turn them on "
                    + "under Settings, Display Settings.");
        }
        return narrow(scope.centres(), requested);
    }

    static List<String> narrow(Set<String> centres, List<String> requested) {
        if (centres == null) {
            return requested;
        }
        CentreFilter asked = CentreFilter.of(requested);
        List<String> allowed = centres.stream().filter(asked::matches).toList();
        return allowed.isEmpty() ? List.of(CentreFilter.NO_MATCH) : allowed;
    }

    /** The cards that decide for this caller; null when a lookup failed. */
    private List<Object> roleCards(String userId, String instituteId) {
        try {
            Optional<Set<String>> roleIds = roleClient.findRoleIdsOfUser(instituteId, userId);
            if (roleIds.isEmpty()) {
                return null;
            }
            List<Object> cards = new ArrayList<>();
            if (settingService.getSettingByInstituteIdAndKey(instituteId, ROLE_SETTINGS_KEY) instanceof Map<?, ?> byRole) {
                for (String roleId : roleIds.get()) {
                    if (roleId != null && byRole.get(roleId) instanceof Map<?, ?> card) {
                        cards.add(card);
                    }
                }
            }
            if (cards.isEmpty()) {
                Object teacher = settingService.getSettingByInstituteIdAndKey(instituteId, TEACHER_SETTINGS_KEY);
                if (teacher != null) {
                    cards.add(teacher);
                }
            }
            return cards;
        } catch (Exception e) {
            log.warn("student_fees.role_lookup_failed user={} institute={}: {}", userId, instituteId, e.getMessage());
            return null;
        }
    }

    /**
     * The tab must be on by name (it ships off for every role but ADMIN). Its Student Fees entry
     * ships on inside it, so a card saved before the page existed grants it with the tab.
     */
    static boolean showsPage(Object card) {
        if (!(card instanceof Map<?, ?> map) || !(map.get("sidebar") instanceof List<?> tabs)) {
            return false;
        }
        for (Object entry : tabs) {
            if (!(entry instanceof Map<?, ?> tab) || !TAB.equals(tab.get("id"))
                    || !Boolean.TRUE.equals(tab.get("visible"))) {
                continue;
            }
            boolean switchedOff = tab.get("subTabs") instanceof List<?> pages && pages.stream()
                    .anyMatch(page -> page instanceof Map<?, ?> p && PAGE.equals(p.get("id"))
                            && Boolean.FALSE.equals(p.get("visible")));
            boolean listedOnly = map.get("ui") instanceof Map<?, ?> ui && Boolean.TRUE.equals(ui.get("sidebarAllowList"))
                    && !(tab.get("subTabs") instanceof List<?> pages && pages.stream()
                            .anyMatch(page -> page instanceof Map<?, ?> p && PAGE.equals(p.get("id"))));
            return !switchedOff && !listedOnly;
        }
        return false;
    }

    /** Centres a role is given as a whole ({@code subOrganizations.assignedSubOrgIds}). */
    static Set<String> assignedCentres(Object card) {
        Set<String> out = new LinkedHashSet<>();
        if (card instanceof Map<?, ?> map && map.get("subOrganizations") instanceof Map<?, ?> section
                && section.get("assignedSubOrgIds") instanceof List<?> ids) {
            for (Object id : ids) {
                if (id != null && !id.toString().isBlank()) {
                    out.add(id.toString());
                }
            }
        }
        return out;
    }
}
