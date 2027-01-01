package vacademy.io.admin_core_service.features.catalog_api.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.common.dto.RatingDetailDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingSummaryProjection;
import vacademy.io.admin_core_service.features.common.entity.Rating;
import vacademy.io.admin_core_service.features.common.enums.RatingSourceEnum;
import vacademy.io.admin_core_service.features.common.enums.StatusEnum;
import vacademy.io.admin_core_service.features.common.repository.RatingRepository;
import vacademy.io.admin_core_service.features.common.service.RatingService;
import vacademy.io.admin_core_service.features.packages.enums.PackageSessionStatusEnum;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Timestamp;
import java.util.*;

/**
 * GET /courses/{id}/reviews of the Catalogue API: the approved reviews of one catalogue course,
 * the same ones the hosted store's course page shows (open get-package-ratings + package-summary:
 * ACTIVE ratings of the package and of its ACTIVE / HIDDEN batches), newest first.
 *
 * <p>A reviewer is printed by full name only (the username can be an email address or a phone
 * number). {@code text} is null for a star-only rating.
 */
@Service
@RequiredArgsConstructor
public class CatalogReviewService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    /** The most approved ratings read for one course; pages past them come back empty. */
    static final int MAX_READ = 2_000;

    private static final List<String> RATING_STATUSES = List.of(StatusEnum.ACTIVE.name());
    private static final List<String> BATCH_STATUSES =
            List.of(PackageSessionStatusEnum.ACTIVE.name(), PackageSessionStatusEnum.HIDDEN.name());
    private static final List<String> SOURCE_TYPES =
            List.of(RatingSourceEnum.PACKAGE.name(), RatingSourceEnum.PACKAGE_SESSION.name());

    private final CatalogApiService catalog;
    private final RatingRepository ratings;
    private final RatingService ratingService;

    public Map<String, Object> reviews(String instituteId, String id, int page, int pageSize) {
        if (page < 1) throw CatalogApiService.invalid("page starts at 1.", "page");
        if (pageSize < 1 || pageSize > CatalogApiService.MAX_PAGE_SIZE) {
            throw CatalogApiService.invalid("page_size must be between 1 and " + CatalogApiService.MAX_PAGE_SIZE + ".",
                    "page_size");
        }
        // 404 unless this institute's catalogue lists the course.
        String packageId = catalog.packageIdOf(instituteId, id);

        RatingSummaryProjection summary =
                ratingService.getRatingSummaryProjectionForPackage(RatingSourceEnum.PACKAGE.name(), packageId);

        // The open list query has no order of its own, so the newest-first order is set here.
        List<Rating> all = new ArrayList<>(ratings.getAllRatingsWithFilter(RATING_STATUSES, BATCH_STATUSES,
                SOURCE_TYPES, packageId, PageRequest.of(0, MAX_READ)).getContent());
        all.sort(Comparator.comparing(Rating::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())));

        int from = (int) Math.min((long) (page - 1) * pageSize, all.size());
        int to = Math.min(from + pageSize, all.size());
        List<Rating> slice = all.subList(from, to);
        List<RatingDetailDTO> rows = slice.isEmpty()
                ? List.of()
                : ratingService.mapRatingPageToDetailDTO(new PageImpl<>(new ArrayList<>(slice))).getContent();

        List<Map<String, Object>> data = new ArrayList<>(rows.size());
        for (RatingDetailDTO r : rows) data.add(reviewView(r));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("course_id", id);
        out.put("summary", summaryView(summary));
        out.put("data", data);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("total", all.size());
        out.put("has_more", to < all.size());
        return out;
    }

    static Map<String, Object> reviewView(RatingDetailDTO r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("rating", r.getPoints());
        m.put("text", blankToNull(r.getText()));
        UserDTO user = r.getUser();
        m.put("reviewer_name", user == null ? null : blankToNull(user.getFullName()));
        m.put("created_at", iso(r.getCreatedAt()));
        return m;
    }

    static Map<String, Object> summaryView(RatingSummaryProjection s) {
        int count = s == null || s.getTotalReviews() == null ? 0 : s.getTotalReviews();
        Map<String, Object> stars = new LinkedHashMap<>();
        stars.put("5", percent(s == null ? null : s.getPercentFiveStar()));
        stars.put("4", percent(s == null ? null : s.getPercentFourStar()));
        stars.put("3", percent(s == null ? null : s.getPercentThreeStar()));
        stars.put("2", percent(s == null ? null : s.getPercentTwoStar()));
        stars.put("1", percent(s == null ? null : s.getPercentOneStar()));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("average_rating", count == 0 || s.getAverageRating() == null ? null : s.getAverageRating());
        m.put("review_count", count);
        m.put("star_percents", stars);
        return m;
    }

    private static double percent(Double v) {
        return v == null ? 0.0 : v;
    }

    private static String iso(Timestamp t) {
        return t == null ? null : t.toInstant().toString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
