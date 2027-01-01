package vacademy.io.admin_core_service.features.catalog_api.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.catalog_api.CatalogApiException;
import vacademy.io.admin_core_service.features.common.dto.RatingDetailDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingSummaryProjection;
import vacademy.io.admin_core_service.features.common.entity.Rating;
import vacademy.io.admin_core_service.features.common.repository.RatingRepository;
import vacademy.io.admin_core_service.features.common.service.RatingService;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The reviews view: which ratings, how a page is asked for, and what a review shows. */
class CatalogReviewServiceTest {

    CatalogApiService catalog;
    RatingRepository repository;
    RatingService ratingService;
    CatalogReviewService service;

    @BeforeEach
    void setUp() {
        catalog = mock(CatalogApiService.class);
        repository = mock(RatingRepository.class);
        ratingService = mock(RatingService.class);
        service = new CatalogReviewService(catalog, repository, ratingService);
        when(catalog.packageIdOf("inst-1", "c1")).thenReturn("pkg-1");
        // Writers are attached as the open route does it: one user per rating.
        when(ratingService.mapRatingPageToDetailDTO(any())).thenAnswer(inv -> {
            Page<Rating> page = inv.getArgument(0);
            List<RatingDetailDTO> out = new ArrayList<>();
            for (Rating r : page.getContent()) {
                RatingDetailDTO d = r.mapToRatingDetailDTO();
                UserDTO u = new UserDTO();
                u.setId(r.getUserId());
                u.setFullName("  Name " + r.getUserId() + " ");
                u.setUsername("someone@example.com");
                d.setUser(u);
                out.add(d);
            }
            return new PageImpl<>(out);
        });
    }

    static Rating rating(String id, double points, String text, String at) {
        Rating r = new Rating();
        r.setId(id);
        r.setPoints(points);
        r.setText(text);
        r.setUserId("u-" + id);
        r.setStatus("ACTIVE");
        r.setSourceId("pkg-1");
        r.setSourceType("PACKAGE");
        r.setCreatedAt(at == null ? null : Timestamp.from(Instant.parse(at)));
        return r;
    }

    /** What the newest-first query answers for {@code pageable}, out of {@code total}. */
    void answers(Pageable pageable, long total, Rating... rs) {
        when(repository.findRatingsWithFilterNewestFirst(any(), any(), any(), eq("pkg-1"), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(rs), pageable, total));
    }

    static RatingSummaryProjection summary(Integer total, Double avg, Double five) {
        RatingSummaryProjection s = mock(RatingSummaryProjection.class);
        when(s.getTotalReviews()).thenReturn(total);
        when(s.getAverageRating()).thenReturn(avg);
        when(s.getPercentFiveStar()).thenReturn(five);
        return s;
    }

    @Test
    @SuppressWarnings("unchecked")
    void readsTheStoresApprovedRatingsOfTheCoursesPackageInTheQuerysOrder() {
        answers(PageRequest.of(0, 20), 3, rating("b", 5, "great", "2026-12-20T00:00:00Z"),
                rating("a", 4, "ok", "2026-12-01T00:00:00Z"), rating("c", 3, "  ", null));
        RatingSummaryProjection three = summary(3, 4.0, 33.3);
        when(ratingService.getRatingSummaryProjectionForPackage("PACKAGE", "pkg-1")).thenReturn(three);

        Map<String, Object> out = service.reviews("inst-1", "c1", 1, 20);

        verify(repository).findRatingsWithFilterNewestFirst(eq(List.of("ACTIVE")), eq(List.of("ACTIVE", "HIDDEN")),
                eq(List.of("PACKAGE", "PACKAGE_SESSION")), eq("pkg-1"), eq(PageRequest.of(0, 20)));
        List<Map<String, Object>> data = (List<Map<String, Object>>) out.get("data");
        assertThat(data).extracting(m -> m.get("id")).containsExactly("b", "a", "c");
        assertThat(data.get(0)).containsEntry("rating", 5.0).containsEntry("text", "great")
                .containsEntry("reviewer_name", "Name u-b").containsEntry("created_at", "2026-12-20T00:00:00Z")
                .doesNotContainKey("user");
        assertThat(data.get(2)).containsEntry("text", null).containsEntry("created_at", null);
        assertThat(out).containsEntry("course_id", "c1").containsEntry("total", 3L).containsEntry("has_more", false);
        Map<String, Object> s = (Map<String, Object>) out.get("summary");
        assertThat(s).containsEntry("average_rating", 4.0).containsEntry("review_count", 3);
        assertThat((Map<String, Object>) s.get("star_percents")).containsEntry("5", 33.3).containsEntry("1", 0.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void asksTheQueryForThePageAndLooksUpOnlyItsWriters() {
        answers(PageRequest.of(0, 2), 3, rating("a", 5, "1", "2026-12-05T00:00:00Z"),
                rating("b", 5, "2", "2026-12-04T00:00:00Z"));
        answers(PageRequest.of(1, 2), 3, rating("c", 5, "3", "2026-12-03T00:00:00Z"));
        answers(PageRequest.of(8, 2), 3);

        assertThat(service.reviews("inst-1", "c1", 1, 2)).containsEntry("has_more", true).containsEntry("total", 3L);
        Map<String, Object> second = service.reviews("inst-1", "c1", 2, 2);
        assertThat((List<Map<String, Object>>) second.get("data")).extracting(m -> m.get("id")).containsExactly("c");
        assertThat(second).containsEntry("has_more", false);
        Map<String, Object> past = service.reviews("inst-1", "c1", 9, 2);
        assertThat((List<Map<String, Object>>) past.get("data")).isEmpty();
        assertThat(past).containsEntry("has_more", false).containsEntry("total", 3L);
        verify(ratingService, times(2)).mapRatingPageToDetailDTO(any()); // never for an empty page
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPageTooFarForTheDatabaseIsEmptyWithTheRealTotal() {
        answers(PageRequest.of(0, 1), 3, rating("a", 5, "1", "2026-12-05T00:00:00Z"));
        Map<String, Object> out = service.reviews("inst-1", "c1", Integer.MAX_VALUE, 100);
        assertThat((List<?>) out.get("data")).isEmpty();
        assertThat(out).containsEntry("total", 3L).containsEntry("has_more", false);
        verify(ratingService, never()).mapRatingPageToDetailDTO(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCourseWithoutReviewsHasNoAverage() {
        answers(PageRequest.of(0, 20), 0);
        RatingSummaryProjection none = summary(0, null, null);
        when(ratingService.getRatingSummaryProjectionForPackage("PACKAGE", "pkg-1")).thenReturn(none);
        Map<String, Object> out = service.reviews("inst-1", "c1", 1, 20);
        assertThat((Map<String, Object>) out.get("summary")).containsEntry("average_rating", null)
                .containsEntry("review_count", 0);
        assertThat((List<?>) out.get("data")).isEmpty();
    }

    @Test
    void aCourseOutsideTheCatalogueIsNotFound() {
        when(catalog.packageIdOf("inst-1", "other"))
                .thenThrow(new CatalogApiException(HttpStatus.NOT_FOUND, "not_found", "Course not found."));
        assertThatThrownBy(() -> service.reviews("inst-1", "other", 1, 20)).isInstanceOf(CatalogApiException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsABadPage() {
        assertThatThrownBy(() -> service.reviews("inst-1", "c1", 0, 20)).isInstanceOf(CatalogApiException.class);
        assertThatThrownBy(() -> service.reviews("inst-1", "c1", 1, 101)).isInstanceOf(CatalogApiException.class);
        verifyNoInteractions(catalog, repository);
    }
}
