package vacademy.io.admin_core_service.features.centre.service;

import jakarta.persistence.Query;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The optional centre filter every fee, payment, invoice and attendance list takes as
 * {@code sub_org_ids}.
 *
 * <p>Convention, the same on every route:
 * <ul>
 *   <li>absent, null or empty: no filter, the response is what it was before the filter existed;</li>
 *   <li>a list of centre (sub-organisation) ids: rows of those centres;</li>
 *   <li>the token {@value #NO_CENTRE} in the list: rows with no centre (head office). It can be
 *       combined with ids, e.g. {@code ["NONE", "<centre id>"]}.</li>
 * </ul>
 * It is AND-ed with the other filters of the route.
 */
public final class CentreFilter {

    /** Selects rows that belong to no centre. */
    public static final String NO_CENTRE = "NONE";

    /** Bound in place of an empty id list so {@code IN (:ids)} stays valid SQL; matches nothing. */
    public static final String NO_MATCH = "__no_centre_match__";

    private static final CentreFilter OFF = new CentreFilter(false, List.of(), false);

    private final boolean active;
    private final List<String> ids;
    private final boolean includeNone;

    private CentreFilter(boolean active, List<String> ids, boolean includeNone) {
        this.active = active;
        this.ids = ids;
        this.includeNone = includeNone;
    }

    public static CentreFilter of(Collection<String> subOrgIds) {
        if (subOrgIds == null) {
            return OFF;
        }
        Set<String> ids = new LinkedHashSet<>();
        boolean none = false;
        boolean any = false;
        for (String raw : subOrgIds) {
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            any = true;
            String id = raw.trim();
            if (NO_CENTRE.equalsIgnoreCase(id)) {
                none = true;
            } else {
                ids.add(id);
            }
        }
        return any ? new CentreFilter(true, new ArrayList<>(ids), none) : OFF;
    }

    /**
     * The {@code sub_org_ids} query parameter of the current HTTP request (repeated, or one
     * comma-separated value), or null when there is none or no request. For GET routes, read
     * here so their Java signatures stay as they were.
     */
    public static List<String> requestParam() {
        if (!(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof org.springframework.web.context.request.ServletRequestAttributes attributes)) {
            return null;
        }
        String[] values = attributes.getRequest().getParameterValues("sub_org_ids");
        if (values == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String value : values) {
            if (value == null) {
                continue;
            }
            for (String part : value.split(",")) {
                if (StringUtils.hasText(part)) {
                    out.add(part.trim());
                }
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** False when the request named no centre: the caller must then add nothing to its query. */
    public boolean isActive() {
        return active;
    }

    /** For {@code (:noCentreFilter = true OR ...)} guards in fixed SQL. */
    public boolean isOff() {
        return !active;
    }

    /** The ids to bind; never empty, so it is always a valid {@code IN} list. */
    public List<String> idsOrNoMatch() {
        return ids.isEmpty() ? List.of(NO_MATCH) : ids;
    }

    public boolean includesNoCentre() {
        return includeNone;
    }

    /** Whether a row of this centre (null = no centre) passes. */
    public boolean matches(String centreId) {
        if (!active) {
            return true;
        }
        return StringUtils.hasText(centreId) ? ids.contains(centreId) : includeNone;
    }

    /**
     * The predicate to append to dynamic SQL, starting with {@code AND}; empty when inactive.
     * Binds {@code :centreIds} (and nothing else), see {@link #bind}.
     */
    public String sql(String column) {
        if (!active) {
            return "";
        }
        return includeNone
                ? " AND (" + column + " IN (:centreIds) OR " + column + " IS NULL) "
                : " AND " + column + " IN (:centreIds) ";
    }

    public void bind(Query query) {
        if (active) {
            query.setParameter("centreIds", idsOrNoMatch());
        }
    }
}
