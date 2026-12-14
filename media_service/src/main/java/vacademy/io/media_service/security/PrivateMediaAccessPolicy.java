package vacademy.io.media_service.security;

import vacademy.io.media_service.entity.PrivateMediaAccess;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Decides whether a signed-in caller may receive a signed link for one private-bucket key.
 *
 * <ol>
 *   <li>Keys under a reserved folder ({@code eval-api/}) are never signed here.</li>
 *   <li>A platform super admin may read any other key.</li>
 *   <li>A key that carries an institute id (first path segment, or the second for
 *       {@code SUPPORT_ATTACHMENT/}) is readable by anyone holding a role in that institute.</li>
 *   <li>Otherwise the {@code private_media_access} rows for the key decide: the owner user,
 *       or a role in the row's institute (staff roles only, unless the row's audience is
 *       {@code MEMBERS}).</li>
 * </ol>
 */
public final class PrivateMediaAccessPolicy {

    /** Roles that do not count as institute staff. */
    private static final Set<String> NON_STAFF_ROLES = Set.of("STUDENT", "PARENT");

    private static final List<String> RESERVED_PREFIXES = List.of("eval-api/");

    public enum Reason {
        SUPER_ADMIN, INSTITUTE, OWNER, GRANT, RESERVED, NO_INSTITUTE_ROLE, NO_GRANT, NOT_SIGNED_IN;

        public boolean allowed() {
            return this == SUPER_ADMIN || this == INSTITUTE || this == OWNER || this == GRANT;
        }
    }

    /**
     * The caller as the signed token describes them.
     *
     * @param rolesByInstitute institute id (lower case) to role names (upper case)
     */
    public record Caller(String userId, boolean superAdmin, Map<String, Set<String>> rolesByInstitute) {
        public Caller {
            rolesByInstitute = rolesByInstitute == null ? Map.of() : rolesByInstitute;
        }

        boolean hasRoleIn(String instituteId) {
            return instituteId != null && rolesByInstitute.containsKey(instituteId.toLowerCase(Locale.ROOT));
        }

        boolean isStaffIn(String instituteId) {
            if (instituteId == null) {
                return false;
            }
            Set<String> roles = rolesByInstitute.get(instituteId.toLowerCase(Locale.ROOT));
            if (roles == null) {
                return false;
            }
            return roles.stream().anyMatch(r -> r != null && !NON_STAFF_ROLES.contains(r.trim().toUpperCase(Locale.ROOT)));
        }
    }

    private PrivateMediaAccessPolicy() {
    }

    public static boolean isReserved(String key) {
        return key != null && RESERVED_PREFIXES.stream().anyMatch(key::startsWith);
    }

    public static Reason decide(String key, Caller caller, Collection<PrivateMediaAccess> grants) {
        if (isReserved(key)) {
            return Reason.RESERVED;
        }
        if (caller == null || caller.userId() == null || caller.userId().isBlank()) {
            return Reason.NOT_SIGNED_IN;
        }
        if (caller.superAdmin()) {
            return Reason.SUPER_ADMIN;
        }
        String institute = PrivateMediaKey.instituteOf(key);
        if (institute != null) {
            return caller.hasRoleIn(institute) ? Reason.INSTITUTE : Reason.NO_INSTITUTE_ROLE;
        }
        if (grants != null) {
            for (PrivateMediaAccess g : grants) {
                if (g == null || !Objects.equals(key, g.getObjectKey())) {
                    continue;
                }
                if (g.getOwnerUserId() != null && g.getOwnerUserId().equals(caller.userId())) {
                    return Reason.OWNER;
                }
                boolean members = PrivateMediaAccess.AUDIENCE_MEMBERS.equalsIgnoreCase(
                        g.getAudience() == null ? "" : g.getAudience().trim());
                if (members ? caller.hasRoleIn(g.getInstituteId()) : caller.isStaffIn(g.getInstituteId())) {
                    return Reason.GRANT;
                }
            }
        }
        return Reason.NO_GRANT;
    }
}
