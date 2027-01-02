package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import vacademy.io.admin_core_service.features.audience.dto.CounselorPerformanceDTO;
import vacademy.io.admin_core_service.features.audience.dto.LeadReportProjections;
import vacademy.io.admin_core_service.features.audience.dto.LeadReportSummaryDTO;
import vacademy.io.admin_core_service.features.audience.dto.LeadSlaConfigDTO;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Builds the two read-only Lead Reports endpoints: a summary (KPIs + breakdowns + daily trend)
 * and per-counsellor performance. Pure aggregation over existing tables — never writes anything,
 * so it can never break any business rule. Date range defaults to the last 30 days when omitted.
 *
 * Every report is RBAC-scoped to the caller via {@link ReportScopeResolver} (same rules as
 * the sales dashboard), and optionally narrowed by team, counsellor, audience/campaign and
 * source-type dimensions.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeadReportService {

    private final AudienceResponseRepository audienceResponseRepository;
    private final LeadStatusRepository leadStatusRepository;
    private final LeadSlaConfigService leadSlaConfigService;
    private final AuthService authService;
    private final ReportScopeResolver reportScopeResolver;
    private final vacademy.io.admin_core_service.features.counsellor_workbench.service.CounsellorScopeService counsellorScopeService;
    private final LeadReportSettingService settingService;
    private final LeadDeduplicationService leadDeduplicationService;
    private final AdmissionReportService admissionReportService;

    private static final int DEFAULT_RANGE_DAYS = 30;

    // ─────────────────────────────────────────────────────────────────────
    // Lead Reports — summary
    // ─────────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public LeadReportSummaryDTO getLeadSummary(String instituteId, String fromDate, String toDate,
                                               String teamId, String counsellorUserId,
                                               String audienceId, String sourceType,
                                               List<String> centreIds, String callerUserId) {
        DateRange range = resolveRange(fromDate, toDate, instituteId);
        LeadSlaConfigDTO.TatReminder tat = resolveTat(instituteId); // null when TAT disabled
        Integer tatMinutes = tat != null ? tat.getTatMinutes() : null;
        Integer tatMinutesParam = tatMinutes != null ? tatMinutes : 0;
        String tatRule = tat != null ? tat.getWorkingHoursRule() : null;

        ReportScopeResolver.Scope scope = reportScopeResolver.resolveCentreScope(
                instituteId, callerUserId, teamId, counsellorUserId, centreIds);
        String scopeCsv = scope.usersCsv();
        String audienceFilter = trimToNull(audienceId);
        String sourceFilter = trimToNull(sourceType);
        // Same lead set as the leads list: duplicates drop out where Lead Settings keeps them on
        // the Duplicate Leads tab, so the totals here match the list a drill-through opens.
        boolean excludeDuplicates = leadDeduplicationService.duplicatesTabOnly(instituteId);
        // Converted leads drop out too where All Leads hides them (hideConvertedInAllLeads), so
        // Total Leads here equals the All Leads count. The Converted KPI stays admissions-based.
        boolean excludeConverted = settingService.get(instituteId).hideConvertedInAllLeads();

        // One pass over the lead set for every figure below (it used to be read six times).
        SummaryParts parts = SummaryParts.of(audienceResponseRepository.findReportSummaryAggregates(
                instituteId, range.from, range.to, range.zone, tatMinutesParam, tatRule,
                scopeCsv, audienceFilter, sourceFilter, scope.centreCsv(), excludeDuplicates, excludeConverted));
        LeadReportProjections.TotalsProjection totals = parts.totals();
        LeadReportProjections.ResponseStatsProjection response = parts.response();
        List<LeadReportProjections.StatusCountProjection> statusRows = parts.status();
        List<LeadReportProjections.SourceCountProjection> sourceRows = parts.sources();
        List<LeadReportProjections.TierCountProjection> tierRows = parts.tiers();
        List<LeadReportProjections.DailyTrendProjection> trendRows = parts.trend();

        long total = nz(totals != null ? totals.getTotalLeads() : null);
        // Converted = admissions in the window (per student x month, exactly as the Admissions,
        // Sources and Counsellors tabs count them), not the enquiries whose own status reads
        // CONVERTED — a student usually converts on one enquiry of several, or on an older one.
        List<AdmissionReportService.AdmissionRow> admissions =
                filteredAdmissions(instituteId, fromDate, toDate, scopeCsv, scope.centreCsv(),
                        audienceFilter, sourceFilter);
        long converted = admissions.size();
        long lost = nz(totals != null ? totals.getLostLeads() : null);
        long active = nz(totals != null ? totals.getActiveLeads() : null);
        long overdue = nz(totals != null ? totals.getOverdueLeads() : null);
        long responded = nz(response != null ? response.getRespondedLeads() : null);
        Double avgResponseMin = response != null ? response.getAvgResponseMinutes() : null;
        Double medianResponseMin = response != null ? response.getMedianResponseMinutes() : null;
        Long tatMet = (tatMinutes == null || response == null) ? null : response.getTatMetCount();

        LeadReportSummaryDTO.Totals totalsDto = LeadReportSummaryDTO.Totals.builder()
                .totalLeads(total)
                .convertedLeads(converted)
                .lostLeads(lost)
                .activeLeads(active)
                .conversionRate(percentage(converted, total))
                .respondedLeads(responded)
                .avgResponseMinutes(avgResponseMin)
                .medianResponseMinutes(medianResponseMin)
                .tatMetCount(tatMet)
                .tatMetRate(tatMet == null ? null : percentage(tatMet, responded))
                .overdueLeads(overdue)
                .build();

        // Resolve status_key → (label, color, parent, group) from the catalog so the FE doesn't need
        // a second call. Inactive rows included: a lead can still sit on a retired sub-status, and
        // it must keep its label and roll up into its stage. Null keys are skipped.
        Map<String, LeadStatus> catalog = new java.util.HashMap<>();
        for (LeadStatus ls : leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(instituteId)) {
            if (ls.getStatusKey() == null) continue;
            LeadStatus prev = catalog.get(ls.getStatusKey());
            // Prefer the active row if a key ever repeats.
            if (prev == null || (!Boolean.TRUE.equals(prev.getIsActive()) && Boolean.TRUE.equals(ls.getIsActive()))) {
                catalog.put(ls.getStatusKey(), ls);
            }
        }

        List<LeadReportSummaryDTO.StatusBreakdown> statusBreakdown = statusRows.stream()
                .map(r -> {
                    LeadStatus s = r.getStatusKey() == null ? null : catalog.get(r.getStatusKey());
                    return LeadReportSummaryDTO.StatusBreakdown.builder()
                            .statusKey(r.getStatusKey())
                            .label(s != null ? s.getLabel() : r.getStatusKey())
                            .color(s != null ? s.getColor() : null)
                            .count(nz(r.getLeadCount()))
                            .parentId(s != null ? s.getParentId() : null)
                            .groupKey(s != null && s.getGroupKey() != null ? s.getGroupKey() : r.getStatusKey())
                            .build();
                })
                .collect(Collectors.toList());

        // Admissions per source (the student's first enquiry), merged onto the lead rows; a source
        // with admissions but no new lead in the window still gets a row.
        Map<String, Long> admissionsBySource = new java.util.LinkedHashMap<>();
        Set<String> admissionSourceFromCampaign = new java.util.HashSet<>();
        for (AdmissionReportService.AdmissionRow a : admissions) {
            admissionsBySource.merge(a.source(), 1L, Long::sum);
            if (a.fromCampaign()) admissionSourceFromCampaign.add(a.source());
        }
        List<LeadReportSummaryDTO.SourceBreakdown> sourceBreakdown = new java.util.ArrayList<>(sourceRows.stream()
                .map(r -> LeadReportSummaryDTO.SourceBreakdown.builder()
                        .sourceType(r.getSourceType())
                        .campaignType(Boolean.TRUE.equals(r.getFromCampaignType()) ? r.getSourceType() : null)
                        .total(nz(r.getTotalCount()))
                        .converted(Optional.ofNullable(admissionsBySource.remove(r.getSourceType())).orElse(0L))
                        .build())
                .collect(Collectors.toList()));
        admissionsBySource.forEach((source, n) -> sourceBreakdown.add(LeadReportSummaryDTO.SourceBreakdown.builder()
                .sourceType(source)
                .campaignType(admissionSourceFromCampaign.contains(source) ? source : null)
                .total(0)
                .converted(n)
                .build()));

        List<LeadReportSummaryDTO.TierBreakdown> tierBreakdown = tierRows.stream()
                .map(r -> LeadReportSummaryDTO.TierBreakdown.builder()
                        .tier(r.getTier())
                        .count(nz(r.getLeadCount()))
                        .build())
                .collect(Collectors.toList());

        // Daily converted = admissions by enrolment day, so the chart adds up to the KPI.
        Map<String, Long> admissionsByDay = admissions.stream()
                .filter(a -> a.day() != null)
                .collect(Collectors.groupingBy(AdmissionReportService.AdmissionRow::day, Collectors.counting()));
        List<LeadReportSummaryDTO.DailyTrendPoint> trend = fillTrendGaps(trendRows.stream()
                .map(r -> LeadReportSummaryDTO.DailyTrendPoint.builder()
                        .date(r.getDay() != null ? r.getDay().toString() : null)
                        .submitted(nz(r.getSubmittedCount()))
                        .converted(0)
                        .build())
                .collect(Collectors.toList()), range);
        trend.forEach(pt -> pt.setConverted(admissionsByDay.getOrDefault(pt.getDate(), 0L)));

        return LeadReportSummaryDTO.builder()
                .fromDate(range.fromLocal)
                .toDate(range.toLocal)
                .totals(totalsDto)
                .byStatus(statusBreakdown)
                .bySource(sourceBreakdown)
                .byTier(tierBreakdown)
                .trendByDay(trend)
                .excludesConverted(excludeConverted)
                .scopeCounsellorIds(trimToNull(teamId) != null && trimToNull(counsellorUserId) == null
                        && scopeCsv != null
                        ? java.util.Arrays.stream(scopeCsv.split(",")).filter(id -> !id.isBlank()).toList()
                        : null)
                .build();
    }

    // ─────────────────────────────────────────────────────────────────────
    // Counsellor performance
    // ─────────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public CounselorPerformanceDTO getCounselorPerformance(String instituteId, String fromDate, String toDate,
                                                           String teamId, String counsellorUserId,
                                                           String audienceId, String sourceType,
                                                           String callerUserId) {
        DateRange range = resolveRange(fromDate, toDate, instituteId);
        LeadSlaConfigDTO.TatReminder tat = resolveTat(instituteId);
        Integer tatMinutes = tat != null ? tat.getTatMinutes() : null;
        Integer tatMinutesParam = tatMinutes != null ? tatMinutes : 0;
        String tatRule = tat != null ? tat.getWorkingHoursRule() : null;

        String scopeCsv = reportScopeResolver.resolveScopeUsersCsv(
                instituteId, callerUserId, trimToNull(teamId), trimToNull(counsellorUserId));

        List<LeadReportProjections.CounselorRowProjection> raw = audienceResponseRepository
                .findReportCounselorPerformance(instituteId, range.from, range.to, tatMinutesParam, tatRule,
                        scopeCsv, trimToNull(audienceId), trimToNull(sourceType),
                        leadDeduplicationService.duplicatesTabOnly(instituteId));

        // Every ACTIVE counsellor in the caller's scope must get a row — the
        // SQL groups the lead DATA, so a counsellor with zero leads in the
        // window produced no row at all and read as "missing" in the report.
        // Zero rows are appended after the data-driven ones (below).
        List<String> scopedCounsellors = scopedActiveCounsellors(instituteId, scopeCsv);

        // Conversions = admissions in the window (per student x month, exactly as the Admissions
        // tab counts them) credited to the admission's counsellor, so this column, the Admissions
        // tab and the Revenue tab's admissions agree.
        Map<String, Long> admissionsByCounsellor = admissionsByCounsellor(instituteId, fromDate, toDate,
                scopeCsv, trimToNull(audienceId), trimToNull(sourceType));

        // Batch-resolve counsellor names (one call to auth-service for all ids
        // in the result AND the zero-padded roster).
        Map<String, String> nameById = Collections.emptyMap();
        List<String> ids = java.util.stream.Stream.concat(
                        java.util.stream.Stream.concat(
                                raw.stream().map(LeadReportProjections.CounselorRowProjection::getCounselorId),
                                admissionsByCounsellor.keySet().stream()),
                        scopedCounsellors.stream())
                .filter(s -> s != null && !s.isBlank()).distinct().collect(Collectors.toList());
        if (!ids.isEmpty()) {
            try {
                List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(ids);
                if (!CollectionUtils.isEmpty(users)) {
                    nameById = users.stream().filter(u -> u != null && u.getId() != null)
                            .collect(Collectors.toMap(UserDTO::getId, UserDTO::getFullName, (a, b) -> a));
                }
            } catch (Exception ex) {
                log.warn("[LeadReport] Failed to resolve counsellor names: {}", ex.getMessage());
            }
        }

        final Map<String, String> nameByIdFinal = nameById;
        List<CounselorPerformanceDTO.Row> rows = raw.stream().map(r -> {
            long assigned = nz(r.getLeadsAssigned());
            long responded = nz(r.getLeadsResponded());
            long conversions = admissionsByCounsellor.getOrDefault(r.getCounselorId(), 0L);
            Long tatMet = tatMinutes == null ? null : r.getTatMetCount();
            return CounselorPerformanceDTO.Row.builder()
                    .counselorId(r.getCounselorId())
                    .counselorName(Optional.ofNullable(nameByIdFinal.get(r.getCounselorId()))
                            .filter(s -> !s.isBlank())
                            .orElse(r.getCounselorId()))
                    .leadsAssigned(assigned)
                    .leadsResponded(responded)
                    .conversions(conversions)
                    .conversionRate(percentage(conversions, assigned))
                    .avgResponseMinutes(r.getAvgResponseMinutes())
                    .tatMetCount(tatMet)
                    .tatMetRate(tatMet == null ? null : percentage(tatMet, responded))
                    .openLeads(nz(r.getOpenLeads()))
                    .overdueLeads(nz(r.getOverdueLeads()))
                    .build();
        }).collect(Collectors.toList());

        // Zero rows for scoped active counsellors with no lead data in the
        // window, name-sorted after the data-driven rows.
        Set<String> presentIds = rows.stream()
                .map(CounselorPerformanceDTO.Row::getCounselorId)
                .collect(Collectors.toSet());
        // Counsellors with admissions but no lead in the window (an older lead converting now)
        // come first among the appended rows, then the scoped roster with nothing at all.
        java.util.stream.Stream.concat(
                        admissionsByCounsellor.keySet().stream()
                                .filter(id -> !presentIds.contains(id))
                                .sorted(),
                        scopedCounsellors.stream()
                                .filter(id -> !presentIds.contains(id) && !admissionsByCounsellor.containsKey(id)))
                .map(id -> CounselorPerformanceDTO.Row.builder()
                        .counselorId(id)
                        .counselorName(Optional.ofNullable(nameByIdFinal.get(id))
                                .filter(s -> !s.isBlank())
                                .orElse(id))
                        .leadsAssigned(0)
                        .leadsResponded(0)
                        .conversions(admissionsByCounsellor.getOrDefault(id, 0L))
                        .conversionRate(null)
                        .avgResponseMinutes(null)
                        .tatMetCount(tatMinutes == null ? null : 0L)
                        .tatMetRate(null)
                        .openLeads(0)
                        .overdueLeads(0)
                        .build())
                .sorted(Comparator.comparing((CounselorPerformanceDTO.Row r) -> r.getConversions() == 0)
                        .thenComparing(CounselorPerformanceDTO.Row::getCounselorName, String.CASE_INSENSITIVE_ORDER))
                .forEach(rows::add);

        // Summary: weighted averages so a few heavy counsellors don't get equal weight to outliers.
        long totalAssigned = rows.stream().mapToLong(CounselorPerformanceDTO.Row::getLeadsAssigned).sum();
        long totalConversions = rows.stream().mapToLong(CounselorPerformanceDTO.Row::getConversions).sum();
        double avgResponseWeighted = weightedAvg(
                rows.stream().filter(r -> r.getAvgResponseMinutes() != null && r.getLeadsResponded() > 0)
                        .collect(Collectors.toList()),
                r -> r.getAvgResponseMinutes(),
                r -> (double) r.getLeadsResponded());

        CounselorPerformanceDTO.Summary summary = CounselorPerformanceDTO.Summary.builder()
                .totalCounselors(rows.size())
                .avgResponseMinutes(Double.isNaN(avgResponseWeighted) ? null : avgResponseWeighted)
                .avgConversionRate(totalAssigned == 0 ? null : (totalConversions * 100.0) / totalAssigned)
                .build();

        return CounselorPerformanceDTO.builder()
                .fromDate(range.fromLocal)
                .toDate(range.toLocal)
                .tatMinutes(tatMinutes)
                .tatHours(tatMinutes == null ? null : (tatMinutes + 59) / 60)
                .rows(rows)
                .summary(summary)
                .build();
    }

    /**
     * Admissions in the window per counsellor, from the Admissions tab's own rows. The list and
     * source filters apply to the student's first enquiry (its list, its source), the same
     * attribution every admission figure uses. Admissions with no counsellor are left out, as
     * they have no row here.
     */
    private Map<String, Long> admissionsByCounsellor(String instituteId, String fromDate, String toDate,
                                                     String scopeCsv, String audienceId, String sourceType) {
        Map<String, Long> out = new java.util.HashMap<>();
        for (AdmissionReportService.AdmissionRow a : filteredAdmissions(
                instituteId, fromDate, toDate, scopeCsv, null, audienceId, sourceType)) {
            if (a.counsellorId() == null || a.counsellorId().isBlank()) continue;
            out.merge(a.counsellorId(), 1L, Long::sum);
        }
        return out;
    }

    /** The window's admission rows, narrowed by the report's campaign and source filters. */
    private List<AdmissionReportService.AdmissionRow> filteredAdmissions(String instituteId, String fromDate,
                                                                         String toDate, String scopeCsv, String centreCsv,
                                                                         String audienceId, String sourceType) {
        return admissionReportService.admissionRows(instituteId, fromDate, toDate, scopeCsv, centreCsv).stream()
                .filter(a -> audienceId == null || audienceId.equals(a.firstAudienceId()))
                .filter(a -> sourceType == null || sourceType.equalsIgnoreCase(a.source()))
                .collect(Collectors.toList());
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────

    private static String trimToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    /**
     * The ACTIVE counsellor-role users inside the resolved report scope — the
     * roster that per-counsellor reports must render even with zero activity.
     * The scope CSV may also carry non-counsellor ids (explicit teamId filters
     * list whole teams), so it's intersected with the role roster. Empty when
     * the scope is unfiltered (setup mode — nothing sensible to pad with).
     */
    private List<String> scopedActiveCounsellors(String instituteId, String scopeCsv) {
        if (scopeCsv == null || scopeCsv.isBlank()) return List.of();
        Set<String> counsellors = new java.util.HashSet<>(
                counsellorScopeService.allCounsellorUserIds(instituteId));
        return java.util.Arrays.stream(scopeCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty() && counsellors.contains(s))
                .distinct()
                .collect(Collectors.toList());
    }

    /** The TAT config when TAT is enabled; null otherwise (drives "is TAT shown?" downstream). */
    /**
     * The one-pass summary rows split back into the six result shapes the summary used to get from
     * six queries, with their old order: sources by lead count desc, the trend by day.
     */
    record SummaryParts(LeadReportProjections.TotalsProjection totals,
                        LeadReportProjections.ResponseStatsProjection response,
                        List<LeadReportProjections.StatusCountProjection> status,
                        List<LeadReportProjections.SourceCountProjection> sources,
                        List<LeadReportProjections.TierCountProjection> tiers,
                        List<LeadReportProjections.DailyTrendProjection> trend) {

        record Totals(Long getTotalLeads, Long getConvertedLeads, Long getLostLeads, Long getActiveLeads,
                      Long getOverdueLeads) implements LeadReportProjections.TotalsProjection { }

        record Response(Long getRespondedLeads, Double getAvgResponseMinutes, Double getMedianResponseMinutes,
                        Long getTatMetCount) implements LeadReportProjections.ResponseStatsProjection { }

        record Status(String getStatusKey, Long getLeadCount) implements LeadReportProjections.StatusCountProjection { }

        record Source(String getSourceType, Boolean getFromCampaignType, Long getTotalCount, Long getConvertedCount)
                implements LeadReportProjections.SourceCountProjection { }

        record Tier(String getTier, Long getLeadCount) implements LeadReportProjections.TierCountProjection { }

        record Day(java.sql.Date getDay, Long getSubmittedCount, Long getConvertedCount)
                implements LeadReportProjections.DailyTrendProjection { }

        static SummaryParts of(List<LeadReportProjections.SummaryAggregateProjection> rows) {
            LeadReportProjections.TotalsProjection totals = null;
            LeadReportProjections.ResponseStatsProjection response = null;
            List<LeadReportProjections.StatusCountProjection> status = new java.util.ArrayList<>();
            List<LeadReportProjections.SourceCountProjection> sources = new java.util.ArrayList<>();
            List<LeadReportProjections.TierCountProjection> tiers = new java.util.ArrayList<>();
            List<LeadReportProjections.DailyTrendProjection> trend = new java.util.ArrayList<>();
            for (LeadReportProjections.SummaryAggregateProjection r : rows == null
                    ? List.<LeadReportProjections.SummaryAggregateProjection>of() : rows) {
                switch (r.getKind()) {
                    case "TOTALS" -> totals = new Totals(r.getN1(), r.getN2(), r.getN3(), r.getN4(), r.getN5());
                    case "RESPONSE" -> response = new Response(r.getN1(), r.getD1(), r.getD2(), r.getN2());
                    case "STATUS" -> status.add(new Status(r.getGroupKey(), r.getN1()));
                    case "SOURCE" -> sources.add(new Source(r.getGroupKey(), r.getFlag(), r.getN1(), r.getN2()));
                    case "TIER" -> tiers.add(new Tier(r.getGroupKey(), r.getN1()));
                    case "DAY" -> trend.add(new Day(r.getGroupKey() == null ? null : java.sql.Date.valueOf(r.getGroupKey()),
                            r.getN1(), r.getN2()));
                    default -> log.warn("[LeadReport] unknown summary row kind {}", r.getKind());
                }
            }
            sources.sort(Comparator.comparing(
                    (LeadReportProjections.SourceCountProjection s) -> s.getTotalCount() == null ? 0L : s.getTotalCount())
                    .reversed());
            trend.sort(Comparator.comparing(LeadReportProjections.DailyTrendProjection::getDay,
                    Comparator.nullsLast(Comparator.naturalOrder())));
            return new SummaryParts(totals, response, status, sources, tiers, trend);
        }
    }

    private LeadSlaConfigDTO.TatReminder resolveTat(String instituteId) {
        try {
            LeadSlaConfigDTO sla = leadSlaConfigService.getSchedulerConfig(instituteId);
            if (sla != null && sla.getTatReminder() != null && sla.getTatReminder().isEnabled()) {
                return sla.getTatReminder();
            }
        } catch (Exception ex) {
            log.debug("[LeadReport] No SLA config for institute {}: {}", instituteId, ex.getMessage());
        }
        return null;
    }

    /**
     * Parse [from, to] as ISO yyyy-MM-dd days in the INSTITUTE timezone (report settings); default to
     * the last 30 days. Columns store UTC wall clock, so the query bounds are each day's local midnight
     * converted to UTC; fromLocal/toLocal keep the local midnights for the response.
     */
    private DateRange resolveRange(String fromDate, String toDate, String instituteId) {
        ZoneId zone;
        try {
            zone = ZoneId.of(settingService.get(instituteId).timezone());
        } catch (Exception e) {
            zone = ZoneId.of("Asia/Kolkata");
        }
        LocalDate today = LocalDate.now(zone);
        LocalDate to = parseOr(toDate, today);
        LocalDate from = parseOr(fromDate, to.minusDays(DEFAULT_RANGE_DAYS - 1L));
        // Inclusive-of-day on both ends; query uses '<' on the upper bound so add a day.
        return new DateRange(
                utcWallClock(from, zone),
                utcWallClock(to.plusDays(1), zone),
                from.atStartOfDay().toString(),
                to.plusDays(1).atStartOfDay().toString(),
                zone.getId());
    }

    private static String utcWallClock(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().toString();
    }

    private static LocalDate parseOr(String iso, LocalDate fallback) {
        if (iso == null || iso.isBlank()) return fallback;
        try { return LocalDate.parse(iso); } catch (Exception e) { return fallback; }
    }

    private static long nz(Long v) { return v == null ? 0L : v; }

    /** Longest window (days) the trend is padded for; past it the raw days are returned as-is. */
    private static final int MAX_TREND_FILL_DAYS = 3660;

    /**
     * One point per day of the window, zero where no lead came in. The SQL only returns days that
     * have leads, and the chart spaces points evenly, so quiet days used to vanish and the line
     * read as if leads arrived every day.
     */
    static List<LeadReportSummaryDTO.DailyTrendPoint> fillTrendGaps(
            List<LeadReportSummaryDTO.DailyTrendPoint> points, DateRange range) {
        LocalDate first;
        LocalDate endExclusive;
        try {
            first = LocalDate.parse(range.fromLocal.substring(0, 10));
            endExclusive = LocalDate.parse(range.toLocal.substring(0, 10));
        } catch (Exception e) {
            return points;
        }
        if (!first.isBefore(endExclusive)
                || java.time.temporal.ChronoUnit.DAYS.between(first, endExclusive) > MAX_TREND_FILL_DAYS) {
            return points;
        }
        Map<String, LeadReportSummaryDTO.DailyTrendPoint> byDay = points.stream()
                .filter(p -> p.getDate() != null)
                .collect(Collectors.toMap(LeadReportSummaryDTO.DailyTrendPoint::getDate, p -> p, (a, b) -> a));
        List<LeadReportSummaryDTO.DailyTrendPoint> filled = new java.util.ArrayList<>();
        for (LocalDate d = first; d.isBefore(endExclusive); d = d.plusDays(1)) {
            String key = d.toString();
            filled.add(byDay.getOrDefault(key, LeadReportSummaryDTO.DailyTrendPoint.builder()
                    .date(key).submitted(0L).converted(0L).build()));
        }
        return filled;
    }

    /** numerator/denominator * 100, rounded to one decimal; null when denominator is 0. */
    private static Double percentage(long num, long denom) {
        if (denom == 0) return null;
        return Math.round((num * 1000.0) / denom) / 10.0;
    }

    /** Sum(value * weight) / Sum(weight). Returns NaN when total weight is 0. */
    private static <T> double weightedAvg(List<T> rows,
                                          java.util.function.Function<T, Double> value,
                                          java.util.function.Function<T, Double> weight) {
        double num = 0, den = 0;
        for (T r : rows) {
            Double v = value.apply(r); Double w = weight.apply(r);
            if (v == null || w == null) continue;
            num += v * w; den += w;
        }
        return den == 0 ? Double.NaN : (num / den);
    }

    record DateRange(String from, String to, String fromLocal, String toLocal, String zone) {
        // from/to: ISO LocalDateTime strings (UTC wall clock) the native query CASTs to timestamp.
    }
}
