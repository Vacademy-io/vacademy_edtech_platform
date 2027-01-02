package vacademy.io.auth_service.core.config;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import static org.assertj.core.api.Assertions.assertThat;

class OAuthStateNonceTest {

    private static final String PORTAL_STATE = "eyJmcm9tIjoiaHR0cHM6Ly9sZWFybmVyLnZhY2FkZW15LmlvL2xvZ2luIn0=";

    private static MockHttpServletRequest returning(String state, String cookie) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.setParameter("state", state);
        if (cookie != null) {
            request.setCookies(new Cookie(OAuthStateNonce.COOKIE, cookie));
        }
        return request;
    }

    @Test
    void portalStateIsRecoveredExactly() {
        String nonce = OAuthStateNonce.newNonce();
        String state = OAuthStateNonce.withNonce(PORTAL_STATE, nonce);

        assertThat(OAuthStateNonce.nonceOf(state)).isEqualTo(nonce);
        assertThat(OAuthStateNonce.portalState(state)).isEqualTo(PORTAL_STATE);
        // A state from before this change, or Spring's own, is left as it is.
        assertThat(OAuthStateNonce.nonceOf(PORTAL_STATE)).isNull();
        assertThat(OAuthStateNonce.portalState(PORTAL_STATE)).isEqualTo(PORTAL_STATE);
        assertThat(OAuthStateNonce.portalState(null)).isNull();
        assertThat(OAuthStateNonce.nonceOf("abc~short")).isNull();
    }

    @Test
    void noncesAreRandom() {
        assertThat(OAuthStateNonce.newNonce()).isNotEqualTo(OAuthStateNonce.newNonce()).hasSize(22);
    }

    @Test
    void matchingCookieAndStatePass() {
        String nonce = OAuthStateNonce.newNonce();
        String state = OAuthStateNonce.withNonce(PORTAL_STATE, nonce);

        assertThat(OAuthStateNonce.problem(state, returning(state, nonce))).isNull();
    }

    @Test
    void problemsAreNamed() {
        String nonce = OAuthStateNonce.newNonce();
        String state = OAuthStateNonce.withNonce(PORTAL_STATE, nonce);

        assertThat(OAuthStateNonce.problem(state, returning(state, null))).isEqualTo("missing");
        assertThat(OAuthStateNonce.problem(PORTAL_STATE, returning(PORTAL_STATE, nonce))).isEqualTo("missing");
        assertThat(OAuthStateNonce.problem(state, returning(state, OAuthStateNonce.newNonce()))).isEqualTo("mismatch");
    }

    @Test
    void repositoryStoresAsBeforeAndSetsAnHttpOnlyLaxCookie() {
        NonceCookieAuthorizationRequestRepository repository =
                new NonceCookieAuthorizationRequestRepository(new HttpSessionOAuth2AuthorizationRequestRepository());
        String nonce = OAuthStateNonce.newNonce();
        OAuth2AuthorizationRequest authorizationRequest = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://accounts.example/auth")
                .clientId("client")
                .redirectUri("https://backend.example/login/oauth2/code/google")
                .state(OAuthStateNonce.withNonce(PORTAL_STATE, nonce))
                .build();
        MockHttpServletRequest start = new MockHttpServletRequest("GET", "/auth-service/oauth2/authorization/google");
        start.addHeader("X-Forwarded-Proto", "https");
        MockHttpServletResponse response = new MockHttpServletResponse();

        repository.saveAuthorizationRequest(authorizationRequest, start, response);

        String setCookie = response.getHeader("Set-Cookie");
        assertThat(setCookie).startsWith(OAuthStateNonce.COOKIE + "=" + nonce)
                .contains("HttpOnly").contains("Secure").contains("SameSite=Lax").contains("Path=/");

        MockHttpServletRequest callback = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        callback.setSession(start.getSession());
        callback.setParameter("state", authorizationRequest.getState());
        assertThat(repository.loadAuthorizationRequest(callback)).isNotNull();
    }

    @Test
    void plainHttpLocalRunsGetANonSecureCookie() {
        MockHttpServletRequest local = new MockHttpServletRequest();
        local.setScheme("http");
        assertThat(NonceCookieAuthorizationRequestRepository.secure(local)).isFalse();
        MockHttpServletRequest proxied = new MockHttpServletRequest();
        proxied.setScheme("http");
        proxied.addHeader("X-Forwarded-Proto", "https");
        assertThat(NonceCookieAuthorizationRequestRepository.secure(proxied)).isTrue();
    }
}
