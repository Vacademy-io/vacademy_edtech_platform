package vacademy.io.assessment_service.features.assessment.dto.internal;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One person to put on an existing assessment, sent by admin_core (camelCase, no JsonNaming). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RegisterLearnerRequest {
    private String assessmentId;
    private String instituteId;
    private String userId;
    private String username;
    private String fullName;
    private String email;
    private String phone;
    /** What asked for it, kept as the registration's source_id. */
    private String sourceId;
}
