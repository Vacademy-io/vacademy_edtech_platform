package vacademy.io.admin_core_service.features.audience.verification;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Request and response bodies of the lead-list contact verification endpoints. */
public final class ContactVerificationDTOs {

    private ContactVerificationDTOs() {
    }

    /** EMAIL or PHONE. */
    public enum Channel { EMAIL, PHONE }

    /** FORM: the lead fills the form. STAFF: front desk / counsellor adds the lead. */
    public enum Entry { FORM, STAFF }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SendRequest {
        private String instituteId;
        private String audienceId;
        private Channel channel;
        private Entry entry;
        /** Email address, or phone number with country code. */
        private String value;
        /** Optional, for {{name}} in an email template. */
        private String name;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SendResponse {
        private boolean sent;
        /** INSTITUTE or VACADEMY, for phone codes; null for email. */
        private String sentFrom;
        private String message;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class VerifyRequest {
        private String instituteId;
        private String audienceId;
        private Channel channel;
        private String value;
        private String otp;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class VerifyResponse {
        private boolean verified;
        private String message;
    }
}
