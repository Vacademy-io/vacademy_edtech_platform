package vacademy.io.auth_service.feature.second_step.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What a sign-in needs to be finished after its second step. Stored with the challenge as JSON;
 * never holds a password or a code.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class SignInContext {
    private String clientName;
    private String instituteId;
    private String portalInstituteId;
    private String deviceType;
    /** The username the password was checked for (learner sign-in may resolve an e-mail to it). */
    private String userName;
    /** Access-token life in days when the route uses a fixed one (personal links). */
    private Integer tokenDays;
    /** OAuth: "admin" or "learner". */
    private String userType;
}
