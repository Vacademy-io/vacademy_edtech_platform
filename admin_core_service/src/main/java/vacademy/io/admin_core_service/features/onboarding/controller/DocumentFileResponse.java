package vacademy.io.admin_core_service.features.onboarding.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import vacademy.io.admin_core_service.features.onboarding.documents.OnboardingDocumentsService;

import java.nio.charset.StandardCharsets;

/** A private paper: never cached, and never sniffed into something a browser would run. */
final class DocumentFileResponse {

    private DocumentFileResponse() {
    }

    static ResponseEntity<byte[]> of(OnboardingDocumentsService.OpenedFile file) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(file.type()))
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .body(file.bytes());
    }
}
