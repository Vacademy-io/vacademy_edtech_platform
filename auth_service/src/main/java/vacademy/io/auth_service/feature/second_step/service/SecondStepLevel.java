package vacademy.io.auth_service.feature.second_step.service;

/** Values of refresh_token.second_step: how the second step was met for that login. */
public final class SecondStepLevel {

    public static final String CODE = "CODE";
    public static final String TOTP = "TOTP";
    public static final String RECOVERY = "RECOVERY";
    public static final String DEVICE = "DEVICE";
    /** The sign-in itself was a one-time proof: an e-mailed or WhatsApp code, Google or Apple. */
    public static final String ONE_TIME = "ONE_TIME";
    /** A listed member of the platform's support team met the step with a code to their own e-mail. */
    public static final String SUPPORT = "SUPPORT";
    public static final String PAUSED = "PAUSED";
    public static final String NO_CHANNEL = "NO_CHANNEL";
    public static final String NOT_ASKED = "NOT_ASKED";

    private SecondStepLevel() {
    }
}
