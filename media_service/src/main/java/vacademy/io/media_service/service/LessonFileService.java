package vacademy.io.media_service.service;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.CopyObjectRequest;
import com.amazonaws.services.s3.model.ObjectMetadata;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.FileMetadataRepository;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Puts a lesson's video or document in the folder the CDN serves only through signed, expiring
 * links ({@link #PREFIX}, inside PRIVATE_UPLOAD, which already has its own CDN rule).
 *
 * <p>The file is copied and its record points at the copy; the file id does not change, so every
 * slide keeps working. The original object is never touched, which makes {@link #restore} (and the
 * removal of old open copies, a separate job) safe to run at any time.
 */
@Slf4j
@Service
public class LessonFileService {

    public static final String PREFIX = "PRIVATE_UPLOAD/LESSON/";

    /** Free videos and documents shared by every institute: nothing to protect. */
    static final String SHARED_LIBRARY = "CONTENT_LIBRARY";

    static final int MAX_FILES = 200;
    static final int MAX_KEY_LENGTH = 255;
    /** One S3 copy request moves at most 5 GB. */
    static final long MAX_COPY_BYTES = 5L * 1024 * 1024 * 1024;

    private static final Set<String> DOCUMENT_ENDINGS =
            Set.of("pdf", "ppt", "pptx", "pps", "ppsx", "doc", "docx");
    private static final Set<String> VIDEO_ENDINGS =
            Set.of("mp4", "m4v", "mov", "webm", "mkv", "mpeg", "mpg", "avi");

    private final AmazonS3 s3Client;
    private final FileMetadataRepository files;
    private final PrivateMediaAccessRepository accessRows;
    private final CdnUrlService cdnUrlService;
    private final CloudFrontSignerService signer;
    private final String bucket;
    private final String publicBucket;

    @Autowired
    public LessonFileService(AmazonS3 s3Client, FileMetadataRepository files,
                             PrivateMediaAccessRepository accessRows, CdnUrlService cdnUrlService,
                             CloudFrontSignerService signer, @Value("${aws.bucket.name}") String bucket,
                             @Value("${aws.s3.public-bucket}") String publicBucket) {
        this.s3Client = s3Client;
        this.files = files;
        this.accessRows = accessRows;
        this.cdnUrlService = cdnUrlService;
        this.signer = signer;
        this.bucket = bucket;
        this.publicBucket = publicBucket;
    }

    /**
     * Moves each file behind signed links. One bad file never stops the others. Does nothing, and
     * answers nothing, on a server that cannot sign links (no CDN): a moved file could not be opened.
     */
    public Map<String, String> protect(Collection<String> fileIds) {
        if (!signer.canSign(PREFIX + "x")) {
            return Map.of();
        }
        return each(fileIds, this::protectOne);
    }

    /** Points each file back at its original object. */
    public Map<String, String> restore(Collection<String> fileIds) {
        return each(fileIds, this::restoreOne);
    }

    /**
     * On a server with no CDN, files moved here cannot be opened, so they go back to their original
     * objects when the service starts. Never runs where a CDN is configured.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void restoreWhereLinksCannotBeSigned() {
        if (cdnUrlService.isCdnEnabled() || signer.canSign(PREFIX + "x")) {
            return;
        }
        try {
            int restored = 0;
            List<FileMetadata> moved = files.findTop200ByKeyStartingWith(PREFIX);
            while (!moved.isEmpty()) {
                int before = restored;
                for (FileMetadata file : moved) {
                    if ("restored".equals(restoreOne(file))) {
                        restored++;
                    }
                }
                if (restored == before) {
                    log.warn("LESSON_FILE some moved files have no original to go back to");
                    break;
                }
                moved = files.findTop200ByKeyStartingWith(PREFIX);
            }
            log.info("LESSON_FILE no CDN here: {} files put back", restored);
        } catch (Exception e) {
            log.error("LESSON_FILE could not put files back", e);
        }
    }

    private interface Step {
        String run(FileMetadata file);
    }

    private Map<String, String> each(Collection<String> fileIds, Step step) {
        Map<String, String> out = new LinkedHashMap<>();
        if (fileIds == null) {
            return out;
        }
        for (String id : new LinkedHashSet<>(fileIds)) {
            if (!StringUtils.hasText(id) || out.size() >= MAX_FILES) {
                continue;
            }
            try {
                out.put(id, files.findById(id.trim()).map(step::run).orElse("not_found"));
            } catch (Exception e) {
                log.warn("LESSON_FILE failed file={} error={}", id, e.getClass().getSimpleName());
                out.put(id, "failed");
            }
        }
        return out;
    }

    private String protectOne(FileMetadata file) {
        String key = file.getKey() == null ? "" : file.getKey();
        if (key.startsWith(PREFIX)) {
            return "already";
        }
        if (key.isBlank() || !isLessonMedia(file) || SHARED_LIBRARY.equalsIgnoreCase(file.getSource())
                || EvalApiFileService.isReservedSource(file.getSource())
                || cdnUrlService.isRoutedToPrivateOrigin(key)) {
            return "skipped";
        }
        String target = PREFIX + key;
        if (target.length() > MAX_KEY_LENGTH) {
            return "skipped";
        }
        String from = s3Client.doesObjectExist(bucket, key) ? bucket
                : s3Client.doesObjectExist(publicBucket, key) ? publicBucket : null;
        if (from == null) {
            return "missing";
        }
        ObjectMetadata original = s3Client.getObjectMetadata(from, key);
        if (original.getContentLength() > MAX_COPY_BYTES) {
            return "too_big";
        }
        s3Client.copyObject(new CopyObjectRequest(from, key, bucket, target));
        if (s3Client.getObjectMetadata(bucket, target).getContentLength() != original.getContentLength()) {
            return "failed";
        }
        // Who may open it travels with the file: these rows are looked up by object key.
        List<PrivateMediaAccess> rows = accessRows.findByObjectKeyIn(List.of(key)).stream()
                .map(r -> new PrivateMediaAccess(UUID.randomUUID().toString(), target, r.getInstituteId(),
                        r.getOwnerUserId(), r.getAudience(), r.getSource()))
                .toList();
        if (!rows.isEmpty() && accessRows.findByObjectKeyIn(List.of(target)).isEmpty()) {
            accessRows.saveAll(rows);
        }
        file.setKey(target);
        files.save(file);
        log.info("LESSON_FILE protected file={}", file.getId());
        return "protected";
    }

    private String restoreOne(FileMetadata file) {
        String key = file.getKey() == null ? "" : file.getKey();
        if (!key.startsWith(PREFIX)) {
            return "skipped";
        }
        String original = key.substring(PREFIX.length());
        if (!s3Client.doesObjectExist(bucket, original) && !s3Client.doesObjectExist(publicBucket, original)) {
            return "missing";
        }
        file.setKey(original);
        files.save(file);
        log.info("LESSON_FILE restored file={}", file.getId());
        return "restored";
    }

    /** Videos and documents only: covers, logos and other pictures are also shown to signed-out visitors. */
    static boolean isLessonMedia(FileMetadata file) {
        String type = file.getFileType() == null ? "" : file.getFileType().toLowerCase(Locale.ROOT);
        if (type.startsWith("video/") || type.contains("pdf") || type.contains("powerpoint")
                || type.contains("presentationml") || type.contains("msword") || type.contains("wordprocessingml")) {
            return true;
        }
        String key = file.getKey() == null ? "" : file.getKey();
        String ending = key.substring(key.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return DOCUMENT_ENDINGS.contains(ending) || VIDEO_ENDINGS.contains(ending);
    }
}
