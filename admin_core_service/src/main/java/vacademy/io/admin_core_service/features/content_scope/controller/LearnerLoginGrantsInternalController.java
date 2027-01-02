package vacademy.io.admin_core_service.features.content_scope.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.content_scope.dto.LearnerLoginGrantsDTO;
import vacademy.io.admin_core_service.features.content_scope.service.LearnerLoginGrants;

/** For the sign-in service, which decides who may see, set or use a learner's login. */
@RestController
@RequestMapping("/admin-core-service/internal/learner-login-grants/v1")
@RequiredArgsConstructor
public class LearnerLoginGrantsInternalController {

    private final LearnerLoginGrants grants;

    @GetMapping("/{instituteId}")
    public ResponseEntity<LearnerLoginGrantsDTO> of(@PathVariable String instituteId) {
        return ResponseEntity.ok(grants.of(instituteId));
    }
}
