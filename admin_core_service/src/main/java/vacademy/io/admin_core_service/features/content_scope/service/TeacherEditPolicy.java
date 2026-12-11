package vacademy.io.admin_core_service.features.content_scope.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.ChapterCourse;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Two things an admin can switch OFF for a role in Display Settings, enforced here as well as by
 * the admin app hiding the buttons.
 *
 * <p><b>Nothing changes until an admin switches one OFF.</b> Both switches read as ON when they
 * are absent, which is every institute's saved settings today, so no institute behaves
 * differently after this ships. Only an explicit {@code false} restricts.
 * <ul>
 *   <li>{@code learnerManagement.allowEditStudentDetails}: editing a learner's profile.</li>
 *   <li>{@code learnerManagement.allowEditLeadProfile}: editing a lead's profile in the CRM.</li>
 *   <li>{@code coursePage.canEditSlides}: writing slide content in the course editor. When OFF
 *       the user may write slides only into a DRAFT course they created (or a draft with no
 *       recorded creator, as in the admin app). Their own drafts keep working so teachers can
 *       still author courses.</li>
 * </ul>
 * An ADMIN is never restricted.
 *
 * <p>The role's settings card is the one the admin app reads for that user: a faculty-assigned
 * user's own custom-role cards (found by their role ids), everyone else's TEACHER card. A user is
 * restricted only when a card they read says {@code false} and no card they read says
 * {@code true}. A failed role or settings lookup leaves the user unrestricted (and is logged),
 * because the switch is an opt-in restriction and an outage must not stop teachers working.
 */
@Slf4j
@Component
public class TeacherEditPolicy {

    public static final String LEARNER_DETAILS_FLAG = "allowEditStudentDetails";
    public static final String LEAD_PROFILE_FLAG = "allowEditLeadProfile";
    public static final String SLIDES_FLAG = "canEditSlides";
    public static final String ALL_CLASS_LEARNERS_FLAG = "viewAllClassLearners";

    public static final String LEARNER_EDIT_REFUSED = "Editing learner details is turned off for your role. "
            + "An admin can turn it on under Settings → Display Settings → Learner Management.";
    public static final String LEAD_EDIT_REFUSED = "Editing a lead's profile is turned off for your role. "
            + "An admin can turn it on under Settings → Display Settings → Learner Management.";
    public static final String SLIDE_EDIT_REFUSED = "Editing slide content is turned off for your role, except in "
            + "draft courses you created. An admin can turn it on under Settings → Display Settings → Course Permission.";

    private static final String ADMIN = "ADMIN";
    private static final String DRAFT = "DRAFT";
    private static final String TEACHER_SETTINGS_KEY = "TEACHER_DISPLAY_SETTINGS";
    private static final String ROLE_SETTINGS_KEY = "ROLE_DISPLAY_SETTINGS";
    private static final String LEARNER_MANAGEMENT = "learnerManagement";
    private static final String COURSE_PAGE = "coursePage";

    private final ContentScopeRepository repository;
    private final BranchScope branchScope;
    private final InstituteRoleUserClient roleClient;
    private final ObjectProvider<InstituteSettingService> settingService;

    /** The setting service is looked up on use, as in {@link ContentScopeGuard}: it sits upstream of services that inject this. */
    public TeacherEditPolicy(ContentScopeRepository repository, BranchScope branchScope,
            InstituteRoleUserClient roleClient, ObjectProvider<InstituteSettingService> settingService) {
        this.repository = repository;
        this.branchScope = branchScope;
        this.roleClient = roleClient;
        this.settingService = settingService;
    }

    // ------------------------------------------------------------------ learner details

    /**
     * May this staff user edit learners of the institute? {@code activeRoleNames} are the caller's
     * ACTIVE role names there, as auth-service holds them.
     */
    public boolean mayEditLearnerDetails(CustomUserDetails caller, String instituteId, Collection<String> activeRoleNames) {
        if (holds(activeRoleNames, ADMIN)) {
            return true;
        }
        return !switchedOff(caller, instituteId, LEARNER_MANAGEMENT, LEARNER_DETAILS_FLAG);
    }

    /** May this staff user edit a lead's profile in the CRM? Same rule as learner details, own switch. */
    public boolean mayEditLeadProfile(CustomUserDetails caller, String instituteId, Collection<String> activeRoleNames) {
        if (holds(activeRoleNames, ADMIN)) {
            return true;
        }
        return !switchedOff(caller, instituteId, LEARNER_MANAGEMENT, LEAD_PROFILE_FLAG);
    }

    /**
     * Does a role of this faculty-assigned user list the learners of every class, not only the
     * classes they are assigned to? True only when a card the user reads sets
     * {@code learnerManagement.viewAllClassLearners} to true: an opt-in an admin grants per custom
     * role (a coordinator who manages all classes). Absent, unreadable or any failed lookup is
     * false, so the user stays limited to their assigned classes.
     */
    public boolean seesLearnersOfAllClasses(CustomUserDetails user, String instituteId) {
        String userId = user == null ? null : user.getUserId();
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            Object byRole = settingService.getObject().getSettingByInstituteIdAndKey(instituteId, ROLE_SETTINGS_KEY);
            if (!(byRole instanceof Map<?, ?> roleCards)
                    || roleCards.values().stream().noneMatch(c -> Boolean.TRUE.equals(flagValue(c, LEARNER_MANAGEMENT, ALL_CLASS_LEARNERS_FLAG)))) {
                // No role card grants it (every saved setting today): skip the role lookup.
                return false;
            }
            Optional<Set<String>> roleIds = roleClient.findRoleIdsOfUser(instituteId, userId);
            if (roleIds.isEmpty()) {
                log.warn("teacher_edit_policy.role_lookup_failed userId={} instituteId={} flag={}", userId, instituteId, ALL_CLASS_LEARNERS_FLAG);
                return false;
            }
            return roleIds.get().stream().filter(Objects::nonNull).map(roleCards::get)
                    .anyMatch(c -> Boolean.TRUE.equals(flagValue(c, LEARNER_MANAGEMENT, ALL_CLASS_LEARNERS_FLAG)));
        } catch (Exception e) {
            log.warn("teacher_edit_policy.lookup_failed userId={} instituteId={} flag={}: {}",
                    userId, instituteId, ALL_CLASS_LEARNERS_FLAG, e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------------- slides

    /**
     * Cheap pre-check: could this caller be restricted anywhere? False when the request carries no
     * end-user token (internal and scheduled callers) and when the token makes them ADMIN in every
     * institute it lists, so those callers cost nothing.
     */
    public boolean mayBeRestricted(CustomUserDetails user) {
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            return false;
        }
        Map<String, List<String>> roles = branchScope.tokenRolesByInstitute();
        if (roles == null || roles.isEmpty()) {
            return false;
        }
        return roles.values().stream().anyMatch(names -> !holds(names, ADMIN));
    }

    /** Refuses a slide write into {@code chapterIds} when an admin has switched slide editing off for the caller's role. */
    public void requireSlideEdit(CustomUserDetails user, Collection<String> chapterIds) {
        if (user == null || !StringUtils.hasText(user.getUserId()) || chapterIds == null) {
            return;
        }
        List<String> ids = chapterIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        Map<String, Boolean> offByInstitute = new java.util.HashMap<>();
        for (ChapterCourse row : repository.findLiveChapterCourses(ids)) {
            String instituteId = row.getInstituteId();
            if (!StringUtils.hasText(instituteId) || isOwnDraft(row, user.getUserId())
                    || branchScope.isAdminIn(user, instituteId)) {
                continue;
            }
            boolean off = offByInstitute.computeIfAbsent(instituteId,
                    id -> switchedOff(user, id, COURSE_PAGE, SLIDES_FLAG));
            if (off) {
                throw new ForbiddenException(SLIDE_EDIT_REFUSED);
            }
        }
    }

    // ---------------------------------------------------------------------- internals

    /** A DRAFT the user created; a draft with no recorded creator counts as theirs (as in the admin app). */
    private static boolean isOwnDraft(ChapterCourse row, String userId) {
        return DRAFT.equalsIgnoreCase(row.getCourseStatus())
                && (!StringUtils.hasText(row.getCreatedByUserId()) || Objects.equals(row.getCreatedByUserId(), userId));
    }

    private static boolean holds(Collection<String> roleNames, String role) {
        return roleNames != null && roleNames.stream().filter(Objects::nonNull)
                .anyMatch(n -> role.equals(n.toUpperCase(Locale.ROOT)));
    }

    /**
     * True when a card the user reads sets {@code section.flag} to false and none sets it to true.
     * Absent everywhere (every saved setting today), no card to read, or any lookup failing, is not
     * switched off.
     *
     * <p>The card is picked the way the admin app picks it (resolveDisplaySettingsRoleKey), so the
     * button on screen and the check here agree: a faculty-assigned user reads the cards of their
     * own roles (the custom roles an institute creates; none of them, nothing to restrict), and
     * everyone else reads the TEACHER card.
     */
    private boolean switchedOff(CustomUserDetails user, String instituteId, String section, String flag) {
        String userId = user == null ? null : user.getUserId();
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            InstituteSettingService settings = settingService.getObject();
            List<Object> cards = new ArrayList<>();
            if (branchScope.hasFacultyAssigned(user)) {
                Object byRole = settings.getSettingByInstituteIdAndKey(instituteId, ROLE_SETTINGS_KEY);
                if (!(byRole instanceof Map<?, ?> roleCards)
                        || roleCards.values().stream().noneMatch(c -> Boolean.FALSE.equals(flagValue(c, section, flag)))) {
                    // No role card says OFF anywhere (every saved setting today): nothing to restrict,
                    // so skip the auth-service role lookup that a slide save would otherwise wait on.
                    return false;
                }
                Optional<Set<String>> roleIds = roleClient.findRoleIdsOfUser(instituteId, userId);
                if (roleIds.isEmpty()) {
                    log.warn("teacher_edit_policy.role_lookup_failed userId={} instituteId={} flag={}", userId, instituteId, flag);
                    return false;
                }
                for (String roleId : roleIds.get()) {
                    if (roleId != null && roleCards.containsKey(roleId)) {
                        cards.add(roleCards.get(roleId));
                    }
                }
            } else {
                cards.add(settings.getSettingByInstituteIdAndKey(instituteId, TEACHER_SETTINGS_KEY));
            }
            boolean anyFalse = false;
            for (Object card : cards) {
                Boolean value = flagValue(card, section, flag);
                if (Boolean.TRUE.equals(value)) {
                    return false;
                }
                anyFalse |= Boolean.FALSE.equals(value);
            }
            return anyFalse;
        } catch (Exception e) {
            log.warn("teacher_edit_policy.lookup_failed userId={} instituteId={} flag={}: {}",
                    userId, instituteId, flag, e.getMessage());
            return false;
        }
    }

    private static Boolean flagValue(Object card, String section, String flag) {
        if (!(card instanceof Map<?, ?> map) || !(map.get(section) instanceof Map<?, ?> sec)) {
            return null;
        }
        return sec.get(flag) instanceof Boolean b ? b : null;
    }
}
