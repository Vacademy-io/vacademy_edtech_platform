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

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What a user with the TEACHER role (and not ADMIN) may change, as the admin app already shows it.
 * The admin app hides the buttons; this is the check behind them.
 *
 * <p>Two rules, both for a caller whose only staff role in the institute concerned is TEACHER
 * (learner roles do not count). Anyone else passes through untouched: admins, counsellors,
 * content creators, other custom roles, and a teacher who was also given one of those roles,
 * because they were never limited here and the settings flags below read as OFF for them by
 * default.
 * <ul>
 *   <li><b>Learner details</b>: editing a learner's profile needs the Display Settings flag
 *       {@code learnerManagement.allowEditStudentDetails} to be {@code true} on the teacher's
 *       card or on one of their custom-role cards. Absent means no.</li>
 *   <li><b>Slides</b>: a slide may be written when its course is a DRAFT the teacher created (or
 *       one with no recorded creator, as in the admin app), or when
 *       one of {@link #COURSE_EDIT_FLAGS} is {@code true} on one of their cards. This is the rule
 *       the admin app already applies when it puts slides into a course (the slide editor, the
 *       "add to course" dialog, bulk upload); the server did not. It is asked only on the
 *       slide-editor routes, through {@link ContentScopeGuard#requireSlideEdit}.</li>
 * </ul>
 *
 * <p>Cards are resolved the way {@code AdminDiscountPermissionService} resolves them: the TEACHER
 * card, then the custom-role cards named by the user's role ids; any card granting is enough. A
 * failed role or settings lookup refuses the teacher rather than allowing the write.
 */
@Slf4j
@Component
public class TeacherEditPolicy {

    public static final String LEARNER_DETAILS_FLAG = "allowEditStudentDetails";
    /**
     * The coursePage flags that let a role put content into a course it did not create as a draft:
     * the ones the admin app's {@code canBulkUploadToCourse} accepts, which also gates the
     * "add to course" dialog and bulk upload. {@code canEditSlides} is the dedicated "edit slide
     * content in any course" switch. Any one is enough.
     */
    static final List<String> COURSE_EDIT_FLAGS = List.of(
            "canEditSlides", "directEditPublishedCourse", "canEditCourseStructure",
            "canDeleteCourseStructure");

    public static final String LEARNER_EDIT_REFUSED = "Editing learner details is turned off for your role. "
            + "An admin can turn it on under Settings → Display Settings → Learner Management.";
    public static final String SLIDE_EDIT_REFUSED = "You can edit slides only in a draft course you created. "
            + "An admin can allow editing published courses under Settings → Display Settings → Course Page.";

    private static final String TEACHER = "TEACHER";
    private static final String ADMIN = "ADMIN";
    private static final String DRAFT = "DRAFT";
    private static final Set<String> LEARNER_ROLES = Set.of("STUDENT", "LEARNER", "PARENT", "GUARDIAN");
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
    public boolean mayEditLearnerDetails(String userId, String instituteId, Collection<String> activeRoleNames) {
        if (!isTeacherOnly(activeRoleNames)) {
            return true;
        }
        return anyCardGrants(userId, instituteId, LEARNER_MANAGEMENT, List.of(LEARNER_DETAILS_FLAG));
    }

    // ------------------------------------------------------------------------- slides

    /** Cheap pre-check: could this caller be a teacher somewhere? False for most admins, so no row is read. */
    public boolean mayBeTeacher(CustomUserDetails user) {
        return user != null && StringUtils.hasText(user.getUserId())
                && branchScope.holdsRoleInAnyInstitute(user, TEACHER);
    }

    /** Refuses a slide write into {@code chapterIds} that a teacher may not make. */
    public void requireSlideEdit(CustomUserDetails user, Collection<String> chapterIds) {
        if (user == null || !StringUtils.hasText(user.getUserId()) || chapterIds == null) {
            return;
        }
        List<String> ids = chapterIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        Map<String, Boolean> directEditByInstitute = new HashMap<>();
        for (ChapterCourse row : repository.findLiveChapterCourses(ids)) {
            String instituteId = row.getInstituteId();
            if (!StringUtils.hasText(instituteId) || !isTeacherOnlyIn(user, instituteId)) {
                continue;
            }
            if (isOwnDraft(row, user.getUserId())) {
                continue;
            }
            boolean directEdit = directEditByInstitute.computeIfAbsent(instituteId,
                    id -> anyCardGrants(user.getUserId(), id, COURSE_PAGE, COURSE_EDIT_FLAGS));
            if (!directEdit) {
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

    private boolean isTeacherOnlyIn(CustomUserDetails user, String instituteId) {
        return branchScope.hasRoleIn(user, instituteId, TEACHER)
                && !branchScope.isAdminIn(user, instituteId)
                && onlyTeacherAmongStaffRoles(branchScope.tokenRolesIn(instituteId));
    }

    private static boolean isTeacherOnly(Collection<String> roleNames) {
        if (roleNames == null) {
            return false;
        }
        Set<String> upper = new java.util.HashSet<>();
        roleNames.stream().filter(Objects::nonNull).forEach(n -> upper.add(n.toUpperCase(Locale.ROOT)));
        return upper.contains(TEACHER) && !upper.contains(ADMIN) && onlyTeacherAmongStaffRoles(upper);
    }

    /**
     * True when TEACHER is the only staff role. Someone who also holds COUNSELLOR, CONTENT CREATOR
     * or any custom role was given that role by an admin and could always do what it allows, so
     * they are not restricted here. Learner roles do not count as staff roles. An empty list
     * (roles unknown) counts as teacher-only, because the TEACHER role was already established.
     */
    static boolean onlyTeacherAmongStaffRoles(Collection<String> roleNames) {
        if (roleNames == null) {
            return true;
        }
        return roleNames.stream().filter(Objects::nonNull).map(n -> n.toUpperCase(Locale.ROOT))
                .allMatch(n -> TEACHER.equals(n) || LEARNER_ROLES.contains(n));
    }

    /** True when the TEACHER card or any custom-role card of the user sets {@code section.flag} to true. */
    private boolean anyCardGrants(String userId, String instituteId, String section, List<String> flags) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            Optional<Set<String>> roleIds = roleClient.findRoleIdsOfUser(instituteId, userId);
            if (roleIds.isEmpty()) {
                return false; // lookup failed: refuse rather than allow
            }
            InstituteSettingService settings = settingService.getObject();
            if (flagTrue(settings.getSettingByInstituteIdAndKey(instituteId, TEACHER_SETTINGS_KEY), section, flags)) {
                return true;
            }
            Object byRole = settings.getSettingByInstituteIdAndKey(instituteId, ROLE_SETTINGS_KEY);
            if (byRole instanceof Map<?, ?> cards) {
                for (String roleId : roleIds.get()) {
                    if (roleId != null && flagTrue(cards.get(roleId), section, flags)) {
                        return true;
                    }
                }
            }
            return false;
        } catch (Exception e) {
            log.warn("teacher_edit_policy.lookup_failed userId={} instituteId={} flags={}: {}",
                    userId, instituteId, flags, e.getMessage());
            return false;
        }
    }

    private static boolean flagTrue(Object card, String section, List<String> flags) {
        if (!(card instanceof Map<?, ?> map) || !(map.get(section) instanceof Map<?, ?> sec)) {
            return false;
        }
        return flags.stream().anyMatch(flag -> Boolean.TRUE.equals(sec.get(flag)));
    }
}
