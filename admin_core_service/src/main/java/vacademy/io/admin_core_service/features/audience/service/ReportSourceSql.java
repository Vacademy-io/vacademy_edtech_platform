package vacademy.io.admin_core_service.features.audience.service;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

import java.sql.Types;
import java.util.Locale;

/**
 * How the reports name a lead's source.
 *
 * <p>The source is the type of the campaign the lead came in through (Facebook, Reference, Website
 * ... in the institute's own words): that is how an institute sorts its leads, and it is the only
 * channel a lead submitted through one of its own forms carries (their source_type is the generic
 * {@code AUDIENCE_CAMPAIGN}). A lead whose campaign has no type keeps its source_type (Meta lead
 * ads, walk-in, self sign-up ...).
 *
 * <p>The SQL is built from column expressions so the same rule serves per-enquiry queries
 * ({@code ar.source_type} + the enquiry's campaign) and per-lead ones (the profile's
 * {@code best_source_type} + the campaign of its best-scoring enquiry).
 */
final class ReportSourceSql {

    private ReportSourceSql() {
    }

    /** True when the lead's source is read from its campaign's type. */
    static String fromCampaignType(String sourceTypeExpr, String campaignTypeExpr) {
        return "(NULLIF(TRIM(" + campaignTypeExpr + "), '') IS NOT NULL)";
    }

    /** The source a report shows: the campaign's type when set, else source_type. */
    static String effective(String sourceTypeExpr, String campaignTypeExpr) {
        return "(CASE WHEN " + fromCampaignType(sourceTypeExpr, campaignTypeExpr)
                + " THEN TRIM(" + campaignTypeExpr + ") ELSE COALESCE(" + sourceTypeExpr + ", 'UNKNOWN') END)";
    }

    /**
     * Join for the one enquiry a student is credited to, exposing {@code <alias>.source_type},
     * {@code <alias>.campaign_type}, {@code <alias>.campaign_name} and {@code <alias>.audience_id}
     * (opt-out rows excluded). The query must be bound with {@link #bind}.
     *
     * <p>By default that is the student's FIRST enquiry, so a later form never moves an admission
     * to another source. An institute on LATEST attribution gets the last enquiry made before
     * {@code cutoffExpr} (the admission; see {@link #dayAfter}), so an enquiry made after joining
     * does not move the admission either. With LATEST, an enquiry from one of the institute's
     * sticky campaign types (e.g. Reference) keeps the credit over later ones, unless that lead
     * was discarded and the student came back another way.
     */
    static String firstEnquiryJoin(String alias, String userIdExpr, String instituteIdExpr, String cutoffExpr) {
        return """
                LEFT JOIN LATERAL (
                    SELECT fr.source_type, fa.campaign_type, fa.campaign_name, fr.audience_id
                    FROM audience_response fr
                    JOIN audience fa ON fa.id = fr.audience_id
                    WHERE fr.user_id = %1$s
                      AND fa.institute_id = %2$s
                      AND (fr.source_type IS NULL OR fr.source_type <> 'OPT_OUT')
                    ORDER BY
                      CASE WHEN CAST(:attrLatest AS boolean) AND fr.overall_status = 'INACTIVE' THEN 1 ELSE 0 END,
                      CASE WHEN CAST(:attrLatest AS boolean) AND fr.created_at >= %4$s THEN 1 ELSE 0 END,
                      CASE WHEN CAST(:attrLatest AS boolean)
                                AND LOWER(TRIM(fa.campaign_type)) = ANY(STRING_TO_ARRAY(:stickySourcesCsv, ','))
                                AND NOT EXISTS (
                                    SELECT 1 FROM lead_status_history fh
                                    JOIN lead_status fs ON fs.id = fh.to_status_id AND fs.group_key = 'LOST'
                                    WHERE fh.audience_response_id = fr.id)
                           THEN 0 ELSE 1 END,
                      CASE WHEN CAST(:attrLatest AS boolean) AND fr.created_at < %4$s
                           THEN fr.created_at END DESC NULLS LAST,
                      fr.created_at, fr.id
                    LIMIT 1
                ) %3$s ON true
                """.formatted(userIdExpr, instituteIdExpr, alias, cutoffExpr);
    }

    /** {@link #firstEnquiryJoin} for a per-person report: cut off at the person's latest admission. */
    static String firstEnquiryJoin(String alias, String userIdExpr, String instituteIdExpr) {
        return firstEnquiryJoin(alias, userIdExpr, instituteIdExpr, """
                COALESCE((SELECT MAX(COALESCE(CAST(fm.enrolled_date AS timestamp), fm.created_at)) + INTERVAL '1 day'
                          FROM student_session_institute_group_mapping fm
                          WHERE fm.user_id = %s AND fm.institute_id = %s
                            AND fm.status IN ('ACTIVE', 'COMPLETED')), CAST('infinity' AS timestamp))"""
                .formatted(userIdExpr, instituteIdExpr));
    }

    /** Cutoff for an admission on {@code dayExpr}: enquiries made that same day still count. */
    static String dayAfter(String dayExpr) {
        return "(CAST(" + dayExpr + " AS timestamp) + INTERVAL '1 day')";
    }

    /**
     * Whether a lead's payments count as revenue: the lead is CONVERTED, or (when the institute
     * counts returning students) the person is an enrolled student whose lead was opened again by a
     * newer enquiry. Their past payments would otherwise leave the report the day they enquire
     * about another course.
     */
    static String countsAsConverted(String ulp) {
        return """
                (%1$s.conversion_status = 'CONVERTED'
                 OR (CAST(:countReturning AS boolean) AND EXISTS (
                     SELECT 1
                     FROM student_session_institute_group_mapping rm
                     JOIN audience_response rr ON rr.user_id = rm.user_id
                     JOIN audience ra ON ra.id = rr.audience_id AND ra.institute_id = rm.institute_id
                     WHERE rm.user_id = %1$s.user_id
                       AND rm.institute_id = %1$s.institute_id
                       AND rm.status IN ('ACTIVE', 'COMPLETED')
                       AND rr.created_at > GREATEST(CAST(rm.enrolled_date AS timestamp), rm.created_at))))
                """.formatted(ulp);
    }

    /** Binds the parameters {@link #firstEnquiryJoin} and {@link #countsAsConverted} read. */
    static MapSqlParameterSource bind(MapSqlParameterSource p, LeadReportSettingService.ReportSettings settings) {
        return p.addValue("attrLatest", settings.latestEnquiryAttribution(), Types.BOOLEAN)
                .addValue("stickySourcesCsv", String.join(",", settings.stickySourceTypes()).toLowerCase(Locale.ROOT),
                        Types.VARCHAR)
                .addValue("countReturning", settings.countReturningStudents(), Types.BOOLEAN);
    }

    /**
     * Source of the first enquiry joined by {@link #firstEnquiryJoin}; a student with no enquiry
     * falls back to {@code fallbackSourceExpr} (the lead profile's best_source_type, which is
     * where a source recorded outside an enquiry lives).
     */
    static String firstEnquirySource(String alias, String fallbackSourceExpr) {
        return effective("COALESCE(" + alias + ".source_type, " + fallbackSourceExpr + ")", alias + ".campaign_type");
    }

    /** True when {@link #firstEnquirySource} came from the first enquiry's campaign type. */
    static String firstEnquiryFromCampaignType(String alias) {
        return fromCampaignType(alias + ".source_type", alias + ".campaign_type");
    }
}
