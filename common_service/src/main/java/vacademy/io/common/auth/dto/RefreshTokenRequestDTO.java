package vacademy.io.common.auth.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class RefreshTokenRequestDTO {
    // The learner app posts {"refreshToken": ...}; without the alias the token binds as null
    // and every refresh is rejected as expired, logging the learner out.
    @JsonAlias({ "refreshToken", "refresh_token" })
    private String token;
    /** Ask for a login of its own, to hand to another site: the two then renew and end separately. */
    private boolean separate;

    public RefreshTokenRequestDTO(String token) {
        this.token = token;
    }
}
