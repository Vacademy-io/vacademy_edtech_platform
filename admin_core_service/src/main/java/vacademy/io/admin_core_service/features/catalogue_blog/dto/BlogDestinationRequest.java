package vacademy.io.admin_core_service.features.catalogue_blog.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Create or edit an external blog website. On edit a null field is left as it
 * is; for hook_url and hook_secret an empty string removes the stored value
 * (they are never sent back, so the form leaves them null to keep them).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class BlogDestinationRequest {
    private String name;
    /** Where the site shows posts, e.g. https://telleo.ai/blog. */
    private String blogUrl;
    private String hookUrl;
    private String hookSecret;
    /** Only posts in these categories; empty = every published post. */
    private List<String> categories;
    /** ACTIVE | PAUSED. */
    private String status;
}
