package vacademy.io.admin_core_service.features.common.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.features.common.dto.RatingDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingDetailDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingFilterDTO;
import vacademy.io.admin_core_service.features.common.dto.RatingSummaryProjection;
import vacademy.io.admin_core_service.features.common.service.RatingChangeRule;
import vacademy.io.admin_core_service.features.common.service.RatingService;
import vacademy.io.admin_core_service.features.learner_study_library.util.LearnerPeopleAnswer;
import vacademy.io.common.auth.config.PageConstants;
import vacademy.io.common.auth.model.CustomUserDetails;

@RestController
@RequestMapping("/admin-core-service/rating")
public class RatingController {

    @Autowired
    private  RatingService ratingService;

    @Autowired
    private RatingChangeRule ratingRule;

    @Autowired
    private ReadRule readRule;

    @Autowired
    private LearnerPeopleAnswer learnerPeople;

    @PostMapping
    public ResponseEntity<String>addRating(@RequestBody RatingDTO ratingDTO, @RequestAttribute("user") CustomUserDetails user) {
        String response = ratingService.addRating(ratingDTO, user);
        return ResponseEntity.ok(response);
    }

    @PutMapping
    public ResponseEntity<String>updateRating(@RequestBody RatingDTO ratingDTO, @RequestAttribute("user") CustomUserDetails user) {
        String response = ratingService.updateRating(ratingDTO, user);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/get-package-ratings")
    public ResponseEntity<Page<RatingDetailDTO>> getPackageRatings(@RequestBody RatingFilterDTO ratingFilterDTO,
                                                                   @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_NUMBER) int pageNo,
                                                                   @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_SIZE) int pageSize,
                                                                   @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(withWriters(ratingService.getRatingsForPackage(ratingFilterDTO,pageNo,pageSize)));
    }

    @PostMapping("/get-source-ratings")
    public ResponseEntity<Page<RatingDetailDTO>> getSourceRatings(@RequestBody RatingFilterDTO ratingFilterDTO,
                                                                   @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_NUMBER) int pageNo,
                                                                   @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_SIZE) int pageSize,
                                                                   @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(withWriters(ratingService.getRatingsForSource(ratingFilterDTO,pageNo,pageSize, user)));
    }

    /** The two lists any signed-in person may read: in minimal mode each rating carries the copy of its writer. */
    private Page<RatingDetailDTO> withWriters(Page<RatingDetailDTO> ratings) {
        if (ratings != null && learnerPeople.minimal()) {
            ratings.forEach(rating -> rating.setUser(learnerPeople.rater(rating.getUser())));
        }
        return ratings;
    }

    @PostMapping("/get-source-ratings-admin")
    public ResponseEntity<Page<RatingDetailDTO>> getSourceRatingsAdmin(@RequestBody RatingFilterDTO ratingFilterDTO,
                                                                       @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_NUMBER) int pageNo,
                                                                       @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_SIZE) int pageSize,
                                                                       @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("rating.sourceListAdmin", "not_staff", user,
                () -> ratingRule.worksWhereItIs(user, ratingFilterDTO.getSourceType(), ratingFilterDTO.getSourceId()));
        return ResponseEntity.ok(ratingService.getRatingsForSourceExcludingDeleted(ratingFilterDTO,pageNo,pageSize, user));
    }

    @GetMapping("/summary")
    public ResponseEntity<RatingSummaryProjection> getSourceRatingsSummary(String sourceType,
                                                                           String sourceId,
                                                                           @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(ratingService.getRatingSummaryProjectionForSource(sourceType, sourceId));
    }

    @GetMapping("/package-summary")
    public ResponseEntity<RatingSummaryProjection> getPackageRatingsSummary(String sourceType,
                                                                           String sourceId,
                                                                           @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(ratingService.getRatingSummaryProjectionForPackage(sourceType, sourceId));
    }
}
