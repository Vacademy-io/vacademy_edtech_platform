package vacademy.io.auth_service.feature.login_link.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Login codes for several learners of one institute, by {@code user_ids} or by {@code usernames};
 * {@code expires_in_days} 1..30, default 7.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateLoginCodesRequest(
        @JsonProperty("institute_id") String instituteId,
        @JsonProperty("user_ids") List<String> userIds,
        @JsonProperty("expires_in_days") Integer expiresInDays,
        @JsonProperty("usernames") List<String> usernames) {

    public CreateLoginCodesRequest(String instituteId, List<String> userIds, Integer expiresInDays) {
        this(instituteId, userIds, expiresInDays, null);
    }
}
