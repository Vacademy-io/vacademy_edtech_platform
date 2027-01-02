package vacademy.io.media_service.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.FileMetadataRepository;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps a {@code private_media_access} row for a signed-in upload whose key carries no institute
 * id, so {@link MediaFileReadGuard} can later tell whose file it is: the uploader, and members of
 * the institute they uploaded for (the {@code clientId} header when they hold a role there, else
 * every institute in their token, up to {@link #MAX_INSTITUTES}). Never fails the upload.
 */
@Slf4j
@Component
public class UploadOwnerRecorder {

    static final int MAX_INSTITUTES = 5;
    static final String SOURCE = "UPLOAD";

    private final boolean enabled;
    private final FileMetadataRepository fileMetadataRepository;
    private final PrivateMediaAccessRepository accessRepository;

    @Autowired
    public UploadOwnerRecorder(@Value("${security.media.file-read.record-uploads:true}") boolean enabled,
                               FileMetadataRepository fileMetadataRepository,
                               PrivateMediaAccessRepository accessRepository) {
        this.enabled = enabled;
        this.fileMetadataRepository = fileMetadataRepository;
        this.accessRepository = accessRepository;
    }

    public void record(String fileId, String source, String sourceId, HttpServletRequest request) {
        if (!enabled || fileId == null || PrivateMediaKey.instituteOf(source + "/" + sourceId + "/x") != null) {
            return;
        }
        try {
            PrivateMediaAccessPolicy.Caller caller = MediaFileReadGuard.callerOf(request);
            if (caller == null) {
                return;
            }
            String key = fileMetadataRepository.findById(fileId).map(f -> f.getKey()).orElse(null);
            if (key == null) {
                return;
            }
            accessRepository.saveAll(rows(key, caller, request.getHeader("clientId")));
        } catch (Exception e) {
            log.warn("Could not record the owner of upload {}: {}", fileId, e.getClass().getSimpleName());
        }
    }

    static List<PrivateMediaAccess> rows(String key, PrivateMediaAccessPolicy.Caller caller, String clientId) {
        Map<String, Set<String>> roles = caller.rolesByInstitute();
        String header = clientId == null ? "" : clientId.trim().toLowerCase(Locale.ROOT);
        List<String> institutes = roles.containsKey(header) ? List.of(header)
                : roles.size() <= MAX_INSTITUTES ? List.copyOf(roles.keySet()) : List.of();
        List<PrivateMediaAccess> rows = new ArrayList<>();
        for (String institute : institutes) {
            rows.add(row(key, institute, caller.userId(), PrivateMediaAccess.AUDIENCE_MEMBERS));
        }
        if (rows.isEmpty()) {
            rows.add(row(key, null, caller.userId(), PrivateMediaAccess.AUDIENCE_STAFF));
        }
        return rows;
    }

    private static PrivateMediaAccess row(String key, String institute, String userId, String audience) {
        return new PrivateMediaAccess(UUID.randomUUID().toString(), key, institute, userId, audience, SOURCE);
    }
}
