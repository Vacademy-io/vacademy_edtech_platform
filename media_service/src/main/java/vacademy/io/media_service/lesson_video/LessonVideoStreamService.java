package vacademy.io.media_service.lesson_video;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.ObjectMetadata;
import com.amazonaws.services.s3.model.PutObjectRequest;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.service.CloudFrontSignerService;
import vacademy.io.media_service.service.LessonFileService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Plays a lesson video from locked (AES-128) pieces. The pieces are useless without the key, and the
 * key is given only through a pass a signed-in viewer gets ({@link LessonVideoToken}).
 *
 * <p>A video is prepared the first time it is watched; until that is done, and for formats that would
 * need converting, the viewer gets the ordinary expiring link. The original file is never changed.
 *
 * <p>{@code lesson-video.encrypt.institutes}: institute ids, {@code *} for all, empty for off. With
 * {@code *}, uploaded lesson videos only: class recordings are terabytes, already have expiring
 * links, and a second copy of each would double their storage. A listed institute gets both.
 */
@Slf4j
@Service
public class LessonVideoStreamService {

    /** Inside PRIVATE_UPLOAD, which the CDN serves only with a signature. */
    static final String PREFIX = "PRIVATE_UPLOAD/LESSON_STREAM/";
    static final int MAX_ATTEMPTS = 3;
    private static final int STALE_MINUTES = 45;
    private static final long PASS_SECONDS = 30 * 60;
    private static final long PIECE_LINK_MILLIS = 12 * 3_600_000L;
    private static final Set<String> SHARED_SOURCES = Set.of("CONTENT_LIBRARY");

    private final LessonVideoStreamRepository streams;
    private final VideoPackager packager;
    private final CloudFrontSignerService signer;
    private final AmazonS3 s3Client;
    private final String bucket;
    private final Set<String> institutes;
    private final long maxBytes;
    private final LessonVideoToken tokens;
    private final SecureRandom random = new SecureRandom();

    /** One video at a time: every institute's uploads are served beside this. */
    private final ExecutorService worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(100), r -> {
                Thread t = new Thread(r, "lesson-video");
                t.setDaemon(true);
                return t;
            });

    @Autowired
    public LessonVideoStreamService(LessonVideoStreamRepository streams, VideoPackager packager,
                                    CloudFrontSignerService signer, AmazonS3 s3Client,
                                    @Value("${aws.bucket.name}") String bucket,
                                    @Value("${lesson-video.encrypt.institutes:}") String institutes,
                                    @Value("${lesson-video.max-bytes:3221225472}") long maxBytes,
                                    @Value("${cdn.private.private-key-b64:}") String signingKey) {
        this.streams = streams;
        this.packager = packager;
        this.signer = signer;
        this.s3Client = s3Client;
        this.bucket = bucket;
        this.institutes = Arrays.stream((institutes == null ? "" : institutes).split(","))
                .map(s -> s.trim().toLowerCase()).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
        this.maxBytes = maxBytes;
        // No signing key means no signed piece links either, so nothing is offered (see canOffer).
        this.tokens = StringUtils.hasText(signingKey) ? new LessonVideoToken(signingKey) : null;
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    /**
     * A pass to play this video from locked pieces, or empty when the ordinary link should be used.
     * Starts preparing the video when it has not been prepared yet.
     *
     * @param plainLink a signed link to the original file, only asked for when preparing starts
     */
    public Optional<String> passFor(FileMetadata file, Collection<String> viewerInstitutes,
                                    java.util.function.Supplier<String> plainLink) {
        if (!canOffer(file, viewerInstitutes)) {
            return Optional.empty();
        }
        LessonVideoStream stream = streams.findById(file.getId()).orElse(null);
        if (stream != null && LessonVideoStream.READY.equals(stream.getStatus())) {
            return Optional.of(tokens.issue(file.getId(), System.currentTimeMillis() / 1000, PASS_SECONDS));
        }
        if (needsPreparing(stream)) {
            start(file, stream, plainLink.get());
        }
        return Optional.empty();
    }

    private boolean canOffer(FileMetadata file, Collection<String> viewerInstitutes) {
        boolean uploaded = file.getKey() != null && file.getKey().startsWith(LessonFileService.PREFIX);
        boolean on = (institutes.contains("*") && uploaded) || viewerInstitutes.stream()
                .anyMatch(i -> i != null && institutes.contains(i.toLowerCase()));
        return on && tokens != null && file.getId() != null && StringUtils.hasText(file.getKey())
                && signer.canSign(file.getKey().trim())
                && file.getFileType() != null && file.getFileType().toLowerCase().startsWith("video/")
                && (file.getSource() == null || !SHARED_SOURCES.contains(file.getSource().trim().toUpperCase()));
    }

    static boolean needsPreparing(LessonVideoStream stream) {
        if (stream == null) {
            return true;
        }
        boolean old = stream.getUpdatedAt() == null
                || stream.getUpdatedAt().isBefore(LocalDateTime.now().minusMinutes(STALE_MINUTES));
        return old && stream.getAttempts() < MAX_ATTEMPTS
                && (LessonVideoStream.PREPARING.equals(stream.getStatus())
                    || LessonVideoStream.FAILED.equals(stream.getStatus()));
    }

    private void start(FileMetadata file, LessonVideoStream existing, String plainLink) {
        LessonVideoStream stream = existing == null ? new LessonVideoStream() : existing;
        stream.setFileId(file.getId());
        stream.setAttempts(stream.getAttempts() + 1);
        save(stream, LessonVideoStream.PREPARING);
        String key = file.getKey().trim();
        try {
            worker.submit(() -> prepare(stream, key, plainLink));
        } catch (RejectedExecutionException e) {
            log.warn("LESSON_VIDEO queue full, file={}", file.getId());
        }
    }

    void prepare(LessonVideoStream stream, String sourceKey, String link) {
        Path folder = null;
        long began = System.currentTimeMillis();
        try {
            if (s3Client.getObjectMetadata(bucket, sourceKey).getContentLength() > maxBytes) {
                save(stream, LessonVideoStream.UNSUPPORTED);
                return;
            }
            folder = Files.createTempDirectory("lesson-video-");
            if (!packager.canPackage(link, folder)) {
                save(stream, LessonVideoStream.UNSUPPORTED);
                log.info("LESSON_VIDEO unsupported file={}", stream.getFileId());
                return;
            }
            byte[] key = new byte[16];
            byte[] iv = new byte[16];
            random.nextBytes(key);
            random.nextBytes(iv);
            packager.cut(link, folder, key, HexFormat.of().formatHex(iv));
            String target = PREFIX + stream.getFileId() + "/" + UUID.randomUUID() + "/";
            List<Path> pieces;
            try (Stream<Path> all = Files.list(folder)) {
                pieces = all.filter(p -> p.getFileName().toString().endsWith(".ts")).sorted().toList();
            }
            if (pieces.isEmpty()) {
                throw new IOException("no pieces");
            }
            for (Path piece : pieces) {
                ObjectMetadata meta = new ObjectMetadata();
                meta.setContentType("video/mp2t");
                meta.setContentLength(Files.size(piece));
                s3Client.putObject(new PutObjectRequest(bucket, target + piece.getFileName(), piece.toFile())
                        .withMetadata(meta));
                Files.delete(piece);
            }
            stream.setFolder(target);
            stream.setContentKey(HexFormat.of().formatHex(key));
            stream.setPlaylist(Files.readString(folder.resolve("index.m3u8")));
            save(stream, LessonVideoStream.READY);
            log.info("LESSON_VIDEO ready file={} pieces={} seconds={}", stream.getFileId(), pieces.size(),
                    (System.currentTimeMillis() - began) / 1000);
        } catch (Exception e) {
            // The message can hold the signed link, so only the kind of error is written.
            log.warn("LESSON_VIDEO failed file={} error={}", stream.getFileId(), e.getClass().getSimpleName());
            save(stream, LessonVideoStream.FAILED);
        } finally {
            deleteFolder(folder);
        }
    }

    /** The list of pieces for a pass: each piece with its own signed link. Empty for a bad pass. */
    public Optional<String> playlist(String pass) {
        return ready(pass).map(stream -> {
            Date until = new Date(System.currentTimeMillis() + PIECE_LINK_MILLIS);
            return stream.getPlaylist().lines().map(line -> {
                if (line.startsWith("#EXT-X-KEY")) {
                    return line.replace("KEYURI", "key?t=" + pass);
                }
                return line.isBlank() || line.startsWith("#") ? line
                        : signer.signedUrl(stream.getFolder() + line.trim(), until);
            }).collect(Collectors.joining("\n", "", "\n"));
        });
    }

    public Optional<byte[]> key(String pass) {
        return ready(pass).map(stream -> HexFormat.of().parseHex(stream.getContentKey()));
    }

    private Optional<LessonVideoStream> ready(String pass) {
        String fileId = tokens == null ? null : tokens.fileIdOf(pass, System.currentTimeMillis() / 1000);
        return fileId == null ? Optional.empty()
                : streams.findById(fileId).filter(s -> LessonVideoStream.READY.equals(s.getStatus()));
    }

    private void save(LessonVideoStream stream, String status) {
        stream.setStatus(status);
        stream.setUpdatedAt(LocalDateTime.now());
        streams.save(stream);
    }

    private static void deleteFolder(Path folder) {
        if (folder == null) {
            return;
        }
        try (Stream<Path> all = Files.walk(folder)) {
            all.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // the container's temp folder goes with the pod
        }
    }
}
