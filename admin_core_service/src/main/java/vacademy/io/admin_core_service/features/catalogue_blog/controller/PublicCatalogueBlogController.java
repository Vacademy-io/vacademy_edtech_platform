package vacademy.io.admin_core_service.features.catalogue_blog.controller;

import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.config.cache.CacheScope;
import vacademy.io.admin_core_service.config.cache.ClientCacheable;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogFeedResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogLikeRequest;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogLikeResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogPostPageResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogPostResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.service.BlogDestinationService;
import vacademy.io.admin_core_service.features.catalogue_blog.service.CatalogueBlogService;

import java.util.regex.Pattern;

/**
 * What the public site (and the edge SEO middleware) reads. Serves only
 * PUBLISHED posts whose publish time has passed; drafts are unreachable here
 * by construction. Cached briefly like the catalogue JSON itself.
 */
@RestController
@RequestMapping("/admin-core-service/public/catalogue-blog/v1")
public class PublicCatalogueBlogController {

    @Autowired
    private CatalogueBlogService service;

    @Autowired
    private BlogDestinationService destinationService;

    /** {@code open.extra-fields.answer}: {@code full} unless the deployment says {@code minimal}. */
    @Autowired
    OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    @GetMapping("/posts")
    @ClientCacheable(maxAgeSeconds = 300, scope = CacheScope.PUBLIC)
    public ResponseEntity<BlogPostPageResponse> list(@RequestParam String instituteId,
                                                     @RequestParam(required = false) String category,
                                                     @RequestParam(required = false) String excludeCategories,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "12") int size) {
        BlogPostPageResponse posts = service.publicList(instituteId, category, excludeCategories, page, size);
        if (extraFields.isMinimal() && posts != null && posts.getContent() != null) {
            posts.getContent().forEach(PublicCatalogueBlogController::withoutAccountIds);
        }
        return ResponseEntity.ok(posts);
    }

    @GetMapping("/post")
    @ClientCacheable(maxAgeSeconds = 300, scope = CacheScope.PUBLIC)
    public ResponseEntity<BlogPostResponse> get(@RequestParam String instituteId,
                                                @RequestParam String slug) {
        return service.publicGet(instituteId, slug)
                .map(post -> extraFields.isMinimal() ? withoutAccountIds(post) : post)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * The post without the account ids of its author and of who created and last changed it: the
     * site prints the author's name and reads none of the three. Each is left the way it looks for
     * a post that has none (null).
     */
    private static BlogPostResponse withoutAccountIds(BlogPostResponse post) {
        if (post != null) {
            post.setAuthorUserId(null);
            post.setCreatedBy(null);
            post.setUpdatedBy(null);
        }
        return post;
    }

    /**
     * Every published post of one external website (a blog destination), with
     * full HTML and its canonical URL there, for the site to read when it
     * builds. Never cached: the build runs right after its deploy hook is
     * called and must see the post that triggered it.
     */
    @GetMapping("/feed/{destinationId}")
    public ResponseEntity<BlogFeedResponse> feed(@PathVariable String destinationId) {
        return destinationService.feed(destinationId)
                .map(f -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(f))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Like (liked = true) or unlike a post. Not cached; the response carries the
     * fresh total so the button can show it straight away, while the cached
     * lists catch up within their five minutes.
     */
    @PostMapping("/post/like")
    public ResponseEntity<BlogLikeResponse> like(@RequestBody BlogLikeRequest request) {
        return ResponseEntity.ok(service.publicSetLike(request));
    }

    private static final Pattern BOT = Pattern.compile("bot|crawl|spider|slurp|preview|headless|lighthouse|monitor",
            Pattern.CASE_INSENSITIVE);

    /**
     * A reader opened a post. Sent with navigator.sendBeacon as text/plain (a
     * JSON content type would need a CORS preflight, which beacons skip and
     * so get dropped): {"post_id", "visitor_key", "from_search"}. Always 204;
     * crawlers and bad requests are not counted.
     */
    @PostMapping(value = "/post/view", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<Void> view(@RequestBody(required = false) String body,
                                     @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        if (body != null && body.length() <= 1000 && (userAgent == null || !BOT.matcher(userAgent).find())) {
            try {
                JsonNode n = JSON.readTree(body);
                service.publicRecordView(n.path("post_id").asText(null), n.path("visitor_key").asText(null),
                        n.path("from_search").asBoolean(false));
            } catch (Exception ignored) {
                // a malformed beacon is not counted
            }
        }
        return ResponseEntity.noContent().build();
    }

    private static final ObjectMapper JSON = new ObjectMapper();
}
