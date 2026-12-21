package vacademy.io.admin_core_service.features.catalogue_blog.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * An external blog website as the dashboard sees it. The deploy hook and the
 * secret are never returned: only whether they are set and the hook host, so
 * the admin can tell which service it points at.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class BlogDestinationResponse {
    private String id;
    private String instituteId;
    private String name;
    private String blogUrl;
    /** Path of the public feed on the API host; the site reads BASE_URL + feed_path when it builds. */
    private String feedPath;
    private boolean hasHook;
    private String hookHost;
    private boolean hasSecret;
    private List<String> categories;
    private String status;
    /** A rebuild is queued (it runs about a minute after the first change). */
    private boolean pending;
    private String pendingSince;
    private String lastSyncedAt;
    private String lastTriggeredAt;
    /** OK | FAILED | BLOCKED, null before the first rebuild. */
    private String lastResult;
    private Integer lastHttpStatus;
    private String lastError;
    private Integer consecutiveFailures;
    private String createdAt;
    private String updatedAt;
}
