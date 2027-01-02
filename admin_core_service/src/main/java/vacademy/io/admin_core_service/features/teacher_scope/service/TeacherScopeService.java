package vacademy.io.admin_core_service.features.teacher_scope.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.engagement.planning.EngagementTeacherScope;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

/**
 * "Teachers see only their assigned batches" (institute setting TEACHER_SCOPE_SETTING, data
 * {@code {"enabled": boolean}}, off when absent).
 *
 * <p>When on, a caller holding TEACHER but not ADMIN in the institute (and not a platform super
 * admin) is limited on the server to the batches of their ACTIVE faculty assignments
 * ({@link EngagementTeacherScope#activeAssignmentsOf}) and the courses those batches belong to.
 * Admins, sub-org admins (their own HAS_FACULTY_ASSIGNED rule), learners and every institute with
 * the setting off are untouched.
 *
 * <p>Cost: the role test reads the principal / token only, so admins pay nothing. For a teacher the
 * setting and the assignments are read once per request (cached on the request).
 */
@Slf4j
@Service
public class TeacherScopeService {

    public static final String SETTING_KEY = SettingKeyEnums.TEACHER_SCOPE_SETTING.name();
    public static final String OUT_OF_SCOPE = "This course or batch is not assigned to you. Ask an admin to assign it.";

    private static final String REQUEST_CACHE_PREFIX = TeacherScopeService.class.getName() + ":";

    private final BranchScope branchScope;
    private final EngagementTeacherScope engagementTeacherScope;
    private final InstituteAccessValidator instituteAccessValidator;
    private final ObjectProvider<InstituteSettingService> instituteSettingService;
    private final ObjectMapper objectMapper;

    /** The setting service is looked up on use: it sits upstream of many services (cycle). */
    public TeacherScopeService(BranchScope branchScope, EngagementTeacherScope engagementTeacherScope,
                               InstituteAccessValidator instituteAccessValidator,
                               ObjectProvider<InstituteSettingService> instituteSettingService,
                               ObjectMapper objectMapper) {
        this.branchScope = branchScope;
        this.engagementTeacherScope = engagementTeacherScope;
        this.instituteAccessValidator = instituteAccessValidator;
        this.instituteSettingService = instituteSettingService;
        this.objectMapper = objectMapper;
    }

    /** The caller's scope in the institute; {@link TeacherScope#OFF} with no caller or institute. */
    public TeacherScope scopeFor(CustomUserDetails user, String instituteId) {
        if (user == null || !StringUtils.hasText(user.getUserId()) || !StringUtils.hasText(instituteId)) {
            return TeacherScope.OFF;
        }
        String cacheKey = REQUEST_CACHE_PREFIX + instituteId + ":" + user.getUserId();
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            Object cached = request.getAttribute(cacheKey, RequestAttributes.SCOPE_REQUEST);
            if (cached instanceof TeacherScope scope) {
                return scope;
            }
        }
        TeacherScope scope = resolve(user, instituteId);
        if (request != null) {
            request.setAttribute(cacheKey, scope, RequestAttributes.SCOPE_REQUEST);
        }
        return scope;
    }

    /** As {@link #scopeFor}, for the institute named by the request's {@code clientId} header. */
    public TeacherScope scopeForClientInstitute(CustomUserDetails user) {
        return scopeFor(user, instituteAccessValidator.clientInstituteId());
    }

    /** Throws 403 unless the batch is in the caller's scope. */
    public void requireBatch(TeacherScope scope, String packageSessionId) {
        if (!scope.allowsBatch(packageSessionId)) {
            throw new ForbiddenException(OUT_OF_SCOPE);
        }
    }

    /**
     * Throws 403 unless the course has a batch in the caller's scope. A course the caller created
     * themselves stays open to them (a draft has no batch assignment yet).
     */
    public void requireCourse(TeacherScope scope, CustomUserDetails user, String courseId, String createdByUserId) {
        if (scope.allowsCourse(courseId)) {
            return;
        }
        if (user != null && createdByUserId != null && createdByUserId.equals(user.getUserId())) {
            return;
        }
        throw new ForbiddenException(OUT_OF_SCOPE);
    }

    private TeacherScope resolve(CustomUserDetails user, String instituteId) {
        boolean teacher = branchScope.hasRoleIn(user, instituteId, "TEACHER");
        if (!teacher) {
            // Not a teacher: nothing to narrow, and no setting read on the hot path.
            return TeacherScope.decide(false, false, false, null);
        }
        boolean admin = branchScope.isAdminIn(user, instituteId) || instituteAccessValidator.isPlatformSuperAdmin(user);
        if (admin) {
            return TeacherScope.OFF;
        }
        boolean settingOn = settingEnabled(instituteId);
        return TeacherScope.decide(settingOn, true, false,
                () -> engagementTeacherScope.activeAssignmentsOf(user.getUserId(), instituteId));
    }

    /** {@code TEACHER_SCOPE_SETTING.enabled}; false when absent or unreadable. */
    public boolean settingEnabled(String instituteId) {
        try {
            Object raw = instituteSettingService.getObject().getSettingByInstituteIdAndKey(instituteId, SETTING_KEY);
            if (raw == null) {
                return false;
            }
            JsonNode node = objectMapper.valueToTree(raw);
            JsonNode enabled = node.path("enabled");
            return enabled.isBoolean() ? enabled.asBoolean() : "true".equalsIgnoreCase(enabled.asText(""));
        } catch (Exception e) {
            log.warn("teacher_scope.settings_read_failed instituteId={}: {}", instituteId, e.getMessage());
            return false;
        }
    }
}
