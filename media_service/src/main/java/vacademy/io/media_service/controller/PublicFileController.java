package vacademy.io.media_service.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import vacademy.io.common.exceptions.DatabaseException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.media_service.config.cache.CacheScope;
import vacademy.io.media_service.config.cache.ClientCacheable;
import vacademy.io.media_service.dto.PreSignedUrlRequest;
import vacademy.io.media_service.dto.PreSignedUrlResponse;
import vacademy.io.media_service.exceptions.FileDownloadException;
import vacademy.io.media_service.security.OpenUploadForm;
import vacademy.io.media_service.service.EvalApiFileService;
import vacademy.io.media_service.service.FileService;

@RestController
@RequestMapping("/media-service/public")
public class PublicFileController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PublicFileController.class);

    @Autowired
    private FileService fileService;

    @Autowired
    private vacademy.io.media_service.security.MediaFileReadGuard readGuard;

    @Autowired
    private ClientAuthenticationService clientAuthenticationService;

    @PostMapping("/get-signed-url")
    public ResponseEntity<PreSignedUrlResponse> uploadFile(@RequestBody PreSignedUrlRequest preSignedUrlRequest,
            HttpServletRequest httpRequest) {
        if (EvalApiFileService.isReservedSource(preSignedUrlRequest.getSource())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This source is reserved");
        }
        // Upload links are tied to the form they were issued for (see OpenUploadForm).
        String formId = OpenUploadForm.formIdToRecord(preSignedUrlRequest.getFormId(),
                isTrustedCaller(httpRequest));
        PreSignedUrlResponse url = formId == null
                ? fileService.getPublicPreSignedUrl(preSignedUrlRequest.getFileName(),
                        preSignedUrlRequest.getFileType(), preSignedUrlRequest.getSource(),
                        preSignedUrlRequest.getSourceId())
                : fileService.getPublicPreSignedUrl(preSignedUrlRequest.getFileName(),
                        preSignedUrlRequest.getFileType(), preSignedUrlRequest.getSource(),
                        preSignedUrlRequest.getSourceId(), formId);
        return ResponseEntity.ok(url);
    }

    @Autowired
    private vacademy.io.media_service.security.PersonFileCheck personFileCheck;

    @GetMapping("/get-public-url")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PUBLIC)
    public ResponseEntity<String> getFileUrl(@RequestParam String fileId,
            @RequestParam(required = false) Integer expiryDays,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch,
            HttpServletRequest httpRequest) throws FileDownloadException {

        // Generate permanent public URL without expiry. A file still only in the private
        // bucket is copied to the public one; for anonymous callers that copy is staged
        // behind MediaPublicCopyGuard.
        boolean trusted = isTrustedCaller(httpRequest);
        if (trusted) {
            fileService.findMetadata(fileId).ifPresent(file -> {
                if (!personFileCheck.allow("public/get-public-url", file, httpRequest)) {
                    throw new vacademy.io.common.exceptions.VacademyException(
                            org.springframework.http.HttpStatus.FORBIDDEN, "You do not have access to this file");
                }
            });
        }
        String url = fileService.getPublicUrl(fileId, trusted,
                readGuard.mayPublish("public/get-public-url", httpRequest));

        return ResponseEntity.ok(url);
    }

    /** Signed in (a valid bearer token on this open route) or a signed internal client. */
    private boolean isTrustedCaller(HttpServletRequest httpRequest) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            return true;
        }
        if (clientAuthenticationService == null) {
            return false;
        }
        try {
            return clientAuthenticationService.validateClient(
                    httpRequest.getHeader("clientName"), httpRequest.getHeader("Signature"));
        } catch (Exception e) {
            return false;
        }
    }

    // Anonymous callers must not mint long-lived links: with the private-CDN signer
    // on there is no S3 7-day ceiling. The only caller (learner /m/ page) sends 7.
    private static final int MAX_PUBLIC_EXPIRY_DAYS = 7;

    @GetMapping("/get-details/id")
    public ResponseEntity<FileDetailsDTO> getFileDetailsById(@RequestParam String fileId, @RequestParam Integer expiryDays,
            HttpServletRequest httpRequest) throws FileDownloadException {
        expiryDays = Math.max(1, Math.min(expiryDays, MAX_PUBLIC_EXPIRY_DAYS));
        boolean readable = fileService.findMetadata(fileId)
                .map(file -> readGuard.allow("public/get-details", file, httpRequest,
                        () -> fileService.isInPublicBucket(file.getKey()))
                        && personFileCheck.allow("public/get-details", file, httpRequest))
                .orElse(true);
        if (!readable) {
            throw new DatabaseException("File Not Found");
        }
        FileDetailsDTO fileDetailsDTO = fileService.getFileDetailsWithExpiryAndId(fileId, expiryDays);
        // AI Evaluation API files are reachable only through the HMAC eval-api endpoints.
        if (EvalApiFileService.isReservedSource(fileDetailsDTO.getSource())) {
            throw new DatabaseException("File Not Found");
        }
        HttpHeaders headers = new HttpHeaders();
        // private: the body carries a signed URL, so shared caches must not keep it
        headers.set("Cache-Control", "private, max-age=300, stale-while-revalidate=60");
        String etag = "W/\"" + fileId + ":" + expiryDays + "\"";
        headers.setETag(etag);
        return ResponseEntity.ok().headers(headers).body(fileDetailsDTO);
    }


    @PutMapping("/upload-file")
    public ResponseEntity<String> uploadFile(@RequestParam("file") MultipartFile file) {
        try {
            return ResponseEntity.ok(fileService.uploadFile(file));
        } catch (Exception e) {
            // The cause (storage errors, paths) goes to the log, not to the caller.
            log.error("Public file upload failed: {}", e.toString());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Error uploading file. Please try again.");
        }
    }

}
