package vacademy.io.admin_core_service.features.live_session.provider.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.media.service.FileService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Backs the BBB "vacademy-media-upload" plugin: the teacher picks an MP3/MP4 in the
 * "Share an external video" popup, the browser PUTs it straight to storage and gets
 * back a public link to share.
 *
 * <ol>
 * <li>POST /init {"token","fileName","size"} → {"uploadUrl","contentType","ticket"}</li>
 * <li>browser PUTs the file to uploadUrl</li>
 * <li>POST /complete {"token","ticket"} → {"url"}</li>
 * </ol>
 *
 * No JWT: the plugin runs inside the BBB client, so both calls are authenticated by
 * the HMAC token in the moderator's join URL (BbbMediaUploadTokenService). Bodies are
 * read by hand with a hard cap because the endpoints are unauthenticated, and any
 * content type is accepted so the plugin can post text/plain (no CORS preflight).
 */
@RestController
@RequestMapping("/admin-core-service/live-sessions/provider/meeting/bbb-media")
@RequiredArgsConstructor
@Slf4j
public class BbbMediaUploadController {

    static final String SOURCE = "BBB_SHARED_MEDIA";
    static final long MAX_MP3_BYTES = 50L * 1024 * 1024;
    static final long MAX_MP4_BYTES = 200L * 1024 * 1024;
    static final int MAX_UPLOADS_PER_MEETING_PER_HOUR = 30;
    private static final int MAX_BODY_BYTES = 4096;
    private static final int MAX_BASE_NAME = 60;
    private static final long HOUR_MS = 60 * 60 * 1000L;

    private final BbbMediaUploadTokenService tokenService;
    private final FileService fileService;
    private final MediaService mediaService;
    private final ObjectMapper objectMapper;

    /** meetingId → {window start, uploads in window}. Per pod; a guard against loops, not a quota. */
    private final Map<String, long[]> uploadWindows = new ConcurrentHashMap<>();

    @PostMapping(value = "/init", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> init(HttpServletRequest request) {
        if (!tokenService.isConfigured()) {
            return error(404, "disabled");
        }
        JsonNode body = readBody(request);
        if (body == null) {
            return error(400, "bad_request");
        }
        Optional<BbbMediaUploadTokenService.Claims> claims = tokenService.verifyJoinToken(text(body, "token"));
        if (claims.isEmpty()) {
            return error(401, "invalid_token");
        }
        String fileName = text(body, "fileName");
        String extension = extensionOf(fileName);
        if (extension == null) {
            return error(400, "unsupported_type");
        }
        long size = body.path("size").isIntegralNumber() ? body.path("size").asLong() : 0;
        if (size <= 0) {
            return error(400, "bad_request");
        }
        if (size > (extension.equals("mp3") ? MAX_MP3_BYTES : MAX_MP4_BYTES)) {
            return error(413, "too_large");
        }
        String meetingId = claims.get().meetingId();
        if (!uploadAllowed(meetingId)) {
            return error(429, "too_many_uploads");
        }
        String contentType = extension.equals("mp3") ? "audio/mpeg" : "video/mp4";
        try {
            Map<String, String> presigned = fileService.getPresignedUploadUrl(
                    safeFileName(fileName, extension), contentType, SOURCE, meetingId);
            String uploadUrl = presigned.get("url");
            String ticket = tokenService.mintTicket(meetingId, presigned.get("id"));
            if (uploadUrl == null || ticket == null) {
                return error(502, "storage_unavailable");
            }
            log.info("[BBB] Media upload started; meetingId={}, userId={}, fileId={}, bytes={}",
                    meetingId, claims.get().subject(), presigned.get("id"), size);
            return ResponseEntity.ok(Map.of("uploadUrl", uploadUrl, "contentType", contentType, "ticket", ticket));
        } catch (Exception e) {
            log.warn("[BBB] Media upload init failed; meetingId={}: {}", meetingId, e.getMessage());
            return error(502, "storage_unavailable");
        }
    }

    @PostMapping(value = "/complete", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> complete(HttpServletRequest request) {
        if (!tokenService.isConfigured()) {
            return error(404, "disabled");
        }
        JsonNode body = readBody(request);
        if (body == null) {
            return error(400, "bad_request");
        }
        Optional<BbbMediaUploadTokenService.Claims> claims = tokenService.verifyJoinToken(text(body, "token"));
        Optional<BbbMediaUploadTokenService.Claims> ticket = tokenService.verifyTicket(text(body, "ticket"));
        if (claims.isEmpty() || ticket.isEmpty()
                || !claims.get().meetingId().equals(ticket.get().meetingId())) {
            return error(401, "invalid_token");
        }
        String fileId = ticket.get().subject();
        try {
            String url = mediaService.getFilePublicUrlByIdWithoutExpiry(fileId);
            // BBB only accepts https links in the external video popup.
            if (url == null || !url.startsWith("https://")) {
                return error(502, "storage_unavailable");
            }
            return ResponseEntity.ok(Map.of("url", url));
        } catch (Exception e) {
            log.warn("[BBB] Media upload link failed; fileId={}: {}", fileId, e.getMessage());
            return error(502, "storage_unavailable");
        }
    }

    private JsonNode readBody(HttpServletRequest request) {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            return null;
        }
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length == 0 || bytes.length > MAX_BODY_BYTES) {
                return null;
            }
            JsonNode root = objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8));
            return root != null && root.isObject() ? root : null;
        } catch (IOException e) {
            return null;
        }
    }

    private boolean uploadAllowed(String meetingId) {
        long now = System.currentTimeMillis();
        long[] window = uploadWindows.compute(meetingId, (k, w) -> w == null || now - w[0] >= HOUR_MS
                ? new long[] { now, 1 }
                : new long[] { w[0], w[1] + 1 });
        if (uploadWindows.size() > 5_000) {
            uploadWindows.values().removeIf(w -> now - w[0] >= HOUR_MS);
        }
        return window[1] <= MAX_UPLOADS_PER_MEETING_PER_HOUR;
    }

    private static String text(JsonNode body, String field) {
        JsonNode node = body.get(field);
        return node != null && node.isTextual() ? node.asText() : null;
    }

    /** "mp3" or "mp4"; null for anything else. */
    static String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp3")) {
            return "mp3";
        }
        return lower.endsWith(".mp4") ? "mp4" : null;
    }

    /**
     * The name goes into the storage key, the public link and an internal query string,
     * so only letters, digits and dashes survive.
     */
    static String safeFileName(String fileName, String extension) {
        String name = fileName.trim();
        String base = name.substring(0, name.length() - extension.length() - 1)
                .replaceAll("[^A-Za-z0-9]+", "-")
                .replaceAll("^-+", "");
        if (base.length() > MAX_BASE_NAME) {
            base = base.substring(0, MAX_BASE_NAME);
        }
        base = base.replaceAll("-+$", "");
        return (base.isEmpty() ? "media" : base) + "." + extension;
    }

    private static ResponseEntity<Map<String, String>> error(int status, String code) {
        return ResponseEntity.status(status).body(Map.of("error", code));
    }
}
