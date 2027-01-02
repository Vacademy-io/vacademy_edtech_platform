package vacademy.io.auth_service.feature.user.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.common.auth.entity.UserRole;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * Read-only view of a user's role rows as (institute, role name, status) triples, without
 * loading the eager User / Role / permission graph a UserRole entity drags in.
 */
@org.springframework.stereotype.Repository
public interface UserInstituteRoleRepository extends Repository<UserRole, String> {

    interface InstituteRoleRow {
        String getInstituteId();

        String getRoleName();

        String getStatus();
    }

    @Query("""
                SELECT ur.instituteId AS instituteId, r.name AS roleName, ur.status AS status
                FROM UserRole ur
                JOIN ur.role r
                WHERE ur.user.id = :userId
                  AND ur.instituteId IS NOT NULL
            """)
    List<InstituteRoleRow> findInstituteRolesByUserId(@Param("userId") String userId);

    interface InstituteRoleIdRow extends InstituteRoleRow {
        String getRoleId();

        /** When the role row was created, UTC like every timestamp the database fills in. */
        LocalDateTime getCreatedAt();
    }

    /** Same rows as {@link #findInstituteRolesByUserId}, each with the id of its role. */
    @Query("""
                SELECT ur.instituteId AS instituteId, r.id AS roleId, r.name AS roleName, ur.status AS status,
                       ur.createdAt AS createdAt
                FROM UserRole ur
                JOIN ur.role r
                WHERE ur.user.id = :userId
                  AND ur.instituteId IS NOT NULL
            """)
    List<InstituteRoleIdRow> findInstituteRoleIdsByUserId(@Param("userId") String userId);

    /** A role a person holds, with its id: a custom role is told apart by it, not by its name. */
    interface HeldRole {
        String getInstituteId();

        String getRoleId();

        String getRoleName();
    }

    /** The roles of this person, in every institute, whose row has one of these statuses. */
    @Query("""
                SELECT ur.instituteId AS instituteId, r.id AS roleId, r.name AS roleName
                FROM UserRole ur
                JOIN ur.role r
                WHERE ur.user.id = :userId
                  AND ur.status IN :statuses
                  AND ur.instituteId IS NOT NULL
            """)
    List<HeldRole> findHeldRoles(@Param("userId") String userId, @Param("statuses") Collection<String> statuses);

    /** One user_role row, with whose it is: for batch lookups and for validating row ids from a request. */
    interface UserRoleRow extends InstituteRoleRow {
        String getId();

        String getUserId();
    }

    /** Same rows as {@link #findInstituteRolesByUserId} for many users in one query. */
    @Query("""
                SELECT ur.id AS id, ur.user.id AS userId, ur.instituteId AS instituteId,
                       r.name AS roleName, ur.status AS status
                FROM UserRole ur
                JOIN ur.role r
                WHERE ur.user.id IN :userIds
                  AND ur.instituteId IS NOT NULL
            """)
    List<UserRoleRow> findInstituteRolesByUserIds(@Param("userIds") Collection<String> userIds);

    /** The user_role rows with these ids (institute may be null for a legacy global row). */
    @Query("""
                SELECT ur.id AS id, ur.user.id AS userId, ur.instituteId AS instituteId,
                       r.name AS roleName, ur.status AS status
                FROM UserRole ur
                JOIN ur.role r
                WHERE ur.id IN :ids
            """)
    List<UserRoleRow> findRowsByIds(@Param("ids") Collection<String> ids);

    /** When a role row was created and last changed, for telling which institute a person joined first. */
    interface RoleRowTime {
        String getUserId();

        String getInstituteId();

        String getStatus();

        LocalDateTime getCreatedAt();

        LocalDateTime getUpdatedAt();
    }

    /**
     * Every institute role row of these users, of any status, with its two times, in one query
     * (user_role is indexed by user_id).
     */
    @Query("""
                SELECT ur.user.id AS userId, ur.instituteId AS instituteId, ur.status AS status,
                       ur.createdAt AS createdAt, ur.updatedAt AS updatedAt
                FROM UserRole ur
                WHERE ur.user.id IN :userIds
                  AND ur.instituteId IS NOT NULL
            """)
    List<RoleRowTime> findRoleRowTimesByUserIds(@Param("userIds") Collection<String> userIds);
}
