package vacademy.io.admin_core_service.features.applications.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.applications.link.ApplyPageDTO;
import vacademy.io.admin_core_service.features.applications.link.ApplyPageService;
import vacademy.io.admin_core_service.features.applications.link.ApplyRequest;
import vacademy.io.admin_core_service.features.applications.link.ApplyResultDTO;

/** Open to everyone holding an apply link; see {@link ApplyPageService} for what the link does not open. */
@RestController
@RequestMapping("/admin-core-service/open/v1/apply")
@RequiredArgsConstructor
public class PublicApplyController {

    private final ApplyPageService service;

    @GetMapping("/{code}")
    public ResponseEntity<ApplyPageDTO> view(@PathVariable("code") String code) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.view(code));
    }

    @PostMapping("/{code}")
    public ResponseEntity<ApplyResultDTO> apply(@PathVariable("code") String code, @RequestBody ApplyRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.apply(code, request.programmeIds()));
    }
}
