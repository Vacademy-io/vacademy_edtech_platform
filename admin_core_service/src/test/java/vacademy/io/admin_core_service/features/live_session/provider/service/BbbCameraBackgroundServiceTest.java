package vacademy.io.admin_core_service.features.live_session.provider.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.course_settings.service.DripConditionService;
import vacademy.io.admin_core_service.features.institute.service.setting.SettingStrategyFactory;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.media.dto.FileDetailsDTO;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BbbCameraBackgroundServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private InstituteRepository institutes;
    private InstituteSettingService settings;
    private MediaService media;
    private BbbCameraBackgroundService service;
    private Institute institute;

    @BeforeEach
    void setUp() {
        institutes = mock(InstituteRepository.class);
        settings = mock(InstituteSettingService.class);
        media = mock(MediaService.class);
        institute = new Institute();
        institute.setId("inst-1");
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
        service = new BbbCameraBackgroundService(institutes, settings, media, mapper);
        // Run the real settings code, as production does, so what is saved is what is read back.
        SettingStrategyFactory real = new SettingStrategyFactory(mock(DripConditionService.class));
        org.mockito.Mockito.doAnswer(call -> {
            Institute target = call.getArgument(0);
            target.setSetting(real.buildNewSettingAndGetSettingJsonString(target, call.getArgument(2), call.getArgument(1)));
            return null;
        }).when(settings).saveGenericSetting(any(), any(), any());
    }

    private static byte[] image(String format, int width, int height, int type) throws Exception {
        BufferedImage img = new BufferedImage(width, height, type);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    private static String setting(String data) {
        return "{\"setting\":{\"BBB_CAMERA_BACKGROUND_SETTING\":{\"key\":\"BBB_CAMERA_BACKGROUND_SETTING\",\"data\":" + data + "}}}";
    }

    @Test
    @DisplayName("a large PNG is stored as a smaller JPEG with the BBB-safe file name")
    void saveResizesAndStores() throws Exception {
        FileDetailsDTO stored = new FileDetailsDTO();
        stored.setUrl("https://cdn.example.com/BBB_CAMERA_BACKGROUND/inst-1/123/board.jpg");
        when(media.uploadFileToKey(any(), any())).thenReturn(stored);

        var config = service.save("inst-1", new MockMultipartFile("file", "office.png", "image/png",
                image("png", 3000, 2000, BufferedImage.TYPE_INT_ARGB)));

        assertEquals("https://cdn.example.com/BBB_CAMERA_BACKGROUND/inst-1/123/", config.imageDirUrl());
        var key = forClass(String.class);
        var file = forClass(org.springframework.web.multipart.MultipartFile.class);
        verify(media).uploadFileToKey(file.capture(), key.capture());
        assertTrue(key.getValue().matches("BBB_CAMERA_BACKGROUND/inst-1/\\d+/board\\.jpg"));
        BufferedImage saved = ImageIO.read(new ByteArrayInputStream(file.getValue().getBytes()));
        assertEquals(1620, saved.getWidth());
        assertEquals(1080, saved.getHeight());
        assertEquals("image/jpeg", file.getValue().getContentType());
        verify(settings).saveGenericSetting(eq(institute), eq("BBB_CAMERA_BACKGROUND_SETTING"), any(GenericSettingRequest.class));
        // What the real settings code saved is what the service reads back.
        assertEquals("https://cdn.example.com/BBB_CAMERA_BACKGROUND/inst-1/123/", service.activeConfig(institute).orElseThrow().imageDirUrl());
    }

    @Test
    @DisplayName("saving keeps the institute's other settings, and removing switches it off")
    void saveKeepsOtherSettingsAndRemoveWorks() throws Exception {
        institute.setSetting("{\"institute_id\":\"inst-1\",\"setting\":{\"LIVE_SESSION_SETTING\":{\"key\":\"LIVE_SESSION_SETTING\",\"name\":\"x\",\"data\":{\"feedbackEnabled\":true}}}}");
        FileDetailsDTO stored = new FileDetailsDTO();
        stored.setUrl("https://cdn.example.com/BBB_CAMERA_BACKGROUND/inst-1/9/board.jpg");
        when(media.uploadFileToKey(any(), any())).thenReturn(stored);

        service.save("inst-1", new MockMultipartFile("file", "a.jpg", "image/jpeg", image("jpeg", 800, 450, BufferedImage.TYPE_INT_RGB)));
        assertTrue(service.activeConfig(institute).isPresent());
        assertTrue(institute.getSetting().contains("\"feedbackEnabled\":true"));

        service.remove("inst-1");
        assertTrue(service.activeConfig(institute).isEmpty());
        assertTrue(institute.getSetting().contains("\"feedbackEnabled\":true"));
    }

    @Test
    @DisplayName("bad uploads never reach storage or the setting")
    void rejectsBadFiles() throws Exception {
        assertThrows(VacademyException.class, () -> service.save("inst-1",
                new MockMultipartFile("file", "a.pdf", "application/pdf", "not an image".getBytes())));
        assertThrows(VacademyException.class, () -> service.save("inst-1",
                new MockMultipartFile("file", "tiny.png", "image/png", image("png", 100, 50, BufferedImage.TYPE_INT_RGB))));
        assertThrows(VacademyException.class, () -> service.save("inst-1",
                new MockMultipartFile("file", "big.jpg", "image/jpeg", new byte[(int) BbbCameraBackgroundService.MAX_UPLOAD_BYTES + 1])));
        assertThrows(VacademyException.class, () -> service.save("inst-1", null));
        verify(media, never()).uploadFileToKey(any(), any());
        verify(settings, never()).saveGenericSetting(any(), any(), any());
    }

    @Test
    @DisplayName("only an enabled setting with an https folder is active")
    void activeConfig() {
        assertTrue(service.activeConfig(institute).isEmpty());
        institute.setSetting("{\"setting\":{\"OTHER\":{}}}");
        assertTrue(service.activeConfig(institute).isEmpty());
        institute.setSetting(setting("{\"enabled\":true,\"imageDirUrl\":\"https://cdn.example.com/a/1/\",\"version\":1}"));
        assertEquals("https://cdn.example.com/a/1/", service.activeConfig(institute).orElseThrow().imageDirUrl());
        assertTrue(service.activeConfig("inst-1").isPresent());
        institute.setSetting(setting("{\"enabled\":false}"));
        assertTrue(service.activeConfig(institute).isEmpty());
        institute.setSetting(setting("{\"enabled\":true,\"imageDirUrl\":\"http://insecure.example.com/a/\"}"));
        assertTrue(service.activeConfig(institute).isEmpty());
        institute.setSetting("{broken");
        assertTrue(service.activeConfig(institute).isEmpty());
        assertTrue(service.activeConfig("missing").isEmpty());
    }

    @Test
    @DisplayName("BBB gets one image, no uploads, and thumbnails from the same folder")
    void clientSettings() throws Exception {
        JsonNode json = mapper.readTree(service.clientSettingsJson(
                new BbbCameraBackgroundService.Config("https://cdn.example.com/a/1/", 1)));
        JsonNode bg = json.path("public").path("virtualBackgrounds");
        assertEquals("https://cdn.example.com/a/1/", bg.path("imagesPath").asText());
        assertEquals("https://cdn.example.com/a/1/", bg.path("thumbnailsPath").asText());
        assertFalse(bg.path("storedOnBBB").asBoolean(true));
        assertFalse(bg.path("enableVirtualBackgroundUpload").asBoolean(true));
        assertEquals(1, bg.path("fileNames").size());
        assertEquals("board.jpg", bg.path("fileNames").get(0).asText());
    }

    @Test
    @DisplayName("the image address points at this service when it has a public https address")
    void clientSettingsServeImageFromHere() throws Exception {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "publicBaseUrl", "https://api.example.com/");
        var config = new BbbCameraBackgroundService.Config("https://cdn.example.com/a/1/", 7);
        JsonNode bg = mapper.readTree(service.clientSettingsJson(config, "inst-1")).path("public").path("virtualBackgrounds");
        String expected = "https://api.example.com/admin-core-service/live-sessions/provider/meeting/bbb-camera-image/inst-1/7/";
        assertEquals(expected, bg.path("imagesPath").asText());
        assertEquals(expected, bg.path("thumbnailsPath").asText());
    }

    @Test
    @DisplayName("without a public https address, or with the switch off, the CDN folder is used as before")
    void clientSettingsFallBackToCdn() {
        var config = new BbbCameraBackgroundService.Config("https://cdn.example.com/a/1/", 7);
        // Local default is http://localhost: a page on https cannot load that, so keep the CDN.
        assertEquals("https://cdn.example.com/a/1/", service.imageDirFor(config, "inst-1"));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "publicBaseUrl", "https://api.example.com");
        assertEquals("https://cdn.example.com/a/1/", service.imageDirFor(config, null));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "serveImage", false);
        assertEquals("https://cdn.example.com/a/1/", service.imageDirFor(config, "inst-1"));
    }

    @Test
    @DisplayName("the image is only served for the current version of an active background")
    void imageBytesOnlyForCurrentVersion() {
        assertTrue(service.imageBytes("inst-1", 123).isEmpty()); // no background set
        institute.setSetting(setting("{\"enabled\":true,\"imageDirUrl\":\"https://cdn.example.com/a/1/\",\"version\":5}"));
        assertTrue(service.imageBytes("inst-1", 4).isEmpty()); // old version
        assertTrue(service.imageBytes("missing", 5).isEmpty());
    }

    @Test
    @DisplayName("remove switches it off")
    void removeDisables() {
        service.remove("inst-1");
        var request = forClass(GenericSettingRequest.class);
        verify(settings).saveGenericSetting(eq(institute), eq("BBB_CAMERA_BACKGROUND_SETTING"), request.capture());
        assertEquals(Map.of("enabled", false), request.getValue().getSettingData());
    }
}
