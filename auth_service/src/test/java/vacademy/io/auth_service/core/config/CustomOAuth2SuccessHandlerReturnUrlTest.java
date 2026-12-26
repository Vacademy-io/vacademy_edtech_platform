package vacademy.io.auth_service.core.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.product.ProductConfigDTO;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The return URL is decided before anything about the login is used or sent. */
class CustomOAuth2SuccessHandlerReturnUrlTest {

    private static final String PORTAL = "https://dash.vacademy.io";

    private final ProductConfigClient products = mock(ProductConfigClient.class);
    private final Authentication authentication = mock(Authentication.class);
    private final CustomOAuth2SuccessHandler handler = new CustomOAuth2SuccessHandler();

    @BeforeEach
    void setUp() {
        OAuthReturnUrlPolicy policy = new OAuthReturnUrlPolicy("", PORTAL, "vacademy.io");
        ReflectionTestUtils.setField(handler, "returnUrlPolicy", policy);
        ReflectionTestUtils.setField(handler, "productConfigClient", products);
        ReflectionTestUtils.setField(handler, "adminPortalClientUrl", PORTAL);
        // The check of the state has its own tests below; here the return URL decides.
        ReflectionTestUtils.setField(handler, "stateCheckMode", "log");
    }

    private String handle(String stateJson) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setParameter("state",
                Base64.getEncoder().encodeToString(stateJson.getBytes(StandardCharsets.UTF_8)));
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request, response, authentication);
        return response.getRedirectedUrl();
    }

    @Test
    void anUnknownHostGetsNothingAndTheLoginIsNotRead() throws Exception {
        String redirect = handle("{\"from\":\"https://example.com/cb\",\"user_type\":\"admin\"}");

        assertThat(redirect).startsWith(PORTAL).contains("error=true").contains("invalid_return_url");
        assertThat(redirect).doesNotContain("example.com");
        verifyNoInteractions(authentication);
    }

    @Test
    void aKnownHostGoesOnToTheLogin() throws Exception {
        // Not an OAuth2 token, so the handler stops at its next check and answers on the given URL.
        String redirect = handle("{\"from\":\"https://evalezy.vacademy.io/signup/start\",\"user_type\":\"admin\"}");

        assertThat(redirect).startsWith("https://evalezy.vacademy.io/signup/start")
                .contains("invalid_authentication_type");
    }

    @Test
    void aProductsOwnReturnHostIsAccepted() throws Exception {
        when(products.get("newproduct")).thenReturn(Optional.of(ProductConfigDTO.builder()
                .productKey("newproduct").selfSignupEnabled(true).returnHosts("newproduct.com").build()));

        String redirect = handle(
                "{\"from\":\"https://app.newproduct.com/signup/start\",\"user_type\":\"admin\",\"product\":\"newproduct\"}");

        assertThat(redirect).startsWith("https://app.newproduct.com/signup/start");
    }

    @Test
    void aClosedProductsReturnHostIsRefused() throws Exception {
        when(products.get("newproduct")).thenReturn(Optional.of(ProductConfigDTO.builder()
                .productKey("newproduct").selfSignupEnabled(false).returnHosts("newproduct.com").build()));

        String redirect = handle(
                "{\"from\":\"https://app.newproduct.com/signup/start\",\"user_type\":\"admin\",\"product\":\"newproduct\"}");

        assertThat(redirect).startsWith(PORTAL).contains("invalid_return_url");
    }

    private MockHttpServletResponse handleWithState(String state, String cookie) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setParameter("state", state);
        if (cookie != null) {
            request.setCookies(new jakarta.servlet.http.Cookie(OAuthStateNonce.COOKIE, cookie));
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request, response, authentication);
        return response;
    }

    private static String encoded(String json) {
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theNonceIsStrippedBeforeTheStateIsRead() throws Exception {
        String nonce = OAuthStateNonce.newNonce();
        String state = OAuthStateNonce.withNonce(
                encoded("{\"from\":\"https://evalezy.vacademy.io/signup/start\",\"user_type\":\"admin\"}"), nonce);

        MockHttpServletResponse response = handleWithState(state, nonce);

        assertThat(response.getRedirectedUrl()).startsWith("https://evalezy.vacademy.io/signup/start")
                .contains("invalid_authentication_type");
        // The cookie is spent.
        assertThat(response.getHeader("Set-Cookie")).startsWith(OAuthStateNonce.COOKIE + "=").contains("Max-Age=0");
    }

    @Test
    void logModeLetsAMismatchedStateThrough() throws Exception {
        String state = OAuthStateNonce.withNonce(
                encoded("{\"from\":\"https://evalezy.vacademy.io/signup/start\",\"user_type\":\"admin\"}"),
                OAuthStateNonce.newNonce());

        assertThat(handleWithState(state, OAuthStateNonce.newNonce()).getRedirectedUrl())
                .contains("invalid_authentication_type");
        assertThat(handleWithState(state, null).getRedirectedUrl()).contains("invalid_authentication_type");
    }

    @Test
    void enforceModeRefusesAMissingOrMismatchedState() throws Exception {
        ReflectionTestUtils.setField(handler, "stateCheckMode", "enforce");
        String nonce = OAuthStateNonce.newNonce();
        String state = OAuthStateNonce.withNonce(
                encoded("{\"from\":\"https://evalezy.vacademy.io/signup/start\",\"user_type\":\"admin\"}"), nonce);

        assertThat(handleWithState(state, OAuthStateNonce.newNonce()).getRedirectedUrl())
                .startsWith("https://evalezy.vacademy.io/signup/start").contains("invalid_state");
        assertThat(handleWithState(state, null).getRedirectedUrl()).contains("invalid_state");
        verifyNoInteractions(authentication);
        // The right cookie still goes on to the login.
        assertThat(handleWithState(state, nonce).getRedirectedUrl()).contains("invalid_authentication_type");
    }

    @Test
    void tokensGoInTheQueryByDefaultAndInTheFragmentWhenSwitchedOn() {
        assertThat(handler.tokenizedRedirectUrl("https://learner.vacademy.io/login", "a", "r"))
                .isEqualTo("https://learner.vacademy.io/login?accessToken=a&refreshToken=r");
        assertThat(handler.tokenizedRedirectUrl("https://learner.vacademy.io/login?x=1", "a", "r"))
                .isEqualTo("https://learner.vacademy.io/login?x=1&accessToken=a&refreshToken=r");

        ReflectionTestUtils.setField(handler, "tokensInFragment", true);
        assertThat(handler.tokenizedRedirectUrl("https://learner.vacademy.io/login?x=1", "a", "r"))
                .isEqualTo("https://learner.vacademy.io/login?x=1#accessToken=a&refreshToken=r");
        // A URL with a fragment of its own keeps the query form.
        assertThat(handler.tokenizedRedirectUrl("https://x.vacademy.io/#/login", "a", "r"))
                .isEqualTo("https://x.vacademy.io/#/login?accessToken=a&refreshToken=r");
    }

    private static String state(String json) {
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theOneTimeCodeIsUsedOnlyWhenTheSettingAndThePortalAgree() {
        String asks = state("{\"from\":\"https://learner.vacademy.io/login\",\"handoff\":\"code\"}");
        String silent = state("{\"from\":\"https://learner.vacademy.io/login\"}");

        assertThat(handler.useCode(asks)).isFalse(); // default: legacy
        ReflectionTestUtils.setField(handler, "tokenHandoff", "client");
        assertThat(handler.useCode(asks)).isTrue();
        assertThat(handler.useCode(silent)).isFalse();
        assertThat(handler.useCode(null)).isFalse();
        ReflectionTestUtils.setField(handler, "tokenHandoff", "code");
        assertThat(handler.useCode(silent)).isTrue();
    }

    @Test
    void theCodeGoesInTheQueryBeforeAnyFragment() {
        assertThat(CustomOAuth2SuccessHandler.codeRedirectUrl("https://learner.vacademy.io/login", "c1"))
                .isEqualTo("https://learner.vacademy.io/login?oauthCode=c1");
        assertThat(CustomOAuth2SuccessHandler.codeRedirectUrl("https://x.vacademy.io/login?a=1#/x", "c1"))
                .isEqualTo("https://x.vacademy.io/login?a=1&oauthCode=c1#/x");
    }
}

