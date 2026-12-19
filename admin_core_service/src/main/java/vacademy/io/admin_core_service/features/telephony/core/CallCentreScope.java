package vacademy.io.admin_core_service.features.telephony.core;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.audience.service.ReportCentreScope;
import vacademy.io.admin_core_service.features.counsellor_workbench.service.CounsellorScopeService;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Keeps centre staff to the calls of their own centres, on the Calls page and wherever one call is
 * opened by id. Who is limited is decided by {@link ReportCentreScope}, as for the reports: staff
 * assigned to centres who are not an institute admin.
 *
 * <p>A call is theirs when someone of their centres made or took it, when its lead is assigned to
 * someone of their centres or sits in one of their lead lists, or when the person is a student of
 * their centres. An incoming call nobody took, from a number nobody knows, stays visible to every
 * centre, so that someone calls back.
 *
 * <p>A counsellor who is already limited to their own reporting line also keeps calls that belong
 * to no centre at all (the shared pool of leads).
 */
@Component
@RequiredArgsConstructor
public class CallCentreScope {

    static final String REFUSED = "Access denied: this call belongs to another centre";

    /** {@code staffCsv} and {@code centreCsv} are never empty. */
    public record Limit(String centreCsv, String staffCsv, boolean keepsCallsOfNoCentre) {
        void bind(MapSqlParameterSource params) {
            params.addValue("callCentres", centreCsv)
                    .addValue("callStaff", staffCsv)
                    .addValue("callNoCentre", keepsCallsOfNoCentre);
        }
    }

    private static final String LEAD_OF_CALL = """
            SELECT 1
              FROM audience_response cr
              JOIN audience ca ON ca.id = cr.audience_id AND ca.institute_id = tcl.institute_id
              LEFT JOIN LATERAL (SELECT l.user_id FROM linked_users l
                                  WHERE l.source = 'ENQUIRY' AND l.source_id = cr.enquiry_id
                                  ORDER BY l.created_at DESC LIMIT 1) cl ON TRUE
             WHERE\s""";

    private static final String WORKS_IN_A_CENTRE = """
            EXISTS (SELECT 1 FROM faculty_subject_package_session_mapping cf
                      JOIN institute_suborg cs ON cs.suborg_id = cf.suborg_id AND cs.institute_id = tcl.institute_id
                     WHERE cf.status = 'ACTIVE' AND cf.user_id = %s)
            """;

    private static final String STUDENT_CENTRE = """
            SELECT 1
              FROM student_session_institute_group_mapping cm
              LEFT JOIN user_plan cup ON cup.id = cm.user_plan_id
              LEFT JOIN enroll_invite cei ON cei.id = cup.enroll_invite_id
             WHERE cm.user_id = tcl.user_id AND cm.institute_id = tcl.institute_id AND cm.status = 'ACTIVE'
               AND COALESCE(cm.sub_org_id, cei.sub_org_id, cup.sub_org_id)\s""";

    /** One lead may be named by the call; a call that names none is matched by its person. */
    private static String leadWhere(String test) {
        return "(EXISTS (" + LEAD_OF_CALL + "cr.id = tcl.response_id AND (" + test + "))"
                + " OR (tcl.response_id IS NULL AND EXISTS (" + LEAD_OF_CALL + "cr.user_id = tcl.user_id AND (" + test + "))))";
    }

    private static String ownerWhere(String test) {
        return "EXISTS (SELECT 1 FROM user_lead_profile cp WHERE cp.user_id = tcl.user_id"
                + " AND cp.institute_id = tcl.institute_id AND " + test + ")";
    }

    private static final String IN_STAFF = " = ANY(STRING_TO_ARRAY(:callStaff, ','))";
    private static final String IN_CENTRES = " = ANY(STRING_TO_ARRAY(:callCentres, ','))";

    /** True for the calls a limited caller may see. Reads {@code telephony_call_log tcl}. */
    static final String OWN_CALL = "(tcl.counsellor_user_id" + IN_STAFF
            + " OR " + ownerWhere("cp.assigned_counselor_id" + IN_STAFF)
            + " OR " + leadWhere("ca.sub_org_id" + IN_CENTRES + " OR cl.user_id" + IN_STAFF)
            + " OR EXISTS (" + STUDENT_CENTRE + IN_CENTRES + ")"
            + " OR (tcl.direction = 'INBOUND' AND tcl.counsellor_user_id IS NULL"
            + "     AND COALESCE(tcl.user_id, 'UNKNOWN') = 'UNKNOWN' AND tcl.response_id IS NULL)"
            + " OR (:callNoCentre"
            + "     AND NOT " + WORKS_IN_A_CENTRE.formatted("tcl.counsellor_user_id")
            + "     AND NOT " + ownerWhere(WORKS_IN_A_CENTRE.formatted("cp.assigned_counselor_id"))
            + "     AND NOT " + leadWhere("NULLIF(TRIM(ca.sub_org_id), '') IS NOT NULL OR "
                    + WORKS_IN_A_CENTRE.formatted("cl.user_id"))
            + "     AND NOT EXISTS (" + STUDENT_CENTRE + " IS NOT NULL)))";

    private final ReportCentreScope centreScope;
    private final CounsellorScopeService counsellorScopeService;
    private final NamedParameterJdbcTemplate jdbc;

    /** The caller's limit; empty when they are not limited to centres. */
    public Optional<Limit> of(String instituteId, String callerUserId) {
        Set<String> centres = centreScope.callerCentres(instituteId, callerUserId);
        if (centres == null) {
            return Optional.empty();
        }
        Set<String> staff = new LinkedHashSet<>(centreScope.staffOf(centres));
        staff.add(callerUserId);
        boolean ownLineOnly = counsellorScopeService.isScopedCaller(instituteId, callerUserId);
        if (ownLineOnly) {
            staff.addAll(counsellorScopeService.scopedCounsellorUserIds(instituteId, callerUserId));
        }
        return Optional.of(new Limit(String.join(",", centres), String.join(",", staff), ownLineOnly));
    }

    /** Refuses a call of another centre. An unknown call passes: the route's own lookup answers. */
    public void requireCall(String instituteId, String callerUserId, String callLogId) {
        if (callLogId != null && !hidden(instituteId, callerUserId, List.of(callLogId)).isEmpty()) {
            throw new ForbiddenException(REFUSED);
        }
    }

    /** Those of these calls that the caller may not see. */
    public Set<String> hidden(String instituteId, String callerUserId, Collection<String> callLogIds) {
        if (callLogIds == null || callLogIds.isEmpty()) {
            return Set.of();
        }
        Limit limit = of(instituteId, callerUserId).orElse(null);
        if (limit == null) {
            return Set.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource("ids", callLogIds);
        limit.bind(params);
        return new HashSet<>(jdbc.queryForList("SELECT tcl.id FROM telephony_call_log tcl WHERE tcl.id IN (:ids)"
                + " AND " + OWN_CALL + " IS NOT TRUE", params, String.class));
    }

    /** Ids of one person's calls, or of one counsellor's, that a limited caller may see; newest first. */
    public Page<String> history(Limit limit, String instituteId, String userId, String counsellorUserId,
                                Pageable page) {
        MapSqlParameterSource params = new MapSqlParameterSource("instituteId", instituteId)
                .addValue("who", counsellorUserId != null ? counsellorUserId : userId)
                .addValue("limit", page.getPageSize()).addValue("offset", page.getOffset());
        limit.bind(params);
        String from = " FROM telephony_call_log tcl WHERE tcl.institute_id = :instituteId AND "
                + (counsellorUserId != null ? "tcl.counsellor_user_id" : "tcl.user_id") + " = :who AND " + OWN_CALL;
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + from, params, Long.class);
        List<String> ids = jdbc.queryForList("SELECT tcl.id" + from
                + " ORDER BY tcl.created_at DESC LIMIT :limit OFFSET :offset", params, String.class);
        return new PageImpl<>(ids, page, total == null ? 0 : total);
    }
}
