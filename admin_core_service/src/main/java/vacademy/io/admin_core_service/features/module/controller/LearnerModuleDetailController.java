package vacademy.io.admin_core_service.features.module.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsLearnerProgress;
import vacademy.io.admin_core_service.features.learner_study_library.dto.LearnerModuleDTOWithDetails;
import vacademy.io.admin_core_service.features.module.service.LearnerModuleDetailsService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.admin_core_service.config.cache.ClientCacheable;
import vacademy.io.admin_core_service.config.cache.CacheScope;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/learner/module-detail/v1")
@RequiredArgsConstructor
public class LearnerModuleDetailController {

    private final LearnerModuleDetailsService learnerModuleDetailsService;
    private final ReadRule readRule;
    private final ReadTestsLearnerProgress readTests;

    @GetMapping("/get-modules-with-chapters")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PRIVATE, varyHeaders = {"X-User-Id", "X-Package-Session-Id"})
    public ResponseEntity<List<LearnerModuleDTOWithDetails>> getModulesOfUser(@RequestParam("subjectId") String subjectId, @RequestParam("packageSessionId") String packageSessionId, @RequestParam("userId") String userId, @RequestAttribute("user") CustomUserDetails user) {
        // Another person's progress: for that person, a parent linked to them, or staff of the batch's institute.
        readRule.require("learnerProgress.modules", "not_own", user,
                () -> readTests.ownParentOrStaffOfBatch(user, userId, packageSessionId));
        return ResponseEntity.ok(learnerModuleDetailsService.getModulesDetailsWithChapters(subjectId, packageSessionId, userId, user));
    }
}
