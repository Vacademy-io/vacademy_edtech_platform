package vacademy.io.admin_core_service.features.catalogue_blog.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogPostRequest;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogPostResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.enums.BlogPostStatus;
import vacademy.io.admin_core_service.features.catalogue_blog.service.CatalogueBlogService;

/**
 * Catalogue blog posts for the AI blog engine in ai_service, which writes a post overnight with no
 * signed-in user. Guarded by InternalAuthFilter (HMAC service headers) via the
 * /admin-core-service/internal/** matcher, never a user JWT. The engine saves a DRAFT and publishes only
 * when the institute switched auto-publish on; actorUserId is the admin who set the engine up.
 */
@RestController
@RequestMapping("/admin-core-service/internal/catalogue-blog/v1")
public class InternalCatalogueBlogController {

    @Autowired
    private CatalogueBlogService service;

    @PostMapping("/post")
    public ResponseEntity<BlogPostResponse> create(@RequestParam String instituteId,
                                                   @RequestParam(required = false) String actorUserId,
                                                   @RequestBody BlogPostRequest request) {
        return ResponseEntity.ok(service.createFor(instituteId, request, actorUserId));
    }

    @PostMapping("/post/publish")
    public ResponseEntity<BlogPostResponse> publish(@RequestParam String instituteId,
                                                    @RequestParam String postId,
                                                    @RequestParam(required = false) String actorUserId) {
        return ResponseEntity.ok(service.setStatusFor(instituteId, postId, BlogPostStatus.PUBLISHED, actorUserId));
    }
}
