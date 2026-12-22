package vacademy.io.media_service.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.media_service.dto.OfflineAssetDetailsDTO;
import vacademy.io.media_service.dto.OfflineAssetDetailsRequest;
import vacademy.io.media_service.exceptions.FileDownloadException;
import vacademy.io.media_service.service.FileService;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/media-service/internal")
public class InternalFileController {
    @Autowired
    private FileService fileService;

    @GetMapping("/get-url/id")
    public ResponseEntity<String> getFileUrlById(@RequestParam String fileId,
            @RequestParam Integer expiryDays,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) throws FileDownloadException {
        String url = fileService.getUrlWithExpiryAndId(fileId, expiryDays);

        String etag = "W/\"" + fileId + ":" + expiryDays + "\"";
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "public, max-age=3600, stale-while-revalidate=60");
        headers.setETag(etag);

        if (etag.equals(ifNoneMatch)) {
            return new ResponseEntity<>(null, headers, HttpStatus.NOT_MODIFIED);
        }

        return ResponseEntity.ok().headers(headers).body(url);
    }

    @GetMapping("/public-url")
    public ResponseEntity<String> getPublicFileUrlById(@RequestParam("fileId") String fileId,
            @RequestParam("expiryDays") Integer expiryDays,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) throws FileDownloadException {
        String url = fileService.getPublicBucketUrl(fileId, expiryDays);

        String etag = "W/\"" + fileId + ":" + expiryDays + "\"";
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "public, max-age=3600, stale-while-revalidate=60");
        headers.setETag(etag);

        if (etag.equals(ifNoneMatch)) {
            return new ResponseEntity<>(null, headers, HttpStatus.NOT_MODIFIED);
        }

        return ResponseEntity.ok().headers(headers).body(url);
    }

    @GetMapping("/get-details/id")
    public ResponseEntity<FileDetailsDTO> getFileDetailsById(@RequestParam String fileId,
            @RequestParam Integer expiryDays) throws FileDownloadException {
        FileDetailsDTO fileDetailsDTO = fileService.getFileDetailsWithExpiryAndId(fileId, expiryDays);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "public, max-age=300, stale-while-revalidate=60");
        String etag = "W/\"" + fileId + ":" + expiryDays + "\"";
        headers.setETag(etag);
        return ResponseEntity.ok().headers(headers).body(fileDetailsDTO);
    }

    @GetMapping("/get-details/ids")
    public ResponseEntity<List<FileDetailsDTO>> getFileDetailsByIds(@RequestParam String fileIds,
            @RequestParam Integer expiryDays) throws FileDownloadException {
        List<FileDetailsDTO> fileDetailsDTO = fileService.getMultipleFileDetailsWithExpiryAndId(fileIds, expiryDays);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "public, max-age=300, stale-while-revalidate=60");
        String etag = "W/\"" + fileIds + ":" + expiryDays + "\"";
        headers.setETag(etag);
        return ResponseEntity.ok().headers(headers).body(fileDetailsDTO);
    }

    @GetMapping("/get-url/id/many")
    public ResponseEntity<List<Map<String, String>>> getMultipleFileUrlById(@RequestParam String fileIds,
            @RequestParam Integer expiryDays) throws FileDownloadException {
        List<Map<String, String>> url = fileService.getMultipleUrlWithExpiryAndId(fileIds, expiryDays);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "public, max-age=3600, stale-while-revalidate=60");
        String etag = "W/\"" + fileIds + ":" + expiryDays + "\"";
        headers.setETag(etag);
        return ResponseEntity.ok().headers(headers).body(url);
    }

    @GetMapping("/get-public-url/id/many")
    public ResponseEntity<List<Map<String, String>>> getMultipleFilePublicUrlById(@RequestParam String fileIds)
            throws FileDownloadException {
        List<Map<String, String>> url = fileService.getMultiplePublicUrlWithExpiryAndId(fileIds);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "public, max-age=3600, stale-while-revalidate=60");
        String etag = "W/\"" + fileIds + ":public\"";
        headers.setETag(etag);
        return ResponseEntity.ok().headers(headers).body(url);
    }

    @GetMapping("/get-public-url/source")
    public ResponseEntity<String> getFileUrlBySource(@RequestParam String source, @RequestParam String sourceId,
            @RequestParam Integer expiryDays) throws FileDownloadException {
        String url = fileService.getPublicUrlWithExpiryAndSource(source, sourceId, expiryDays);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "public, max-age=3600, stale-while-revalidate=60");
        String etag = "W/\"" + source + ":" + sourceId + ":" + expiryDays + "\"";
        headers.setETag(etag);
        return ResponseEntity.ok().headers(headers).body(url);
    }

    @PutMapping("/upload-file")
    public ResponseEntity<String> uploadFile(@RequestParam("file") MultipartFile file) {
        try {
            return ResponseEntity.ok(fileService.uploadFile(file));
        } catch (Exception e) {
            // The cause (storage errors, paths) goes to the log, not to the caller.
            log.error("Internal file upload failed: {}", e.toString());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Error uploading file. Please try again.");
        }
    }

    @PostMapping("/upload-file-v2")
    public ResponseEntity<FileDetailsDTO> uploadFileToAws(@RequestParam("file") MultipartFile file) {
        try {
            return ResponseEntity.ok(fileService.uploadFileWithDetails(file));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new FileDetailsDTO());
        }
    }

    @PostMapping("/get-signed-url")
    public ResponseEntity<Map<String, String>> getInternalPreSignedUrl(
            @RequestParam String fileName,
            @RequestParam String fileType,
            @RequestParam(defaultValue = "BBB_RECORDING") String source,
            @RequestParam(defaultValue = "SYSTEM") String sourceId) {
        var response = fileService.getPreSignedUrl(fileName, fileType, source, sourceId);
        return ResponseEntity.ok(Map.of("id", response.getId(), "url", response.getUrl()));
    }

    /**
     * Another upload link for a Content Library file whose copy failed or was cut off. Only those
     * files: an upload link for any other stored file would let a caller overwrite it.
     */
    @PostMapping("/get-upload-url/id")
    public ResponseEntity<Map<String, String>> getUploadUrlForFile(@RequestParam String fileId) {
        var response = fileService.getUploadUrlForFile(fileId, "CONTENT_LIBRARY");
        return ResponseEntity.ok(Map.of("id", response.getId(), "url", response.getUrl()));
    }

    @PostMapping("/upload-file-private")
    public ResponseEntity<FileDetailsDTO> uploadPrivateFileToAws(@RequestParam("file") MultipartFile file) {
        try {
            return ResponseEntity.ok(fileService.uploadPrivateFileWithDetails(file));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new FileDetailsDTO());
        }
    }

    /**
     * Learner offline downloads (admin_core_service OfflineManifestService):
     * size/type/checksum for a batch of files, no URL and no raw S3 key. Never
     * returns more detail than the manifest builder needs to plan a download
     * and let the client verify it.
     */
    @PostMapping("/offline-asset-details")
    public ResponseEntity<List<OfflineAssetDetailsDTO>> getOfflineAssetDetails(
            @RequestBody OfflineAssetDetailsRequest request) {
        List<String> fileIds = request == null ? null : request.getFileIds();
        return ResponseEntity.ok(fileService.getOfflineAssetDetails(fileIds));
    }

    @PostMapping("/upload-file-custom-key")
    public ResponseEntity<FileDetailsDTO> uploadFileToAwsCustomKey(@RequestParam("file") MultipartFile file,
            @RequestParam("key") String key) {
        try {
            return ResponseEntity.ok(fileService.uploadFileToKey(file, key));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new FileDetailsDTO());
        }
    }


    /**
     * Fresh signed links for links stored earlier (e.g. a message attachment), for a server that
     * is about to show or send them. Links outside the signed-link folders come back unchanged.
     */
    @PostMapping("/signed-links")
    public ResponseEntity<Map<String, String>> signStoredLinks(@RequestBody SignStoredLinksRequest request) {
        List<String> urls = request == null || request.urls() == null ? List.of() : request.urls();
        if (urls.size() > 500) {
            return ResponseEntity.badRequest().build();
        }
        int hours = request.hours() == null ? 12 : request.hours();
        return ResponseEntity.ok(fileService.signStoredCdnLinks(urls, hours));
    }

    public record SignStoredLinksRequest(List<String> urls, Integer hours) {}
}