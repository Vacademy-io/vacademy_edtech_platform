package vacademy.io.admin_core_service.features.class_notes.service;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

/**
 * Who may touch a batch's class record.
 *
 * <p>Staff: institute staff of the institute that owns the batch
 * ({@link InstituteAccessValidator#requireInstituteStaff}: learners refused, {@code clientId}
 * header must equal the institute), the batch must belong to that institute, and a
 * branch-scoped caller must hold an active faculty mapping for the batch.
 *
 * <p>Branch scoping is the shared rule in {@link BranchScope} (the one the batch list uses): a
 * caller with neither ADMIN nor TEACHER in the institute who has faculty mappings may only teach
 * the batches those mappings name. A caller whose mappings name no batch of this institute is
 * not narrowed.
 *
 * <p>Learner: a live membership in the batch, always checked. LearnerContentAccessGuard is
 * not used because it can be set to only log; a class's ink must never go to a learner of
 * another batch.
 */
@Component
public class ClassNotesAccessGuard {

    private final InstituteAccessValidator instituteAccessValidator;
    private final PackageSessionRepository packageSessionRepository;
    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final StudentSessionInstituteGroupMappingRepository membershipRepository;
    private final BranchScope branchScope;

    public ClassNotesAccessGuard(InstituteAccessValidator instituteAccessValidator,
            PackageSessionRepository packageSessionRepository,
            FacultySubjectPackageSessionMappingRepository facultyMappingRepository,
            StudentSessionInstituteGroupMappingRepository membershipRepository,
            JwtService jwtService) {
        this.instituteAccessValidator = instituteAccessValidator;
        this.packageSessionRepository = packageSessionRepository;
        this.facultyMappingRepository = facultyMappingRepository;
        this.membershipRepository = membershipRepository;
        this.branchScope = new BranchScope(facultyMappingRepository, jwtService);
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
        if (branchScope.isBranchScoped(user, instituteId)) {
            List<String> allowed = branchScope.grantedBatchIds(user, instituteId);
            if (!allowed.isEmpty() && !allowed.contains(packageSessionId)) {
                throw new ForbiddenException("Access denied: this batch is not assigned to you");
            }
        }
    }

    /**
     * For routes that name no batch: throws unless {@code user} is staff of {@code instituteId},
     * then says which of its batches the caller is limited to. Null means not limited (the same
     * callers {@link #requireStaffForBatch} does not narrow); otherwise only these batches.
     */
    public java.util.Set<String> requireStaffAndBatchLimit(CustomUserDetails user, String instituteId) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        if (!branchScope.isBranchScoped(user, instituteId)) {
            return null;
        }
        List<String> allowed = branchScope.grantedBatchIds(user, instituteId);
        return allowed.isEmpty() ? null : new java.util.HashSet<>(allowed);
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

    /**
     * Throws unless {@code user} is staff of {@code instituteId}; then the batches whose boards they
     * may look through: null for an admin of the institute (every batch), otherwise the batches
     * they teach (their active faculty mappings there), possibly none.
     */
    public java.util.Set<String> requireStaffTaughtBatches(CustomUserDetails user, String instituteId) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        if (branchScope.isAdminIn(user, instituteId)) {
            return null;
        }
        return new java.util.HashSet<>(branchScope.grantedBatchIds(user, instituteId));
    }

    /** The institute that owns the batch, if the batch exists. */
    public java.util.Optional<String> instituteOfBatch(String packageSessionId) {
        return packageSessionRepository.findInstituteIdByPackageSessionId(packageSessionId);
    }

    /** True when the caller holds a live membership in the batch. Never throws for a refusal. */
    public boolean isEnrolledLearner(CustomUserDetails user, String packageSessionId) {
        if (user == null || !StringUtils.hasText(user.getUserId()) || !StringUtils.hasText(packageSessionId)) {
            return false;
        }
        return membershipRepository.existsActiveMembership(user.getUserId(), List.of(packageSessionId));
    }
}
