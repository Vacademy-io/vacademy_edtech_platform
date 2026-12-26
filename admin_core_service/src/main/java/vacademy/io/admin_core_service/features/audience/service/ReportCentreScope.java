package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Whose centres a report may show. An institute ADMIN and staff tied to no centre see every
 * centre; staff assigned to centres see those centres only, the same people the Student Fees page
 * narrows. Read from the request's own principal, so a report built outside a request (a schedule)
 * is not narrowed.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportCentreScope {

    private static final String REQUEST_KEY = ReportCentreScope.class.getName() + ".centres.";

    private final CentreScopeGuard centreScopeGuard;
    private final NamedParameterJdbcTemplate jdbc;

    /** The centres the caller is limited to; null when not limited. Never an empty set. */
    @SuppressWarnings("unchecked")
    public Set<String> callerCentres(String instituteId, String callerUserId) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        Object principal = request == null ? null : request.getAttribute("user", RequestAttributes.SCOPE_REQUEST);
        if (!(principal instanceof CustomUserDetails user) || callerUserId == null
                || !callerUserId.equals(user.getUserId())) {
            return null;
        }
        // One report can ask several times (the team roll-up asks once per team).
        String key = REQUEST_KEY + instituteId + "." + callerUserId;
        if (request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof Optional<?> known) {
            return (Set<String>) known.orElse(null);
        }
        Set<String> centres = centreScopeGuard.centresOf(user, instituteId);
        request.setAttribute(key, Optional.ofNullable(centres), RequestAttributes.SCOPE_REQUEST);
        return centres;
    }

    /**
     * The {@code :centreCsv} to run with: what was asked for, cut down to the caller's own centres.
     * Asking only for other centres matches nothing. Null when nothing was asked for and the
     * caller is not limited.
     */
    public String centreCsv(String instituteId, String callerUserId, List<String> requested) {
        return csv(callerCentres(instituteId, callerUserId), requested);
    }

    static String csv(Set<String> own, List<String> requested) {
        CentreFilter asked = CentreFilter.of(requested);
        if (own != null) {
            List<String> allowed = own.stream().filter(asked::matches).toList();
            return allowed.isEmpty() ? CentreFilter.NO_MATCH : String.join(",", allowed);
        }
        if (asked.isOff()) {
            return null;
        }
        List<String> ids = new java.util.ArrayList<>(asked.idsOrNoMatch());
        if (asked.includesNoCentre()) {
            ids.add(CentreFilter.NO_CENTRE);
        }
        return String.join(",", ids);
    }

    /** Everyone who works in these centres. */
    public Set<String> staffOf(Collection<String> centreIds) {
        if (centreIds == null || centreIds.isEmpty()) {
            return Set.of();
        }
        return new LinkedHashSet<>(jdbc.queryForList("""
                SELECT DISTINCT f.user_id
                  FROM faculty_subject_package_session_mapping f
                 WHERE f.suborg_id IN (:centreIds) AND f.status = 'ACTIVE' AND f.user_id IS NOT NULL
                """, new MapSqlParameterSource("centreIds", centreIds), String.class));
    }
}
