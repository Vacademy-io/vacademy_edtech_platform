package vacademy.io.admin_core_service.features.audience.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;

import java.util.List;
import java.util.Optional;

@Repository
public interface LeadStatusRepository extends JpaRepository<LeadStatus, String> {

    List<LeadStatus> findByInstituteIdAndIsActiveTrueOrderByDisplayOrderAsc(String instituteId);

    List<LeadStatus> findByInstituteIdOrderByDisplayOrderAsc(String instituteId);

    List<LeadStatus> findByInstituteIdInAndIsActiveTrue(List<String> instituteIds);

    Optional<LeadStatus> findByInstituteIdAndStatusKey(String instituteId, String statusKey);

    Optional<LeadStatus> findByInstituteIdAndIsDefaultTrueAndIsActiveTrue(String instituteId);

    long countByInstituteId(String instituteId);

    /** Sub-statuses of a stage, active only. */
    List<LeadStatus> findByParentIdAndIsActiveTrueOrderByDisplayOrderAsc(String parentId);

    /** Sub-statuses of a stage, including deactivated ones. */
    List<LeadStatus> findByParentId(String parentId);

    long countByParentIdAndIsActiveTrue(String parentId);

    /**
     * The status row of the most recent active enquiry of a person in an institute, matched on
     * either user column. Feeds the side view, which shows the precise sub-status.
     */
    @Query(value = """
            SELECT ls.* FROM lead_status ls
            JOIN (
                SELECT ar.lead_status_id, ar.submitted_at FROM audience_response ar
                JOIN audience a ON a.id = ar.audience_id
                WHERE a.institute_id = :instituteId AND ar.user_id = :userId
                  AND ar.lead_status_id IS NOT NULL AND ar.audience_status = 'ACTIVE'
                UNION ALL
                SELECT ar.lead_status_id, ar.submitted_at FROM audience_response ar
                JOIN audience a ON a.id = ar.audience_id
                WHERE a.institute_id = :instituteId AND ar.student_user_id = :userId
                  AND ar.lead_status_id IS NOT NULL AND ar.audience_status = 'ACTIVE'
            ) latest ON latest.lead_status_id = ls.id
            ORDER BY latest.submitted_at DESC NULLS LAST
            LIMIT 1
            """, nativeQuery = true)
    Optional<LeadStatus> findLatestLeadStatusForUser(@Param("instituteId") String instituteId,
                                                     @Param("userId") String userId);

    /** Active (not soft-deleted) leads whose per-response status is this row. */
    @Query(value = """
            SELECT COUNT(*) FROM audience_response ar
            WHERE ar.lead_status_id = :statusId
              AND ar.audience_status = 'ACTIVE'
            """, nativeQuery = true)
    long countActiveLeadsOnStatus(@Param("statusId") String statusId);

    /**
     * Re-points the profile mirror after a status moves into or out of a terminal stage.
     * Only profiles still holding fromKey and belonging to someone with a lead on the moved
     * status change, so a profile set by enrolment or by another enquiry is left alone.
     * One IN sub-select per user column, never one OR inside a single sub-select, so each
     * side stays a hashed subplan.
     */
    @Modifying
    @Query(value = """
            UPDATE user_lead_profile ulp
               SET conversion_status = :toKey,
                   converted_at = CASE WHEN :toKey = 'CONVERTED' THEN COALESCE(ulp.converted_at, NOW()) ELSE NULL END,
                   updated_at = NOW()
             WHERE ulp.institute_id = :instituteId
               AND ulp.conversion_status = :fromKey
               AND (ulp.user_id IN (SELECT ar.user_id FROM audience_response ar
                                     JOIN audience a ON a.id = ar.audience_id
                                    WHERE a.institute_id = :instituteId
                                      AND ar.lead_status_id = :statusId
                                      AND ar.user_id IS NOT NULL)
                    OR ulp.user_id IN (SELECT ar.student_user_id FROM audience_response ar
                                        JOIN audience a ON a.id = ar.audience_id
                                       WHERE a.institute_id = :instituteId
                                         AND ar.lead_status_id = :statusId
                                         AND ar.student_user_id IS NOT NULL))
            """, nativeQuery = true)
    int repointProfileMirror(@Param("instituteId") String instituteId,
                             @Param("statusId") String statusId,
                             @Param("fromKey") String fromKey,
                             @Param("toKey") String toKey);
}
