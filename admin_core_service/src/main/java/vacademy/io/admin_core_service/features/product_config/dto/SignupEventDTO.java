package vacademy.io.admin_core_service.features.product_config.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One completed self sign-up, as auth_service reports it. All of it was typed by the person. */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class SignupEventDTO {
    private String instituteId;
    private String instituteName;
    private String fullName;
    private String email;
    private String phone;
    private String method;
    private String trialEnds;
    private String source;
    /** The visit's utm tags from the product's website, when it had any. */
    private String utmSource;
    private String utmMedium;
    private String utmCampaign;
    private String utmContent;
    private String utmTerm;
    /** The country the person chose (sign-up) or typed on the first screen. */
    private String country;
    /** The plan the person was buying or looking at (the website's plan key), when there was one. */
    private String plan;
}
