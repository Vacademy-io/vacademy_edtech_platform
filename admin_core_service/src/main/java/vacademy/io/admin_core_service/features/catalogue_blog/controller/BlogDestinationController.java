package vacademy.io.admin_core_service.features.catalogue_blog.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogDestinationRequest;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogDestinationResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.service.BlogDestinationService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Dashboard side of external blog websites (Blog, Websites): add a site, its
 * deploy hook and categories, see the last rebuild, rebuild now. Checked
 * against the caller institute membership like the post endpoints.
 */
@RestController
@RequestMapping("/admin-core-service/v1/catalogue-blog/destinations")
public class BlogDestinationController {

    @Autowired
    private BlogDestinationService service;

    @GetMapping
    public ResponseEntity<List<BlogDestinationResponse>> list(@RequestAttribute("user") CustomUserDetails user,
                                                              @RequestParam String instituteId) {
        return ResponseEntity.ok(service.list(user, instituteId));
    }

    @PostMapping
    public ResponseEntity<BlogDestinationResponse> create(@RequestAttribute("user") CustomUserDetails user,
                                                          @RequestParam String instituteId,
                                                          @RequestBody BlogDestinationRequest request) {
        return ResponseEntity.ok(service.create(user, instituteId, request));
    }

    @PutMapping
    public ResponseEntity<BlogDestinationResponse> update(@RequestAttribute("user") CustomUserDetails user,
                                                          @RequestParam String instituteId,
                                                          @RequestParam String destinationId,
                                                          @RequestBody BlogDestinationRequest request) {
        return ResponseEntity.ok(service.update(user, instituteId, destinationId, request));
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(@RequestAttribute("user") CustomUserDetails user,
                                       @RequestParam String instituteId,
                                       @RequestParam String destinationId) {
        service.delete(user, instituteId, destinationId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/rebuild")
    public ResponseEntity<BlogDestinationResponse> rebuild(@RequestAttribute("user") CustomUserDetails user,
                                                           @RequestParam String instituteId,
                                                           @RequestParam String destinationId) {
        return ResponseEntity.ok(service.rebuildNow(user, instituteId, destinationId));
    }
}
