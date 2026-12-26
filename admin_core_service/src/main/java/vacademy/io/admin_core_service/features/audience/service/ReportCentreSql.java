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

    private static final String CENTRE_OF_LIST_ELSE_COUNSELLOR = """
            COALESCE(NULLIF(TRIM(a.sub_org_id), ''),
                (SELECT CASE WHEN COUNT(DISTINCT cf.suborg_id) = 1 THEN MIN(cf.suborg_id) END
                   FROM faculty_subject_package_session_mapping cf
                  WHERE cf.user_id =\s""";

    private static final String CENTRE_IS_OF_THIS_INSTITUTE = """

                    AND cf.status = 'ACTIVE'
                    AND cf.suborg_id IS NOT NULL
                    AND EXISTS (SELECT 1 FROM institute_suborg cs
                                 WHERE cs.suborg_id = cf.suborg_id AND cs.institute_id = a.institute_id)))
            """;

    public static final String LEAD_CENTRE = CENTRE_OF_LIST_ELSE_COUNSELLOR
            + "COALESCE(lu.user_id, ulp.assigned_counselor_id)" + CENTRE_IS_OF_THIS_INSTITUTE;

    /**
     * {@link #LEAD_CENTRE} for a query that has only {@code audience_response ar} and
     * {@code audience a}: it finds the lead's counsellor itself (the enquiry's linked counsellor,
     * else the lead profile's).
     */
    public static final String LEAD_CENTRE_OF_RESPONSE = CENTRE_OF_LIST_ELSE_COUNSELLOR + """
            COALESCE((SELECT clu.user_id FROM linked_users clu
                       WHERE clu.source = 'ENQUIRY' AND clu.source_id = ar.enquiry_id
                       ORDER BY clu.created_at DESC LIMIT 1),
                     (SELECT cup.assigned_counselor_id FROM user_lead_profile cup
                       WHERE cup.user_id = ar.user_id AND cup.institute_id = a.institute_id LIMIT 1))"""
            + CENTRE_IS_OF_THIS_INSTITUTE;

    /** Keeps the leads of the asked centres; everything when {@code :centreCsv} is null. */
    public static final String LEAD_IN_CENTRE = " AND (:centreCsv IS NULL OR COALESCE(" + LEAD_CENTRE + ", '"
            + CentreFilter.NO_CENTRE + "') = ANY(STRING_TO_ARRAY(:centreCsv, ','))) ";
}
