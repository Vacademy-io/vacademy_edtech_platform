package vacademy.io.admin_core_service.features.live_session.provider.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbCameraBackgroundService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Institute camera background for Vacademy Meet classes (see BbbCameraBackgroundService).
 *
 * <ul>
 * <li>Admin (JWT, institute admin): GET / POST / DELETE {@code /camera-background}.</li>
 * <li>{@code GET /meeting/bbb-client-settings?instituteId=}: no JWT. The BBB server fetches it
 * when a class is created; it carries only the public address of the image.</li>
 * <li>{@code GET /meeting/bbb-camera-image/{instituteId}/{version}/board.jpg}: no JWT. The image
 * itself, so it loads even where the CDN host is blocked.</li>
 * </ul>
 */
@RestController
@RequestMapping("/admin-core-service/live-sessions/provider")
@RequiredArgsConstructor
@Slf4j
public class BbbCameraBackgroundController {

    private final BbbCameraBackgroundService service;
    private final InstituteAccessValidator instituteAccessValidator;

    @GetMapping("/camera-background")
    public ResponseEntity<Map<String, Object>> get(@RequestAttribute("user") CustomUserDetails user,
            @RequestParam String instituteId) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(view(instituteId));
    }

    @PostMapping(value = "/camera-background", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> upload(@RequestAttribute("user") CustomUserDetails user,
            @RequestParam String instituteId, @RequestParam("file") MultipartFile file) throws IOException {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        service.save(instituteId, file);
        log.info("[BBB] Camera background updated; instituteId={}, userId={}", instituteId, user.getUserId());
        return ResponseEntity.ok(view(instituteId));
    }

    @DeleteMapping("/camera-background")
    public ResponseEntity<Map<String, Object>> remove(@RequestAttribute("user") CustomUserDetails user,
            @RequestParam String instituteId) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        service.remove(instituteId);
        log.info("[BBB] Camera background removed; instituteId={}, userId={}", instituteId, user.getUserId());
        return ResponseEntity.ok(view(instituteId));
    }

    @GetMapping(value = "/meeting/bbb-client-settings", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> clientSettings(@RequestParam String instituteId) {
        String json = service.activeConfig(instituteId).map(c -> service.clientSettingsJson(c, instituteId)).orElse("{}");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(json);
    }

    /**
     * The institute's image, served from here so a network that blocks the CDN host still gets
     * it. No JWT (the browser inside BBB loads it as a picture); the folder is the version, so
     * a replaced image is a new address and this one can be cached for good.
     */
    @GetMapping(value = "/meeting/bbb-camera-image/{instituteId}/{version}/board.jpg", produces = MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> image(@PathVariable String instituteId, @PathVariable long version) {
        return service.imageBytes(instituteId, version)
                .map(bytes -> ResponseEntity.ok()
                        .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePublic().immutable())
                        .contentType(MediaType.IMAGE_JPEG)
                        .body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private Map<String, Object> view(String instituteId) {
        Map<String, Object> out = new LinkedHashMap<>();
        var config = service.activeConfig(instituteId);
        out.put("enabled", config.isPresent());
        out.put("image_url", config.map(c -> c.imageDirUrl() + BbbCameraBackgroundService.FILE_NAME).orElse(null));
        out.put("version", config.map(BbbCameraBackgroundService.Config::version).orElse(null));
        return out;
    }
}
