package vacademy.io.admin_core_service.features.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.marketing.MarketingConstants;
import vacademy.io.admin_core_service.features.marketing.client.GoogleAdsApiClient;
import vacademy.io.admin_core_service.features.marketing.entity.AdAccount;
import vacademy.io.admin_core_service.features.marketing.entity.MarketingConnection;
import vacademy.io.admin_core_service.features.marketing.repository.AdAccountRepository;
import vacademy.io.admin_core_service.features.marketing.repository.MarketingConnectionRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Month;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Google Ads Keyword Planner lookups for the blog topic researcher (ai_service).
 *
 * <p>Search volume is the same whichever Google Ads account asks, so every institute's lookups go
 * through ONE platform-owned account: the Google Ads account that the institute named in
 * {@code marketing.google.ads.keyword-planner.institute-id} (Vacademy Admin) connected on its
 * Marketing screen. {@code ...customer-id} picks one of its accounts when it has several.
 * The developer token needs Basic access; an Explorer token answers DEVELOPER_TOKEN_NOT_APPROVED.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KeywordPlannerService {

    public static final int MAX_KEYWORDS = 1000;
    public static final int MAX_SEEDS = 20;

    private final GoogleAdsApiClient googleAdsApiClient;
    private final AdAccountRepository adAccountRepository;
    private final MarketingConnectionRepository connectionRepository;

    @Value("${marketing.google.ads.keyword-planner.institute-id:ca3c4734-7913-48a8-b116-f8f7e0c60eba}")
    private String plannerInstituteId;

    @Value("${marketing.google.ads.keyword-planner.customer-id:}")
    private String plannerCustomerId;

    /** Volume, competition, bids and 12 months of history for up to 1000 exact keywords. */
    public List<Map<String, Object>> historicalMetrics(List<String> keywords, String geo, String language) {
        List<String> clean = clean(keywords, MAX_KEYWORDS);
        if (clean.isEmpty()) return List.of();
        Map<String, Object> body = base(geo, language);
        body.put("keywords", clean);
        body.put("historicalMetricsOptions", Map.of("includeAverageCpc", true));
        JsonNode response = call("generateKeywordHistoricalMetrics", body);
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode row : response.path("results")) {
            out.add(metrics(row.path("text").asText(""), row.path("keywordMetrics")));
        }
        return out;
    }

    /** Related keyword ideas (with the same metrics) for up to 20 seed keywords. */
    public List<Map<String, Object>> ideas(List<String> seeds, String geo, String language, int limit) {
        List<String> clean = clean(seeds, MAX_SEEDS);
        if (clean.isEmpty()) return List.of();
        Map<String, Object> body = base(geo, language);
        body.put("keywordSeed", Map.of("keywords", clean));
        body.put("pageSize", Math.max(1, Math.min(limit, 1000)));
        body.put("includeAdultKeywords", false);
        JsonNode response = call("generateKeywordIdeas", body);
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode row : response.path("results")) {
            out.add(metrics(row.path("text").asText(""), row.path("keywordIdeaMetrics")));
            if (out.size() >= limit) break;
        }
        return out;
    }

    private JsonNode call(String method, Map<String, Object> body) {
        AdAccount account = plannerAccount();
        MarketingConnection connection = connectionRepository.findById(account.getConnectionId())
                .orElseThrow(() -> unavailable("Keyword Planner account has no Google connection"));
        return googleAdsApiClient.keywordPlan(method, account.getExternalAccountId(),
                account.getLoginCustomerId(), body, connection);
    }

    private AdAccount plannerAccount() {
        if (!googleAdsApiClient.isConfigured()) throw unavailable(GoogleAdsApiClient.DEVELOPER_TOKEN_MISSING);
        String wanted = GoogleAdsApiClient.digits(plannerCustomerId);
        return adAccountRepository.findByInstituteIdAndStatus(plannerInstituteId, MarketingConstants.STATUS_ACTIVE)
                .stream()
                .filter(a -> MarketingConstants.PLATFORM_GOOGLE.equals(a.getPlatform()))
                .filter(a -> wanted.isEmpty() || wanted.equals(GoogleAdsApiClient.digits(a.getExternalAccountId())))
                .findFirst()
                .orElseThrow(() -> unavailable("No active Google Ads account is connected for Keyword Planner"));
    }

    private static Map<String, Object> base(String geo, String language) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("language", "languageConstants/" + defaultDigits(language, "1000"));
        body.put("geoTargetConstants", List.of("geoTargetConstants/" + defaultDigits(geo, "2356")));
        body.put("keywordPlanNetwork", "GOOGLE_SEARCH");
        return body;
    }

    /** Int64 fields arrive as JSON strings; months as enum names. */
    static Map<String, Object> metrics(String keyword, JsonNode m) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("keyword", keyword);
        row.put("avg_monthly_searches", m.has("avgMonthlySearches") ? m.path("avgMonthlySearches").asLong() : null);
        row.put("competition", m.path("competition").asText(null));
        row.put("competition_index", m.has("competitionIndex") ? m.path("competitionIndex").asInt() : null);
        row.put("low_bid_micros", m.has("lowTopOfPageBidMicros") ? m.path("lowTopOfPageBidMicros").asLong() : null);
        row.put("high_bid_micros", m.has("highTopOfPageBidMicros") ? m.path("highTopOfPageBidMicros").asLong() : null);
        List<Map<String, Object>> monthly = new ArrayList<>();
        for (JsonNode v : m.path("monthlySearchVolumes")) {
            Integer month = monthNumber(v.path("month").asText(""));
            if (month == null) continue;
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("year", v.path("year").asInt());
            point.put("month", month);
            point.put("searches", v.path("monthlySearches").asLong());
            monthly.add(point);
        }
        row.put("monthly", monthly);
        return row;
    }

    private static Integer monthNumber(String name) {
        try {
            return Month.valueOf(name.toUpperCase()).getValue();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<String> clean(List<String> keywords, int max) {
        List<String> out = new ArrayList<>();
        if (keywords == null) return out;
        for (String k : keywords) {
            if (k == null) continue;
            String t = k.trim().replaceAll("\\s+", " ").toLowerCase();
            // Keyword Planner refuses keywords over 80 characters or 10 words.
            if (t.isEmpty() || t.length() > 80 || t.split(" ").length > 10 || out.contains(t)) continue;
            out.add(t);
            if (out.size() >= max) break;
        }
        return out;
    }

    private static String defaultDigits(String value, String fallback) {
        String d = GoogleAdsApiClient.digits(value);
        return d.isEmpty() ? fallback : d;
    }

    private static VacademyException unavailable(String message) {
        return new VacademyException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
