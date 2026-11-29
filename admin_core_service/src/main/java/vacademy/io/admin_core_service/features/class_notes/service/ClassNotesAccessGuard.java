package vacademy.io.admin_core_service.features.class_notes.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;

/**
 * Who may touch a batch's class record.
 *
 * <p>Staff: institute staff of the institute that owns the batch
 * ({@link InstituteAccessValidator#requireInstituteStaff}: learners refused, {@code clientId}
 * header must equal the institute), the batch must belong to that institute, and a
 * branch-scoped caller must hold an active faculty mapping for the batch.
 *
 * <p>Branch scoping is the rule the batch list uses (InstituteInitManager.buildInstituteInfoDTO):
 * a caller with neither ADMIN nor TEACHER in the institute who has faculty mappings sees only
 * the batches those mappings name. The same caller may only teach those batches here. Like the
 * batch list, a caller whose mappings name no batch of this institute is not narrowed, and the
 * root flag is not consulted (learners and staff alike carry it).
 *
 * <p>Learner: a live membership in the batch, always checked. LearnerContentAccessGuard is
 * not used because it is off by default and lets any staff role through; a class's ink must
 * never go to a learner of another batch.
 */
@Component
public class ClassNotesAccessGuard {

    private static final List<String> ACTIVE = List.of("ACTIVE");

    private final InstituteAccessValidator instituteAccessValidator;
    private final PackageSessionRepository packageSessionRepository;
    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final StudentSessionInstituteGroupMappingRepository membershipRepository;
    private final JwtService jwtService;

    public ClassNotesAccessGuard(InstituteAccessValidator instituteAccessValidator,
            PackageSessionRepository packageSessionRepository,
            FacultySubjectPackageSessionMappingRepository facultyMappingRepository,
            StudentSessionInstituteGroupMappingRepository membershipRepository,
            JwtService jwtService) {
        this.instituteAccessValidator = instituteAccessValidator;
        this.packageSessionRepository = packageSessionRepository;
        this.facultyMappingRepository = facultyMappingRepository;
        this.membershipRepository = membershipRepository;
        this.jwtService = jwtService;
    }

    /** Throws unless {@code user} is staff of {@code instituteId} and may act on this batch of it. */
    public void requireStaffForBatch(CustomUserDetails user, String instituteId, String packageSessionId) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        if (!StringUtils.hasText(packageSessionId)) {
            throw new VacademyException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "package_session_id is required");
        }
        String owner = packageSessionRepository.findInstituteIdByPackageSessionId(packageSessionId).orElse(null);
        if (!instituteId.equals(owner)) {
            throw new ForbiddenException("Access denied: this batch does not belong to institute " + instituteId);
        }
        if (isBranchScoped(user, instituteId)) {
            List<String> allowed = facultyMappingRepository
                    .findAccessIdsByUserIdAndInstituteId(user.getUserId(), instituteId, ACTIVE);
            if (allowed != null && !allowed.isEmpty() && !allowed.contains(packageSessionId)) {
                throw new ForbiddenException("Access denied: this batch is not assigned to you");
            }
        }
    }

    /** The caller's branch for this batch: the sub-org of their active mapping on it, else null. */
    public String callerSubOrgIdForBatch(CustomUserDetails user, String packageSessionId) {
        List<String> ids = facultyMappingRepository
                .findSubOrgIdsByUserAndPackageSession(user.getUserId(), packageSessionId);
        if (ids == null) {
            return null;
        }
        return ids.stream().filter(StringUtils::hasText).findFirst().orElse(null);
    }

    /** True when the caller holds a live membership in the batch. Never throws for a refusal. */
    public boolean isEnrolledLearner(CustomUserDetails user, String packageSessionId) {
        if (user == null || !StringUtils.hasText(user.getUserId()) || !StringUtils.hasText(packageSessionId)) {
            return false;
        }
        return membershipRepository.existsActiveMembership(user.getUserId(), List.of(packageSessionId));
    }

    private boolean isBranchScoped(CustomUserDetails user, String instituteId) {
        return !hasAdminOrTeacherRole(user, instituteId) && hasFacultyAssigned(user);
    }

    private boolean hasFacultyAssigned(CustomUserDetails user) {
        boolean fromAuthorities = user.getAuthorities() != null && user.getAuthorities().stream()
                .anyMatch(a -> a != null && "HAS_FACULTY_ASSIGNED".equalsIgnoreCase(a.getAuthority()));
        if (fromAuthorities) {
            return true;
        }
        return facultyMappingRepository.findByUserId(user.getUserId()).stream()
                .anyMatch(m -> "ACTIVE".equals(m.getStatus()));
    }

    /** Same two sources as the batch list: the principal's authorities, then the token's roles. */
    private boolean hasAdminOrTeacherRole(CustomUserDetails user, String instituteId) {
        boolean fromAuthorities = user.getAuthorities() != null && user.getAuthorities().stream()
                .anyMatch(a -> a != null && isAdminOrTeacher(a.getAuthority()));
        if (fromAuthorities) {
            return true;
        }
        try {
            List<String> roles = tokenRoles(instituteId);
            return roles != null && roles.stream().anyMatch(ClassNotesAccessGuard::isAdminOrTeacher);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isAdminOrTeacher(String name) {
        return "ADMIN".equalsIgnoreCase(name) || "TEACHER".equalsIgnoreCase(name);
    }

    @SuppressWarnings("unchecked")
    private List<String> tokenRoles(String instituteId) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return null;
        }
        HttpServletRequest request = servletAttributes.getRequest();
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        Map<String, Object> authorities = jwtService.extractClaim(header.substring(7),
                claims -> (Map<String, Object>) claims.get("authorities"));
        if (authorities == null || !(authorities.get(instituteId) instanceof Map<?, ?> forInstitute)) {
            return null;
        }
        return forInstitute.get("roles") instanceof List<?> roles ? (List<String>) roles : null;
    }
}
