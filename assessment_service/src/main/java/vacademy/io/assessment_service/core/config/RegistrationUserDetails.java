package vacademy.io.assessment_service.core.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

/** A caller built from one of this service's registration rows; it keeps the id of that row. */
public class RegistrationUserDetails extends CustomUserDetails {

    private final String registrationId;

    public RegistrationUserDetails(UserServiceDTO user, String registrationId) {
        super(user);
        this.registrationId = registrationId;
    }

    /** The id of the registration row the caller was built from. */
    @JsonIgnore
    public String getRegistrationId() {
        return registrationId;
    }
}
