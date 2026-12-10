package vacademy.io.admin_core_service.features.content_scope.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;

import java.util.List;
import java.util.Map;

/**
 * The branch-scoping rule, in one place for every feature that narrows a caller to their batches
 * (class notes, content ownership).
 *
 * <p>It is the rule the batch list uses (InstituteInitManager.buildInstituteInfoDTO): a caller with
 * neither ADMIN nor TEACHER in the institute who has faculty mappings is branch-scoped, and the
 * batches those mappings name ({@link #grantedBatchIds}) are the only ones they may use. A
 * branch-scoped caller whose mappings name no batch of the institute is not narrowed. The root
 * flag is not consulted (learners and staff alike carry it).
 */
@Component
public class BranchScope {

    private static final List<String> ACTIVE = List.of("ACTIVE");

    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final JwtService jwtService;

    public BranchScope(FacultySubjectPackageSessionMappingRepository facultyMappingRepository,
            JwtService jwtService) {
        this.facultyMappingRepository = facultyMappingRepository;
        this.jwtService = jwtService;
    }

    /** Neither ADMIN nor TEACHER in the institute, and holds a faculty mapping. */
    public boolean isBranchScoped(CustomUserDetails user, String instituteId) {
        return !hasAdminOrTeacherRole(user, instituteId) && hasFacultyAssigned(user);
    }

    /**
     * As {@link #isBranchScoped}, for callers that did not first check the {@code clientId} header
     * against {@code instituteId}. The principal's authorities are loaded for the header's
     * institute, so when the header names a different institute they say nothing about this one
     * and only the token's roles for this institute count.
     */
    public boolean isBranchScopedIn(CustomUserDetails user, String instituteId) {
        boolean adminOrTeacher = principalIsFor(instituteId)
                ? hasAdminOrTeacherRole(user, instituteId)
                : tokenSaysAdminOrTeacher(instituteId);
        return !adminOrTeacher && hasFacultyAssigned(user);
    }

    /**
     * Holds {@code role} in the institute: the principal's authority when it was loaded for this
     * institute, else the token's roles for it. The root flag is not consulted.
     */
    public boolean hasRoleIn(CustomUserDetails user, String instituteId, String role) {
        if (user == null || role == null) {
            return false;
        }
        boolean fromAuthorities = principalIsFor(instituteId) && user.getAuthorities() != null
                && user.getAuthorities().stream()
                        .anyMatch(a -> a != null && role.equalsIgnoreCase(a.getAuthority()));
        if (fromAuthorities) {
            return true;
        }
        try {
            List<String> roles = tokenRoles(instituteId);
            return roles != null && roles.stream().anyMatch(role::equalsIgnoreCase);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Holds ADMIN in the institute: the principal's authority when it was loaded for this
     * institute, else the token's roles for it. The root flag is not consulted.
     */
    public boolean isAdminIn(CustomUserDetails user, String instituteId) {
        if (user == null) {
            return false;
        }
        boolean fromAuthorities = principalIsFor(instituteId) && user.getAuthorities() != null
                && user.getAuthorities().stream()
                        .anyMatch(a -> a != null && "ADMIN".equalsIgnoreCase(a.getAuthority()));
        if (fromAuthorities) {
            return true;
        }
        try {
            List<String> roles = tokenRoles(instituteId);
            return roles != null && roles.stream().anyMatch("ADMIN"::equalsIgnoreCase);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Holds {@code role} in ANY institute: the principal's authorities, or any institute in the
     * token. A cheap test for "could this caller be restricted somewhere", so most callers can be
     * passed over before a row is read.
     */
    @SuppressWarnings("unchecked")
    public boolean holdsRoleInAnyInstitute(CustomUserDetails user, String role) {
        if (user == null || role == null) {
            return false;
        }
        if (user.getAuthorities() != null && user.getAuthorities().stream()
                .anyMatch(a -> a != null && role.equalsIgnoreCase(a.getAuthority()))) {
            return true;
        }
        try {
            HttpServletRequest request = currentRequest();
            String header = request == null ? null : request.getHeader("Authorization");
            if (header == null || !header.startsWith("Bearer ")) {
                return false;
            }
            Map<String, Object> authorities = jwtService.extractClaim(header.substring(7),
                    claims -> (Map<String, Object>) claims.get("authorities"));
            if (authorities == null) {
                return false;
            }
            return authorities.values().stream().anyMatch(value -> value instanceof Map<?, ?> forInstitute
                    && forInstitute.get("roles") instanceof List<?> roles
                    && roles.stream().anyMatch(r -> r instanceof String name && role.equalsIgnoreCase(name)));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The role names the request's token holds in the institute; empty when there is no token, no
     * entry for the institute, or it cannot be read.
     */
    public List<String> tokenRolesIn(String instituteId) {
        try {
            List<String> roles = tokenRoles(instituteId);
            return roles == null ? List.of() : roles;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** The batches of the institute the caller's active faculty mappings name; never null. */
    public List<String> grantedBatchIds(CustomUserDetails user, String instituteId) {
        List<String> allowed = facultyMappingRepository
                .findAccessIdsByUserIdAndInstituteId(user.getUserId(), instituteId, ACTIVE);
        return allowed == null ? List.of() : allowed;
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
        return tokenSaysAdminOrTeacher(instituteId);
    }

    private boolean tokenSaysAdminOrTeacher(String instituteId) {
        try {
            List<String> roles = tokenRoles(instituteId);
            return roles != null && roles.stream().anyMatch(BranchScope::isAdminOrTeacher);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isAdminOrTeacher(String name) {
        return "ADMIN".equalsIgnoreCase(name) || "TEACHER".equalsIgnoreCase(name);
    }

    /** False only when the request carries a {@code clientId} header naming another institute. */
    private static boolean principalIsFor(String instituteId) {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return true;
        }
        String clientId = request.getHeader("clientId");
        return !StringUtils.hasText(clientId) || clientId.equals(instituteId);
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servletAttributes ? servletAttributes.getRequest() : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> tokenRoles(String instituteId) {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return null;
        }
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
