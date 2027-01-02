package vacademy.io.media_service.lesson_video;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.security.MediaFileReadGuard;
import vacademy.io.media_service.security.PersonFileCheck;
import vacademy.io.media_service.service.FileService;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Where the learner app asks how to play an uploaded video. */
@RestController
public class LessonVideoController {

    private final LessonVideoStreamService streams;
    private final FileService files;
    private final PersonFileCheck personCheck;
    private final MediaFileReadGuard readGuard;

    public LessonVideoController(LessonVideoStreamService streams, FileService files,
                                 PersonFileCheck personCheck, MediaFileReadGuard readGuard) {
        this.streams = streams;
        this.files = files;
        this.personCheck = personCheck;
        this.readGuard = readGuard;
    }

    /** {@code url}: the ordinary expiring link. {@code streamPath}: present when locked pieces are ready. */
    @GetMapping("/media-service/lesson-video/v1/source")
    public ResponseEntity<Map<String, String>> source(@RequestParam String fileId, HttpServletRequest request) {
        FileMetadata file = files.findMetadata(fileId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "File not found"));
        if (!personCheck.allow("lesson-video", file, request)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this file");
        }
        String url = files.getPublicUrl(fileId, true, readGuard.mayPublish("lesson-video", request));
        Map<String, String> out = new LinkedHashMap<>();
        Optional<String> pass = streams.passFor(file, readGuard.institutesOf(request), () -> url);
        if (pass.isPresent()) {
            // The original file's link is left out: with it, the locked pieces would protect nothing.
            out.put("streamPath", "/media-service/public/lesson-video/v1/index.m3u8?t=" + pass.get());
        } else {
            out.put("url", url);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(out);
    }

    @GetMapping("/media-service/public/lesson-video/v1/index.m3u8")
    public ResponseEntity<String> playlist(@RequestParam("t") String pass) {
        return streams.playlist(pass)
                .map(body -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.parseMediaType("application/vnd.apple.mpegurl")).body(body))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.FORBIDDEN).build());
    }

    @GetMapping("/media-service/public/lesson-video/v1/key")
    public ResponseEntity<byte[]> key(@RequestParam("t") String pass) {
        return streams.key(pass)
                .map(body -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).body(body))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.FORBIDDEN).build());
    }
}
