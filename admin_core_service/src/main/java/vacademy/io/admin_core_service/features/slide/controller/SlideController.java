package vacademy.io.admin_core_service.features.slide.controller;

import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsCourseContent;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AnswerKeySurface;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.WithoutAnswerKeys;
import vacademy.io.admin_core_service.features.slide.dto.*;
import vacademy.io.admin_core_service.features.slide.service.SlideService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/slide/v1")
@AllArgsConstructor
public class SlideController {
    private final SlideService slideService;
    private final ReadRule readRule;
    private final ReadTestsCourseContent readTests;

    @PostMapping("/add-update-document-slide")
    public ResponseEntity<String> addDocumentSlide(@RequestBody AddDocumentSlideDTO addDocumentSlideDTO,
                                                   @RequestParam("chapterId") String chapterId,
                                                   @RequestParam String moduleId,
                                                   @RequestParam String subjectId,
                                                   @RequestParam String packageSessionId,
                                                   @RequestParam("instituteId") String instituteId,
                                                   @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(slideService.addOrUpdateDocumentSlide(addDocumentSlideDTO, chapterId,moduleId,subjectId,packageSessionId, instituteId, user));
    }

    @PostMapping("/add-update-video-slide")
    public ResponseEntity<String> addVideoSlide(@RequestBody AddVideoSlideDTO addVideoSlideDTO,
                                                @RequestParam String chapterId,
                                                @RequestParam String moduleId,
                                                @RequestParam String subjectId,
                                                @RequestParam String packageSessionId,
                                                @RequestParam String instituteId,
                                                @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(slideService.addOrUpdateVideoSlide(addVideoSlideDTO, chapterId,moduleId,subjectId,packageSessionId, instituteId, user));
    }

    @WithoutAnswerKeys(AnswerKeySurface.AUTHORING)
    @GetMapping("/get-slides/{chapterId}")
    public ResponseEntity<List<SlideDetailProjection>> getSlidesByChapterId(@PathVariable String chapterId, @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("slide.ofChapter", "not_staff", user, () -> readTests.authorsChapter(user, chapterId));
        return ResponseEntity.ok(slideService.getSlidesByChapterId(chapterId, user));
    }

    @PutMapping("/update-status")
    public ResponseEntity<String> updateSlideStatus(
            @RequestParam String chapterId,
            @RequestParam String slideId,
            @RequestParam String instituteId,
            @RequestParam String status,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(slideService.updateSlideStatus(instituteId, chapterId, slideId, status, user));
    }

    @PutMapping("/update-slide-order")
    public ResponseEntity<String> updateSlideOrder(@RequestBody List<UpdateSlideOrderDTO> updateSlideOrderDTOs, @RequestParam String chapterId, @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(slideService.updateSlideOrder(updateSlideOrderDTOs, chapterId, user));
    }

    @PostMapping("/copy")
    public ResponseEntity<String> copySlide(
            @RequestParam String slideId,
            @RequestParam String oldChapterId,
            @RequestParam String oldModuleId,
            @RequestParam String oldSubjectId,
            @RequestParam String oldPackageSessionId,
            @RequestParam String newChapterId,
            @RequestParam String newModuleId,
            @RequestParam String newSubjectId,
            @RequestParam String newPackageSessionId,
            @RequestParam(required = false) String slideStatus,
            @RequestParam(required = false) String position,
            @RequestAttribute("user") CustomUserDetails user) {
        String message = slideService.copySlide(slideId,oldChapterId, oldModuleId, oldSubjectId, oldPackageSessionId,newChapterId, newModuleId, newSubjectId, newPackageSessionId, slideStatus, position, user);
        return ResponseEntity.ok(message);
    }

    @PostMapping("/move")
    public ResponseEntity<String> moveSlide(
            @RequestParam String slideId,
            @RequestParam String oldChapterId,
            @RequestParam String oldModuleId,
            @RequestParam String oldSubjectId,
            @RequestParam String oldPackageSessionId,
            @RequestParam String newChapterId,
            @RequestParam String newModuleId,
            @RequestParam String newSubjectId,
            @RequestParam String newPackageSessionId,
            @RequestParam(required = false) String slideStatus,
            @RequestParam(required = false) String position,
            @RequestAttribute("user") CustomUserDetails user) {
        String message = slideService.moveSlide(slideId,
                oldChapterId,
                oldModuleId,
                oldSubjectId,
                oldPackageSessionId,
                newChapterId,
                newModuleId,
                newSubjectId,
                newPackageSessionId,
                slideStatus,
                position,
                user);
        return ResponseEntity.ok(message);
    }

    @WithoutAnswerKeys(AnswerKeySurface.AUTHORING)
    @GetMapping("/slides")
    public ResponseEntity<List<SlideDTO>> getSlides(String chapterId,
                                                    @RequestAttribute(name = "user", required = false) CustomUserDetails user) {
        readRule.require("slide.ofChapter", "not_staff", user, () -> readTests.authorsChapter(user, chapterId));
        return ResponseEntity.ok(slideService.getSlides(chapterId));
    }

    @WithoutAnswerKeys(AnswerKeySurface.AUTHORING)
    @GetMapping("/slide")
    public ResponseEntity<SlideDTO> getSlideById(@RequestParam String slideId,
                                                 @RequestAttribute(name = "user", required = false) CustomUserDetails user) {
        readRule.require("slide.one", "not_member", user, () -> readTests.readsSlide(user, slideId));
        return ResponseEntity.ok(slideService.getSlideDTOById(slideId));
    }

    @GetMapping("/slide-counts-by-source-type")
    public ResponseEntity<List<SlideTypeReadTimeProjection>> getSlideCountsBySourceType(
        @RequestParam String packageSessionId
    ) {
        List<SlideTypeReadTimeProjection> result = slideService.getSlideCountsBySourceType(packageSessionId);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/learner-slide-counts-by-source-type")
    public ResponseEntity<List<SlideTypeReadTimeProjection>> getLearnerSlideCountsBySourceType(
        @RequestParam String packageSessionId
    ) {
        List<SlideTypeReadTimeProjection> result = slideService.getSlideCountsBySourceTypeForLearner(packageSessionId);
        return ResponseEntity.ok(result);
    }

}
