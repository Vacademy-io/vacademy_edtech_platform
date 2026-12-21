package vacademy.io.media_service.controller;

import jakarta.servlet.http.HttpServletRequest;
import vacademy.io.media_service.security.MediaFileReadGuard;
import vacademy.io.media_service.security.UploadOwnerRecorder;
import vacademy.io.common.media.utils.MediaUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.media_service.config.cache.CacheScope;
import vacademy.io.media_service.config.cache.ClientCacheable;
import vacademy.io.media_service.dto.AcknowledgeRequest;
import vacademy.io.media_service.dto.PreSignedUrlRequest;
import vacademy.io.media_service.dto.PreSignedUrlResponse;
import vacademy.io.media_service.exceptions.FileDownloadException;
import vacademy.io.media_service.service.EvalApiFileService;
import vacademy.io.media_service.service.FileService;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/media-service")
public class FileController {
    @Autowired
    private FileService fileService;

    @Autowired
    private MediaFileReadGuard readGuard;

    @Autowired
    private UploadOwnerRecorder uploadOwnerRecorder;

    @Autowired
    private vacademy.io.media_service.security.PersonFileCheck personFileCheck;

    @PostMapping("/get-signed-url")
    public ResponseEntity<PreSignedUrlResponse> uploadFile(@RequestAttribute("user") CustomUserDetails userDetails,
            @RequestBody PreSignedUrlRequest preSignedUrlRequest, HttpServletRequest httpRequest) {
        if (EvalApiFileService.isReservedSource(preSignedUrlRequest.getSource())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This source is reserved");
        }
        PreSignedUrlResponse url = fileService.getPreSignedUrl(preSignedUrlRequest.getFileName(),
                preSignedUrlRequest.getFileType(), preSignedUrlRequest.getSource(), preSignedUrlRequest.getSourceId());
        uploadOwnerRecorder.record(url.getId(), preSignedUrlRequest.getSource(), preSignedUrlRequest.getSourceId(),
                httpRequest);
        return ResponseEntity.ok(url);
    }

    @GetMapping("/get-public-url")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE)
    public ResponseEntity<String> getFileUrl(@RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam String fileId,
            @RequestParam(required = false) Integer expiryDays,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch,
            HttpServletRequest httpRequest) throws FileDownloadException {

        fileService.findMetadata(fileId).ifPresent(file -> {
            if (!personFileCheck.allow("get-public-url", file, httpRequest)) {
                throw new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this file");
            }
        });
        // Generate permanent public URL without expiry
        String url = fileService.getPublicUrl(fileId, true, readGuard.mayPublish("get-public-url", httpRequest));

        return ResponseEntity.ok(url);
    }

    @PostMapping("/acknowledge")
    public ResponseEntity<Boolean> acknowledgeUpload(@RequestAttribute("user") CustomUserDetails userDetails,
            @RequestBody AcknowledgeRequest acknowledgeRequest) {
        return ResponseEntity.ok(fileService.acknowledgeClientUpload(acknowledgeRequest));
    }

    @GetMapping("/get-details/ids")
    public ResponseEntity<List<FileDetailsDTO>> getFileDetailsByIds(
            @RequestAttribute("user") CustomUserDetails userDetails, @RequestParam String fileIds,
            @RequestParam Integer expiryDays, HttpServletRequest httpRequest) throws FileDownloadException {
        // Files the caller may not read are left out of the answer, like the reserved ones below.
        // An unknown id stays in the list so it is reported the same way as before.
        String readableIds = MediaUtil.getFileIdsFromParam(fileIds).stream()
                .filter(id -> fileService.findMetadata(id)
                        .map(file -> readGuard.allow("get-details", file, httpRequest,
                                () -> fileService.isInPublicBucket(file.getKey()))
                                && personFileCheck.allow("get-details", file, httpRequest))
                        .orElse(true))
                .collect(Collectors.joining(","));
        // AI Evaluation API files are reachable only through the HMAC eval-api endpoints.
        List<FileDetailsDTO> readable = readableIds.isEmpty() ? List.of()
                : fileService.getMultipleFileDetailsWithExpiryAndId(readableIds, expiryDays);
        List<FileDetailsDTO> fileDetailsDTO = readable.stream()
                .filter(details -> details == null || !EvalApiFileService.isReservedSource(details.getSource()))
                .collect(Collectors.toList());

        HttpHeaders headers = new HttpHeaders();
        headers.set("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
        headers.setPragma("no-cache");
        headers.setExpires(0);
        return ResponseEntity.ok().headers(headers).body(fileDetailsDTO);
    }

    @PostMapping("/acknowledge-get-details")
    public ResponseEntity<FileDetailsDTO> acknowledgeUploadAndGetDetails(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestBody AcknowledgeRequest acknowledgeRequest, HttpServletRequest httpRequest) {
        return ResponseEntity.ok(fileService.acknowledgeClientUploadAndGetPublicUrl(acknowledgeRequest,
                readGuard.mayPublish("acknowledge-get-details", httpRequest)));
    }

}