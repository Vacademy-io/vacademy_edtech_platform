package vacademy.io.admin_core_service.features.catalogue_analytics.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.catalogue_analytics.dto.CatalogueAnalyticsResponse;
import vacademy.io.admin_core_service.features.catalogue_analytics.dto.PublicPagesAnalyticsResponse;
import vacademy.io.admin_core_service.features.catalogue_analytics.repository.CataloguePageEventRepository;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class CatalogueAnalyticsQueryService {

    /** A year of daily points is already more than any chart should render. */
    private static final int MAX_DAYS = 365;

    /** The page families the public-pages widget can be narrowed to. */
    private static final Set<String> FILTER_PAGE_TYPES = Set.of("invite", "audience_form", "product_page");

    @Autowired
    private CataloguePageEventRepository repository;

    @Autowired
    private InstituteAccessValidator accessValidator;

    public CatalogueAnalyticsResponse summary(CustomUserDetails user, String instituteId, int days) {
        // instituteId comes from the caller, so it MUST be checked against the
        // caller's own authorities — otherwise any admin could read any
        // institute's traffic by changing one query parameter.
        accessValidator.validateUserAccess(user, instituteId);

        int window = Math.max(1, Math.min(days, MAX_DAYS));
        Instant to = Instant.now();
        Instant from = to.minus(window, ChronoUnit.DAYS);
        Timestamp tsFrom = Timestamp.from(from);
        Timestamp tsTo = Timestamp.from(to);

        List<Object[]> totals = repository.totals(instituteId, tsFrom, tsTo);
        long views = 0, visitors = 0, sessions = 0;
        if (!totals.isEmpty() && totals.get(0) != null) {
            Object[] row = totals.get(0);
            views = num(row, 0);
            visitors = num(row, 1);
            sessions = num(row, 2);
        }

        List<CatalogueAnalyticsResponse.DailyPoint> daily = new ArrayList<>();
        for (Object[] r : repository.dailyTotals(instituteId, tsFrom, tsTo)) {
            daily.add(CatalogueAnalyticsResponse.DailyPoint.builder()
                    .day(String.valueOf(r[0]))
                    .views(num(r, 1))
                    .visitors(num(r, 2))
                    .build());
        }

        return CatalogueAnalyticsResponse.builder()
                .views(views)
                .visitors(visitors)
                .sessions(sessions)
                .leads(0)
                .daily(daily)
                .pages(named(repository.byPage(instituteId, tsFrom, tsTo)))
                .sources(named(repository.bySource(instituteId, tsFrom, tsTo)))
                .build();
    }

    /**
     * Invite links, product pages, audience forms and payment pages for one
     * institute over the last `days` days. Same access rule as summary().
     */
    public PublicPagesAnalyticsResponse publicPages(CustomUserDetails user, String instituteId, int days,
                                                    String timeZone, List<String> pageTypeFilter,
                                                    List<String> entityFilter, String legacyEntityId) {
        accessValidator.validateUserAccess(user, instituteId);
        PublicPagesFilter f = PublicPagesFilter.of(pageTypeFilter, entityFilter, legacyEntityId);

        int window = Math.max(1, Math.min(days, MAX_DAYS));
        Instant to = Instant.now();
        Timestamp tsFrom = Timestamp.from(to.minus(window, ChronoUnit.DAYS));
        Timestamp tsTo = Timestamp.from(to);

        PublicPagesAnalyticsResponse.PublicPagesAnalyticsResponseBuilder out = PublicPagesAnalyticsResponse.builder();
        List<Object[]> totals = repository.publicTotals(instituteId, tsFrom, tsTo,
                f.allTypes(), f.pageTypes(), f.narrowedTypes(), f.entityKeys());
        if (!totals.isEmpty() && totals.get(0) != null) {
            Object[] r = totals.get(0);
            out.views(num(r, 0)).visitors(num(r, 1)).sessions(num(r, 2))
                    .formStarts(num(r, 3)).leads(num(r, 4)).checkouts(num(r, 5))
                    .purchases(num(r, 6)).signups(num(r, 7)).paymentFailures(num(r, 8));
        }

        List<PublicPagesAnalyticsResponse.Revenue> revenue = new ArrayList<>();
        for (Object[] r : repository.publicRevenue(instituteId, tsFrom, tsTo,
                f.allTypes(), f.pageTypes(), f.narrowedTypes(), f.entityKeys())) {
            revenue.add(PublicPagesAnalyticsResponse.Revenue.builder()
                    .currency(String.valueOf(r[0]))
                    .amount(r[1] instanceof BigDecimal b ? b
                            : r[1] instanceof Number n ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.ZERO)
                    .purchases(num(r, 2))
                    .build());
        }

        List<PublicPagesAnalyticsResponse.DailyPoint> daily = new ArrayList<>();
        for (Object[] r : repository.publicDaily(instituteId, tsFrom, tsTo, zone(timeZone),
                f.allTypes(), f.pageTypes(), f.narrowedTypes(), f.entityKeys())) {
            daily.add(PublicPagesAnalyticsResponse.DailyPoint.builder()
                    .day(String.valueOf(r[0]))
                    .views(num(r, 1))
                    .visitors(num(r, 2))
                    .leads(num(r, 3))
                    .enrolments(num(r, 4))
                    .build());
        }

        List<PublicPagesAnalyticsResponse.LinkRow> links = new ArrayList<>();
        for (Object[] r : repository.publicTopLinks(instituteId, tsFrom, tsTo,
                f.allTypes(), f.pageTypes(), f.narrowedTypes(), f.entityKeys())) {
            links.add(PublicPagesAnalyticsResponse.LinkRow.builder()
                    .pageType(String.valueOf(r[0]))
                    .entityId(String.valueOf(r[1]))
                    .name(r[2] == null ? null : String.valueOf(r[2]))
                    .views(num(r, 3))
                    .visitors(num(r, 4))
                    .formStarts(num(r, 5))
                    .leads(num(r, 6))
                    .enrolments(num(r, 7))
                    .build());
        }

        return out
                .revenue(revenue)
                .daily(daily)
                .pageTypes(breakdown(repository.publicByPageType(instituteId, tsFrom, tsTo,
                        f.allTypes(), f.pageTypes(), f.narrowedTypes(), f.entityKeys())))
                .links(links)
                .sources(breakdown(repository.publicSources(instituteId, tsFrom, tsTo,
                        f.allTypes(), f.pageTypes(), f.narrowedTypes(), f.entityKeys())))
                .entities(entities(repository.publicEntities(instituteId, tsFrom, tsTo)))
                .build();
    }

    /**
     * The widget filter as the four query parameters.
     *
     * Page types and picked links combine per type: with Invite and Form chosen
     * and form X picked, the result is every invite plus only form X. Picking
     * links with no type chosen shows just those links. Nothing chosen is all.
     *
     * Every list is non-empty (a placeholder stands in), because an empty IN
     * list is invalid SQL. Unknown types and malformed keys are dropped, and
     * the counts are capped so a crafted URL cannot build a huge IN list.
     */
    record PublicPagesFilter(boolean allTypes, List<String> pageTypes,
                             List<String> narrowedTypes, List<String> entityKeys) {

        private static final String NONE = "__none__";
        private static final int MAX_KEYS = 50;

        static PublicPagesFilter of(List<String> types, List<String> entities, String legacyEntityId) {
            Set<String> chosen = new LinkedHashSet<>();
            if (types != null) {
                for (String t : types) {
                    String v = t == null ? "" : t.trim().toLowerCase(Locale.ROOT);
                    if (FILTER_PAGE_TYPES.contains(v)) chosen.add(v);
                }
            }

            Set<String> keys = new LinkedHashSet<>();
            Set<String> keyTypes = new LinkedHashSet<>();
            List<String> raw = new ArrayList<>();
            if (entities != null) raw.addAll(entities);
            // Older dashboards send one entityId next to one pageType.
            if (legacyEntityId != null && !legacyEntityId.isBlank() && chosen.size() == 1) {
                raw.add(chosen.iterator().next() + ":" + legacyEntityId.trim());
            }
            for (String e : raw) {
                if (e == null || keys.size() >= MAX_KEYS) continue;
                int sep = e.indexOf(':');
                if (sep <= 0) continue;
                String type = e.substring(0, sep).trim().toLowerCase(Locale.ROOT);
                String id = e.substring(sep + 1).trim();
                if (!FILTER_PAGE_TYPES.contains(type) || id.isEmpty() || id.length() > 64) continue;
                keys.add(type + "|" + id);
                keyTypes.add(type);
            }

            Set<String> effective = new LinkedHashSet<>(chosen);
            effective.addAll(keyTypes);
            boolean all = effective.isEmpty();
            return new PublicPagesFilter(all,
                    all ? List.of(NONE) : List.copyOf(effective),
                    keyTypes.isEmpty() ? List.of(NONE) : List.copyOf(keyTypes),
                    keys.isEmpty() ? List.of(NONE) : List.copyOf(keys));
        }
    }

    /**
     * The browser zone for day buckets. Region ids only (Asia/Kolkata): Postgres
     * reads a bare offset such as +05:30 with the POSIX sign, the wrong way round.
     */
    private String zone(String timeZone) {
        if (timeZone == null || !timeZone.contains("/")) return "UTC";
        try {
            return ZoneId.of(timeZone.trim()).getId();
        } catch (Exception e) {
            return "UTC";
        }
    }

    private List<PublicPagesAnalyticsResponse.LinkRow> entities(List<Object[]> rows) {
        List<PublicPagesAnalyticsResponse.LinkRow> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(PublicPagesAnalyticsResponse.LinkRow.builder()
                    .pageType(String.valueOf(r[0]))
                    .entityId(String.valueOf(r[1]))
                    .name(r[2] == null ? null : String.valueOf(r[2]))
                    .views(num(r, 3))
                    .build());
        }
        return out;
    }

    private List<PublicPagesAnalyticsResponse.Breakdown> breakdown(List<Object[]> rows) {
        List<PublicPagesAnalyticsResponse.Breakdown> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(PublicPagesAnalyticsResponse.Breakdown.builder()
                    .name(r[0] == null ? "" : String.valueOf(r[0]))
                    .views(num(r, 1))
                    .visitors(num(r, 2))
                    .leads(num(r, 3))
                    .enrolments(num(r, 4))
                    .build());
        }
        return out;
    }

    private List<CatalogueAnalyticsResponse.NamedCount> named(List<Object[]> rows) {
        List<CatalogueAnalyticsResponse.NamedCount> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(CatalogueAnalyticsResponse.NamedCount.builder()
                    .name(r[0] == null ? "" : String.valueOf(r[0]))
                    .views(num(r, 1))
                    .visitors(num(r, 2))
                    .build());
        }
        return out;
    }

    /** Native COUNT() comes back as Long on Postgres and BigInteger elsewhere. */
    private long num(Object[] row, int i) {
        Object v = row.length > i ? row[i] : null;
        return v instanceof Number n ? n.longValue() : 0L;
    }
}
