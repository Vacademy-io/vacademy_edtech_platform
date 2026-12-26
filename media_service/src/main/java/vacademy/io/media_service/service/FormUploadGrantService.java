package vacademy.io.media_service.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;
import vacademy.io.media_service.security.OpenUploadForm;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy;
import vacademy.io.media_service.security.PrivateMediaKey;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Lets the staff of an institute open the files a public form submission carries.
 *
 * <p>Signed-out form pages upload through {@code POST /public/get-signed-url}, so the object key
 * ({@code <source>/<sourceId>/form-<formId>/<file>}) names no institute and no owner is recorded
 * ({@link vacademy.io.media_service.security.UploadOwnerRecorder} only records signed-in uploads).
 * Without a {@code private_media_access} row, {@link PrivateMediaAccessPolicy} refuses every caller
 * but a platform super admin, so staff cannot open the attachment.
 *
 * <p>The service that accepted the submission (it knows the form and its institute) calls this
 * once the submission is saved. Only links to this bucket whose key sits in that form's own upload
 * folder are granted; anything else in the request is ignored. Rows use audience
 * {@link PrivateMediaAccess#AUDIENCE_STAFF}, so learners of the institute still cannot open them.
 */
@Slf4j
@Service
public class FormUploadGrantService {

    public static final String SOURCE = "FORM_SUBMIT";

    /** More files than any form carries; the rest of an oversized request is ignored. */
    static final int MAX_LINKS = 25;

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final PrivateMediaAccessRepository accessRepository;
    private final String bucket;

    @Autowired
    public FormUploadGrantService(PrivateMediaAccessRepository accessRepository,
                                  @Value("${aws.bucket.name}") String bucket) {
        this.accessRepository = accessRepository;
        this.bucket = bucket;
    }

    /**
     * Grants staff of {@code instituteId} read access to the form uploads among {@code links}.
     *
     * @return the number of new rows (keys already granted to this institute are skipped)
     */
    @Transactional
    public int grant(String instituteId, String formId, Collection<String> links) {
        if (!isSafeId(instituteId) || !isSafeId(formId) || links == null || links.isEmpty()) {
            return 0;
        }
        String institute = instituteId.trim().toLowerCase(Locale.ROOT);
        Set<String> keys = formUploadKeys(formId.trim(), links, bucket);
        if (keys.isEmpty()) {
            return 0;
        }
        Set<String> alreadyGranted = accessRepository.findByObjectKeyIn(keys).stream()
                .filter(g -> g.getInstituteId() != null && institute.equalsIgnoreCase(g.getInstituteId().trim()))
                .map(PrivateMediaAccess::getObjectKey)
                .collect(Collectors.toSet());
        List<PrivateMediaAccess> rows = new ArrayList<>();
        for (String key : keys) {
            if (!alreadyGranted.contains(key)) {
                rows.add(new PrivateMediaAccess(UUID.randomUUID().toString(), key, institute, null,
                        PrivateMediaAccess.AUDIENCE_STAFF, SOURCE));
            }
        }
        if (!rows.isEmpty()) {
            accessRepository.saveAll(rows);
        }
        log.info("FORM_UPLOAD_GRANT form={} files={} granted={}", formId.trim(), keys.size(), rows.size());
        return rows.size();
    }

    /** Keys of the links that point at this bucket inside {@code formId}'s upload folder. */
    static Set<String> formUploadKeys(String formId, Collection<String> links, String bucket) {
        Set<String> keys = new LinkedHashSet<>();
        for (String link : links) {
            if (keys.size() >= MAX_LINKS) {
                break;
            }
            if (link == null || !PrivateMediaKey.isBucketLink(link, bucket)) {
                continue;
            }
            String key = PrivateMediaKey.keyOf(link, bucket);
            if (key != null && inFormFolder(key, formId)
                    && PrivateMediaKey.instituteOf(key) == null
                    && !PrivateMediaAccessPolicy.isReserved(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    /** {@code <source>/<sourceId>/form-<formId>/<file>}, as {@link OpenUploadForm#folder} builds it. */
    static boolean inFormFolder(String key, String formId) {
        String[] parts = key.split("/", 4);
        return parts.length == 4
                && !parts[0].isEmpty()
                && !parts[1].isEmpty()
                && parts[2].equalsIgnoreCase(OpenUploadForm.FOLDER_PREFIX + formId)
                && !parts[3].isEmpty();
    }

    private static boolean isSafeId(String id) {
        return id != null && SAFE_ID.matcher(id.trim()).matches();
    }
}
