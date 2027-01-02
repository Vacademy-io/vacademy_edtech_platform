package vacademy.io.admin_core_service.features.audience.service;

import vacademy.io.admin_core_service.features.centre.service.CentreFilter;

/**
 * Which leads the duplicate check looks at, as one WHERE fragment shared by every dedup query.
 * Reads the aliases {@code audience_response ar} and {@code audience a}, and two nullable CSV
 * parameters:
 *
 * <ul>
 *   <li>{@code :centreCsv} blank (every scope except "same centre"): the lead lists in
 *       {@code :audienceIdsCsv}, or every list of the institute when that is blank too.</li>
 *   <li>{@code :centreCsv} set ("same centre"): a lead in one of the lists in
 *       {@code :audienceIdsCsv} (the list being submitted to), or a lead whose centre is one of
 *       {@code :centreCsv}. The id {@link CentreFilter#NO_CENTRE} in it selects the leads of no
 *       centre.</li>
 * </ul>
 *
 * A lead's centre is the one the reports use ({@link ReportCentreSql}): the centre its lead list
 * is set to, else the only centre of its counsellor, else none.
 */
public final class LeadDedupScopeSql {

    private LeadDedupScopeSql() {
    }

    public static final String IN_SCOPE = """
            AND ((COALESCE(:centreCsv, '') = ''
                  AND (COALESCE(:audienceIdsCsv, '') = '' OR ar.audience_id = ANY(STRING_TO_ARRAY(:audienceIdsCsv, ','))))
              OR (COALESCE(:centreCsv, '') <> ''
                  AND (ar.audience_id = ANY(STRING_TO_ARRAY(COALESCE(:audienceIdsCsv, ''), ','))
                       OR COALESCE(""" + ReportCentreSql.LEAD_CENTRE_OF_RESPONSE + ", '" + CentreFilter.NO_CENTRE + """
            ') = ANY(STRING_TO_ARRAY(:centreCsv, ',')))))
            """;
}
