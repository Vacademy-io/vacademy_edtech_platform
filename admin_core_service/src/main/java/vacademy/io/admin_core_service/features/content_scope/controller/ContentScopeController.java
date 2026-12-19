package vacademy.io.admin_core_service.features.content_scope.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.content_scope.dto.ContentScopeDTO;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.common.auth.model.CustomUserDetails;

/** What the content-ownership rules mean for the signed-in staff member. Read only. */
@RestController
@RequestMapping("/admin-core-service/content-scope/v1")
public class ContentScopeController {

    private final ContentScopeGuard contentScopeGuard;
    private final InstituteAccessValidator instituteAccessValidator;

    public ContentScopeController(ContentScopeGuard contentScopeGuard,
            InstituteAccessValidator instituteAccessValidator) {
        this.contentScopeGuard = contentScopeGuard;
        this.instituteAccessValidator = instituteAccessValidator;
    }

    @GetMapping("/me")
    public ResponseEntity<ContentScopeDTO> me(@RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        ContentScopeGuard.Scope scope = contentScopeGuard.scopeFor(user, instituteId);
        return ResponseEntity.ok(new ContentScopeDTO(scope.enabled(), scope.restricted(),
                scope.batchIds().stream().sorted().toList(), scope.sharedContent()));
    }
}
