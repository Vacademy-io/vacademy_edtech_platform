package vacademy.io.admin_core_service.features.engagement.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;

import java.util.List;

/**
 * Member lookups the reply path needs beyond auto-reply candidates. Kept apart from
 * EngagementMemberRepository so the reply path can grow its own queries.
 */
public interface EngagementReplyMemberQueries extends Repository<EngagementMember, String> {

    /** A member of a live engine reached at this phone, whatever the engine's auto-reply setting. */
    interface LiveMember {
        String getMemberId();
        String getEngineId();
        Integer getCadenceHours();
        String getUserId();
        String getAudienceResponseId();
        String getMemberStatus();
    }

    /**
     * Every ACTIVE or PAUSED member of a live (ACTIVE or DRY_RUN) engine of the institute whose
     * learner or lead phone matches these last 10 digits. Unlike findAutoReplyCandidates this ignores
     * auto-reply, the kill switch and the holdout flag: it serves requests to stop, which must be
     * honoured on every engine. Admin engines come before the system AI-call engine, then the most
     * recently engaged first, so a note lands on the engine the person most plausibly answered.
     */
    @Query(value = """
            SELECT m.id AS memberId, m.engine_id AS engineId, e.cadence_hours AS cadenceHours,
                   m.user_id AS userId, m.audience_response_id AS audienceResponseId, m.status AS memberStatus
            FROM engagement_member m
            JOIN engagement_engine e ON e.id = m.engine_id
            WHERE m.institute_id = :instituteId AND m.status IN ('ACTIVE', 'PAUSED')
              AND e.status IN ('ACTIVE', 'DRY_RUN')
              AND (
                   m.user_id IN (
                       SELECT s.user_id FROM student s
                       WHERE RIGHT(regexp_replace(COALESCE(s.mobile_number,''),'[^0-9]','','g'),10) = :phone10)
                OR m.audience_response_id IN (
                       SELECT ar.id FROM audience_response ar
                       WHERE RIGHT(regexp_replace(COALESCE(ar.parent_mobile,''),'[^0-9]','','g'),10) = :phone10)
              )
            ORDER BY CASE WHEN e.created_by = 'SYSTEM_AI_CALL' THEN 1 ELSE 0 END,
                     m.last_decided_at DESC NULLS LAST
            """, nativeQuery = true)
    List<LiveMember> findLiveMembersByPhone(@Param("instituteId") String instituteId,
                                            @Param("phone10") String phone10);

    /**
     * {@link #findLiveMembersByPhone} for an email reply: members whose learner or lead email is
     * this address (callers pass it lowercased). Same order and the same disregard of auto-reply.
     */
    @Query(value = """
            SELECT m.id AS memberId, m.engine_id AS engineId, e.cadence_hours AS cadenceHours,
                   m.user_id AS userId, m.audience_response_id AS audienceResponseId, m.status AS memberStatus
            FROM engagement_member m
            JOIN engagement_engine e ON e.id = m.engine_id
            WHERE m.institute_id = :instituteId AND m.status IN ('ACTIVE', 'PAUSED')
              AND e.status IN ('ACTIVE', 'DRY_RUN')
              AND (
                   m.user_id IN (
                       SELECT s.user_id FROM student s WHERE LOWER(TRIM(s.email)) = :email)
                OR m.audience_response_id IN (
                       SELECT ar.id FROM audience_response ar WHERE LOWER(TRIM(ar.parent_email)) = :email)
              )
            ORDER BY CASE WHEN e.created_by = 'SYSTEM_AI_CALL' THEN 1 ELSE 0 END,
                     m.last_decided_at DESC NULLS LAST
            """, nativeQuery = true)
    List<LiveMember> findLiveMembersByEmail(@Param("instituteId") String instituteId,
                                            @Param("email") String email);

    /**
     * D4: the live member an engine email was sent to, from that email's action. A reply from another
     * address (a colleague, a personal mailbox) still reaches the conversation it answers.
     */
    @Query(value = """
            SELECT m.id AS memberId, m.engine_id AS engineId, e.cadence_hours AS cadenceHours,
                   m.user_id AS userId, m.audience_response_id AS audienceResponseId, m.status AS memberStatus
            FROM engagement_action a
            JOIN engagement_member m ON m.id = a.member_id
            JOIN engagement_engine e ON e.id = m.engine_id
            WHERE a.id = :actionId AND a.institute_id = :instituteId
              AND m.status IN ('ACTIVE', 'PAUSED') AND e.status IN ('ACTIVE', 'DRY_RUN')
            """, nativeQuery = true)
    List<LiveMember> findLiveMemberOfAction(@Param("instituteId") String instituteId,
                                            @Param("actionId") String actionId);

    /**
     * Holdout members (the control group, never messaged first) of a live engine reached at this phone
     * (X6). Starts from the few holdout rows, so it does not scan the phone of every lead.
     */
    @Query(value = """
            SELECT DISTINCT m.id AS memberId, m.engine_id AS engineId, e.cadence_hours AS cadenceHours,
                   m.user_id AS userId, m.audience_response_id AS audienceResponseId, m.status AS memberStatus
            FROM engagement_member m
            JOIN engagement_engine e ON e.id = m.engine_id
            LEFT JOIN audience_response ar ON ar.id = m.audience_response_id
            LEFT JOIN student s ON s.user_id = m.user_id
            WHERE m.institute_id = :instituteId AND m.status IN ('ACTIVE', 'PAUSED')
              AND m.is_holdout = true
              AND e.status IN ('ACTIVE', 'DRY_RUN')
              AND (RIGHT(regexp_replace(COALESCE(ar.parent_mobile,''),'[^0-9]','','g'),10) = :phone10
                   OR RIGHT(regexp_replace(COALESCE(s.mobile_number,''),'[^0-9]','','g'),10) = :phone10)
            """, nativeQuery = true)
    List<LiveMember> findLiveHoldoutMembersByPhone(@Param("instituteId") String instituteId,
                                                   @Param("phone10") String phone10);

    /**
     * A lead row of this phone that sits in a list an engine hands interested leads to, with its
     * counsellor, as [response_id, audience_id, assigned_counselor_id, parent_name]. Only the
     * interested lists are read, so it does not scan every lead (O4).
     */
    @Query(value = """
            SELECT ar.id, ar.audience_id, ulp.assigned_counselor_id, ar.parent_name
            FROM audience_response ar
            LEFT JOIN user_lead_profile ulp ON ulp.user_id = ar.user_id AND ulp.institute_id = :instituteId
            WHERE ar.audience_id IN (SELECT e.channels ->> 'interestedListId' FROM engagement_engine e
                                      WHERE e.institute_id = :instituteId
                                        AND e.status NOT IN ('ARCHIVED', 'DRAFT')
                                        AND COALESCE(e.channels ->> 'interestedListId', '') <> '')
              AND ar.audience_status = 'ACTIVE'
              AND RIGHT(regexp_replace(COALESCE(ar.parent_mobile,''),'[^0-9]','','g'),10) = :phone10
            ORDER BY ar.updated_at DESC NULLS LAST
            LIMIT 1
            """, nativeQuery = true)
    List<Object[]> findHandedOverLeadByPhone(@Param("instituteId") String instituteId,
                                             @Param("phone10") String phone10);

    /** {@link #findHandedOverLeadByPhone} by the email of the lead (callers pass it lowercased). */
    @Query(value = """
            SELECT ar.id, ar.audience_id, ulp.assigned_counselor_id, ar.parent_name
            FROM audience_response ar
            LEFT JOIN user_lead_profile ulp ON ulp.user_id = ar.user_id AND ulp.institute_id = :instituteId
            WHERE ar.audience_id IN (SELECT e.channels ->> 'interestedListId' FROM engagement_engine e
                                      WHERE e.institute_id = :instituteId
                                        AND e.status NOT IN ('ARCHIVED', 'DRAFT')
                                        AND COALESCE(e.channels ->> 'interestedListId', '') <> '')
              AND ar.audience_status = 'ACTIVE'
              AND LOWER(TRIM(ar.parent_email)) = :email
            ORDER BY ar.updated_at DESC NULLS LAST
            LIMIT 1
            """, nativeQuery = true)
    List<Object[]> findHandedOverLeadByEmail(@Param("instituteId") String instituteId,
                                             @Param("email") String email);

    /** Of these inbound message ids, the ones a sweep already handled (engagement_handled_reply). */
    @Query(value = """
            SELECT wamid FROM engagement_handled_reply
             WHERE institute_id = :instituteId AND wamid IN (:wamids)
            """, nativeQuery = true)
    List<String> handledWamids(@Param("instituteId") String instituteId, @Param("wamids") List<String> wamids);

    /**
     * This lead's active members in the engines that call with this agent. One institute can sell
     * several products through different engines: what a person said to one agent is about that
     * engine only. Pass "" for a missing id: a null would bind untyped.
     */
    @Query(value = """
            SELECT m.id AS memberId, m.engine_id AS engineId, e.cadence_hours AS cadenceHours,
                   m.user_id AS userId, m.audience_response_id AS audienceResponseId, m.status AS memberStatus
            FROM engagement_member m
            JOIN engagement_engine e ON e.id = m.engine_id
            WHERE m.institute_id = :instituteId AND m.status = 'ACTIVE'
              AND e.status IN ('ACTIVE', 'DRY_RUN')
              AND (m.audience_response_id = :responseId OR m.user_id = :userId)
              AND jsonb_exists(e.channels->'AI_CALL'->'agentPool', :agentId)
            ORDER BY m.last_decided_at DESC NULLS LAST
            """, nativeQuery = true)
    List<LiveMember> findLiveMembersOfLeadForAgent(@Param("instituteId") String instituteId,
                                                   @Param("responseId") String responseId,
                                                   @Param("userId") String userId,
                                                   @Param("agentId") String agentId);

    /**
     * {@link #findLiveMembersOfLeadForAgent} in any engine of the institute, whatever agent it calls
     * with: interest on a call belongs to the lead (S2). Admin engines before the system AI-call engine.
     */
    @Query(value = """
            SELECT m.id AS memberId, m.engine_id AS engineId, e.cadence_hours AS cadenceHours,
                   m.user_id AS userId, m.audience_response_id AS audienceResponseId, m.status AS memberStatus
            FROM engagement_member m
            JOIN engagement_engine e ON e.id = m.engine_id
            WHERE m.institute_id = :instituteId AND m.status = 'ACTIVE'
              AND e.status IN ('ACTIVE', 'DRY_RUN', 'PAUSED')
              AND (m.audience_response_id = :responseId OR m.user_id = :userId)
            ORDER BY CASE WHEN e.created_by = 'SYSTEM_AI_CALL' THEN 1 ELSE 0 END,
                     m.last_decided_at DESC NULLS LAST
            """, nativeQuery = true)
    List<LiveMember> findLiveMembersOfLead(@Param("instituteId") String instituteId,
                                           @Param("responseId") String responseId,
                                           @Param("userId") String userId);

    /**
     * The member row (any status) of this lead row in an engine that hands interested leads to a list,
     * most recent first: the engine that worked the lead, for a hand-over once no engine holds it (S2).
     * As [member_id, engine_id].
     */
    @Query(value = """
            SELECT m.id, m.engine_id
            FROM engagement_member m
            JOIN engagement_engine e ON e.id = m.engine_id
            WHERE m.institute_id = :instituteId AND m.audience_response_id = :responseId
              AND COALESCE(e.channels ->> 'interestedListId', '') <> ''
              AND e.status NOT IN ('ARCHIVED', 'DRAFT')
            ORDER BY m.updated_at DESC NULLS LAST
            LIMIT 1
            """, nativeQuery = true)
    List<Object[]> lastMemberInHandingEngine(@Param("instituteId") String instituteId,
                                             @Param("responseId") String responseId);
}
