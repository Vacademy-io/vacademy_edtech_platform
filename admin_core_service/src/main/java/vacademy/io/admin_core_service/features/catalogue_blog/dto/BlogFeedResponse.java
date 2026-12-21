package vacademy.io.admin_core_service.features.catalogue_blog.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Everything an external site needs to build its blog in one call: every
 * published post of the destination, newest first, with full HTML and the
 * canonical URL on that site. Read by the site build, not by browsers.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class BlogFeedResponse {
    /** Bumped only on a breaking change to this shape. */
    private int version;
    private String destinationId;
    private String name;
    private String blogUrl;
    private String generatedAt;
    private int count;
    private List<Post> posts;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Post {
        private String id;
        private String slug;
        /** blog_url + "/" + slug: the canonical link of the post. */
        private String url;
        private String title;
        private String excerpt;
        private String contentHtml;
        private String coverImageUrl;
        private String authorName;
        private String category;
        private List<String> tags;
        private String publishedAt;
        private String updatedAt;
        private String seoTitle;
        private String seoDescription;
        private Integer readingMinutes;
    }
}
