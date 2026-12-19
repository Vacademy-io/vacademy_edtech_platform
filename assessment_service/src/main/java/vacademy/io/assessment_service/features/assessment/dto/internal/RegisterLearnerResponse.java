package vacademy.io.assessment_service.features.assessment.dto.internal;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/** Null dates mean the assessment can be taken at any time. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RegisterLearnerResponse {
    private String assessmentName;
    private Date opensAt;
    private Date closesAt;
}
