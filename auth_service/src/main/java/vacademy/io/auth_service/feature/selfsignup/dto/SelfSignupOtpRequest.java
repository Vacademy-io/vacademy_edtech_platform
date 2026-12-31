package vacademy.io.auth_service.feature.selfsignup.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import lombok.ToString;

@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class SelfSignupOtpRequest {
    private String product;
    private String email;
    /** Only when verifying. */
    @ToString.Exclude
    private String otp;
    /** Phone step only: the email proof from the step before, and the number being proven. */
    @ToString.Exclude
    private String signupToken;
    private String phone;
    /** The code is for the one-screen demo: its email rules are checked before the code is sent. */
    private Boolean demo;
    /**
     * The first screen also asks who is signing up (name, phone above, institute), so the team can
     * reach a person who does not finish. Optional: an older page sends only the email.
     */
    private String fullName;
    private String instituteName;
    private String country;
    /** What the visit was for: the plan being bought or looked at, and where it came from. */
    private String plan;
    private String buy;
    private String source;
    private String utmSource;
    private String utmMedium;
    private String utmCampaign;
    private String utmContent;
    private String utmTerm;
}
