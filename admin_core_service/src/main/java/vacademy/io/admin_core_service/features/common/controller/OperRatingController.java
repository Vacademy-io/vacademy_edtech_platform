package vacademy.io.admin_core_service.features.common.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.common.dto.RatingDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingDetailDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingFilterDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingSummaryProjection;
import vacademy.io.admin_core_service.features.common.service.RatingService;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleAnswer;
import vacademy.io.common.auth.config.PageConstants;
import vacademy.io.common.auth.model.CustomUserDetails;

@RestController
@RequestMapping("/admin-core-service/open/rating")
public class OperRatingController {
    @Autowired
    private RatingService ratingService;

    /** {@code open.people.answer}: how much of its writer each rating in the two lists below carries. */
    @Autowired
    private OpenPeopleAnswer openPeopleAnswer;


    @PostMapping("/get-package-ratings")
    public ResponseEntity<Page<RatingDetailDTO>> getPackageRatings(@RequestBody RatingFilterDTO ratingFilterDTO,
                                                                   @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_NUMBER) int pageNo,
                                                                   @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_SIZE) int pageSize) {
        return ResponseEntity.ok(withWriters(ratingService.getRatingsForPackage(ratingFilterDTO,pageNo,pageSize)));
    }

    @PostMapping("/get-source-ratings")
    public ResponseEntity<Page<RatingDetailDTO>> getSourceRatings(@RequestBody RatingFilterDTO ratingFilterDTO,
                                                                  @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_NUMBER) int pageNo,
                                                                  @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_SIZE) int pageSize) {
        return ResponseEntity.ok(withWriters(ratingService.getRatingsForSource(ratingFilterDTO,pageNo,pageSize, null)));
    }

    /** The same page. In minimal mode each rating on it carries the copy of its writer. */
    private Page<RatingDetailDTO> withWriters(Page<RatingDetailDTO> ratings) {
        if (ratings != null && openPeopleAnswer.minimal()) {
            ratings.forEach(rating -> rating.setUser(openPeopleAnswer.rater(rating.getUser())));
        }
        return ratings;
    }

    @GetMapping("/summary")
    public ResponseEntity<RatingSummaryProjection> getSourceRatingsSummary(String sourceType,
                                                                           String sourceId) {
        return ResponseEntity.ok(ratingService.getRatingSummaryProjectionForSource(sourceType, sourceId));
    }

    @GetMapping("/package-summary")
    public ResponseEntity<RatingSummaryProjection> getPackageRatingsSummary(String sourceType,
                                                                            String sourceId) {
        return ResponseEntity.ok(ratingService.getRatingSummaryProjectionForPackage(sourceType, sourceId));
    }
}
