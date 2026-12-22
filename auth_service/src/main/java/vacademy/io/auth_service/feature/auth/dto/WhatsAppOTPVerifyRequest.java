package vacademy.io.auth_service.feature.auth.dto;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class WhatsAppOTPVerifyRequest {
    private String phoneNumber;
    @ToString.Exclude
    private String otp;
    /** True: a sign-in that uses the code up itself once it hands out tokens. Null = false. */
    private Boolean forLogin;
    /**
     * The institutes whose own WhatsApp account may have carried the code; the platform's always
     * may. Null: any. See {@link vacademy.io.auth_service.feature.auth.service.LoginCodeCarriers}.
     */
    private List<String> carriers;
}
