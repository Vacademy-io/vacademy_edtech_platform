package vacademy.io.admin_core_service.features.media_service.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.media_service.service.MediaFileOwnerLookup;

import java.util.Map;
import java.util.Set;

/** Server-to-server: who a stored file belongs to (see {@link MediaFileOwnerLookup}). */
@RestController
@RequestMapping("/admin-core-service/internal/media-file-owner/v1")
public class MediaFileOwnerInternalController {

    private final MediaFileOwnerLookup lookup;

    public MediaFileOwnerInternalController(MediaFileOwnerLookup lookup) {
        this.lookup = lookup;
    }

    @GetMapping
    public ResponseEntity<Map<String, Set<String>>> owner(@RequestParam("fileId") String fileId) {
        return ResponseEntity.ok(lookup.lookup(fileId));
    }

    @GetMapping("/course-member")
    public ResponseEntity<Boolean> courseMember(@RequestParam("fileId") String fileId,
                                                @RequestParam("userId") String userId) {
        return ResponseEntity.ok(lookup.isCourseMember(fileId, userId));
    }
}
