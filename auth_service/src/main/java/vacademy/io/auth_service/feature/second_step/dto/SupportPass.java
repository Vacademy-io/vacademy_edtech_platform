package vacademy.io.auth_service.feature.second_step.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * What is left of a support pass. {@code value} is sent once, when a code opened the pass; the
 * browser keeps it. Never prints the value.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SupportPass(@JsonProperty("value") String value, @JsonProperty("expires_in") long expiresIn,
                          @JsonProperty("accounts_left") int accountsLeft, @JsonProperty("accounts") int accounts) {

    @Override
    public String toString() {
        return "SupportPass(accountsLeft=" + accountsLeft + ")";
    }
}
