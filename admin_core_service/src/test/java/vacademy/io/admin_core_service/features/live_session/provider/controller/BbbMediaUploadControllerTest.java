package vacademy.io.admin_core_service.features.live_session.provider.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.media.service.FileService;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The unauthenticated upload endpoints behind the BBB media upload plugin: only a
 * moderator's join token gets an upload URL, and only a ticket issued for that same
 * meeting turns an upload into a public link.
 */
class BbbMediaUploadControllerTest {

    private static final Clock NOW = Clock.fixed(Instant.parse("2026-01-10T10:00:00Z"), ZoneOffset.UTC);

    private final ObjectMapper mapper = new ObjectMapper();
    private final BbbMediaUploadTokenService tokens = new BbbMediaUploadTokenService("test-secret", "inst-1", NOW);
    private FileService fileService;
    private MediaService mediaService;
    private BbbMediaUploadController controller;

    @BeforeEach
    void setUp() {
        fileService = mock(FileService.class);
        mediaService = mock(MediaService.class);
        when(fileService.getPresignedUploadUrl(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Map.of("id", "file-1", "url", "https://storage.example.com/put"));
        when(mediaService.getFilePublicUrlByIdWithoutExpiry("file-1"))
                .thenReturn("https://cdn.example.com/BBB_SHARED_MEDIA/meet-1/x-song.mp3");
        controller = new BbbMediaUploadController(tokens, fileService, mediaService, mapper);
    }

    private MockHttpServletRequest request(Map<String, Object> body) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContent(mapper.writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private ResponseEntity<Map<String, String>> init(String token, String fileName, long size) throws Exception {
        return controller.init(request(Map.of("token", token, "fileName", fileName, "size", size)));
    }

    private ResponseEntity<Map<String, String>> complete(String token, String ticket) throws Exception {
        return controller.complete(request(Map.of("token", token, "ticket", ticket)));
    }

    @Test
    @DisplayName("upload then complete returns the public link")
    void happyPath() throws Exception {
        String token = tokens.mintJoinToken("meet-1", "teacher-1");

        ResponseEntity<Map<String, String>> started = init(token, "My Song (final).MP3", 1024);

        assertEquals(200, started.getStatusCode().value());
        assertEquals("audio/mpeg", started.getBody().get("contentType"));
        verify(fileService).getPresignedUploadUrl("My-Song-final.mp3", "audio/mpeg", "BBB_SHARED_MEDIA", "meet-1");
        ResponseEntity<Map<String, String>> done = complete(token, started.getBody().get("ticket"));
        assertEquals(200, done.getStatusCode().value());
        assertTrue(done.getBody().get("url").endsWith(".mp3"));
    }

    @Test
    @DisplayName("bad token, wrong type and oversized files never reach storage")
    void rejects() throws Exception {
        String token = tokens.mintJoinToken("meet-1", "teacher-1");

        assertEquals(401, init("mu1.forged.sig", "a.mp3", 10).getStatusCode().value());
        assertEquals(400, init(token, "a.pdf", 10).getStatusCode().value());
        assertEquals(400, init(token, "a.mp3", 0).getStatusCode().value());
        assertEquals(413, init(token, "a.mp3", BbbMediaUploadController.MAX_MP3_BYTES + 1).getStatusCode().value());
        assertEquals(413, init(token, "a.mp4", BbbMediaUploadController.MAX_MP4_BYTES + 1).getStatusCode().value());
        verify(fileService, never()).getPresignedUploadUrl(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("a join token cannot publish another meeting's upload or stand in for a ticket")
    void ticketIsBoundToMeeting() throws Exception {
        String token = tokens.mintJoinToken("meet-1", "teacher-1");
        String otherTicket = tokens.mintTicket("meet-2", "file-1");

        assertEquals(401, complete(token, otherTicket).getStatusCode().value());
        assertEquals(401, complete(token, token).getStatusCode().value());
        assertEquals(401, init(tokens.mintTicket("meet-1", "file-1"), "a.mp3", 10).getStatusCode().value());
        verify(mediaService, never()).getFilePublicUrlByIdWithoutExpiry(anyString());
    }

    @Test
    @DisplayName("uploads per meeting are capped")
    void rateLimited() throws Exception {
        String token = tokens.mintJoinToken("meet-1", "teacher-1");
        for (int i = 0; i < BbbMediaUploadController.MAX_UPLOADS_PER_MEETING_PER_HOUR; i++) {
            assertEquals(200, init(token, "a.mp3", 10).getStatusCode().value());
        }
        assertEquals(429, init(token, "a.mp3", 10).getStatusCode().value());
    }

    @Test
    @DisplayName("off by default; tokens expire")
    void offAndExpiry() throws Exception {
        BbbMediaUploadTokenService off = new BbbMediaUploadTokenService("test-secret", "", NOW);
        assertNull(off.mintJoinToken("meet-1", "teacher-1"));
        assertEquals(404, new BbbMediaUploadController(off, fileService, mediaService, mapper)
                .init(request(Map.of("token", "x"))).getStatusCode().value());

        String token = tokens.mintJoinToken("meet-1", "teacher-1");
        BbbMediaUploadTokenService later = new BbbMediaUploadTokenService("test-secret", "inst-1",
                Clock.fixed(NOW.instant().plusSeconds(25 * 3600), ZoneOffset.UTC));
        assertTrue(later.verifyJoinToken(token).isEmpty());
    }

    @Test
    @DisplayName("file names are reduced to letters, digits and dashes")
    void safeNames() {
        assertEquals("media.mp3", BbbMediaUploadController.safeFileName("गाना.mp3", "mp3"));
        assertEquals("a-b-c.mp4", BbbMediaUploadController.safeFileName("../a b&c#.mp4", "mp4"));
    }
}
