package vacademy.io.media_service.service;

import org.springframework.web.multipart.MultipartFile;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.media_service.dto.AcknowledgeRequest;
import vacademy.io.media_service.dto.OfflineAssetDetailsDTO;
import vacademy.io.media_service.dto.PreSignedUrlResponse;
import vacademy.io.media_service.exceptions.FileDownloadException;
import vacademy.io.media_service.exceptions.FileUploadException;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface FileService {
    String uploadFile(MultipartFile multipartFile) throws FileUploadException, IOException;

    FileDetailsDTO uploadFileWithDetails(MultipartFile multipartFile) throws FileUploadException, IOException;

    /**
     * Upload to the PRIVATE bucket with server-side encryption (SSE-S3 / AES-256).
     * For sensitive media (e.g. Vacademy Voice call recordings of parents/minors)
     * that must NOT live in the public bucket. Retrieve via the private presigned
     * getter ({@code getUrlWithExpiryAndId} / the {@code /get-url/id} endpoint).
     */
    FileDetailsDTO uploadPrivateFileWithDetails(MultipartFile multipartFile) throws FileUploadException, IOException;

    Object downloadFile(String fileName) throws FileDownloadException, IOException;

    PreSignedUrlResponse getPreSignedUrl(String fileName, String fileType, String source, String sourceId);

    /** A new upload link for a file that already has an id, so a failed upload can be tried again under it. */
    PreSignedUrlResponse getUploadUrlForFile(String fileId, String requiredSource);

    String getPublicUrlWithExpiry(String key, Integer days) throws FileDownloadException;

    String getPublicUrlWithExpiryAndId(String id) throws FileDownloadException;

    Boolean acknowledgeClientUpload(AcknowledgeRequest acknowledgeRequest);

    boolean delete(String fileName);

    String getPublicUrlWithExpiryAndSource(String source, String sourceId, Integer expiryDays)
            throws FileDownloadException;

    List<Map<String, String>> getMultiplePublicUrlWithExpiryAndId(String fileIds);

    List<Map<String, String>> getMultipleUrlWithExpiryAndId(String fileIds, Integer expiryDays);

    String getUrlWithExpiryAndId(String id, Integer days) throws FileDownloadException;

    /**
     * A time-limited GET link for a stored object key (private CDN when configured, else an
     * S3 presign). The caller decides who may have it.
     */
    String signedGetUrlUntil(String key, java.util.Date expiresAt);

    FileDetailsDTO getFileDetailsWithExpiryAndId(String id, Integer days) throws FileDownloadException;

    List<FileDetailsDTO> getMultipleFileDetailsWithExpiryAndId(String ids, Integer days) throws FileDownloadException;

    FileDetailsDTO acknowledgeClientUploadAndGetPublicUrl(AcknowledgeRequest acknowledgeRequest);

    PreSignedUrlResponse getPublicPreSignedUrl(String fileName, String fileType, String source, String sourceId);

    /**
     * As {@link #getPublicPreSignedUrl(String, String, String, String)}, with the object stored under
     * {@code <source>/<sourceId>/form-<formId>/} when a form id is given. The recorded source id is
     * unchanged.
     */
    PreSignedUrlResponse getPublicPreSignedUrl(String fileName, String fileType, String source, String sourceId,
            String formId);

    String getPublicBucketUrl(String fileId, Integer expiryDays) throws FileDownloadException;

    String getPublicUrl(String id);

    /** Same, saying whether the caller is signed in or a signed internal client. */
    default String getPublicUrl(String id, boolean callerTrusted) {
        return getPublicUrl(id);
    }

    FileDetailsDTO uploadFileToKey(MultipartFile multipartFile, String key) throws FileUploadException, IOException;

    /**
     * Learner-offline-download support: size/type/checksum for a batch of files
     * (no URL, no raw S3 key). checksum is lazily populated from an S3
     * HeadObject ETag the first time a given file is asked about here.
     */
    List<OfflineAssetDetailsDTO> getOfflineAssetDetails(List<String> fileIds);

    /**
     * As {@link #getPublicUrl(String, boolean)}; a file still only in the private bucket is
     * copied to the public one only when {@code mayPublish} accepts it. The URL is the same.
     */
    String getPublicUrl(String id, boolean callerTrusted, java.util.function.Predicate<vacademy.io.media_service.entity.FileMetadata> mayPublish);

    /** As {@link #acknowledgeClientUploadAndGetPublicUrl(AcknowledgeRequest)}, copying only when {@code mayPublish} accepts the file. */
    FileDetailsDTO acknowledgeClientUploadAndGetPublicUrl(AcknowledgeRequest acknowledgeRequest,
            java.util.function.Predicate<vacademy.io.media_service.entity.FileMetadata> mayPublish);

    java.util.Optional<vacademy.io.media_service.entity.FileMetadata> findMetadata(String id);

    /** True when the object is in the public bucket; false when it is not, or could not be checked. */
    boolean isInPublicBucket(String key);

    /** Fresh signed links for stored CDN links in signed-link folders; other links unchanged. */
    java.util.Map<String, String> signStoredCdnLinks(java.util.List<String> urls, int hours);
}
