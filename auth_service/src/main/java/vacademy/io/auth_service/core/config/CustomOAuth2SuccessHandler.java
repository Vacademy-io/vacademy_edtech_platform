package vacademy.io.auth_service.core.config;

import vacademy.io.auth_service.feature.second_step.service.SignInStepGate;
import vacademy.io.auth_service.feature.second_step.service.SignInStepRefusedException;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.product.ProductConfigDTO;
import vacademy.io.auth_service.feature.selfsignup.service.SelfSignupTokenService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.manager.AdminOAuth2Manager;
import vacademy.io.auth_service.feature.auth.manager.LearnerOAuth2Manager;
import vacademy.io.auth_service.feature.auth.oauth_handoff.OAuthHandoffCodeStore;
import vacademy.io.auth_service.feature.util.LogMask;
import vacademy.io.common.auth.service.OAuth2VendorToUserDetailService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Component
public class CustomOAuth2SuccessHandler implements AuthenticationSuccessHandler {
    private static final Logger log = LoggerFactory.getLogger(CustomOAuth2SuccessHandler.class);

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private OAuth2VendorToUserDetailService oAuth2VendorToUserDetailService;

    @Autowired
    private SelfSignupTokenService selfSignupTokenService;

    @Autowired
    private ProductConfigClient productConfigClient;

    @Autowired
    private OAuthReturnUrlPolicy returnUrlPolicy;

    // Removed unused InstitutePolicyService field

    @Value("${teacher.portal.client.url:https://dash.vacademy.io}")
    private String adminPortalClientUrl;

    /**
     * Check of the state nonce (OAuthStateNonce) on return: {@code log} only logs
     * OAUTH_STATE_WOULD_REFUSE; {@code enforce} (default) refuses the login. Env
     * SECURITY_OAUTH_STATE_CHECK_MODE.
     */
    @Value("${security.oauth.state-check.mode:enforce}")
    private String stateCheckMode = "enforce";

    /**
     * Put the tokens in the return URL's fragment (#) instead of its query, so they never reach
     * a server or a Referer. Default false (query, as before) until every portal reads the
     * fragment. Env SECURITY_OAUTH_TOKENS_IN_FRAGMENT.
     */
    @Value("${security.oauth.tokens-in-fragment:false}")
    private boolean tokensInFragment;

    /**
     * How the tokens reach the portal after a social login. Env SECURITY_OAUTH_TOKEN_HANDOFF.
     * <ul>
     *   <li>{@code legacy} (default): tokens on the return URL, in the query (or the fragment
     *       with tokens-in-fragment), as before.</li>
     *   <li>{@code client}: a one-time code ({@code oauthCode}, redeemed at
     *       /auth-service/public/v1/oauth/redeem) when the portal asked for one in its state
     *       ({@code "handoff":"code"}); portals that did not ask get the legacy form.</li>
     *   <li>{@code code}: always the one-time code. Only once every portal that uses social login
     *       redeems codes.</li>
     * </ul>
     * If the code cannot be stored, the legacy form is used, so the login still completes.
     */
    @Value("${security.oauth.token-handoff:legacy}")
    private String tokenHandoff = "legacy";

    @Autowired(required = false)
    private OAuthHandoffCodeStore handoffCodes;

    private static class DecodedState {
        String fromUrl;
        String instituteId;
        String userType; // "learner" | "admin"
        String accountType; // "signup" | "login"
        String handoff;
        /** The portal renews its access token by itself (AccessTokenLimit). */
        boolean renews; // "code" when the portal redeems one-time codes
        /** The portal can show the second sign-in step ({@code "sign_in_step":1}); a redirect cannot carry headers. */
        boolean signInStep;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        log.debug("OAuth2 authentication success triggered");

        String returnedState = request.getParameter("state");
        // The portal's own state, without the nonce added when the login started.
        String encodedState = OAuthStateNonce.portalState(returnedState);
        log.debug("Received state parameter: {}", encodedState != null ? "[REDACTED]" : null);

        // Base fallback values
        String fallbackUrl = adminPortalClientUrl;
        log.debug("Using fallback URL: {}", fallbackUrl);

        DecodedState state = decodeState(encodedState, fallbackUrl);
        log.info("Decoded state - fromUrl: '{}', instituteId: '{}'", state.fromUrl, state.instituteId);

        String redirectUrl = state.fromUrl != null ? state.fromUrl : fallbackUrl;
        String instituteId = state.instituteId;

        if (redirectUrl == null) {
            log.error("Redirect URL is null after decoding state. Aborting process.");
            return;
        }

        if (!returnUrlPolicy.isAllowed(redirectUrl, host -> isSelfSignupReturnHost(encodedState, host))) {
            sendErrorRedirect(response, fallbackUrl, "invalid_return_url");
            return;
        }

        if (!stateBelongsToThisBrowser(request, response, returnedState)) {
            sendErrorRedirect(response, redirectUrl, "invalid_state");
            return;
        }

        log.debug("Decoded state - fromUrl: {}, instituteId: {}, userType: {}, accountType: {}",
                  state.fromUrl, state.instituteId, state.userType, state.accountType);
        log.debug("Using redirect URL: {}", redirectUrl);

        // Derive user type and account type with fallback logic
        String derivedUserType = deriveUserType(state.userType, redirectUrl);
        String derivedAccountType = deriveAccountType(state.accountType, redirectUrl);

        log.debug("Derived user type: {}, account type: {}", derivedUserType, derivedAccountType);

        if (!(authentication instanceof OAuth2AuthenticationToken oauthToken)) {
            log.error("Authentication object is not an instance of OAuth2AuthenticationToken. It is: {}",
                    authentication.getClass().getName());
            sendErrorRedirect(response, redirectUrl, "invalid_authentication_type");
            return;
        }

        log.debug("Processing OAuth2 user for provider: {}", oauthToken.getAuthorizedClientRegistrationId());
        request.setAttribute(AccessTokenLimit.RENEWS_ATTRIBUTE, state.renews);
        request.setAttribute(SignInStepGate.CLIENT_ATTRIBUTE, state.signInStep);
        processOAuth2User(oauthToken, redirectUrl, response, encodedState, instituteId, derivedUserType, derivedAccountType);
    }

    /**
     * Compares the returned state's nonce with this browser's cookie. In log mode a problem is
     * logged and the login goes on; in enforce mode (the default) it is refused.
     */
    private boolean stateBelongsToThisBrowser(HttpServletRequest request, HttpServletResponse response,
                                              String returnedState) {
        String problem = OAuthStateNonce.problem(returnedState, request);
        OAuthStateNonce.clearCookie(response, NonceCookieAuthorizationRequestRepository.secure(request));
        if (problem == null) {
            return true;
        }
        if ("enforce".equalsIgnoreCase(stateCheckMode == null ? "" : stateCheckMode.trim())) {
            log.warn("OAUTH_STATE_REFUSED reason={}", problem);
            return false;
        }
        log.warn("OAUTH_STATE_WOULD_REFUSE reason={}", problem);
        return true;
    }

    private DecodedState decodeState(String encodedState, String fallbackUrl) {
        log.debug("Attempting to decode state parameter...");
        DecodedState result = new DecodedState();
        result.fromUrl = fallbackUrl; // Set default fallback URL

        if (encodedState == null || encodedState.trim().isEmpty()) {
            log.warn("State parameter is null or empty. Using fallback URL: {}", fallbackUrl);
            return result;
        }

        try {
            log.debug("Decoding Base64 encoded state, length: {}", encodedState.length());
            byte[] decodedBytes;
            
            // Try URL-safe Base64 decoding first, then fall back to standard Base64
            try {
                decodedBytes = Base64.getUrlDecoder().decode(encodedState);
                log.debug("Successfully decoded using URL-safe Base64 decoder");
            } catch (IllegalArgumentException e) {
                log.debug("URL-safe Base64 decoding failed, trying standard Base64 decoder: {}", e.getMessage());
                decodedBytes = Base64.getDecoder().decode(encodedState);
                log.debug("Successfully decoded using standard Base64 decoder");
            }
            
            String decodedJson = new String(decodedBytes, StandardCharsets.UTF_8);
            log.debug("Successfully decoded state to JSON, length: {}", decodedJson.length());

            ObjectMapper mapper = new ObjectMapper();
            JsonNode stateNode = mapper.readTree(decodedJson);

            if (stateNode.has("from")) {
                String fromUrl = stateNode.get("from").asText();
                if (fromUrl != null && (fromUrl.startsWith("http://") || fromUrl.startsWith("https://"))) {
                    result.fromUrl = fromUrl;
                    log.debug("Extracted 'from' URL from state: {}", result.fromUrl);
                } else {
                    log.warn("Invalid 'from' URL found in state: {}. Using fallback.", fromUrl);
                }
            } else {
                log.debug("'from' attribute not found in state. Will use fallback URL.");
            }

            if (stateNode.has("institute_id")) {
                result.instituteId = stateNode.get("institute_id").asText(null);
                log.debug("Extracted 'institute_id' from state: {}", result.instituteId);
            } else {
                log.debug("'institute_id' attribute not found in state.");
            }

            // Extract user_type and account_type (accept snake_case or camelCase)
            if (stateNode.has("user_type")) {
                result.userType = stateNode.get("user_type").asText(null);
            } else if (stateNode.has("userType")) {
                result.userType = stateNode.get("userType").asText(null);
            }

            if (stateNode.has("account_type")) {
                result.accountType = stateNode.get("account_type").asText(null);
            } else if (stateNode.has("accountType")) {
                result.accountType = stateNode.get("accountType").asText(null);
            }

            result.renews = stateNode.path("renews").asInt(0) == 1;
            result.signInStep = stateNode.path("sign_in_step").asInt(0) == 1;
            if (stateNode.has("handoff")) {
                result.handoff = stateNode.get("handoff").asText(null);
            }

        } catch (Exception e) {
            log.warn("Failed to decode or parse the state parameter. Error: {}. Using fallback URL.", e.getMessage());
        }

        log.debug("Finished decoding state. FromURL: '{}', InstituteID: '{}'", result.fromUrl, result.instituteId);
        return result;
    }

    private void processOAuth2User(OAuth2AuthenticationToken oauthToken, String redirectUrl,
            HttpServletResponse response, String encodedState,String instituteId, String userType, String accountType) throws IOException {
        log.debug("Starting OAuth2 user processing for account type: {}", accountType);
        try {
            OAuth2User oauthUser = oauthToken.getPrincipal();
            Map<String, Object> attributes = oauthUser.getAttributes();
            // An institute's own client ("google@<institute>@<fp>") is still Google: same vendor rows and linking.
            String provider = InstituteAwareClientRegistrationRepository.baseRegistrationIdOf(
                    oauthToken.getAuthorizedClientRegistrationId());
            log.debug("OAuth2 user attributes count: {}", attributes.size());

            UserInfo userInfo = extractUserInfo(attributes, provider, response, redirectUrl,instituteId);
            if (userInfo == null)
                return;

            String email = userInfo.email;
            log.debug("Initial email from OAuth2: {}", email != null ? "[EMAIL]" : null);
            log.debug("Provider ID: {}", userInfo.providerId);

            if (email == null || userInfo.providerId.equalsIgnoreCase("github")) {
                email = oAuth2VendorToUserDetailService.getEmailByProviderIdAndSubject(userInfo.providerId,
                        userInfo.sub,userInfo.email);
                log.debug("Retrieved email from service: {}", email != null ? "[EMAIL]" : null);
            }
            boolean isEmailVerified = (email != null);
            log.debug("Email verified: {}", isEmailVerified);

            // Route by account type
            if ("signup".equalsIgnoreCase(accountType)) {
                log.debug("Routing to signup flow for user type: {}", userType);
                handleSignupFlow(userInfo, redirectUrl, response, encodedState, isEmailVerified, userType);
                return;
            }

            // Handle login flow
            handleLoginFlow(userInfo, redirectUrl, response, encodedState, isEmailVerified, userType);

        } catch (SignInStepRefusedException e) {
            // A portal that cannot show the second step gets no tokens.
            sendErrorRedirect(response, redirectUrl, e.getCode().toLowerCase(Locale.ROOT));
        } catch (Exception e) {
            log.error("An unexpected error occurred during OAuth2 user processing.", e);
            sendErrorRedirect(response, redirectUrl, "internal_processing_error");
            return;
        }
    }

    private void handleSignupFlow(UserInfo userInfo, String redirectUrl, HttpServletResponse response,
            String encodedState, boolean isEmailVerified, String userType) throws IOException {
        log.debug("Handling signup flow with userType: {}", userType);

        String email = userInfo.email;
        if (email == null || userInfo.providerId.equalsIgnoreCase("github")) {
            email = oAuth2VendorToUserDetailService.getEmailByProviderIdAndSubject(userInfo.providerId, userInfo.sub, userInfo.email);
            log.debug("Retrieved email for signup: {}", email != null ? "[EMAIL]" : null);
        }

        // For admin signup, always return user data to frontend
        if (!"learner".equalsIgnoreCase(userType)) {
            log.debug("Processing admin signup flow");

            // Self sign-up: a Google account that already has a workspace just signs in.
            if (selfSignupProduct(encodedState) != null) {
                JwtResponseDto existing = getTokenByUserTypeAndUserEmail(userType, userInfo.name, email,
                        userInfo.instituteId, userInfo.sub, userInfo.providerId);
                if (existing != null) {
                    redirectWithTokens(response, redirectUrl, existing, encodedState);
                    return;
                }
            }

            returnUserDataToFrontend(response, redirectUrl, userInfo, encodedState, isEmailVerified, false);
            oAuth2VendorToUserDetailService.saveOrUpdateOAuth2VendorToUserDetail(userInfo.providerId, email, userInfo.sub);
            log.info("Saved/Updated OAuth vendor details for admin user: {}", LogMask.email(email));
            return;
        }

        // For learner signup, try to get existing user token first
        log.debug("Processing learner signup flow");
        JwtResponseDto jwtResponseDto = getTokenByUserTypeAndUserEmail(userType, userInfo.name, email, userInfo.instituteId, userInfo.sub, userInfo.providerId);
        log.debug("Attempting to get token for learner signup, email: {}", email != null ? "[EMAIL]" : null);

        if (jwtResponseDto != null) {
            // User found, redirect with tokens
            log.debug("Learner user found, redirecting with tokens");
            redirectWithTokens(response, redirectUrl, jwtResponseDto, encodedState);
        } else {
            // New learner user, return user data for registration
            log.debug("New learner user, returning user data for registration");
            returnUserDataToFrontend(response, redirectUrl, userInfo, encodedState, isEmailVerified, false);
            oAuth2VendorToUserDetailService.saveOrUpdateOAuth2VendorToUserDetail(userInfo.providerId, email, userInfo.sub);
            log.info("Saved/Updated OAuth vendor details for new learner: {}", LogMask.email(email));
        }
    }

    private void handleLoginFlow(UserInfo userInfo, String redirectUrl, HttpServletResponse response,
            String encodedState, boolean isEmailVerified, String userType) throws IOException {
        log.debug("Handling login flow with userType: {}", userType);

        String email = userInfo.email;
        if (email == null || userInfo.providerId.equalsIgnoreCase("github")) {
            log.debug("Re-fetching email for login flow for sub: {}", userInfo.sub);
            email = oAuth2VendorToUserDetailService.getEmailByProviderIdAndSubject(userInfo.providerId, userInfo.sub, userInfo.email);
        }
        log.info("Attempting login for user email: {}", LogMask.email(email));

        // First try to login the user by email
        JwtResponseDto jwtResponseDto = getTokenByUserTypeAndUserEmail(userType, userInfo.name, email,
                userInfo.instituteId, userInfo.sub, userInfo.providerId);
        log.debug("Attempted to get token for login, result: {}", jwtResponseDto != null ? "success" : "user not found");

        if (jwtResponseDto != null) {
            log.info("Successfully generated tokens for user '{}'. Redirecting with tokens.", LogMask.email(email));
            redirectWithTokens(response, redirectUrl, jwtResponseDto, encodedState);
        } else {
            // Attempt guarded auto-signup for learners only when we have instituteId and email
            boolean isLearner = "learner".equalsIgnoreCase(userType);
            boolean hasInstitute = userInfo.instituteId != null && !userInfo.instituteId.isBlank();
            boolean hasEmail = email != null;
            log.debug("Auto-signup gating conditions -> isLearner={}, hasInstituteId={}, hasEmail={}, provider={}, subjectId={}",
                    isLearner, hasInstitute, hasEmail, userInfo.providerId, userInfo.sub);
            if ("learner".equalsIgnoreCase(userType)
                    && userInfo.instituteId != null && !userInfo.instituteId.isBlank()
                    && email != null) {
                try {
                    log.info("User not found. Attempting auto-signup for learner as per institute settings. email={} instituteId={} provider={} subjectId={}",
                            LogMask.email(email), userInfo.instituteId, userInfo.providerId, userInfo.sub);
                    JwtResponseDto autoSignupJwt = getLearnerOAuth2Manager().createUserAndLogin(
                            userInfo.name,
                            email,
                            userInfo.instituteId,
                            userInfo.sub,
                            userInfo.providerId
                    );
                    if (autoSignupJwt != null) {
                        log.info("Auto-signup succeeded for learner '{}'. Redirecting with tokens.", LogMask.email(email));
                        redirectWithTokens(response, redirectUrl, autoSignupJwt, encodedState);
                        return;
                    } else {
                        log.warn("Auto-signup skipped or not allowed by policy for learner '{}'. Falling back to signup handoff.", LogMask.email(email));
                    }
                } catch (Exception ex) {
                    log.warn("Auto-signup failed for learner '{}': {}. Falling back to signup handoff.", LogMask.email(email), ex.getMessage());
                    log.debug("Auto-signup exception stack:", ex);
                }
            }
            log.warn("Login failed for user '{}' - user not found or auto-signup not performed. Redirecting to signup.", LogMask.email(email));
            returnUserDataToFrontend(response, redirectUrl, userInfo, encodedState, isEmailVerified, true);
        }
    }

    private void returnUserDataToFrontend(HttpServletResponse response, String redirectUrl, UserInfo userInfo,
            String encodedState, boolean isEmailVerified, boolean hasError) throws IOException {
        log.info("Redirecting with user handoff to base URL: {} hasError={}", redirectUrl, hasError);
        log.debug("Preparing user data for frontend return, hasError: {}", hasError);

        if (userInfo == null) {
            log.error("UserInfo is null, cannot return user data to frontend");
            sendErrorRedirect(response, redirectUrl, "user_info_null");
            return;
        }

        if (redirectUrl == null || redirectUrl.trim().isEmpty()) {
            log.error("Redirect URL is null or empty, cannot redirect user");
            sendErrorRedirect(response, redirectUrl, "invalid_redirect_url");
            return;
        }

        String email = userInfo.email;
        if (email == null || userInfo.providerId.equalsIgnoreCase("github")) {
            email = oAuth2VendorToUserDetailService.getEmailByProviderIdAndSubject(userInfo.providerId, userInfo.sub, userInfo.email);
            log.debug("Retrieved email for frontend return: {}", email != null ? "[EMAIL]" : null);
        }

        String userJson;
        if (email != null) {
            userJson = String.format(
                    "{\"name\":\"%s\", \"email\":\"%s\", \"profile\":\"%s\", \"sub\":\"%s\", \"provider\":\"%s\"}",
                    userInfo.name, email, userInfo.picture, userInfo.sub, userInfo.providerId);
        } else {
            userJson = String.format(
                    "{\"name\":\"%s\", \"profile\":\"%s\", \"sub\":\"%s\", \"provider\":\"%s\"}",
                    userInfo.name, userInfo.picture, userInfo.sub, userInfo.providerId);
        }
        log.debug("Created user JSON for frontend, length: {}", userJson.length());

        String encodedUserInfo = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(userJson.getBytes(StandardCharsets.UTF_8));
        log.debug("Encoded user info for frontend return, length: {}", encodedUserInfo.length());

        String separator = redirectUrl.contains("?") ? "&" : "?";
        String redirectWithParams = String.format(
                "%s%ssignupData=%s&state=%s&emailVerified=%s%s",
                redirectUrl,
                separator,
                URLEncoder.encode(encodedUserInfo, StandardCharsets.UTF_8),
                URLEncoder.encode(encodedState != null ? encodedState : "", StandardCharsets.UTF_8),
                URLEncoder.encode(String.valueOf(isEmailVerified), StandardCharsets.UTF_8),
                hasError ? "&error=true" : "");
        log.debug("Frontend redirect URL prepared, will redirect with {} params", hasError ? "error=true" : "no error");

        log.info("Redirecting to frontend with user data to base URL: {} (user data omitted)", redirectUrl);
        redirectWithParams += selfSignupTokenParam(redirectUrl, encodedState, email, userInfo);
        response.sendRedirect(redirectWithParams);
    }

    /** The product a self sign-up names in its OAuth state, or null for every other flow. */
    private ProductConfigDTO selfSignupProduct(String encodedState) {
        if (encodedState == null || encodedState.isBlank()) {
            return null;
        }
        try {
            String json = new String(Base64.getDecoder().decode(encodedState), StandardCharsets.UTF_8);
            String product = new ObjectMapper().readTree(json).path("product").asText(null);
            return productConfigClient.get(product).filter(ProductConfigDTO::isSignupOpen).orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean isSelfSignupReturnHost(String encodedState, String host) {
        ProductConfigDTO product = selfSignupProduct(encodedState);
        return product != null && product.allowsReturnTo(host);
    }

    /**
     * Proof of the Google-verified email for the self sign-up form. Only for an address Google itself
     * marks verified, and only sent to our own hosts: the OAuth state's return URL is caller-supplied.
     */
    private String selfSignupTokenParam(String redirectUrl, String encodedState, String email, UserInfo userInfo) {
        ProductConfigDTO product = selfSignupProduct(encodedState);
        if (!userInfo.emailVerifiedByProvider() || email == null || product == null
                || !isOwnHost(redirectUrl, product)) {
            return "";
        }
        String token = selfSignupTokenService.issue(email, SelfSignupTokenService.METHOD_GOOGLE, userInfo.name,
                userInfo.sub, userInfo.providerId);
        return "&signupToken=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
    }

    /** Loopback for local runs; everything else comes from the product's own settings. */
    static boolean isOwnHost(String url, ProductConfigDTO product) {
        try {
            String host = java.net.URI.create(url).getHost();
            if (host == null) {
                return false;
            }
            String h = host.toLowerCase();
            return h.equals("localhost") || h.equals("127.0.0.1") || product.allowsReturnTo(h);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private UserInfo extractUserInfo(Map<String, Object> attributes, String provider, HttpServletResponse response,
                                     String redirectUrl, String instituteId) throws IOException {
        log.debug("Extracting user info for provider: {}", provider);
        String email = null;
        String name = null;
        String picture = null;
        String sub = null;

        switch (provider) {
            case "google":
                email = (String) attributes.get("email");
                name = (String) attributes.get("name");
                picture = (String) attributes.get("picture");
                sub = (String) attributes.get("sub");
                log.info("Extracted from Google: Email='{}'", LogMask.email(email));
                break;
            case "github":
                email = (String) attributes.get("email");
                name = (String) attributes.get("name");
                if (name == null) {
                    name = (String) attributes.get("login");
                    log.debug("GitHub name is null, using login instead.");
                }
                picture = (String) attributes.get("avatar_url");
                sub = String.valueOf(attributes.get("id"));
                log.info("Extracted from GitHub: Email='{}'", LogMask.email(email));
                break;
            default:
                log.error("Unsupported OAuth2 provider detected: {}", provider);
                sendErrorRedirect(response, redirectUrl, "unsupported_provider");
                return null;
        }
        return new UserInfo(email, name, picture, provider, sub, instituteId,
                "google".equals(provider) && "true".equalsIgnoreCase(String.valueOf(attributes.get("email_verified"))));
    }

    private record UserInfo(String email, String name, String picture, String providerId, String sub, String instituteId,
            boolean emailVerifiedByProvider) {
    }

    private void redirectWithTokens(HttpServletResponse response, String redirectUrl, JwtResponseDto jwtResponseDto,
                                    String encodedState) throws IOException {
        // Session limit exceeded — redirect with error so frontend can show the popup
        if (jwtResponseDto.isSessionLimitExceeded()) {
            log.info("Session limit exceeded during OAuth2 login. Redirecting with session_limit_exceeded flag.");
            String separator = redirectUrl.contains("?") ? "&" : "?";
            String limitRedirectUrl = String.format(
                    "%s%ssession_limit_exceeded=true",
                    redirectUrl, separator);
            response.sendRedirect(limitRedirectUrl);
            return;
        }

        if (Boolean.TRUE.equals(jwtResponseDto.getSecondStepRequired())) {
            log.info("Second sign-in step asked during OAuth2 login. Redirecting with the challenge.");
            response.sendRedirect(secondStepRedirectUrl(redirectUrl, jwtResponseDto));
            return;
        }

        if (useCode(encodedState)) {
            Optional<String> code = handoffCodes == null ? Optional.empty()
                    : handoffCodes.issue(jwtResponseDto.getAccessToken(), jwtResponseDto.getRefreshToken());
            if (code.isPresent()) {
                log.info("Redirecting after login success to base URL: {} (one-time code)", redirectUrl);
                response.sendRedirect(codeRedirectUrl(redirectUrl, code.get()));
                return;
            }
            log.warn("OAUTH_HANDOFF_FALLBACK reason=code_not_stored");
        }

        log.info("Redirecting after login success to base URL: {} (tokens omitted)", redirectUrl);
        String tokenizedRedirectUrl = tokenizedRedirectUrl(redirectUrl,
                URLEncoder.encode(jwtResponseDto.getAccessToken(), StandardCharsets.UTF_8),
                URLEncoder.encode(jwtResponseDto.getRefreshToken(), StandardCharsets.UTF_8));

        response.sendRedirect(tokenizedRedirectUrl);
    }

    /**
     * The return URL with what the portal needs to show the second step (no tokens). In the
     * fragment, so the challenge stays out of server logs, unless the URL already has one.
     */
    static String secondStepRedirectUrl(String redirectUrl, JwtResponseDto step) {
        StringBuilder params = new StringBuilder("second_step_required=true&challenge=")
                .append(URLEncoder.encode(step.getChallenge(), StandardCharsets.UTF_8))
                .append("&methods=").append(URLEncoder.encode(String.join(",", step.getMethods()), StandardCharsets.UTF_8))
                .append("&expires_in=").append(step.getExpiresIn());
        if (step.getEmailHint() != null) {
            params.append("&email_hint=").append(URLEncoder.encode(step.getEmailHint(), StandardCharsets.UTF_8));
        }
        if (step.getPhoneHint() != null) {
            params.append("&phone_hint=").append(URLEncoder.encode(step.getPhoneHint(), StandardCharsets.UTF_8));
        }
        if (!redirectUrl.contains("#")) {
            return redirectUrl + "#" + params;
        }
        return redirectUrl + (redirectUrl.contains("?") ? "&" : "?") + params;
    }

    /** Whether this login's tokens go out as a one-time code (security.oauth.token-handoff). */
    boolean useCode(String encodedState) {
        String mode = tokenHandoff == null ? "" : tokenHandoff.trim().toLowerCase(Locale.ROOT);
        if ("code".equals(mode)) {
            return true;
        }
        return "client".equals(mode) && "code".equalsIgnoreCase(decodeState(encodedState, null).handoff);
    }

    /** The return URL with the one-time code in its query (native app hand-offs read the query). */
    static String codeRedirectUrl(String redirectUrl, String code) {
        int hash = redirectUrl.indexOf('#');
        String base = hash < 0 ? redirectUrl : redirectUrl.substring(0, hash);
        String fragment = hash < 0 ? "" : redirectUrl.substring(hash);
        String separator = base.contains("?") ? "&" : "?";
        return base + separator + "oauthCode=" + URLEncoder.encode(code, StandardCharsets.UTF_8) + fragment;
    }

    /**
     * The return URL with the tokens: in the fragment when tokens-in-fragment is on and the URL
     * has no fragment of its own, otherwise in the query as before.
     */
    String tokenizedRedirectUrl(String redirectUrl, String encodedAccessToken, String encodedRefreshToken) {
        String tokens = "accessToken=" + encodedAccessToken + "&refreshToken=" + encodedRefreshToken;
        if (tokensInFragment && !redirectUrl.contains("#")) {
            return redirectUrl + "#" + tokens;
        }
        String separator = redirectUrl.contains("?") ? "&" : "?";
        return redirectUrl + separator + tokens;
    }

    private void sendErrorRedirect(HttpServletResponse response, String baseUrl, String errorMessage)
            throws IOException {
        log.warn("Redirecting with error to base URL: {} message={} ", baseUrl, errorMessage);
        if (response.isCommitted()) {
            log.warn("Cannot send error redirect because response is already committed. Error message was: {}", errorMessage);
            return;
        }
        String redirectUrl = baseUrl;
        if (!redirectUrl.contains("error=true")) {
            redirectUrl += redirectUrl.contains("?") ? "&error=true" : "?error=true";
        }
        redirectUrl += "&message=" + URLEncoder.encode(errorMessage, StandardCharsets.UTF_8);
        log.warn("Sending error redirect to: {}", redirectUrl);
        response.sendRedirect(redirectUrl);
    }

    private JwtResponseDto getTokenByUserTypeAndUserEmail(String userType, String fullName, String email,
            String instituteId, String subjectId, String vendorId) {

                if (email == null) {
                    log.warn("Cannot get token because user email is null.");
                    return null;
                }
        try {
            if ("learner".equalsIgnoreCase(userType)) {
                return getLearnerOAuth2Manager().loginUserByEmail(fullName, email, instituteId, subjectId, vendorId);
            } else {
                return getAdminOAuth2Manager().loginUserByEmail(email, vendorId);
            }
            
        } catch (SignInStepRefusedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to generate token for user '{}'. Exception: {}", LogMask.email(email), e.getMessage());
            // It's often better to log the full stack trace for debugging
            log.debug("Full stack trace for token generation failure:", e);
        }
        return null;
    }

    // Backward compatibility method
    private JwtResponseDto getTokenByUserTypeAndUserEmail(String userType, String fullName, String email,
            String instituteId) {
        return getTokenByUserTypeAndUserEmail(userType, fullName, email, instituteId, null, null);
    }

    // Lazy initialization using ApplicationContext to break potential circular dependencies
    private LearnerOAuth2Manager getLearnerOAuth2Manager() {
        return applicationContext.getBean(LearnerOAuth2Manager.class);
    }

    private AdminOAuth2Manager getAdminOAuth2Manager() {
        return applicationContext.getBean(AdminOAuth2Manager.class);
    }

    private String deriveUserType(String userType, String url) {
        // First try to normalize the explicit user type from state
        String normalized = normalizeUserType(userType);
        if (normalized != null) {
            return normalized;
        }
        // Fall back to URL-based derivation
        return deriveUserTypeFromUrl(url);
    }

    private String deriveAccountType(String accountType, String url) {
        // First try to normalize the explicit account type from state
        String normalized = normalizeAccountType(accountType);
        if (normalized != null) {
            return normalized;
        }
        // Fall back to URL-based derivation
        return deriveAccountTypeFromUrl(url);
    }

    private String deriveUserTypeFromUrl(String url) {
        if (url == null) return "admin";
        return url.toLowerCase().contains("learner") ? "learner" : "admin";
    }

    private String deriveAccountTypeFromUrl(String url) {
        if (url == null) return "login";
        return url.toLowerCase().contains("signup") ? "signup" : "login";
    }

    private String normalizeUserType(String userType) {
        if (userType == null) return null;
        String normalized = userType.trim().toLowerCase();
        if ("learner".equals(normalized) || "admin".equals(normalized)) return normalized;
        return null;
    }

    private String normalizeAccountType(String accountType) {
        if (accountType == null) return null;
        String normalized = accountType.trim().toLowerCase();
        if ("signup".equals(normalized) || "login".equals(normalized)) return normalized;
        return null;
    }
}