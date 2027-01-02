package vacademy.io.common.auth.service;

/**
 * For tests outside this package: runs the following calls with a token text mode, as a service
 * started with {@code security.jwt.token-text.mode} set to it would. Call {@link #reset} when done.
 */
public final class TokenTextModes {

    private TokenTextModes() {
    }

    /** {@code mode} is read like the setting: enforce enforces, anything else is log. */
    public static void use(String mode) {
        JwtService.tokenTextMode = JwtService.TokenTextMode.resolve(mode);
        JwtService.tokenTextLoggedAt.clear();
    }

    /** Back to the mode of a service that sets nothing. */
    public static void reset() {
        use(null);
    }
}
