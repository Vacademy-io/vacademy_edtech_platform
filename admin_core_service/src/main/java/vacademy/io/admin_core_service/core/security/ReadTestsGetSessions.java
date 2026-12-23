package vacademy.io.admin_core_service.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who the class lists and class details under {@code /get-sessions} answer. Every method only
 * answers; the route asks it through {@link ReadRule}, which decides what follows. A lookup that
 * fails is thrown and never answered as false.
 */
@Component
public class ReadTestsGetSessions {

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final AuthService authService;
    private final StudentSessionInstituteGroupMappingRepository enrolments;
    private final GuardianLinkCacheService guardianLinks;
    /** The institutes a person holds a role row in, as last read from auth-service. */
    private final Cache<String, Set<String>> roleInstitutes = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1)).maximumSize(20_000).build();
    /**
     * The live memberships found, each kept for two minutes: as long as the class list of a batch
     * is kept by the cache of the route. A membership that was not found is looked up again.
     */
    private final Cache<LiveMembership, Boolean> liveMemberships = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(2)).maximumSize(50_000).build();

    private record LiveMembership(String userId, String batchId) {
    }

    public ReadTestsGetSessions(InstituteAccessValidator validator, RecordInstituteResolver records,
                                AuthService authService, StudentSessionInstituteGroupMappingRepository enrolments,
                                GuardianLinkCacheService guardianLinks) {
        this.validator = validator;
        this.records = records;
        this.authService = authService;
        this.enrolments = enrolments;
        this.guardianLinks = guardianLinks;
    }

    /**
     * Staff of {@code instituteId} ({@link InstituteAccessValidator#isStaffOfInstitute}), or a
     * platform super admin. A principal that holds learner roles only is answered from the
     * principal, without the role lookup the validator would make for it.
     */
    public boolean staffOf(CustomUserDetails user, String instituteId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        return validator.isStaffPrincipal(user) && validator.isStaffOfInstitute(user, instituteId);
    }

    /**
     * Staff of the institute of the class with this session id, or a platform super admin. One
     * indexed statement, and none for a principal that is not staff anywhere. An id that names no
     * class leaves nothing to ask: the route answers it as it answers any unknown id. A class with
     * no institute on record has no staff.
     */
    public boolean staffOfLiveSession(CustomUserDetails user, String sessionId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        if (!validator.isStaffPrincipal(user)) {
            return false;
        }
        Map<String, Set<String>> found = records.institutesOf(InstituteRecord.LIVE_SESSION,
                sessionId == null ? List.of() : List.of(sessionId));
        if (found.isEmpty()) {
            return true;
        }
        return found.values().stream().flatMap(Set::stream)
                .anyMatch(institute -> validator.isStaffOfInstitute(user, institute));
    }

    /**
     * A member of {@code instituteId}, learner or staff, or a platform super admin. Read from the
     * principal when the request is made in that institute: the principal carries roles and the
     * {@code clientId} header names the institute (the test of
     * {@link InstituteAccessValidator#requireInstituteMember}, here as a boolean); otherwise from
     * the caller's own role rows, ACTIVE or INVITED: one auth-service call, kept for a minute.
     * With no institute to compare with there is nobody to tell apart.
     */
    public boolean memberOf(CustomUserDetails user, String instituteId) {
        if (validator.isPlatformSuperAdmin(user) || !StringUtils.hasText(instituteId)) {
            return true;
        }
        if (user == null) {
            return false;
        }
        boolean byThePrincipal = user.getAuthorities() != null && !user.getAuthorities().isEmpty()
                && instituteId.equals(validator.clientInstituteId());
        return byThePrincipal || roleInstitutesOf(user.getUserId()).contains(instituteId);
    }

    private Set<String> roleInstitutesOf(String userId) {
        if (!StringUtils.hasText(userId)) {
            return Set.of();
        }
        Set<String> own = roleInstitutes.getIfPresent(userId);
        if (own == null) {
            own = new LinkedHashSet<>();
            for (Map<String, String> row : authService.getRoleMembershipsStrict(userId)) {
                String status = row.get("status");
                if (("ACTIVE".equals(status) || "INVITED".equals(status)) && row.get("institute_id") != null) {
                    own.add(row.get("institute_id"));
                }
            }
            roleInstitutes.put(userId, own);
        }
        return own;
    }

    /**
     * The caller asks a learner list for their own classes (no person is named, or the person
     * named is the caller), or for those of a child linked to them (the PARENT role, then the
     * links auth-service holds, which {@link GuardianLinkCacheService} keeps for a minute), or is
     * staff of an institute the batch belongs to, or a platform super admin. No lookup for a
     * caller who asks for their own.
     */
    public boolean ownChildOrBatchStaff(CustomUserDetails user, String userId, String batchId) {
        if (!StringUtils.hasText(userId) || (user != null && userId.equals(user.getUserId()))) {
            return true;
        }
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        if (user != null && InstituteAccessValidator.hasAnyAuthority(user, "PARENT")) {
            List<UserDTO> children = guardianLinks.childrenOf(user.getUserId());
            if (children != null && children.stream().anyMatch(child -> child != null && userId.equals(child.getId()))) {
                return true;
            }
        }
        return staffOfBatch(user, batchId);
    }

    /**
     * For a learner list that names a batch: the person whose classes are asked for (the one
     * named, else the caller) holds a live membership in the batch, the rule of
     * {@link StudentSessionInstituteGroupMappingRepository#existsActiveMembership}; or the caller
     * is staff of an institute the batch belongs to, or a platform super admin. One indexed
     * lookup for a learner, and none while a membership found earlier is kept. A list that names
     * no batch has nothing to ask here.
     */
    public boolean inBatchOrBatchStaff(CustomUserDetails user, String userId, String batchId) {
        if (!StringUtils.hasText(batchId) || validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        String person = StringUtils.hasText(userId) ? userId : user == null ? null : user.getUserId();
        return holdsLiveMembership(person, batchId) || staffOfBatch(user, batchId);
    }

    /**
     * Staff of an institute the batch belongs to (a batch of a course linked to several
     * institutes belongs to each), or a platform super admin. One indexed statement, and none for
     * a principal that is not staff anywhere. An id that names no batch has no staff.
     */
    public boolean staffOfBatch(CustomUserDetails user, String batchId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        if (!StringUtils.hasText(batchId) || !validator.isStaffPrincipal(user)) {
            return false;
        }
        return institutesOfBatch(batchId).stream().anyMatch(institute -> validator.isStaffOfInstitute(user, institute));
    }

    /**
     * Whether the institute a learner list names is the one the list belongs to: an institute of
     * the batch asked for; or, when no batch is named or the batch has no institute on record,
     * one the person whose classes are asked for holds a live enrolment in. A platform super
     * admin may name any. One indexed statement.
     */
    public boolean namesInstituteOfBatchOrLearner(CustomUserDetails user, String instituteId, String userId,
                                                  String batchId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        if (StringUtils.hasText(batchId)) {
            Set<String> ofBatch = institutesOfBatch(batchId);
            if (!ofBatch.isEmpty()) {
                return ofBatch.contains(instituteId);
            }
        }
        String person = StringUtils.hasText(userId) ? userId : user == null ? null : user.getUserId();
        return StringUtils.hasText(person) && enrolments.existsActiveLearnerInInstitute(person, instituteId);
    }

    private Set<String> institutesOfBatch(String batchId) {
        Set<String> institutes = new LinkedHashSet<>();
        records.institutesOf(InstituteRecord.BATCH, List.of(batchId)).values().forEach(institutes::addAll);
        return institutes;
    }

    private boolean holdsLiveMembership(String userId, String batchId) {
        if (!StringUtils.hasText(userId)) {
            return false;
        }
        LiveMembership asked = new LiveMembership(userId, batchId);
        if (liveMemberships.getIfPresent(asked) != null) {
            return true;
        }
        boolean member = enrolments.existsActiveMembership(userId, List.of(batchId));
        if (member) {
            liveMemberships.put(asked, Boolean.TRUE);
        }
        return member;
    }
}
