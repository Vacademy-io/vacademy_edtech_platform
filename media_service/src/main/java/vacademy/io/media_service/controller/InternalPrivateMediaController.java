package vacademy.io.media_service.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.media_service.dto.FormUploadGrantRequest;
import vacademy.io.media_service.service.FormUploadGrantService;
import vacademy.io.media_service.service.LessonFileService;

import java.util.List;
import java.util.Map;

/**
 * Service-to-service only (the internal-route HMAC check applies). Called by the service that
 * accepted a public form submission, so the form's institute staff can open its attachments.
 * See {@link FormUploadGrantService}.
 */
@RestController
@RequestMapping("/media-service/internal/private-media")
@RequiredArgsConstructor
public class InternalPrivateMediaController {

    private final FormUploadGrantService formUploadGrantService;
    private final LessonFileService lessonFileService;

    @PostMapping("/form-upload-grants")
    public ResponseEntity<Map<String, Integer>> grantFormUploads(
            @RequestBody(required = false) FormUploadGrantRequest request) {
        int granted = request == null ? 0
                : formUploadGrantService.grant(request.getInstituteId(), request.getFormId(), request.getUrls());
        return ResponseEntity.ok(Map.of("granted", granted));
    }

    /** Lesson files move behind signed, expiring links. Body: file ids; answer: what happened to each. */
    @PostMapping("/lesson-files/protect")
    public ResponseEntity<Map<String, String>> protectLessonFiles(@RequestBody(required = false) List<String> fileIds) {
        return ResponseEntity.ok(lessonFileService.protect(fileIds));
    }

    /** Undo of {@link #protectLessonFiles}. */
    @PostMapping("/lesson-files/restore")
    public ResponseEntity<Map<String, String>> restoreLessonFiles(@RequestBody(required = false) List<String> fileIds) {
        return ResponseEntity.ok(lessonFileService.restore(fileIds));
    }
}
