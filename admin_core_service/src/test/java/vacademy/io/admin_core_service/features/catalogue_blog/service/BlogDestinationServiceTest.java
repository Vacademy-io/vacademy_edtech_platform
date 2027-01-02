package vacademy.io.admin_core_service.features.catalogue_blog.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogFeedResponse;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogDestination;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogPost;
import vacademy.io.admin_core_service.features.catalogue_blog.repository.CatalogueBlogDestinationRepository;
import vacademy.io.admin_core_service.features.catalogue_blog.repository.CatalogueBlogPostRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BlogDestinationServiceTest {

    @Mock private CatalogueBlogDestinationRepository destinations;
    @Mock private CatalogueBlogPostRepository posts;
    @Mock private InstituteAccessValidator accessValidator;
    @Mock private BlogDeployHookClient hookClient;

    @InjectMocks private BlogDestinationService service;

    private static CatalogueBlogDestination destination(String categoriesJson, int failures) {
        return CatalogueBlogDestination.builder()
                .id("dest-1").instituteId("inst-1").name("Telleo")
                .blogUrl("https://telleo.ai/blog").hookUrl("https://api.cloudflare.com/hook/abc")
                .categories(categoriesJson).status("ACTIVE").consecutiveFailures(failures)
                .build();
    }

    private static CatalogueBlogPost post(String slug, String category) {
        return CatalogueBlogPost.builder()
                .id("p-" + slug).instituteId("inst-1").slug(slug).title("T " + slug)
                .contentHtml("<p>x</p>").category(category).status("PUBLISHED")
                .publishedAt(Timestamp.from(Instant.parse("2026-12-01T00:00:00Z")))
                .source("AI").build();
    }

    @Test
    void blogUrlLosesTrailingSlashAndMustBeHttp() {
        assertEquals("https://telleo.ai/blog", BlogDestinationService.normaliseBlogUrl(" https://telleo.ai/blog/ "));
        assertThrows(VacademyException.class, () -> BlogDestinationService.normaliseBlogUrl("ftp://telleo.ai/blog"));
        assertThrows(VacademyException.class, () -> BlogDestinationService.normaliseBlogUrl("https://telleo.ai/blog?x=1"));
        assertThrows(VacademyException.class, () -> BlogDestinationService.normaliseBlogUrl("telleo.ai/blog"));
    }

    @Test
    void hookMustBeHttpsAndPublic() {
        assertThrows(VacademyException.class, () -> BlogDestinationService.validateHookUrl("http://example.com/hook"));
        assertThrows(VacademyException.class, () -> BlogDestinationService.validateHookUrl("https://localhost/hook"));
        assertThrows(VacademyException.class, () -> BlogDestinationService.validateHookUrl("https://admin-core-service.default.svc/x"));
    }

    @Test
    void feedKeepsOnlyTheDestinationCategoriesAndGivesCanonicalUrls() {
        when(destinations.findById("dest-1")).thenReturn(Optional.of(destination("[\"AI calling\"]", 0)));
        when(posts.findPublishedForDestination(eq("inst-1"), eq("dest-1"), anyBoolean(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(post("hindi-agent", "AI calling"), post("exam-tips", "Exams"),
                        post("no-category", null))));

        BlogFeedResponse feed = service.feed("dest-1").orElseThrow();

        assertEquals(1, feed.getCount());
        assertEquals("hindi-agent", feed.getPosts().get(0).getSlug());
        assertEquals("https://telleo.ai/blog/hindi-agent", feed.getPosts().get(0).getUrl());
        assertEquals("<p>x</p>", feed.getPosts().get(0).getContentHtml());
    }

    @Test
    void feedWithoutCategoriesHasEveryPublishedPost() {
        when(destinations.findById("dest-1")).thenReturn(Optional.of(destination(null, 0)));
        when(posts.findPublishedForDestination(eq("inst-1"), eq("dest-1"), anyBoolean(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(post("a", "X"), post("b", null))));

        assertEquals(2, service.feed("dest-1").orElseThrow().getCount());
    }

    @Test
    void unknownDestinationHasNoFeed() {
        when(destinations.findById("nope")).thenReturn(Optional.empty());
        assertTrue(service.feed("nope").isEmpty());
        assertTrue(service.feed(" ").isEmpty());
    }

    @Test
    void failedRebuildIsRetriedUntilTheAttemptLimit() {
        when(hookClient.call(any(), any(), any())).thenReturn(new BlogDeployHookClient.Result("FAILED", 500, "boom"));

        service.sync(destination(null, 0), "POST_CHANGED");
        verify(destinations).startSync(eq("dest-1"), any());
        verify(destinations).recordResult(eq("dest-1"), any(), eq("FAILED"), eq(false), eq(500), eq("boom"), eq(true));

        reset(destinations);
        service.sync(destination(null, BlogDestinationService.MAX_ATTEMPTS - 1), "POST_CHANGED");
        verify(destinations).recordResult(eq("dest-1"), any(), eq("FAILED"), eq(false), eq(500), eq("boom"), eq(false));
    }

    @Test
    void blockedOrSuccessfulRebuildIsNotRetried() {
        when(hookClient.call(any(), any(), any())).thenReturn(new BlogDeployHookClient.Result("BLOCKED", null, "no"));
        service.sync(destination(null, 0), "MANUAL");
        verify(destinations).recordResult(eq("dest-1"), any(), eq("BLOCKED"), eq(false), isNull(), eq("no"), eq(false));

        reset(destinations);
        when(hookClient.call(any(), any(), any())).thenReturn(new BlogDeployHookClient.Result("OK", 200, null));
        service.sync(destination(null, 2), "MANUAL");
        verify(destinations).recordResult(eq("dest-1"), any(), eq("OK"), eq(true), eq(200), isNull(), eq(false));
    }

    @Test
    void hookBodyNamesTheFeed() {
        String body = service.hookBody(destination(null, 0), "MANUAL", Timestamp.from(Instant.parse("2026-12-21T10:00:00Z")));
        assertTrue(body.contains("\"feed_path\":\"/admin-core-service/public/catalogue-blog/v1/feed/dest-1\""), body);
        assertTrue(body.contains("\"reason\":\"MANUAL\""), body);
    }

    @Test
    void responseNeverCarriesTheHookOrSecret() {
        CatalogueBlogDestination d = destination(null, 0);
        d.setHookSecret("s3cret");
        var res = service.toResponse(d);
        assertTrue(res.isHasHook());
        assertTrue(res.isHasSecret());
        assertEquals("api.cloudflare.com", res.getHookHost());
        assertFalse(res.toString().contains("abc"));
        assertFalse(res.toString().contains("s3cret"));
    }

    @Test
    void signatureIsHmacSha256Hex() {
        assertEquals("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
                BlogDeployHookClient.sign("key", "The quick brown fox jumps over the lazy dog"));
    }

    @Test
    void localHookIsBlockedWithoutACall() {
        var result = new BlogDeployHookClient().call("https://localhost/hook", null, "{}");
        assertEquals("BLOCKED", result.outcome());
    }

    @Test
    void aPostForEveryWebsiteMarksEveryWebsite() {
        service.postsChanged("inst-1", java.util.Arrays.asList((String) null));
        verify(destinations).markPending(eq("inst-1"), any());
        verify(destinations, never()).markPendingOne(any(), any(), any());
    }

    @Test
    void aPostForSomeWebsitesMarksOnlyThose() {
        service.postsChanged("inst-1", java.util.Arrays.asList("a", "b", "a"));
        verify(destinations).markPendingOne(eq("a"), eq("inst-1"), any());
        verify(destinations).markPendingOne(eq("b"), eq("inst-1"), any());
        verify(destinations, never()).markPending(any(), any());
    }

    @Test
    void aPostMayNameOnlyAWebsiteOfItsInstitute() {
        when(destinations.findByIdAndInstituteId("dest-1", "inst-1")).thenReturn(Optional.of(destination(null, 0)));
        when(destinations.findByIdAndInstituteId("other", "inst-1")).thenReturn(Optional.empty());
        assertEquals("dest-1", service.ownDestination("inst-1", "dest-1"));
        assertNull(service.ownDestination("inst-1", " "));
        assertThrows(VacademyException.class, () -> service.ownDestination("inst-1", "other"));
    }

    @Test
    void aWebsiteWithItsOwnEngineGetsOnlyItsOwnPosts() {
        when(destinations.findById("dest-1")).thenReturn(Optional.of(destination(null, 0)));
        when(posts.findPublishedForDestination(any(), any(), anyBoolean(), any(), any()))
                .thenReturn(new PageImpl<>(List.of()));

        when(posts.hasOwnEngine("dest-1")).thenReturn(true);
        service.feed("dest-1");
        verify(posts).findPublishedForDestination(eq("inst-1"), eq("dest-1"), eq(false), any(), any());

        when(posts.hasOwnEngine("dest-1")).thenReturn(false);
        service.feed("dest-1");
        verify(posts).findPublishedForDestination(eq("inst-1"), eq("dest-1"), eq(true), any(), any());
    }
}
