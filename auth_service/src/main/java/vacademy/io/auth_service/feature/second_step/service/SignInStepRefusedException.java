package vacademy.io.auth_service.feature.second_step.service;

import org.springframework.http.HttpStatus;

/** A second-step answer that is not a session: carries the status and the code clients switch on. */
public class SignInStepRefusedException extends RuntimeException {

    public static final String UNSUPPORTED_CLIENT = "SIGN_IN_STEP_UNSUPPORTED_CLIENT";
    public static final String INVALID_CHALLENGE = "SIGN_IN_STEP_INVALID_CHALLENGE";
    public static final String WRONG_CODE = "SIGN_IN_STEP_WRONG_CODE";
    public static final String TOO_MANY_SENDS = "SIGN_IN_STEP_TOO_MANY_SENDS";
    public static final String HELD = "SIGN_IN_STEP_HELD";
    public static final String METHOD_UNAVAILABLE = "SIGN_IN_STEP_METHOD_UNAVAILABLE";
    public static final String FRESH_CODE_REQUIRED = "SIGN_IN_STEP_FRESH_CODE_REQUIRED";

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
