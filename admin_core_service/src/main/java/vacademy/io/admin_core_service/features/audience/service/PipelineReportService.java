package vacademy.io.admin_core_service.features.audience.service;

import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentGroupSql;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import vacademy.io.admin_core_service.features.audience.dto.reports.CentrePerformanceReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.DispositionReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.FunnelVelocityReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.LossReasonReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.SourcePerformanceReportDTO;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * lead_status_history-centric report aggregates for the Reports Center tabs:
 * source-performance (Sources tab), dispositions and funnel-velocity (Funnel tab).
 *
 * Read-only JdbcTemplate raw SQL, same shape as SalesDashboardService. Conventions shared with
 * the rest of the report suite:
 *   - NEVER joins the users table (separate DB) — names are hydrated via one AuthService batch.
 *   - Per-lead counsellor identity = COALESCE(linked_users-lateral user_id, ulp.assigned_counselor_id)
 *     (same lateral as AudienceResponseRepository.findReport*). Dispositions scope on the actor /
 *     counsellor id columns directly instead — those reports are about WHO acted, not whose lead.
 *   - RBAC scope arrives as a CSV from {@link ReportScopeResolver}: null = no filter (admin setup
 *     mode), "" = matches nothing (zeroed report — STRING_TO_ARRAY('', ',') is the empty array).
 *   - OPTED_OUT leads excluded everywhere (ar.overall_status IS NULL OR != 'OPTED_OUT').
 *   - Timestamps are stored UTC in 'timestamp without time zone' columns. fromDate/toDate are
 *     DATES in the institute timezone ({@link LeadReportSettingService}); we convert them to UTC
 *     wall-clock bounds in Java (from = 00:00 of fromDate in tz; to = 00:00 of toDate+1, exclusive),
 *     so the SQL needs no AT TIME ZONE gymnastics — these reports have no day/hour bucketing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PipelineReportService {

    private final NamedParameterJdbcTemplate jdbc;
    private final ReportScopeResolver scopeResolver;
    private final LeadReportSettingService settingService;
    private final AuthService authService;
    private final vacademy.io.admin_core_service.features.counsellor_workbench.service.CounsellorScopeService counsellorScopeService;
    private final AdmissionReportService admissionReportService;

    private static final int DEFAULT_RANGE_DAYS = 30;
    private static final String SYSTEM_ACTOR_ID = "SYSTEM";
    private static final String SYSTEM_ACTOR_NAME = "System/Workflow";
    private static final String UNASSIGNED_ACTOR_ID = "UNASSIGNED";
    private static final String UNASSIGNED_ACTOR_NAME = "Unassigned";

    // ─────────────────────────────────────────────────────────────────────
    // Shared SQL fragments
    // ─────────────────────────────────────────────────────────────────────

    /**
     * The canonical lead-scope predicate block (used inside a WHERE on audience_response ar
     * joined to audience a, the linked_users lateral lu and user_lead_profile ulp).
     */
    private static final String LEAD_SCOPE_JOINS = """
            FROM audience_response ar
            JOIN audience a ON a.id = ar.audience_id
            LEFT JOIN LATERAL (
                SELECT lu.user_id FROM linked_users lu
                WHERE lu.source = 'ENQUIRY' AND lu.source_id = ar.enquiry_id
                ORDER BY lu.created_at DESC LIMIT 1
            ) lu ON true
            LEFT JOIN user_lead_profile ulp
                ON ulp.user_id = ar.user_id AND ulp.institute_id = a.institute_id
            """;

    private static final String LEAD_SCOPE_PREDICATES = """
              AND (ar.overall_status IS NULL OR ar.overall_status != 'OPTED_OUT')
              AND (:scopeCsv IS NULL OR COALESCE(lu.user_id, ulp.assigned_counselor_id) = ANY(STRING_TO_ARRAY(:scopeCsv, ',')))
              AND (:audienceId IS NULL OR ar.audience_id = :audienceId)
            """;

    // ─────────────────────────────────────────────────────────────────────
    // Source performance
    // ─────────────────────────────────────────────────────────────────────

    private static final String SOURCE_BASE_CTE = """
            WITH base AS (
                SELECT ar.id,
                       COALESCE(ar.user_id, ar.id) AS person_key,
                       """ + ReportSourceSql.effective("ar.source_type", "a.campaign_type") + """
                           AS source_type,
                       """ + ReportSourceSql.fromCampaignType("ar.source_type", "a.campaign_type") + """
                           AS from_campaign_type,
                       -- ≥1 call with a "connected" status (institute-configurable set).
                       -- Calls are matched by response_id when the call row carries one,
                       -- falling back to user_id otherwise. Intentionally NOT date-bounded:
                       -- "did we ever connect with this in-window cohort".
                       EXISTS (
                           SELECT 1 FROM telephony_call_log tcl
                           WHERE tcl.institute_id = :instituteId
                             AND (tcl.response_id = ar.id
                                  OR (tcl.response_id IS NULL AND ar.user_id IS NOT NULL AND tcl.user_id = ar.user_id))
                             AND tcl.status = ANY(STRING_TO_ARRAY(:connectedCsv, ','))
                       ) AS connected,
                       -- ≥1 in-window transition into an institute-configured "interested" status
                       -- (or a sub-status of one: group_key carries the parent stage key).
                       EXISTS (
                           SELECT 1 FROM lead_status_history lsh
                           JOIN lead_status ls ON ls.id = lsh.to_status_id
                           WHERE lsh.audience_response_id = ar.id
                             AND lsh.changed_at >= :fromTs AND lsh.changed_at < :toTs
                             AND (ls.status_key = ANY(STRING_TO_ARRAY(:interestedCsv, ','))
                                  OR ls.group_key = ANY(STRING_TO_ARRAY(:interestedCsv, ',')))
                       ) AS interested
                """ + LEAD_SCOPE_JOINS + """
                WHERE a.institute_id = :instituteId
                  AND ar.submitted_at >= :fromTs
                  AND ar.submitted_at <  :toTs
                """ + LEAD_SCOPE_PREDICATES + ReportCentreSql.LEAD_IN_CENTRE + """
            )
            """;

    private static final String SOURCE_PERFORMANCE_SQL = SOURCE_BASE_CTE + """
            SELECT b.source_type,
                   BOOL_OR(b.from_campaign_type)                            AS from_campaign_type,
                   COUNT(DISTINCT b.person_key)                             AS leads,
                   COUNT(DISTINCT b.person_key) FILTER (WHERE b.connected)  AS connected_leads,
                   COUNT(DISTINCT b.person_key) FILTER (WHERE b.interested) AS interested
            FROM base b
            GROUP BY b.source_type
            ORDER BY leads DESC, b.source_type
            """;

    /**
     * Totals row: each person once, even when they enquired through several sources (summing the
     * per-source rows counts them once per source).
     */
    private static final String SOURCE_TOTALS_SQL = SOURCE_BASE_CTE + """
            SELECT COUNT(DISTINCT b.person_key)                             AS leads,
                   COUNT(DISTINCT b.person_key) FILTER (WHERE b.connected)  AS connected_leads,
                   COUNT(DISTINCT b.person_key) FILTER (WHERE b.interested) AS interested
            FROM base b
            """;

    /**
     * PAID revenue per source from CONVERTED leads whose payment landed in-window. Same recognition
     * rule as RevenueReportService (payment_status='PAID', conversion_status='CONVERTED', payment
     * day in window per {@link ReportPaymentSql}); attributed to the student's first enquiry, like every money and
     * admission figure. payment_log carries no institute_id — the user_lead_profile join scopes
     * it to this institute's converted leads.
     */
    private static final String SOURCE_REVENUE_SQL = """
            SELECT """ + ReportSourceSql.firstEnquirySource("fe", "ulp.best_source_type") + """
                       AS source_type,
                   COALESCE(SUM(pl.payment_amount), 0)                        AS revenue
            FROM payment_log pl
            JOIN user_lead_profile ulp
                ON ulp.user_id = pl.user_id AND ulp.institute_id = :instituteId
            LEFT JOIN audience_response ar ON ar.id = ulp.best_score_response_id
            """ + ReportSourceSql.firstEnquiryJoin("fe", "ulp.user_id", "ulp.institute_id") + """
            LEFT JOIN LATERAL (
                SELECT lu2.user_id FROM linked_users lu2
                WHERE lu2.source = 'ENQUIRY' AND lu2.source_id = ar.enquiry_id
                ORDER BY lu2.created_at DESC LIMIT 1
            ) lu ON true
            WHERE pl.payment_status = 'PAID'
              AND pl.payment_amount IS NOT NULL
              AND """ + " " + ReportSourceSql.countsAsConverted("ulp") + """
              AND""" + PaymentGroupSql.NOT_ORDER_PARENT_PL + "AND" + vacademy.io.admin_core_service.features.commerce.common.CommercePlans.NOT_COMMERCE_LOG_PL + """
              AND """ + ReportPaymentSql.inWindow("pl") + """

              AND (:scopeCsv IS NULL OR COALESCE(lu.user_id, ulp.assigned_counselor_id) = ANY(STRING_TO_ARRAY(:scopeCsv, ',')))
              AND (:audienceId IS NULL OR fe.audience_id = :audienceId)
              AND (:centreCsv IS NULL OR COALESCE(""" + CentreResolver.PAYMENT_CENTRE_EXPR + """
            , 'NONE') = ANY(STRING_TO_ARRAY(:centreCsv, ',')))
            GROUP BY 1
            """;

    /**
     * People who enquired in the window, per centre and source, per centre, and overall: a person
     * counts once in each, so the sources of a centre can add up to more than the centre. Deleted
     * leads are left out, as on the Overview.
     */
    private static final String CENTRE_LEADS_SQL = """
            WITH base AS (
                SELECT COALESCE(ar.user_id, ar.id) AS person_key,
                       """ + ReportSourceSql.effective("ar.source_type", "a.campaign_type") + """
                           AS source_type,
                       """ + ReportSourceSql.fromCampaignType("ar.source_type", "a.campaign_type") + """
                           AS from_campaign_type,
                       """ + ReportCentreSql.LEAD_CENTRE + """
                           AS centre_id
                """ + LEAD_SCOPE_JOINS + """
                WHERE a.institute_id = :instituteId
                  AND ar.submitted_at >= :fromTs
                  AND ar.submitted_at <  :toTs
                  AND ar.audience_status = 'ACTIVE'
                """ + LEAD_SCOPE_PREDICATES + """
            )
            SELECT b.centre_id, b.source_type,
                   GROUPING(b.centre_id) AS all_centres, GROUPING(b.source_type) AS all_sources,
                   BOOL_OR(b.from_campaign_type) AS from_campaign_type,
                   COUNT(DISTINCT b.person_key) AS leads
            FROM base b
            WHERE (:centreCsv IS NULL OR COALESCE(b.centre_id, 'NONE') = ANY(STRING_TO_ARRAY(:centreCsv, ',')))
            GROUP BY GROUPING SETS ((b.centre_id, b.source_type), (b.centre_id), ())
            """;

    private static final String CENTRES_SQL = """
            SELECT DISTINCT s.suborg_id AS id, COALESCE(NULLIF(TRIM(i.name), ''), s.name, s.suborg_id) AS name
            FROM institute_suborg s
            LEFT JOIN institutes i ON i.id = s.suborg_id
            WHERE s.institute_id = :instituteId AND s.status = 'ACTIVE'
            ORDER BY 2
            """;

    private static final class CentreFigures {
        private long leads;
        private long enrolments;
        private final Map<String, long[]> bySource = new LinkedHashMap<>(); // {leads, enrolments}
        private final Set<String> campaignSources = new HashSet<>();
    }

    /** Leads, enrolments and conversion rate per centre, each split by source. */
    @Transactional(readOnly = true)
    public CentrePerformanceReportDTO getCentrePerformance(String instituteId, String fromDate, String toDate,
                                                           String teamId, String counsellorUserId,
                                                           String audienceId, List<String> centreIds,
                                                           String callerUserId) {
        LeadReportSettingService.ReportSettings settings = settingService.get(instituteId);
        Window w = resolveWindow(fromDate, toDate, settings.timezone());
        ReportScopeResolver.Scope scope = scopeResolver.resolveCentreScope(
                instituteId, callerUserId, teamId, counsellorUserId, centreIds);

        Map<String, CentreFigures> byCentre = new LinkedHashMap<>(); // key "" = no centre
        Map<String, String> names = new LinkedHashMap<>();
        Set<String> shown = scope.centreCsv() == null ? null : Set.of(scope.centreCsv().split(","));
        jdbc.query(CENTRES_SQL, new MapSqlParameterSource("instituteId", instituteId), (RowCallbackHandler) rs -> {
            String id = rs.getString("id");
            names.put(id, rs.getString("name"));
            if (shown == null || shown.contains(id)) byCentre.put(id, new CentreFigures());
        });

        long[] total = new long[1];
        jdbc.query(CENTRE_LEADS_SQL, baseParams(instituteId, w, scope.usersCsv(), audienceId)
                .addValue("centreCsv", scope.centreCsv(), Types.VARCHAR), (RowCallbackHandler) rs -> {
            long leads = rs.getLong("leads");
            if (rs.getInt("all_centres") == 1) {
                total[0] = leads;
                return;
            }
            CentreFigures c = byCentre.computeIfAbsent(nz(rs.getString("centre_id")), k -> new CentreFigures());
            if (rs.getInt("all_sources") == 1) {
                c.leads = leads;
                return;
            }
            String source = rs.getString("source_type");
            c.bySource.computeIfAbsent(source, k -> new long[2])[0] = leads;
            if (rs.getBoolean("from_campaign_type")) c.campaignSources.add(source);
        });

        long enrolments = 0;
        String audienceFilter = trimToNull(audienceId);
        for (AdmissionReportService.AdmissionRow a : admissionReportService.admissionRows(
                instituteId, fromDate, toDate, scope.usersCsv(), scope.centreCsv())) {
            if (audienceFilter != null && !audienceFilter.equals(a.firstAudienceId())) continue;
            CentreFigures c = byCentre.computeIfAbsent(nz(a.centreId()), k -> new CentreFigures());
            c.enrolments++;
            c.bySource.computeIfAbsent(a.source(), k -> new long[2])[1]++;
            if (a.fromCampaign()) c.campaignSources.add(a.source());
            enrolments++;
        }

        List<CentrePerformanceReportDTO.Row> rows = new ArrayList<>();
        byCentre.forEach((id, c) -> rows.add(CentrePerformanceReportDTO.Row.builder()
                .centreId(id.isEmpty() ? null : id)
                .centreName(id.isEmpty() ? null : names.getOrDefault(id, id))
                .leads(c.leads)
                .enrolments(c.enrolments)
                .conversionRate(percentage(c.enrolments, c.leads))
                .sources(c.bySource.entrySet().stream()
                        .map(e -> CentrePerformanceReportDTO.SourceRow.builder()
                                .sourceType(e.getKey())
                                .campaignType(c.campaignSources.contains(e.getKey()) ? e.getKey() : null)
                                .leads(e.getValue()[0])
                                .enrolments(e.getValue()[1])
                                .conversionRate(percentage(e.getValue()[1], e.getValue()[0]))
                                .build())
                        .sorted(java.util.Comparator
                                .comparingLong(CentrePerformanceReportDTO.SourceRow::getLeads).reversed()
                                .thenComparing(java.util.Comparator
                                        .comparingLong(CentrePerformanceReportDTO.SourceRow::getEnrolments).reversed())
                                .thenComparing(CentrePerformanceReportDTO.SourceRow::getSourceType))
                        .toList())
                .build()));
        rows.sort(java.util.Comparator
                .comparing((CentrePerformanceReportDTO.Row r) -> r.getCentreId() == null)
                .thenComparing(java.util.Comparator
                        .comparingLong(CentrePerformanceReportDTO.Row::getLeads).reversed())
                .thenComparing(java.util.Comparator
                        .comparingLong(CentrePerformanceReportDTO.Row::getEnrolments).reversed())
                .thenComparing(r -> r.getCentreName() == null ? "" : r.getCentreName()));

        return CentrePerformanceReportDTO.builder()
                .rows(rows)
                .totals(CentrePerformanceReportDTO.Row.builder()
                        .leads(total[0])
                        .enrolments(enrolments)
                        .conversionRate(percentage(enrolments, total[0]))
                        .build())
                .build();
    }

    private static String nz(String s) {
        return s == null || s.isBlank() ? "" : s;
    }

    @Transactional(readOnly = true)
    public SourcePerformanceReportDTO getSourcePerformance(String instituteId, String fromDate, String toDate,
                                                           String teamId, String counsellorUserId,
                                                           String audienceId, List<String> centreIds,
                                                           String callerUserId) {
        LeadReportSettingService.ReportSettings settings = settingService.get(instituteId);
        Window w = resolveWindow(fromDate, toDate, settings.timezone());
        ReportScopeResolver.Scope scope = scopeResolver.resolveCentreScope(
                instituteId, callerUserId, teamId, counsellorUserId, centreIds);
        String scopeCsv = scope.usersCsv();

        MapSqlParameterSource p = ReportSourceSql.bind(baseParams(instituteId, w, scopeCsv, audienceId), settings)
                .addValue("centreCsv", scope.centreCsv(), Types.VARCHAR)
                .addValue("connectedCsv", joinSet(settings.connectedCallStatuses()))
                .addValue("interestedCsv", joinSet(settings.interestedStatusKeys()))
                .addValue("tz", zoneOf(settings.timezone()).getId());

        // Revenue per source (keyed by best_source_type), merged onto the rows below.
        Map<String, Double> revenueBySource = new HashMap<>();
        jdbc.query(SOURCE_REVENUE_SQL, p, (RowCallbackHandler) rs ->
                revenueBySource.put(rs.getString("source_type"), rs.getDouble("revenue")));

        // Won = admissions in the window (per student x month, exactly as the Admissions tab
        // counts them), attributed to the student's first enquiry. Conversion % is period-based:
        // the window's admissions from a source over the people who enquired through it in the window.
        Map<String, Long> wonBySource = new LinkedHashMap<>();
        Set<String> wonFromCampaign = new HashSet<>();
        String audienceFilter = trimToNull(audienceId);
        for (AdmissionReportService.AdmissionRow a : admissionReportService.admissionRows(
                instituteId, fromDate, toDate, scopeCsv, scope.centreCsv())) {
            if (audienceFilter != null && !audienceFilter.equals(a.firstAudienceId())) continue;
            wonBySource.merge(a.source(), 1L, Long::sum);
            if (a.fromCampaign()) wonFromCampaign.add(a.source());
        }

        List<SourcePerformanceReportDTO.Row> rows = new ArrayList<>(jdbc.query(SOURCE_PERFORMANCE_SQL, p, (rs, i) -> {
            long leads = rs.getLong("leads");
            String sourceType = rs.getString("source_type");
            long won = Optional.ofNullable(wonBySource.remove(sourceType)).orElse(0L);
            return SourcePerformanceReportDTO.Row.builder()
                    .sourceType(sourceType)
                    .campaignType(rs.getBoolean("from_campaign_type") ? sourceType : null)
                    .leads(leads)
                    .connectedLeads(rs.getLong("connected_leads"))
                    .interested(rs.getLong("interested"))
                    .won(won)
                    .conversionRate(percentage(won, leads))
                    .revenue(round2(revenueBySource.getOrDefault(sourceType, 0.0)))
                    .build(); // spend / cpl / roi stay null — Wave 2/3
        }));
        // Sources with admissions but no new lead in the window (an older enquiry converting now,
        // or a student with no enquiry at all).
        wonBySource.forEach((sourceType, won) -> rows.add(SourcePerformanceReportDTO.Row.builder()
                .sourceType(sourceType)
                .campaignType(wonFromCampaign.contains(sourceType) ? sourceType : null)
                .leads(0)
                .connectedLeads(0)
                .interested(0)
                .won(won)
                .conversionRate(percentage(won, 0))
                .revenue(round2(revenueBySource.getOrDefault(sourceType, 0.0)))
                .build()));
        // Sources that only collected money in the window (installments of older admissions):
        // without a row their revenue silently dropped out of the table and its total.
        Set<String> shown = new HashSet<>();
        rows.forEach(r -> shown.add(r.getSourceType()));
        revenueBySource.forEach((sourceType, revenue) -> {
            if (shown.contains(sourceType) || revenue == null || revenue == 0.0) return;
            rows.add(SourcePerformanceReportDTO.Row.builder()
                    .sourceType(sourceType)
                    .leads(0)
                    .connectedLeads(0)
                    .interested(0)
                    .won(0)
                    .conversionRate(percentage(0, 0))
                    .revenue(round2(revenue))
                    .build());
        });

        long[] distinct = jdbc.queryForObject(SOURCE_TOTALS_SQL, p, (rs, i) -> new long[]{
                rs.getLong("leads"), rs.getLong("connected_leads"), rs.getLong("interested")});
        long tLeads = distinct != null ? distinct[0] : 0L;
        long tWon = rows.stream().mapToLong(SourcePerformanceReportDTO.Row::getWon).sum();
        SourcePerformanceReportDTO.Row totals = SourcePerformanceReportDTO.Row.builder()
                .leads(tLeads)
                .connectedLeads(distinct != null ? distinct[1] : 0L)
                .interested(distinct != null ? distinct[2] : 0L)
                .won(tWon)
                .conversionRate(percentage(tWon, tLeads))
                .revenue(round2(rows.stream().mapToDouble(SourcePerformanceReportDTO.Row::getRevenue).sum()))
                .build();

        return SourcePerformanceReportDTO.builder().rows(rows).totals(totals).build();
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dispositions
    // ─────────────────────────────────────────────────────────────────────

    /**
     * The whole status catalog in tree order (stage, then its sub-statuses). Inactive rows are
     * kept here and dropped in Java unless a matrix carries their key, so a move into a retired
     * sub-status still has a column (and a stage to roll up into).
     */
    private static final String STATUS_CATALOG_SQL = """
            SELECT ls.status_key, ls.label, ls.color, ls.parent_id, ls.group_key, ls.is_active
            FROM lead_status ls
            LEFT JOIN lead_status p ON p.id = ls.parent_id
            WHERE ls.institute_id = :instituteId
            ORDER BY COALESCE(p.display_order, ls.display_order),
                     COALESCE(p.status_key, ls.status_key),
                     (ls.parent_id IS NOT NULL),
                     ls.display_order, ls.status_key
            """;

    /**
     * Status changes per actor × to-status. Scope is applied to the ACTOR id itself (who made
     * the change), per the dispositions contract — NULL actors (workflow/auto) collapse into a
     * synthetic SYSTEM row, which therefore only shows up for unscoped (admin) callers: NULL is
     * never inside a scope CSV. Per leaf status_key, with no is_active filter: a move into a
     * since-retired status still counts (the catalog keeps a column for it).
     */
    private static final String STATUS_CHANGES_SQL = """
            SELECT COALESCE(lsh.changed_by_user_id, 'SYSTEM') AS actor_id,
                   ls.status_key,
                   COUNT(*) AS n
            FROM lead_status_history lsh
            JOIN lead_status ls ON ls.id = lsh.to_status_id
            JOIN audience_response ar ON ar.id = lsh.audience_response_id
            WHERE lsh.institute_id = :instituteId
              AND lsh.changed_at >= :fromTs
              AND lsh.changed_at <  :toTs
              AND (ar.overall_status IS NULL OR ar.overall_status != 'OPTED_OUT')
              AND (:scopeCsv IS NULL OR lsh.changed_by_user_id = ANY(STRING_TO_ARRAY(:scopeCsv, ',')))
              AND (:audienceId IS NULL OR ar.audience_id = :audienceId)
            GROUP BY 1, 2
            """;

    /**
     * Leads assigned to each counsellor that have never had a status change recorded — i.e.
     * zero rows in lead_status_history across any of their audience_responses in this institute.
     * Scoped to the report window via ar2.submitted_at, matching Recent Leads and the other
     * disposition metrics — a lead only counts as "pending" here if it was submitted in-window,
     * on a NON-deleted, non-opted-out response (same ACTIVE + OPTED_OUT guards as the leads
     * list and the current-status matrix — without them a deleted lead kept counting as
     * "pending" while every other surface hid it, and the columns didn't reconcile).
     * audienceId filter is honoured so the count scopes to a single campaign when selected.
     */
    private static final String PENDING_LEADS_SQL = """
            SELECT ulp.assigned_counselor_id AS actor_id,
                   COUNT(DISTINCT ulp.user_id) AS pending_count
            FROM user_lead_profile ulp
            WHERE ulp.institute_id = :instituteId
              AND ulp.merged_into_user_id IS NULL
              AND ulp.assigned_counselor_id IS NOT NULL
              AND (:scopeCsv IS NULL OR ulp.assigned_counselor_id = ANY(STRING_TO_ARRAY(:scopeCsv, ',')))
              AND EXISTS (
                  SELECT 1 FROM audience_response ar2
                  WHERE (ar2.user_id = ulp.user_id OR ar2.student_user_id = ulp.user_id)
                    AND ar2.submitted_at >= :fromTs AND ar2.submitted_at < :toTs
                    AND ar2.audience_status = 'ACTIVE'
                    AND (ar2.overall_status IS NULL OR ar2.overall_status != 'OPTED_OUT')
                    AND (:audienceId IS NULL OR ar2.audience_id = :audienceId)
              )
              AND NOT EXISTS (
                  SELECT 1
                  FROM audience_response ar
                  JOIN lead_status_history lsh ON lsh.audience_response_id = ar.id
                  WHERE (ar.user_id = ulp.user_id OR ar.student_user_id = ulp.user_id)
                    AND lsh.institute_id = :instituteId
                    AND (:audienceId IS NULL OR ar.audience_id = :audienceId)
              )
            GROUP BY ulp.assigned_counselor_id
            """;

    /**
     * Call outcomes per counsellor × call status. created_at (NOT NULL) is the window column —
     * start_time is null for calls that never left the provider queue and those outcomes
     * (FAILED / NO_ANSWER / …) are exactly what this report is for.
     */
    private static final String CALL_OUTCOMES_SQL = """
            SELECT tcl.counsellor_user_id AS actor_id,
                   tcl.status,
                   COUNT(*) AS n
            FROM telephony_call_log tcl
            WHERE tcl.institute_id = :instituteId
              AND tcl.created_at >= :fromTs
              AND tcl.created_at <  :toTs
              AND (:scopeCsv IS NULL OR tcl.counsellor_user_id = ANY(STRING_TO_ARRAY(:scopeCsv, ',')))
            GROUP BY 1, 2
            """;

    /**
     * "Where do each counsellor's recent leads stand" matrix: the leads SUBMITTED in the report
     * window, bucketed by counsellor × CURRENT status — i.e. "of the last 30 days' leads, 10 are
     * New, 5 Converted". The window bounds the COHORT (ar.submitted_at, same as source-performance
     * and Recent Leads); the status read is always the lead's status as of now. Status resolution
     * mirrors the leads list: the response's lead_status_id first, falling back to the profile's
     * conversion_status (which the bidirectional mirror keeps holding a status_key); both NULL →
     * the NO-STATUS bucket (NULL status_key row here). Counsellor identity = the per-lead
     * COALESCE(lu.user_id, assigned_counselor_id) convention; NULL collapses into a synthetic
     * UNASSIGNED row, which — like SYSTEM — only appears for unscoped callers (NULL never matches
     * a scope CSV). DISTINCT on the lead's user id so a multi-response lead counts once per
     * status, not once per response. Soft-deleted leads are excluded (audience_status = 'ACTIVE')
     * to match the Recent Leads list default (EXCLUDE_DELETED) — without this the matrix counts
     * deleted leads the list can't show, and the two screens disagree.
     */
    private static final String CURRENT_STATUS_BY_COUNSELLOR_SQL = """
            SELECT COALESCE(lu.user_id, ulp.assigned_counselor_id, 'UNASSIGNED') AS actor_id,
                   COALESCE(lst.status_key, ulp.conversion_status)               AS status_key,
                   COUNT(DISTINCT COALESCE(ar.user_id, ar.student_user_id, ar.id)) AS n
            """ + LEAD_SCOPE_JOINS + """
            LEFT JOIN lead_status lst ON lst.id = ar.lead_status_id
            WHERE a.institute_id = :instituteId
              AND ar.submitted_at >= :fromTs
              AND ar.submitted_at <  :toTs
              AND ar.audience_status = 'ACTIVE'
            """ + LEAD_SCOPE_PREDICATES + """
            GROUP BY 1, 2
            """;

    @Transactional(readOnly = true)
    public DispositionReportDTO getDispositions(String instituteId, String fromDate, String toDate,
                                                String teamId, String counsellorUserId,
                                                String audienceId, String callerUserId) {
        LeadReportSettingService.ReportSettings settings = settingService.get(instituteId);
        Window w = resolveWindow(fromDate, toDate, settings.timezone());
        String scopeCsv = scopeResolver.resolveScopeUsersCsv(
                instituteId, callerUserId, trimToNull(teamId), trimToNull(counsellorUserId));
        // NOTE: audienceId filters the status-change matrix (STATUS_CHANGES_SQL joins
        // audience_response). The call-outcomes matrix is built from telephony_call_log,
        // which has no reliable campaign link, so it stays campaign-unfiltered by design.
        MapSqlParameterSource p = baseParams(instituteId, w, scopeCsv, audienceId);

        List<DispositionReportDTO.StatusMeta> catalog = jdbc.query(STATUS_CATALOG_SQL,
                new MapSqlParameterSource("instituteId", instituteId),
                (rs, i) -> DispositionReportDTO.StatusMeta.builder()
                        .statusKey(rs.getString("status_key"))
                        .label(rs.getString("label"))
                        .color(rs.getString("color"))
                        .parentId(rs.getString("parent_id"))
                        .groupKey(rs.getString("group_key"))
                        .active(rs.getBoolean("is_active"))
                        .build());

        // actor → (status_key → count). Typed RowCallbackHandler locals keep the
        // query(...) overload resolution unambiguous (vs ResultSetExtractor).
        Map<String, Map<String, Long>> changesByActor = new LinkedHashMap<>();
        RowCallbackHandler changesCollector = rs -> changesByActor
                .computeIfAbsent(rs.getString("actor_id"), k -> new LinkedHashMap<>())
                .merge(rs.getString("status_key"), rs.getLong("n"), Long::sum);
        jdbc.query(STATUS_CHANGES_SQL, p, changesCollector);

        // counsellor → pending count (assigned leads with no history at all)
        Map<String, Long> pendingByActor = new LinkedHashMap<>();
        RowCallbackHandler pendingCollector = rs ->
                pendingByActor.put(rs.getString("actor_id"), rs.getLong("pending_count"));
        jdbc.query(PENDING_LEADS_SQL, p, pendingCollector);

        // counsellor → (CALL_STATUS → count)
        Map<String, Map<String, Long>> outcomesByActor = new LinkedHashMap<>();
        RowCallbackHandler outcomesCollector = rs -> {
            String actor = rs.getString("actor_id");
            if (actor == null) return;
            outcomesByActor
                    .computeIfAbsent(actor, k -> new LinkedHashMap<>())
                    .merge(rs.getString("status"), rs.getLong("n"), Long::sum);
        };
        jdbc.query(CALL_OUTCOMES_SQL, p, outcomesCollector);

        // counsellor → (status_key → leads currently in that status), plus the
        // no-status bucket (NULL status_key rows) kept alongside.
        Map<String, Map<String, Long>> currentByCounsellor = new LinkedHashMap<>();
        Map<String, Long> noStatusByCounsellor = new LinkedHashMap<>();
        RowCallbackHandler currentStatusCollector = rs -> {
            String actor = rs.getString("actor_id");
            String statusKey = rs.getString("status_key");
            long n = rs.getLong("n");
            Map<String, Long> byStatus = currentByCounsellor.computeIfAbsent(actor, k -> new LinkedHashMap<>());
            if (statusKey == null) {
                noStatusByCounsellor.merge(actor, n, Long::sum);
            } else {
                byStatus.merge(statusKey, n, Long::sum);
            }
        };
        jdbc.query(CURRENT_STATUS_BY_COUNSELLOR_SQL, p, currentStatusCollector);

        // Every ACTIVE counsellor in scope gets a row in ALL matrices — the
        // SQL groups the DATA, so a counsellor with no status changes / calls
        // in the window used to vanish from the report entirely. Zero-filled
        // rows sort to the bottom via the existing total-desc ordering.
        for (String id : scopedActiveCounsellors(instituteId, scopeCsv)) {
            changesByActor.computeIfAbsent(id, k -> new LinkedHashMap<>());
            outcomesByActor.computeIfAbsent(id, k -> new LinkedHashMap<>());
            currentByCounsellor.computeIfAbsent(id, k -> new LinkedHashMap<>());
        }

        // One auth-service batch for the union of human actor ids across all groupings.
        Set<String> ids = new LinkedHashSet<>();
        ids.addAll(changesByActor.keySet());
        ids.addAll(outcomesByActor.keySet());
        ids.addAll(currentByCounsellor.keySet());
        ids.remove(SYSTEM_ACTOR_ID);
        ids.remove(UNASSIGNED_ACTOR_ID);
        Map<String, String> nameById = resolveNames(ids);

        List<DispositionReportDTO.ActorChangesRow> rows = changesByActor.entrySet().stream()
                .map(e -> DispositionReportDTO.ActorChangesRow.builder()
                        .userId(e.getKey())
                        .name(displayName(e.getKey(), nameById))
                        .totalChanges(e.getValue().values().stream().mapToLong(Long::longValue).sum())
                        .changes(e.getValue())
                        .pendingCount(pendingByActor.getOrDefault(e.getKey(), 0L))
                        .build())
                .sorted((a, b) -> Long.compare(b.getTotalChanges(), a.getTotalChanges()))
                .collect(Collectors.toList());

        List<DispositionReportDTO.CallOutcomeRow> callOutcomes = outcomesByActor.entrySet().stream()
                .map(e -> DispositionReportDTO.CallOutcomeRow.builder()
                        .userId(e.getKey())
                        .name(displayName(e.getKey(), nameById))
                        .outcomes(e.getValue())
                        .build())
                .sorted((a, b) -> Long.compare(
                        b.getOutcomes().values().stream().mapToLong(Long::longValue).sum(),
                        a.getOutcomes().values().stream().mapToLong(Long::longValue).sum()))
                .collect(Collectors.toList());

        List<DispositionReportDTO.CurrentStatusRow> currentStatusRows = currentByCounsellor.entrySet().stream()
                .map(e -> {
                    long noStatus = noStatusByCounsellor.getOrDefault(e.getKey(), 0L);
                    long total = e.getValue().values().stream().mapToLong(Long::longValue).sum() + noStatus;
                    return DispositionReportDTO.CurrentStatusRow.builder()
                            .userId(e.getKey())
                            .name(displayName(e.getKey(), nameById))
                            .totalLeads(total)
                            .statuses(e.getValue())
                            .noStatusCount(noStatus)
                            .build();
                })
                .sorted((a, b) -> Long.compare(b.getTotalLeads(), a.getTotalLeads()))
                .collect(Collectors.toList());

        // Active statuses always; an inactive one only when some matrix carries its key.
        Set<String> usedKeys = new HashSet<>();
        changesByActor.values().forEach(m -> usedKeys.addAll(m.keySet()));
        currentByCounsellor.values().forEach(m -> usedKeys.addAll(m.keySet()));
        List<DispositionReportDTO.StatusMeta> statuses = catalog.stream()
                .filter(sm -> sm.isActive() || usedKeys.contains(sm.getStatusKey()))
                .collect(Collectors.toList());

        return DispositionReportDTO.builder()
                .statuses(statuses)
                .rows(rows)
                .callOutcomes(callOutcomes)
                .currentStatusRows(currentStatusRows)
                .build();
    }

    // ─────────────────────────────────────────────────────────────────────
    // Funnel velocity
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Per-stage stats from stints. A stint = transition INTO a status (entered_at) until the
     * lead's NEXT transition (exited_at, via LEAD() over the lead's full ordered history — the
     * stints CTE is deliberately NOT date-bounded so open windows still see each stint's real
     * end; the in_window CTE then keeps stints that STARTED in range). The outer query is driven
     * by the status catalog so every stage row exists even with zero activity.
     * <p>Stages are the ACTIVE top-level statuses (parent_id IS NULL). STAGE rows read stage stints
     * (stage_moves): only transitions whose from-status group differs from the to-status group
     * (a NULL from counts as an entry), so a move between two sub-statuses of one stage neither
     * re-counts the stage nor resets its time-in-stage. A stage stint ends at the next stage
     * entry, and advanced / regressed compare that next stage display_order with this one.
     * kind = SUB rows read leaf stints and count every entry into the sub-status (every
     * sub-status, inactive included, Java keeps an inactive one only when it has activity).
     * With no sub-statuses every status is its own stage and the numbers match the flat funnel,
     * except that a history row whose from and to are the same status no longer counts.
     */
    private static final String FUNNEL_STAGES_SQL = """
            WITH scoped_leads AS (
                SELECT ar.id
                """ + LEAD_SCOPE_JOINS + """
                WHERE a.institute_id = :instituteId
                """ + LEAD_SCOPE_PREDICATES + """
            ),
            stints AS (
                SELECT lsh.to_status_id                  AS status_id,
                       lsh.changed_at                    AS entered_at,
                       LEAD(lsh.changed_at)   OVER w     AS exited_at
                FROM lead_status_history lsh
                JOIN scoped_leads sl ON sl.id = lsh.audience_response_id
                WHERE lsh.institute_id = :instituteId
                WINDOW w AS (PARTITION BY lsh.audience_response_id ORDER BY lsh.changed_at, lsh.id)
            ),
            in_window AS (
                SELECT s.status_id, s.entered_at, s.exited_at
                FROM stints s
                WHERE s.entered_at >= :fromTs AND s.entered_at < :toTs
            ),
            stage_moves AS (
                SELECT lsh.audience_response_id, lsh.id, lsh.changed_at, ts.group_key AS stage_key
                FROM lead_status_history lsh
                JOIN scoped_leads sl ON sl.id = lsh.audience_response_id
                JOIN lead_status ts ON ts.id = lsh.to_status_id
                LEFT JOIN lead_status fs ON fs.id = lsh.from_status_id
                WHERE lsh.institute_id = :instituteId
                  AND (fs.group_key IS NULL OR fs.group_key <> ts.group_key)
            ),
            stage_stints AS (
                SELECT sm.stage_key,
                       sm.changed_at                  AS entered_at,
                       LEAD(sm.changed_at) OVER sw    AS exited_at,
                       LEAD(sm.stage_key)  OVER sw    AS next_stage_key
                FROM stage_moves sm
                WINDOW sw AS (PARTITION BY sm.audience_response_id ORDER BY sm.changed_at, sm.id)
            ),
            stage_in_window AS (
                SELECT ss.stage_key, ss.entered_at, ss.exited_at,
                       nst.display_order AS next_stage_order
                FROM stage_stints ss
                LEFT JOIN lead_status nst ON nst.institute_id = :instituteId AND nst.status_key = ss.next_stage_key
                WHERE ss.entered_at >= :fromTs AND ss.entered_at < :toTs
            )
            SELECT 'STAGE' AS kind, ls.status_key, ls.group_key, ls.label, ls.color, ls.display_order, ls.is_active,
                   COUNT(siw.entered_at) AS entered,
                   PERCENTILE_CONT(0.5) WITHIN GROUP (
                       ORDER BY EXTRACT(EPOCH FROM (siw.exited_at - siw.entered_at)) / 86400.0)
                       FILTER (WHERE siw.exited_at IS NOT NULL)                                AS median_days_in_stage,
                   COUNT(siw.entered_at) FILTER (WHERE siw.next_stage_order > ls.display_order) AS advanced,
                   COUNT(siw.entered_at) FILTER (WHERE siw.next_stage_order < ls.display_order) AS regressed
            FROM lead_status ls
            LEFT JOIN stage_in_window siw ON siw.stage_key = ls.status_key
            WHERE ls.institute_id = :instituteId AND ls.is_active = true AND ls.parent_id IS NULL
            GROUP BY ls.id, ls.status_key, ls.group_key, ls.label, ls.color, ls.display_order, ls.is_active
            UNION ALL
            SELECT 'SUB' AS kind, ls.status_key, ls.group_key, ls.label, ls.color, ls.display_order, ls.is_active,
                   COUNT(iw.status_id) AS entered,
                   PERCENTILE_CONT(0.5) WITHIN GROUP (
                       ORDER BY EXTRACT(EPOCH FROM (iw.exited_at - iw.entered_at)) / 86400.0)
                       FILTER (WHERE iw.exited_at IS NOT NULL)                               AS median_days_in_stage,
                   CAST(0 AS bigint) AS advanced,
                   CAST(0 AS bigint) AS regressed
            FROM lead_status ls
            LEFT JOIN in_window iw ON iw.status_id = ls.id
            WHERE ls.institute_id = :instituteId AND ls.parent_id IS NOT NULL
            GROUP BY ls.id, ls.status_key, ls.group_key, ls.label, ls.color, ls.display_order, ls.is_active
            ORDER BY display_order, status_key
            """;

    /**
     * Point-in-time stock: leads currently holding each leaf status (scoped, opt-outs excluded).
     * group_key lets Java sum a stage stock over the stage and its sub-statuses.
     */
    private static final String CURRENT_STOCK_SQL = """
            SELECT ls.status_key, ls.group_key, COUNT(*) AS stock
            """ + LEAD_SCOPE_JOINS + """
            JOIN lead_status ls ON ls.id = ar.lead_status_id
            WHERE a.institute_id = :instituteId
            """ + LEAD_SCOPE_PREDICATES + """
            GROUP BY ls.status_key, ls.group_key
            """;

    /**
     * Median days to convert for leads CONVERTED in-window: from the lead's first history row
     * (fallback: submitted_at) to its first in-window CONVERTED transition. A transition into a
     * sub-status of Converted counts (group_key).
     */
    private static final String MEDIAN_DAYS_TO_CONVERT_SQL = """
            WITH scoped_leads AS (
                SELECT ar.id, ar.submitted_at
                """ + LEAD_SCOPE_JOINS + """
                WHERE a.institute_id = :instituteId
                """ + LEAD_SCOPE_PREDICATES + """
            ),
            conv AS (
                SELECT lsh.audience_response_id, MIN(lsh.changed_at) AS converted_at
                FROM lead_status_history lsh
                JOIN lead_status ls ON ls.id = lsh.to_status_id AND ls.group_key = 'CONVERTED'
                JOIN scoped_leads sl ON sl.id = lsh.audience_response_id
                LEFT JOIN lead_status prev ON prev.id = lsh.from_status_id
                WHERE lsh.institute_id = :instituteId
                  AND COALESCE(prev.group_key, '') <> 'CONVERTED'
                  AND lsh.changed_at >= :fromTs AND lsh.changed_at < :toTs
                GROUP BY lsh.audience_response_id
            )
            SELECT PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY
                       EXTRACT(EPOCH FROM (c.converted_at - COALESCE(fh.first_at, sl.submitted_at))) / 86400.0
                   ) AS median_days
            FROM conv c
            JOIN scoped_leads sl ON sl.id = c.audience_response_id
            LEFT JOIN LATERAL (
                SELECT MIN(h.changed_at) AS first_at
                FROM lead_status_history h
                WHERE h.audience_response_id = c.audience_response_id
            ) fh ON true
            """;

    /** People who enquired in the window (each once) — the funnel conversion denominator. */
    private static final String OVERALL_CONVERSION_SQL = """
            SELECT COUNT(DISTINCT COALESCE(ar.user_id, ar.id)) AS leads
            """ + LEAD_SCOPE_JOINS + """
            WHERE a.institute_id = :instituteId
              AND ar.submitted_at >= :fromTs
              AND ar.submitted_at <  :toTs
            """ + LEAD_SCOPE_PREDICATES;

    @Transactional(readOnly = true)
    public FunnelVelocityReportDTO getFunnelVelocity(String instituteId, String fromDate, String toDate,
                                                     String teamId, String counsellorUserId,
                                                     String audienceId, String callerUserId) {
        LeadReportSettingService.ReportSettings settings = settingService.get(instituteId);
        Window w = resolveWindow(fromDate, toDate, settings.timezone());
        String scopeCsv = scopeResolver.resolveScopeUsersCsv(
                instituteId, callerUserId, trimToNull(teamId), trimToNull(counsellorUserId));
        MapSqlParameterSource p = baseParams(instituteId, w, scopeCsv, audienceId);

        // Leaf stock by status_key, and stage stock summed over the stage plus its sub-statuses.
        Map<String, Long> stockByKey = new HashMap<>();
        Map<String, Long> stockByGroup = new HashMap<>();
        RowCallbackHandler stockCollector = rs -> {
            long stock = rs.getLong("stock");
            stockByKey.merge(rs.getString("status_key"), stock, Long::sum);
            String group = rs.getString("group_key");
            if (group != null) stockByGroup.merge(group, stock, Long::sum);
        };
        jdbc.query(CURRENT_STOCK_SQL, p, stockCollector);

        List<FunnelVelocityReportDTO.Stage> stages = new ArrayList<>();
        Map<String, FunnelVelocityReportDTO.Stage> stageByKey = new HashMap<>();
        // (stage key, sub-stage) pairs, attached once every stage row is read.
        List<Map.Entry<String, FunnelVelocityReportDTO.SubStage>> subs = new ArrayList<>();
        RowCallbackHandler funnelCollector = rs -> {
            String statusKey = rs.getString("status_key");
            long entered = rs.getLong("entered");
            if ("SUB".equals(rs.getString("kind"))) {
                long stock = stockByKey.getOrDefault(statusKey, 0L);
                boolean active = rs.getBoolean("is_active");
                // A retired sub-status only shows while it still has activity.
                if (!active && entered == 0 && stock == 0) return;
                subs.add(Map.entry(rs.getString("group_key"), FunnelVelocityReportDTO.SubStage.builder()
                        .statusKey(statusKey)
                        .label(rs.getString("label"))
                        .color(rs.getString("color"))
                        .displayOrder(rs.getInt("display_order"))
                        .active(active)
                        .entered(entered)
                        .currentStock(stock)
                        .medianDaysInStage(round1(getNullableDouble(rs, "median_days_in_stage")))
                        .build()));
                return;
            }
            long advanced = rs.getLong("advanced");
            FunnelVelocityReportDTO.Stage stage = FunnelVelocityReportDTO.Stage.builder()
                    .statusKey(statusKey)
                    .label(rs.getString("label"))
                    .color(rs.getString("color"))
                    .displayOrder(rs.getInt("display_order"))
                    .entered(entered)
                    .currentStock(stockByGroup.getOrDefault(statusKey, 0L))
                    .medianDaysInStage(round1(getNullableDouble(rs, "median_days_in_stage")))
                    .advanced(advanced)
                    .advancedRate(percentage(advanced, entered))
                    .regressed(rs.getLong("regressed"))
                    .subStages(new ArrayList<>())
                    .build();
            stages.add(stage);
            stageByKey.put(statusKey, stage);
        };
        jdbc.query(FUNNEL_STAGES_SQL, p, funnelCollector);
        // Rows arrive in display order, so each stage keeps its sub-statuses in display order.
        for (Map.Entry<String, FunnelVelocityReportDTO.SubStage> sub : subs) {
            FunnelVelocityReportDTO.Stage stage = stageByKey.get(sub.getKey());
            if (stage != null) stage.getSubStages().add(sub.getValue());
        }

        Double medianDaysToConvert = jdbc.queryForObject(MEDIAN_DAYS_TO_CONVERT_SQL, p, Double.class);
        Long leadCount = jdbc.queryForObject(OVERALL_CONVERSION_SQL, p, Long.class);
        long leads = leadCount != null ? leadCount : 0L;
        // Period-based, like the Sources tab: the window's admissions over the people who enquired.
        String audienceFilter = trimToNull(audienceId);
        long won = admissionReportService.admissionRows(instituteId, fromDate, toDate, scopeCsv, null).stream()
                .filter(a -> audienceFilter == null || audienceFilter.equals(a.firstAudienceId()))
                .count();

        return FunnelVelocityReportDTO.builder()
                .stages(stages)
                .overall(FunnelVelocityReportDTO.Overall.builder()
                        .medianDaysToConvert(round1(medianDaysToConvert))
                        .conversionRate(percentage(won, leads))
                        .build())
                .build();
    }

    // ─────────────────────────────────────────────────────────────────────
    // Loss reasons
    // ─────────────────────────────────────────────────────────────────────

    /** The stage row plus its sub-statuses (inactive included: retired reasons keep their label). */
    private static final String STAGE_CATALOG_SQL = """
            SELECT status_key, label, color, parent_id
            FROM lead_status
            WHERE institute_id = :instituteId
              AND (status_key = :stageKey OR (group_key = :stageKey AND parent_id IS NOT NULL))
            ORDER BY (parent_id IS NOT NULL), display_order, status_key
            """;

    /**
     * Leads SUBMITTED in the window whose current status rolls up to :stageKey, same lead set as
     * the dispositions current-status matrix (window on submitted_at, ACTIVE, RBAC scope, opt-outs
     * excluded). One row per person (newest in-window response), so each person counts once.
     * reason_key = the sub-status key when the response sits on a sub-status of the stage, else
     * the stage key itself (no reason given). The %s slots take whitelisted dimension
     * expressions (see {@link #lossReasonDimension}), never caller input.
     */
    private static final String LOSS_REASONS_SQL_TEMPLATE = """
            WITH base AS (
                SELECT DISTINCT ON (COALESCE(ar.user_id, ar.student_user_id, ar.id))
                       CASE WHEN lst.parent_id IS NOT NULL AND lst.group_key = :stageKey
                            THEN lst.status_key ELSE :stageKey END            AS reason_key,
                       %s                                                     AS dim_id,
                       %s                                                     AS dim_label
                """ + LEAD_SCOPE_JOINS + """
                LEFT JOIN lead_status lst ON lst.id = ar.lead_status_id
                WHERE a.institute_id = :instituteId
                  AND ar.submitted_at >= :fromTs
                  AND ar.submitted_at <  :toTs
                  AND ar.audience_status = 'ACTIVE'
                  AND COALESCE(lst.group_key, ulp.conversion_status) = :stageKey
                """ + LEAD_SCOPE_PREDICATES + """
                ORDER BY COALESCE(ar.user_id, ar.student_user_id, ar.id), ar.submitted_at DESC, ar.id
            )
            SELECT reason_key, dim_id, MAX(dim_label) AS dim_label, COUNT(*) AS n
            FROM base
            GROUP BY reason_key, dim_id
            """;

    /** {dim_id expression, dim_label expression} for a groupBy value. */
    private static String[] lossReasonDimension(String groupBy) {
        return switch (groupBy) {
            case "COUNSELLOR" -> new String[]{
                    "COALESCE(lu.user_id, ulp.assigned_counselor_id, '" + UNASSIGNED_ACTOR_ID + "')",
                    "CAST(NULL AS text)"};
            case "SOURCE" -> {
                String src = ReportSourceSql.effective("ar.source_type", "a.campaign_type");
                yield new String[]{src, src};
            }
            case "AUDIENCE" -> new String[]{"ar.audience_id", "a.campaign_name"};
            default -> new String[]{"CAST(NULL AS text)", "CAST(NULL AS text)"};
        };
    }

    @Transactional(readOnly = true)
    public LossReasonReportDTO getLossReasons(String instituteId, String fromDate, String toDate,
                                              String teamId, String counsellorUserId,
                                              String audienceId, String groupBy, String stageKey,
                                              String callerUserId) {
        String dimension = Optional.ofNullable(trimToNull(groupBy)).map(String::toUpperCase).orElse("COUNSELLOR");
        if (!Set.of("NONE", "COUNSELLOR", "SOURCE", "AUDIENCE").contains(dimension)) dimension = "COUNSELLOR";
        String stage = Optional.ofNullable(trimToNull(stageKey)).map(String::toUpperCase).orElse("LOST");

        LeadReportSettingService.ReportSettings settings = settingService.get(instituteId);
        Window w = resolveWindow(fromDate, toDate, settings.timezone());
        String scopeCsv = scopeResolver.resolveScopeUsersCsv(
                instituteId, callerUserId, trimToNull(teamId), trimToNull(counsellorUserId));
        MapSqlParameterSource p = baseParams(instituteId, w, scopeCsv, audienceId)
                .addValue("stageKey", stage, Types.VARCHAR);

        // Catalog: stage label, and the sub-statuses in display order.
        String[] stageLabel = {stage};
        Map<String, LossReasonReportDTO.Reason> reasonByKey = new LinkedHashMap<>();
        RowCallbackHandler catalogCollector = rs -> {
            String key = rs.getString("status_key");
            if (rs.getString("parent_id") == null) {
                if (stage.equals(key) && rs.getString("label") != null) stageLabel[0] = rs.getString("label");
                return;
            }
            reasonByKey.put(key, LossReasonReportDTO.Reason.builder()
                    .statusKey(key).label(rs.getString("label")).color(rs.getString("color")).count(0).build());
        };
        jdbc.query(STAGE_CATALOG_SQL, p, catalogCollector);

        String[] dim = lossReasonDimension(dimension);
        String sql = String.format(LOSS_REASONS_SQL_TEMPLATE, dim[0], dim[1]);
        List<LossReasonReportDTO.BreakdownRow> breakdown = new ArrayList<>();
        long[] totals = {0L, 0L}; // total, no reason
        RowCallbackHandler countCollector = rs -> {
            String reason = rs.getString("reason_key");
            long n = rs.getLong("n");
            totals[0] += n;
            if (stage.equals(reason)) {
                totals[1] += n;
            } else {
                // A key missing from the catalog cannot happen today, keep it rather than drop counts.
                LossReasonReportDTO.Reason r = reasonByKey.computeIfAbsent(reason, k -> LossReasonReportDTO.Reason
                        .builder().statusKey(k).label(k).count(0).build());
                r.setCount(r.getCount() + n);
            }
            breakdown.add(LossReasonReportDTO.BreakdownRow.builder()
                    .dimensionId(rs.getString("dim_id"))
                    .dimensionLabel(rs.getString("dim_label"))
                    .statusKey(reason)
                    .count(n)
                    .build());
        };
        jdbc.query(sql, p, countCollector);

        if ("NONE".equals(dimension)) {
            breakdown.clear();
        } else {
            if ("COUNSELLOR".equals(dimension)) {
                Set<String> ids = breakdown.stream().map(LossReasonReportDTO.BreakdownRow::getDimensionId)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                ids.remove(UNASSIGNED_ACTOR_ID);
                Map<String, String> nameById = resolveNames(ids);
                breakdown.forEach(r -> r.setDimensionLabel(displayName(r.getDimensionId(), nameById)));
            } else {
                breakdown.forEach(r -> {
                    if (r.getDimensionLabel() == null || r.getDimensionLabel().isBlank()) {
                        r.setDimensionLabel(r.getDimensionId());
                    }
                });
            }
            breakdown.sort((a, b) -> Long.compare(b.getCount(), a.getCount()));
        }

        return LossReasonReportDTO.builder()
                .stageKey(stage)
                .stageLabel(stageLabel[0])
                .groupBy(dimension)
                .total(totals[0])
                .noReason(totals[1])
                .reasons(reasonByKey.values().stream().filter(r -> r.getCount() > 0).collect(Collectors.toList()))
                .breakdown(breakdown)
                .build();
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────

    /**
     * fromDate/toDate are dates in the INSTITUTE timezone; range predicates need UTC wall-clock
     * bounds (columns store UTC in timestamp-without-time-zone). Timestamp.valueOf(LocalDateTime)
     * round-trips the wall clock through JDBC regardless of JVM TZ, so the bind is exact.
     * Defaults to the last {@value #DEFAULT_RANGE_DAYS} days ending today (institute TZ).
     */
    private Window resolveWindow(String fromDate, String toDate, String tz) {
        ZoneId zone = zoneOf(tz);
        LocalDate today = LocalDate.now(zone);
        LocalDate to = parseOr(toDate, today);
        LocalDate from = parseOr(fromDate, to.minusDays(DEFAULT_RANGE_DAYS - 1L));
        return new Window(
                Timestamp.valueOf(from.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()),
                Timestamp.valueOf(to.plusDays(1).atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()));
    }

    private static ZoneId zoneOf(String tz) {
        try {
            return ZoneId.of(tz);
        } catch (Exception e) {
            log.warn("[PipelineReport] Invalid institute timezone '{}', falling back to Asia/Kolkata", tz);
            return ZoneId.of("Asia/Kolkata");
        }
    }

    private static LocalDate parseOr(String iso, LocalDate fallback) {
        if (iso == null || iso.isBlank()) return fallback;
        try {
            return LocalDate.parse(iso.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    /**
     * Common binds. scopeCsv is typed VARCHAR explicitly so a null bind keeps Postgres able to
     * infer the parameter type inside both ":scopeCsv IS NULL" and STRING_TO_ARRAY.
     */
    private static MapSqlParameterSource baseParams(String instituteId, Window w, String scopeCsv, String audienceId) {
        return new MapSqlParameterSource()
                .addValue("instituteId", instituteId)
                .addValue("fromTs", w.fromUtc(), Types.TIMESTAMP)
                .addValue("toTs", w.toUtc(), Types.TIMESTAMP)
                .addValue("scopeCsv", scopeCsv, Types.VARCHAR)
                .addValue("audienceId", trimToNull(audienceId), Types.VARCHAR);
    }

    /** Empty set → "" → STRING_TO_ARRAY('', ',') = {} → matches nothing (defaults make this moot). */
    private static String joinSet(Set<String> values) {
        return CollectionUtils.isEmpty(values) ? "" : String.join(",", values);
    }

    /** One auth-service batch; failures degrade to id-as-name instead of 500ing the report. */
    private Map<String, String> resolveNames(Collection<String> userIds) {
        List<String> ids = userIds.stream()
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .collect(Collectors.toList());
        if (ids.isEmpty()) return Collections.emptyMap();
        try {
            List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(ids);
            if (CollectionUtils.isEmpty(users)) return Collections.emptyMap();
            return users.stream()
                    .filter(u -> u != null && u.getId() != null)
                    .collect(Collectors.toMap(UserDTO::getId, u ->
                            Optional.ofNullable(u.getFullName()).orElse(u.getId()), (a, b) -> a));
        } catch (Exception ex) {
            log.warn("[PipelineReport] Failed to resolve user names: {}", ex.getMessage());
            return Collections.emptyMap();
        }
    }

    private static String displayName(String userId, Map<String, String> nameById) {
        if (SYSTEM_ACTOR_ID.equals(userId)) return SYSTEM_ACTOR_NAME;
        if (UNASSIGNED_ACTOR_ID.equals(userId)) return UNASSIGNED_ACTOR_NAME;
        return Optional.ofNullable(nameById.get(userId)).filter(s -> !s.isBlank()).orElse(userId);
    }

    private static String trimToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    /**
     * The ACTIVE counsellor-role users inside the resolved report scope — the
     * roster per-counsellor report rows must render even with zero activity.
     * Intersected with the role roster because a teamId-filtered scope CSV can
     * carry non-counsellor team members. Empty when the scope is unfiltered
     * (setup mode — nothing sensible to pad with).
     */
    private java.util.List<String> scopedActiveCounsellors(String instituteId, String scopeCsv) {
        if (scopeCsv == null || scopeCsv.isBlank()) return java.util.List.of();
        Set<String> counsellors = new java.util.HashSet<>(
                counsellorScopeService.allCounsellorUserIds(instituteId));
        return java.util.Arrays.stream(scopeCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty() && counsellors.contains(s))
                .distinct()
                .collect(Collectors.toList());
    }

    /** numerator/denominator * 100, one decimal; null when denominator is 0. */
    private static Double percentage(long num, long denom) {
        if (denom == 0) return null;
        return Math.round((num * 1000.0) / denom) / 10.0;
    }

    private static Double round1(Double v) {
        return v == null ? null : Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static Double getNullableDouble(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    /** UTC wall-clock window bounds: [fromUtc, toUtc). */
    private record Window(Timestamp fromUtc, Timestamp toUtc) {
    }
}
