package vacademy.io.admin_core_service.features.content_library;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.AddToChapterRequest;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.NewCourseRequest;
import vacademy.io.admin_core_service.features.content_library.ContentLibraryDeliveryDtos.Result;
import vacademy.io.common.auth.model.CustomUserDetails;

/** Puts Content Library items into the caller's own courses. Institute staff only. */
@RestController
@RequestMapping("/admin-core-service/content-library/v1")
@RequiredArgsConstructor
public class ContentLibraryDeliveryController {

    private final ContentLibraryDeliveryService service;
    private final InstituteAccessValidator accessValidator;

    @PostMapping("/create-course")
    public ResponseEntity<Result> createCourse(@RequestAttribute("user") CustomUserDetails user,
                                               @RequestParam("instituteId") String instituteId,
                                               @RequestBody NewCourseRequest request) {
        accessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(service.createCourse(instituteId, request, user));
    }

    @PostMapping("/add-to-chapter")
    public ResponseEntity<Result> addToChapter(@RequestAttribute("user") CustomUserDetails user,
                                               @RequestParam("instituteId") String instituteId,
                                               @RequestBody AddToChapterRequest request) {
        accessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(service.addToChapter(instituteId, request, user));
    }
}
