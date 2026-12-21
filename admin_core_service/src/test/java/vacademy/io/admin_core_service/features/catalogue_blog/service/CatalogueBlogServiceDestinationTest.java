package vacademy.io.admin_core_service.features.catalogue_blog.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.catalogue_blog.dto.BlogPostRequest;
import vacademy.io.admin_core_service.features.catalogue_blog.entity.CatalogueBlogPost;
import vacademy.io.admin_core_service.features.catalogue_blog.enums.BlogPostStatus;
import vacademy.io.admin_core_service.features.catalogue_blog.repository.CatalogueBlogPostRepository;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** External websites are rebuilt only when what the public can see may have changed. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CatalogueBlogServiceDestinationTest {

    @Mock private CatalogueBlogPostRepository repository;
    @Mock private InstituteAccessValidator accessValidator;
    @Mock private BlogDestinationService destinationService;
    @Mock private CustomUserDetails user;

    @InjectMocks private CatalogueBlogService service;

    private CatalogueBlogPost post;

    @BeforeEach
    void setUp() {
        post = CatalogueBlogPost.builder().id("p1").instituteId("inst-1").slug("s").title("T")
                .status("DRAFT").source("EDITOR").build();
        when(repository.findByIdAndInstituteId("p1", "inst-1")).thenReturn(Optional.of(post));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByInstituteIdAndSlug(any(), any())).thenReturn(Optional.empty());
        when(user.getUserId()).thenReturn("u1");
    }

    @Test
    void publishingRebuilds() {
        service.setStatusFor("inst-1", "p1", BlogPostStatus.PUBLISHED, "u1");
        verify(destinationService).postsChanged("inst-1");
    }

    @Test
    void unpublishingRebuilds() {
        post.setStatus("PUBLISHED");
        service.setStatusFor("inst-1", "p1", BlogPostStatus.DRAFT, "u1");
        verify(destinationService).postsChanged("inst-1");
    }

    @Test
    void editingALivePostRebuilds() {
        post.setStatus("PUBLISHED");
        service.update(user, "inst-1", "p1", BlogPostRequest.builder().title("New").build());
        verify(destinationService).postsChanged("inst-1");
    }

    @Test
    void editingADraftDoesNot() {
        service.update(user, "inst-1", "p1", BlogPostRequest.builder().title("New").build());
        service.setStatusFor("inst-1", "p1", BlogPostStatus.ARCHIVED, "u1");
        verify(destinationService, never()).postsChanged(any());
    }

    @Test
    void deletingALivePostRebuildsButADraftDoesNot() {
        service.delete(user, "inst-1", "p1");
        verify(destinationService, never()).postsChanged(any());

        post.setStatus("PUBLISHED");
        service.delete(user, "inst-1", "p1");
        verify(destinationService).postsChanged("inst-1");
    }

    @Test
    void engineCreatingAPublishedPostRebuilds() {
        service.createFor("inst-1", BlogPostRequest.builder().title("Auto").status("PUBLISHED").build(), null);
        verify(destinationService).postsChanged("inst-1");
    }
}
