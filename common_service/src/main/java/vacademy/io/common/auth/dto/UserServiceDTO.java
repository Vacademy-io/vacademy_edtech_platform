package vacademy.io.common.auth.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
@Data
public class UserServiceDTO {

    private String username;
    private String userId;
    private String fullName;
    private boolean enabled;
    private boolean rootUser;
    private List<String> roles = new ArrayList<>();
    private List<String> authorities = new ArrayList<>();
    /** See {@link vacademy.io.common.auth.util.LoginCutoff}; null when no login was ended. */
    private Long loginsValidAfter;
    private String keptLogin;
    private List<String> endedLogins;

    public UserServiceDTO() {
        // Default constructor
    }
}
