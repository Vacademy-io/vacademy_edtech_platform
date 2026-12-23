package vacademy.io.admin_core_service.core.security;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Tests for {@link ReadRule}: whether the caller is staff, or a member, of an institute a record
 * belongs to, and whether a record is about the caller. Each only answers: none refuses and none
 * writes a line. A lookup that fails is thrown on, so that the rule refuses nobody for it.
 *
 * <p>A caller's roles are those of the institute the request is made in (the {@code clientId}
 * header), so that is the one institute a caller can be staff or a member of here. A platform
 * super admin passes every test.
 */
@Component
public class ReadTestsD {

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final GuardianLinkCacheService guardianLinks;

    public ReadTestsD(InstituteAccessValidator validator, RecordInstituteResolver records,
                      GuardianLinkCacheService guardianLinks) {
        this.validator = validator;
        this.records = records;
        this.guardianLinks = guardianLinks;
    }

    /**
     * Staff of an institute the record belongs to. A record without an institute, and an id that
     * names no record, have no staff. One statement, and none for a caller who is not staff of the
     * institute the request is made in.
     */
    public boolean staffOf(CustomUserDetails user, InstituteRecord kind, String recordId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        String own = validator.clientInstituteId();
        return isStaffOf(user, own) && institutesOf(kind, recordId).contains(own);
    }

    /**
     * Staff of the institute a lead (a form response) belongs to: that of its list, or for the lead
     * of an application that of the application's stage. One statement, and none for a caller who
     * is not staff of the institute the request is made in.
     */
    public boolean staffOfLead(CustomUserDetails user, String leadId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        String own = validator.clientInstituteId();
        return isStaffOf(user, own) && StringUtils.hasText(leadId)
                && records.institutesByLead(List.of(leadId)).containsValue(own);
    }

    /**
     * Of these leads, those of the institute the request is made in, for a caller who is staff
     * there; none for anyone else. One statement, and none for a caller who is not staff there.
     */
    public Set<String> leadsOfStaffInstitute(CustomUserDetails user, Collection<String> leadIds) {
        Set<String> found = new LinkedHashSet<>();
        String own = validator.clientInstituteId();
        if (leadIds == null || leadIds.isEmpty() || !isStaffOf(user, own)) {
            return found;
        }
        records.institutesByLead(leadIds).forEach((lead, institute) -> {
            if (own.equals(institute)) {
                found.add(lead);
            }
        });
        return found;
    }

    /**
     * Holds a role in an institute the record belongs to: a learner, a parent or staff there. One
     * statement, and none for a caller without a role in the institute the request is made in.
     */
    public boolean memberOf(CustomUserDetails user, InstituteRecord kind, String recordId) {
        if (validator.isPlatformSuperAdmin(user)) {
            return true;
        }
        String own = validator.clientInstituteId();
        return holdsRoleIn(user, own) && institutesOf(kind, recordId).contains(own);
    }

    /** Staff of the institute the request is made in. No statement. */
    public boolean staffHere(CustomUserDetails user) {
        return validator.isPlatformSuperAdmin(user) || isStaffOf(user, validator.clientInstituteId());
    }

    /**
     * For a record of the institute the request is made in: the caller is one of the accounts the
     * record is about, or staff of that institute, or a guardian linked to one of those accounts.
     * Asked in that order, so an account of the record costs no lookup; the guardian link is read
     * from the accounts service, which keeps a link it has found for a while.
     */
    public boolean accountStaffOrGuardian(CustomUserDetails user, String... accountIds) {
        Set<String> accounts = new LinkedHashSet<>();
        if (accountIds != null) {
            for (String id : accountIds) {
                if (StringUtils.hasText(id)) {
                    accounts.add(id);
                }
            }
        }
        String caller = user == null ? null : user.getUserId();
        if (StringUtils.hasText(caller) && accounts.contains(caller)) {
            return true;
        }
        if (staffHere(user)) {
            return true;
        }
        if (!StringUtils.hasText(caller) || accounts.isEmpty()) {
            return false;
        }
        List<UserDTO> children = guardianLinks.childrenOf(caller);
        return children != null && children.stream().anyMatch(child -> child != null && accounts.contains(child.getId()));
    }

    private boolean isStaffOf(CustomUserDetails user, String instituteId) {
        return StringUtils.hasText(instituteId) && validator.isStaffOfInstitute(user, instituteId);
    }

    /** The membership test of the validator as an answer: roles are loaded for the header's institute only. */
    private static boolean holdsRoleIn(CustomUserDetails user, String instituteId) {
        return user != null && StringUtils.hasText(instituteId)
                && user.getAuthorities() != null && !user.getAuthorities().isEmpty();
    }

    private Set<String> institutesOf(InstituteRecord kind, String recordId) {
        Set<String> found = new LinkedHashSet<>();
        if (StringUtils.hasText(recordId)) {
            records.institutesOf(kind, List.of(recordId)).values().forEach(found::addAll);
        }
        return found;
    }
}
