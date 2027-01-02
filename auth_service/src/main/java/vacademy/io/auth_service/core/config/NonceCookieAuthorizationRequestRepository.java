package vacademy.io.auth_service.core.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * Stores the OAuth authorization request exactly as before (the delegate, the HTTP session) and,
 * when a login starts with a state carrying an {@link OAuthStateNonce}, also sets that nonce in an
 * HttpOnly cookie so the success handler can check the returned state belongs to this browser.
 */
public class NonceCookieAuthorizationRequestRepository implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    private final AuthorizationRequestRepository<OAuth2AuthorizationRequest> delegate;

    public NonceCookieAuthorizationRequestRepository(AuthorizationRequestRepository<OAuth2AuthorizationRequest> delegate) {
        this.delegate = delegate;
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        return delegate.loadAuthorizationRequest(request);
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest, HttpServletRequest request,
                                         HttpServletResponse response) {
        delegate.saveAuthorizationRequest(authorizationRequest, request, response);
        if (authorizationRequest != null) {
            String nonce = OAuthStateNonce.nonceOf(authorizationRequest.getState());
            if (nonce != null) {
                OAuthStateNonce.withCookie(response, nonce, secure(request));
            }
        }
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request, HttpServletResponse response) {
        return delegate.removeAuthorizationRequest(request, response);
    }

    /** Secure unless the login runs on plain http (local development). Behind the ingress, X-Forwarded-Proto says. */
    static boolean secure(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-Proto");
        if (forwarded != null && !forwarded.isBlank()) {
            return !"http".equalsIgnoreCase(forwarded.split(",")[0].trim());
        }
        return request.isSecure() || !"http".equalsIgnoreCase(request.getScheme());
    }
}
