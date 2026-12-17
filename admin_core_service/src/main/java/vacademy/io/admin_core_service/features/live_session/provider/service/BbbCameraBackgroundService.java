package vacademy.io.admin_core_service.features.live_session.provider.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.media.dto.FileDetailsDTO;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An institute's fixed camera background for Vacademy Meet (BBB) classes.
 *
 * The image is stored once at a path we control, as {@value #FILE_NAME}: BBB has labels for
 * a handful of background file names only, so that name is the one that renders safely.
 * Every class of the institute is created with a client-settings override that lists just
 * this image (see {@link #clientSettingsJson}) and turns uploads off, and the
 * vacademy-camera-background plugin selects it and hides the other choices.
 *
 * Stored under the institute setting {@value #SETTING_KEY} as
 * {@code {"enabled":true,"imageDirUrl":"https://.../","version":123}}. Written only by
 * {@link #save} / {@link #remove}; the generic settings endpoint cannot write it.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BbbCameraBackgroundService {

    public static final String SETTING_KEY = "BBB_CAMERA_BACKGROUND_SETTING";
    public static final String FILE_NAME = "board.jpg";
    static final long MAX_UPLOAD_BYTES = 5L * 1024 * 1024;
    static final int MAX_WIDTH = 1920;
    static final int MAX_HEIGHT = 1080;
    static final int MIN_WIDTH = 320;
    static final int MIN_HEIGHT = 180;
    private static final float JPEG_QUALITY = 0.85f;

    /** The stored image: a directory URL ending in "/" holding {@value #FILE_NAME}. */
    public record Config(String imageDirUrl, long version) {
    }

    private final InstituteRepository instituteRepository;
    private final InstituteSettingService settingService;
    private final MediaService mediaService;
    private final ObjectMapper objectMapper;

    /** Public address of this service, as a teacher's browser reaches it. Same value the class-create call uses. */
    @Value("${bbb.callback.base-url:${tool.executor.base-url:http://localhost}}")
    private String publicBaseUrl = "http://localhost";

    /**
     * When on, the image is served through this service instead of straight from the CDN. A
     * school network that blocks the CDN host still reaches this service (the admin portal
     * itself depends on it), so the background loads. Off = the CDN address, as before.
     */
    @Value("${bbb.plugins.camera-background.serve-image:true}")
    private boolean serveImage = true;

    /** Path (under the service) that serves one institute's image: .../{instituteId}/{version}/board.jpg */
    public static final String IMAGE_PATH = "/admin-core-service/live-sessions/provider/meeting/bbb-camera-image/";

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** One copy per institute, replaced when the version changes. Images are small (resized to at most 1920x1080 JPEG). */
    private final Map<String, CachedImage> imageCache = new ConcurrentHashMap<>();

    private record CachedImage(long version, byte[] bytes) {
    }

    public Optional<Config> activeConfig(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) {
            return Optional.empty();
        }
        return instituteRepository.findById(instituteId).flatMap(this::activeConfig);
    }

    /** Empty unless the institute has an enabled background with a usable https address. */
    public Optional<Config> activeConfig(Institute institute) {
        String raw = institute == null ? null : institute.getSetting();
        // Joins call this for every participant; skip parsing the whole blob when the key is absent.
        if (raw == null || !raw.contains(SETTING_KEY)) {
            return Optional.empty();
        }
        try {
            JsonNode data = objectMapper.readTree(raw).path("setting").path(SETTING_KEY).path("data");
            String dir = data.path("imageDirUrl").asText("");
            if (!data.path("enabled").asBoolean(false) || !dir.startsWith("https://") || !dir.endsWith("/")) {
                return Optional.empty();
            }
            return Optional.of(new Config(dir, data.path("version").asLong(0)));
        } catch (Exception e) {
            log.warn("[BBB] Unreadable camera background setting for institute {}: {}", institute.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    /** Validates, resizes and stores the image, then switches the background on. */
    public Config save(String instituteId, MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new VacademyException("Choose an image to upload");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new VacademyException("The image is too big. Use one up to 5 MB");
        }
        Institute institute = instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        byte[] jpeg = toJpeg(file.getBytes());
        long version = System.currentTimeMillis();
        // A new folder per upload, so a replaced image is not served from a cached copy.
        String key = "BBB_CAMERA_BACKGROUND/" + instituteId + "/" + version + "/" + FILE_NAME;
        FileDetailsDTO stored = mediaService.uploadFileToKey(new InMemoryJpeg(jpeg), key);
        String url = stored == null ? null : stored.getUrl();
        if (url == null || !url.startsWith("https://") || !url.endsWith("/" + FILE_NAME)) {
            throw new VacademyException("Could not store the image. Please try again");
        }
        String dir = url.substring(0, url.length() - FILE_NAME.length());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", true);
        data.put("imageDirUrl", dir);
        data.put("version", version);
        saveSetting(institute, data);
        return new Config(dir, version);
    }

    /** Switches the background off. Classes started later have none; the stored file is left alone. */
    public void remove(String instituteId) {
        Institute institute = instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", false);
        saveSetting(institute, data);
    }

    /** The generic settings code takes a GenericSettingRequest, not the bare data. */
    private void saveSetting(Institute institute, Map<String, Object> data) {
        settingService.saveGenericSetting(institute, SETTING_KEY,
                GenericSettingRequest.builder().settingName("BBB camera background").settingData(data).build());
    }

    /**
     * What BBB loads (clientSettingsOverrideJsonUrl) for this institute's classes: the one
     * image as the only background, no uploads, and thumbnails read from the same folder.
     */
    public String clientSettingsJson(Config config) {
        return clientSettingsJson(config, null);
    }

    /**
     * Same, with the image address pointing at this service when {@code instituteId} is known
     * and the service has a public https address; otherwise at the stored (CDN) folder.
     */
    public String clientSettingsJson(Config config, String instituteId) {
        String dir = imageDirFor(config, instituteId);
        Map<String, Object> backgrounds = new LinkedHashMap<>();
        backgrounds.put("enabled", true);
        backgrounds.put("enableVirtualBackgroundUpload", false);
        backgrounds.put("storedOnBBB", false);
        backgrounds.put("showThumbnails", true);
        backgrounds.put("imagesPath", dir);
        backgrounds.put("thumbnailsPath", dir);
        backgrounds.put("fileNames", java.util.List.of(FILE_NAME));
        try {
            return objectMapper.writeValueAsString(Map.of("public", Map.of("virtualBackgrounds", backgrounds)));
        } catch (Exception e) {
            return "{}";
        }
    }

    String imageDirFor(Config config, String instituteId) {
        String base = publicBaseUrl == null ? "" : publicBaseUrl.replaceAll("/+$", "");
        if (!serveImage || instituteId == null || instituteId.isBlank() || !base.startsWith("https://")) {
            return config.imageDirUrl();
        }
        return base + IMAGE_PATH + instituteId + "/" + config.version() + "/";
    }

    /**
     * The institute's image bytes for the given version, or empty when the institute has no
     * active background or the version is not the current one. Fetched once from the stored
     * address (never from a caller-supplied one) and kept in memory.
     */
    public Optional<byte[]> imageBytes(String instituteId, long version) {
        Optional<Config> config = activeConfig(instituteId);
        if (config.isEmpty() || config.get().version() != version) {
            return Optional.empty();
        }
        CachedImage cached = imageCache.get(instituteId);
        if (cached != null && cached.version() == version) {
            return Optional.of(cached.bytes());
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(config.get().imageDirUrl() + FILE_NAME))
                    .timeout(Duration.ofSeconds(8)).GET().build();
            HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = response.body();
            if (response.statusCode() != 200 || body == null || body.length == 0 || body.length > MAX_UPLOAD_BYTES) {
                log.warn("[BBB] Camera background image fetch failed; instituteId={}, status={}", instituteId, response.statusCode());
                return Optional.empty();
            }
            imageCache.put(instituteId, new CachedImage(version, body));
            return Optional.of(body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("[BBB] Camera background image fetch failed; instituteId={}: {}", instituteId, e.getMessage());
            return Optional.empty();
        }
    }

    /** Decodes a JPEG or PNG, shrinks it to at most 1920x1080 and returns it as a JPEG. */
    static byte[] toJpeg(byte[] original) throws IOException {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(original));
        if (source == null) {
            throw new VacademyException("Use a JPG or PNG image");
        }
        if (source.getWidth() < MIN_WIDTH || source.getHeight() < MIN_HEIGHT) {
            throw new VacademyException("The image is too small. Use at least " + MIN_WIDTH + " x " + MIN_HEIGHT);
        }
        double scale = Math.min(1.0, Math.min((double) MAX_WIDTH / source.getWidth(), (double) MAX_HEIGHT / source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        // JPEG has no transparency: paint on white so a transparent PNG does not turn black.
        BufferedImage rgb = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);
            g.drawImage(source, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
                var ios = ImageIO.createImageOutputStream(out)) {
            var param = writer.getDefaultWriteParam();
            param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.setOutput(ios);
            writer.write(null, new javax.imageio.IIOImage(rgb, null, null), param);
            ios.flush();
            return out.toByteArray();
        } finally {
            writer.dispose();
        }
    }

    /** The processed image as an upload for MediaService. */
    private static final class InMemoryJpeg implements MultipartFile {
        private final byte[] bytes;

        InMemoryJpeg(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public String getName() {
            return "file";
        }

        @Override
        public String getOriginalFilename() {
            return FILE_NAME;
        }

        @Override
        public String getContentType() {
            return "image/jpeg";
        }

        @Override
        public boolean isEmpty() {
            return bytes.length == 0;
        }

        @Override
        public long getSize() {
            return bytes.length;
        }

        @Override
        public byte[] getBytes() {
            return bytes;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(java.io.File dest) throws IOException {
            java.nio.file.Files.write(dest.toPath(), bytes);
        }
    }
}
