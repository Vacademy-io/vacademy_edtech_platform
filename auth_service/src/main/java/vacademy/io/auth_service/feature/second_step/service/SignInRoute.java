package vacademy.io.auth_service.feature.second_step.service;

/**
 * The sign-in routes the second step applies to. The name is also the challenge's resume_kind,
 * so a passed challenge finishes the sign-in it was asked for.
 */
public enum SignInRoute {
    /** POST /auth-service/v1/login-root */
    ADMIN_PASSWORD("PASSWORD", true),
    /** POST /auth-service/learner/v1/login, for a user who is also staff */
    LEARNER_PASSWORD("PASSWORD", true),
    /** Personal sign-in links and login codes, for a user who is also staff */
    TRUSTED_LINK("LINK", true),
    /** GitHub sign-in: the e-mail it maps to is not proven by the provider */
    OAUTH_GITHUB("GITHUB", true),
    /** Vimotion password sign-in */
    VIMOTION_PASSWORD("PASSWORD", true),
    /** Password sign-in on a classroom panel, which has no screen for a code: never a challenge */
    PANEL_PASSWORD("PASSWORD", true);

    private final String factor;
    private final boolean asks;

    SignInRoute(String factor, boolean asks) {
        this.factor = factor;
        this.asks = asks;
    }

    public String factor() {
        return factor;
    }

    /** False when the route's client can never show the step or be remembered as a device. */
    public boolean showsStep() {
        return this != PANEL_PASSWORD;
    }

    /** False for a route that is only ever recorded. */
    public boolean asks() {
        return asks;
    }
}
