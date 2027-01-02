package vacademy.io.assessment_service.core.security;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * What the verified token of the current request says about its holder: the {@code user} claim
 * (the account id when the token was issued; null when the token carries none) and the subject
 * in the form the filter looks users up by. The filter stores it as a request attribute once the
 * signature has been checked; nothing a client sends can set it.
 */
public record SignedTokenIdentity(String userId, String username) {

    public static final String ATTRIBUTE = "signedTokenIdentity";

    /** Null outside a request, and when the filter verified no token for it. */
    public static SignedTokenIdentity current() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return null;
        }
        return attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof SignedTokenIdentity identity
                ? identity : null;
    }

    /** The username is left out: this text may reach a log. */
    @Override
    public String toString() {
        return "SignedTokenIdentity[userId=" + userId + "]";
    }
}
