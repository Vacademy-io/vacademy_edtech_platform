package vacademy.io.admin_core_service.features.audience.service;

import vacademy.io.admin_core_service.features.centre.service.CentreFilter;

/**
 * How the reports decide which centre (sub-org) a lead belongs to: the centre its lead list is set
 * to, else the centre of the counsellor it is assigned to, else none (head office). A counsellor
 * who works in several centres does not say which one, so such a lead counts as head office.
 *
 * <p>Reads the aliases every lead query shares: {@code audience a}, the {@code linked_users}
 * lateral {@code lu} and {@code user_lead_profile ulp}. The filter is one nullable CSV parameter,
 * {@code :centreCsv}, like {@code :scopeCsv}: null asks for nothing, and the id
 * {@link CentreFilter#NO_CENTRE} in it selects the leads of no centre.
 */
public final class ReportCentreSql {

    private ReportCentreSql() {
    }

    public static final String LEAD_CENTRE = """
            COALESCE(NULLIF(TRIM(a.sub_org_id), ''),
                (SELECT CASE WHEN COUNT(DISTINCT cf.suborg_id) = 1 THEN MIN(cf.suborg_id) END
                   FROM faculty_subject_package_session_mapping cf
                  WHERE cf.user_id = COALESCE(lu.user_id, ulp.assigned_counselor_id)
                    AND cf.status = 'ACTIVE'
                    AND cf.suborg_id IS NOT NULL
                    AND EXISTS (SELECT 1 FROM institute_suborg cs
                                 WHERE cs.suborg_id = cf.suborg_id AND cs.institute_id = a.institute_id)))
            """;

    /** Keeps the leads of the asked centres; everything when {@code :centreCsv} is null. */
    public static final String LEAD_IN_CENTRE = " AND (:centreCsv IS NULL OR COALESCE(" + LEAD_CENTRE + ", '"
            + CentreFilter.NO_CENTRE + "') = ANY(STRING_TO_ARRAY(:centreCsv, ','))) ";
}
