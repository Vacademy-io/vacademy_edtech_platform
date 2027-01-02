package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ReviewDocumentRequest {
    private Boolean approve;
    /** What to fix; required when sending a paper back. */
    private String note;
}
