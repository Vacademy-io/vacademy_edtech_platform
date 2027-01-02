package vacademy.io.admin_core_service.features.course.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.Date;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CourseBatchDTO {
    private String id;
    private MiniPackageDTO packageDto;
    private MiniLevelDTO level;
    private MiniSessionDTO session;
    private Integer readTimeInMinutes;
    private Boolean isParent;
    private String parentId;
    /**
     * Optional human-readable name for this batch / subgroup.
     * Mirrors {@code package_session.name}. May be null for parents or
     * older data.
     */
    private String packageSessionName;
    /** When the batch was created; tells unnamed batches of one level apart. */
    private Date createdAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class MiniPackageDTO {
        private String id;
        private String packageName;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class MiniLevelDTO {
        private String id;
        private String levelName;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class MiniSessionDTO {
        private String id;
        private String sessionName;
        private Date startDate;
    }
}
