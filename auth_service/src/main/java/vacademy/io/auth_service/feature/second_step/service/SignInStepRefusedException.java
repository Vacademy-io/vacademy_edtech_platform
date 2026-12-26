package vacademy.io.auth_service.feature.second_step.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A second-step answer that is not a session: carries the status and the code clients switch on.
 * Marked as a client error so the slow-call logger does not record a wrong code as a failed call.
 */
@ResponseStatus(HttpStatus.UNAUTHORIZED)
public class SignInStepRefusedException extends RuntimeException {

    public static final String UNSUPPORTED_CLIENT = "SIGN_IN_STEP_UNSUPPORTED_CLIENT";
    public static final String INVALID_CHALLENGE = "SIGN_IN_STEP_INVALID_CHALLENGE";
    public static final String WRONG_CODE = "SIGN_IN_STEP_WRONG_CODE";
    public static final String TOO_MANY_SENDS = "SIGN_IN_STEP_TOO_MANY_SENDS";
    public static final String HELD = "SIGN_IN_STEP_HELD";
    public static final String METHOD_UNAVAILABLE = "SIGN_IN_STEP_METHOD_UNAVAILABLE";
    /** No code can reach the person that way: another way, or a corrected address, is needed. */
    public static final String CANNOT_DELIVER = "SIGN_IN_STEP_CANNOT_DELIVER";
    /** The code did not go out this time; asking again may work. */
    public static final String NOT_SENT = "SIGN_IN_STEP_NOT_SENT";
    public static final String FRESH_CODE_REQUIRED = "SIGN_IN_STEP_FRESH_CODE_REQUIRED";

    public static final String SUPPORT_DETAILS = "SIGN_IN_STEP_SUPPORT_DETAILS";
    public static final String SUPPORT_REFUSED = "SIGN_IN_STEP_SUPPORT_REFUSED";
    public static final String SUPPORT_PASS_ENDED = "SIGN_IN_STEP_SUPPORT_PASS_ENDED";
    public static final String SUPPORT_PASS_FULL = "SIGN_IN_STEP_SUPPORT_PASS_FULL";

    private final HttpStatus status;
    private final String code;

    public SignInStepRefusedException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
