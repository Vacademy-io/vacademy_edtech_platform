package vacademy.io.admin_core_service.features.catalogue_blog.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.core.external.OutboundUrlGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogDestinationRequest;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogDestinationResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogFeedResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogDestination;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogPost;
import vacademy.io.admin_core_service.features.catalogue_blog.repository.CatalogueBlogDestinationRepository;
import vacademy.io.admin_core_service.features.catalogue_blog.repository.CatalogueBlogPostRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * External websites that show an institute blog (telleo.ai, evalezy.com, a
 * client site). Three jobs:
 *
 * 1. The feed: every published post of a destination, full HTML and canonical
 *    URL, for the site to read when it builds.
 * 2. Marking destinations for a rebuild when a post goes live, changes or comes
 *    down ({@link #postsChanged}, called by CatalogueBlogService).
 * 3. Calling the deploy hook ({@link #sync}), from BlogDestinationSyncJob a
 *    minute after the first change, or straight away from Rebuild now.
 */
@Slf4j
@Service
public class BlogDestinationService {

    public static final String FEED_PATH_PREFIX = "/admin-core-service/public/catalogue-blog/v1/feed/";
    static final int FEED_VERSION = 1;
    static final int MAX_FEED_POSTS = 1000;
    static final int MAX_DESTINATIONS_PER_INSTITUTE = 20;
    /** A failing hook is tried this many times in a row, then waits for the next post change. */
    static final int MAX_ATTEMPTS = 3;
    private static final Set<String> STATUSES = Set.of("ACTIVE", "PAUSED");

    @Autowired
    private CatalogueBlogDestinationRepository destinations;

    @Autowired
    private CatalogueBlogPostRepository posts;

    @Autowired
    private InstituteAccessValidator accessValidator;

    @Autowired
    private BlogDeployHookClient hookClient;

    private final ObjectMapper mapper = new ObjectMapper();

    /* ── admin ─────────────────────────────────────────────────────────── */

    public List<BlogDestinationResponse> list(CustomUserDetails user, String instituteId) {
        accessValidator.validateUserAccess(user, instituteId);
        return destinations.findByInstituteIdOrderByCreatedAtAsc(instituteId).stream().map(this::toResponse).toList();
    }

    @Transactional
    public BlogDestinationResponse create(CustomUserDetails user, String instituteId, BlogDestinationRequest req) {
        accessValidator.validateUserAccess(user, instituteId);
        if (req == null) throw new VacademyException("Website details are required");
        if (destinations.countByInstituteId(instituteId) >= MAX_DESTINATIONS_PER_INSTITUTE) {
            throw new VacademyException("At most " + MAX_DESTINATIONS_PER_INSTITUTE + " websites per institute");
        }
        CatalogueBlogDestination d = CatalogueBlogDestination.builder()
                .instituteId(instituteId)
                .name(requireName(req.getName()))
                .blogUrl(normaliseBlogUrl(req.getBlogUrl()))
                .hookUrl(blank(req.getHookUrl()) ? null : validateHookUrl(req.getHookUrl()))
                .hookSecret(blank(req.getHookSecret()) ? null : req.getHookSecret().trim())
                .categories(writeCategories(req.getCategories()))
                .status(normaliseStatus(req.getStatus(), "ACTIVE"))
                .consecutiveFailures(0)
                .createdBy(user.getUserId())
                .updatedBy(user.getUserId())
                .build();
        return toResponse(destinations.save(d));
    }

    @Transactional
    public BlogDestinationResponse update(CustomUserDetails user, String instituteId, String id, BlogDestinationRequest req) {
        accessValidator.validateUserAccess(user, instituteId);
        CatalogueBlogDestination d = require(instituteId, id);
        if (req == null) return toResponse(d);
        if (req.getName() != null) d.setName(requireName(req.getName()));
        if (req.getBlogUrl() != null) d.setBlogUrl(normaliseBlogUrl(req.getBlogUrl()));
        if (req.getHookUrl() != null) d.setHookUrl(blank(req.getHookUrl()) ? null : validateHookUrl(req.getHookUrl()));
        if (req.getHookSecret() != null) d.setHookSecret(blank(req.getHookSecret()) ? null : req.getHookSecret().trim());
        if (req.getCategories() != null) d.setCategories(writeCategories(req.getCategories()));
        if (req.getStatus() != null) d.setStatus(normaliseStatus(req.getStatus(), d.getStatus()));
        d.setUpdatedBy(user.getUserId());
        return toResponse(destinations.save(d));
    }

    @Transactional
    public void delete(CustomUserDetails user, String instituteId, String id) {
        accessValidator.validateUserAccess(user, instituteId);
        destinations.delete(require(instituteId, id));
    }

    /** Rebuild now: calls the hook straight away and returns the outcome. */
    public BlogDestinationResponse rebuildNow(CustomUserDetails user, String instituteId, String id) {
        accessValidator.validateUserAccess(user, instituteId);
        CatalogueBlogDestination d = require(instituteId, id);
        if (blank(d.getHookUrl())) {
            throw new VacademyException("Add the site deploy hook first");
        }
        sync(d, "MANUAL");
        return toResponse(require(instituteId, id));
    }

    /* ── post changes and the hook ─────────────────────────────────────── */

    /** A post of the institute went live, changed while live, or came down: every website. */
    public void postsChanged(String instituteId) {
        if (blank(instituteId)) return;
        destinations.markPending(instituteId, now());
    }

    /**
     * Same, for a post that names its website(s): a null entry (a post for every website) or no entry
     * at all marks every website; otherwise only those. A post moved from one website to another names
     * both, so the old one drops it and the new one gains it.
     */
    public void postsChanged(String instituteId, Collection<String> destinationIds) {
        if (blank(instituteId)) return;
        if (destinationIds == null || destinationIds.isEmpty() || destinationIds.stream().anyMatch(BlogDestinationService::blank)) {
            destinations.markPending(instituteId, now());
            return;
        }
        Timestamp now = now();
        for (String id : new LinkedHashSet<>(destinationIds)) {
            destinations.markPendingOne(id, instituteId, now);
        }
    }

    /** The website id a post may name: blank = none (every website); otherwise one of the institute's. */
    public String ownDestination(String instituteId, String destinationId) {
        if (blank(destinationId)) return null;
        return destinations.findByIdAndInstituteId(destinationId.trim(), instituteId)
                .map(CatalogueBlogDestination::getId)
                .orElseThrow(() -> new VacademyException("Website not found"));
    }

    /** Destinations whose rebuild is due, for the sync job. */
    public List<CatalogueBlogDestination> due(Instant now, long quietSeconds) {
        return destinations.findDue(Timestamp.from(now.minusSeconds(quietSeconds)), Timestamp.from(now));
    }

    /**
     * Calls the deploy hook once and records the outcome. A failure the site
     * answered (or a timeout) is retried by the next job runs up to
     * MAX_ATTEMPTS in a row; a refused URL is not retried.
     */
    public BlogDeployHookClient.Result sync(CatalogueBlogDestination d, String reason) {
        Timestamp now = now();
        destinations.startSync(d.getId(), now);
        BlogDeployHookClient.Result result = hookClient.call(d.getHookUrl(), d.getHookSecret(), hookBody(d, reason, now));
        int failures = d.getConsecutiveFailures() == null ? 0 : d.getConsecutiveFailures();
        boolean retry = "FAILED".equals(result.outcome()) && failures + 1 < MAX_ATTEMPTS;
        destinations.recordResult(d.getId(), now, result.outcome(), result.ok(), result.httpStatus(), result.error(), retry);
        if (!result.ok()) {
            log.warn("[blog-destination] rebuild of {} ({}) {}: {}", d.getId(), d.getName(), result.outcome(), result.error());
        }
        return result;
    }

    String hookBody(CatalogueBlogDestination d, String reason, Timestamp at) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event", "blog.posts_changed");
        body.put("reason", reason);
        body.put("destination_id", d.getId());
        body.put("institute_id", d.getInstituteId());
        body.put("feed_path", FEED_PATH_PREFIX + d.getId());
        body.put("triggered_at", at.toInstant().toString());
        try {
            return mapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException("Could not write the hook body", e);
        }
    }

    /* ── public feed ───────────────────────────────────────────────────── */

    /**
     * Every post the public can read (PUBLISHED and past its publish time),
     * newest first, limited to the destination categories when it has any.
     * Empty when the destination does not exist.
     */
    public Optional<BlogFeedResponse> feed(String destinationId) {
        if (blank(destinationId)) return Optional.empty();
        return destinations.findById(destinationId.trim()).map(d -> {
            Set<String> only = new LinkedHashSet<>(readCategories(d.getCategories()));
            // A website run by its own blog engine shows only its own posts.
            boolean withShared = !posts.hasOwnEngine(d.getId());
            List<CatalogueBlogPost> rows = posts.findPublishedForDestination(
                    d.getInstituteId(), d.getId(), withShared, now(), PageRequest.of(0, MAX_FEED_POSTS)).getContent();
            List<BlogFeedResponse.Post> out = new ArrayList<>();
            for (CatalogueBlogPost p : rows) {
                if (only.isEmpty() || (p.getCategory() != null && only.contains(p.getCategory()))) {
                    out.add(toFeedPost(d, p));
                }
            }
            return BlogFeedResponse.builder()
                    .version(FEED_VERSION)
                    .destinationId(d.getId())
                    .name(d.getName())
                    .blogUrl(d.getBlogUrl())
                    .generatedAt(Instant.now().toString())
                    .count(out.size())
                    .posts(out)
                    .build();
        });
    }

    private BlogFeedResponse.Post toFeedPost(CatalogueBlogDestination d, CatalogueBlogPost p) {
        return BlogFeedResponse.Post.builder()
                .id(p.getId())
                .slug(p.getSlug())
                .url(d.getBlogUrl() + "/" + p.getSlug())
                .title(p.getTitle())
                .excerpt(p.getExcerpt())
                .contentHtml(p.getContentHtml())
                .coverImageUrl(p.getCoverImageUrl())
                .authorName(p.getAuthorName())
                .category(p.getCategory())
                .tags(readCategories(p.getTags()))
                .publishedAt(iso(p.getPublishedAt()))
                .updatedAt(iso(p.getUpdatedAt()))
                .seoTitle(p.getSeoTitle())
                .seoDescription(p.getSeoDescription())
                .readingMinutes(p.getReadingMinutes())
                .build();
    }

    /* ── helpers ───────────────────────────────────────────────────────── */

    private CatalogueBlogDestination require(String instituteId, String id) {
        if (blank(id)) throw new VacademyException("destinationId is required");
        return destinations.findByIdAndInstituteId(id, instituteId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Website not found"));
    }

    private static String requireName(String name) {
        if (blank(name)) throw new VacademyException("Website name is required");
        String n = name.trim();
        return n.length() > 255 ? n.substring(0, 255) : n;
    }

    /** Absolute http(s) URL without a trailing slash, query or fragment. */
    static String normaliseBlogUrl(String raw) {
        if (blank(raw)) throw new VacademyException("Blog address is required, e.g. https://example.com/blog");
        String s = raw.trim();
        URI uri;
        try {
            uri = URI.create(s);
        } catch (Exception e) {
            throw new VacademyException("Blog address is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || scheme.equals("http")) || blank(uri.getHost())) {
            throw new VacademyException("Blog address must start with https://");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new VacademyException("Blog address cannot have ? or # in it");
        }
        return s.replaceAll("/+$", "");
    }

    /** https only (it is a secret), and it must point at a public address. */
    static String validateHookUrl(String raw) {
        String s = raw.trim();
        URI uri;
        try {
            uri = URI.create(s);
        } catch (Exception e) {
            throw new VacademyException("Deploy hook is not a valid URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new VacademyException("Deploy hook must start with https://");
        }
        String blocked = OutboundUrlGuard.blockReason(uri);
        if (blocked != null) {
            throw new VacademyException("Deploy hook cannot be used: " + blocked);
        }
        return s;
    }

    private static String normaliseStatus(String raw, String fallback) {
        if (blank(raw)) return fallback;
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(s)) throw new VacademyException("Unknown status: " + raw);
        return s;
    }

    private String writeCategories(List<String> categories) {
        if (categories == null) return null;
        Set<String> clean = new LinkedHashSet<>();
        for (String c : categories) {
            if (!blank(c)) clean.add(c.trim());
        }
        if (clean.isEmpty()) return null;
        try {
            return mapper.writeValueAsString(new ArrayList<>(clean));
        } catch (Exception e) {
            throw new VacademyException("Could not store categories");
        }
    }

    private List<String> readCategories(String json) {
        if (blank(json)) return List.of();
        try {
            return mapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    BlogDestinationResponse toResponse(CatalogueBlogDestination d) {
        return BlogDestinationResponse.builder()
                .id(d.getId())
                .instituteId(d.getInstituteId())
                .name(d.getName())
                .blogUrl(d.getBlogUrl())
                .feedPath(FEED_PATH_PREFIX + d.getId())
                .hasHook(!blank(d.getHookUrl()))
                .hookHost(hostOf(d.getHookUrl()))
                .hasSecret(!blank(d.getHookSecret()))
                .categories(readCategories(d.getCategories()))
                .status(d.getStatus())
                .pending(d.getPendingSince() != null)
                .pendingSince(iso(d.getPendingSince()))
                .lastSyncedAt(iso(d.getLastSyncedAt()))
                .lastTriggeredAt(iso(d.getLastTriggeredAt()))
                .lastResult(d.getLastResult())
                .lastHttpStatus(d.getLastHttpStatus())
                .lastError(d.getLastError())
                .consecutiveFailures(d.getConsecutiveFailures())
                .createdAt(iso(d.getCreatedAt()))
                .updatedAt(iso(d.getUpdatedAt()))
                .build();
    }

    static String hostOf(String url) {
        if (blank(url)) return null;
        try {
            return URI.create(url.trim()).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    private static String iso(Timestamp t) {
        return t == null ? null : t.toInstant().toString();
    }

    private static Timestamp now() {
        return Timestamp.from(Instant.now());
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
