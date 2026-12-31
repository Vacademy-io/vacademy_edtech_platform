package vacademy.io.notification_service.features.announcements.client;

import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.auth.dto.PagedUserWithRolesResponse;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthServiceClient {

    private final RestTemplate restTemplate;
    private final InternalClientUtils internalClientUtils;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${auth.server.baseurl}")
    private String authServiceBaseUrl;

    @Value("${spring.application.name:notification_service}")
    private String clientName;

    @Autowired
    private HmacUtils hmacUtils;

    /** Names this service to auth-service. Without a stored secret the call goes out unsigned, as before. */
    private void sign(HttpHeaders headers) {
        try {
            String secret = hmacUtils.retrieveSecretKeyFromDatabase(clientName);
            if (secret != null) {
                headers.set("clientName", clientName);
                headers.set("Signature", secret);
            }
        } catch (RuntimeException e) {
            log.warn("Could not read this service's client secret: {}", e.getMessage());
        }
    }

    /**
     * Get users by role for a specific institute - with caching and retry
     */
    // @Cacheable(value = "usersByRole", key = "#instituteId + '_' + #roleName") // Disabled to prevent stale data in shared cache environments
    @Retryable(value = {RestClientException.class}, maxAttempts = 3, backoff = @Backoff(delay = 1000))
    public List<User> getUsersByRole(String instituteId, String roleName) {
        log.debug("Calling auth service to get users by role: {} for institute: {}", roleName, instituteId);
        
        try {
            String url = UriComponentsBuilder.fromHttpUrl(authServiceBaseUrl + "/auth-service/v1/users/by-role")
                    .queryParam("instituteId", instituteId)
                    .queryParam("roleName", roleName)
                    .toUriString();

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            sign(headers);
            HttpEntity<String> entity = new HttpEntity<>(headers);

            ResponseEntity<List<User>> response = restTemplate.exchange(
                    url,
                    HttpMethod.GET,
                    entity,
                    new ParameterizedTypeReference<List<User>>() {}
            );

            List<User> users = response.getBody();
            if (users == null) {
                users = new ArrayList<>();
            }
            
            log.debug("Found {} users with role: {} in institute: {}", users.size(), roleName, instituteId);
            return users;
            
        } catch (Exception e) {
            log.error("Error calling auth service for users by role: {} in institute: {}", roleName, instituteId, e);
            return new ArrayList<>(); // Return empty list on error to avoid failing entire announcement
        }
    }

    /**
     * IDs of the users holding a role in an institute, without loading the users themselves.
     * Falls back to the full lookup when auth-service cannot answer (e.g. not deployed yet).
     */
    public List<String> getUserIdsByRole(String instituteId, String roleName) {
        try {
            String url = UriComponentsBuilder.fromHttpUrl(authServiceBaseUrl + "/auth-service/v1/users/ids-by-role")
                    .queryParam("instituteId", instituteId)
                    .queryParam("roleName", roleName)
                    .toUriString();

            HttpHeaders headers = new HttpHeaders();
            sign(headers);

            List<String> ids = restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers),
                    new ParameterizedTypeReference<List<String>>() {}).getBody();
            if (ids != null) {
                return ids;
            }
        } catch (Exception e) {
            log.warn("ids-by-role failed for role {} in institute {}, using by-role: {}",
                    roleName, instituteId, e.getMessage());
        }
        return getUsersByRole(instituteId, roleName).stream().map(User::getId).toList();
    }

    /**
     * Server-side paginated user search by role + name, scoped to an institute. Used by chat
     * people-search so we never pull the whole institute into memory. The auth endpoint is
     * JWT-authenticated, so the caller's Authorization + clientId headers are forwarded.
     */
    public PagedUserWithRolesResponse searchUsersByRoles(String instituteId, List<String> roleNames,
                                                         String nameQuery, int pageNumber, int pageSize,
                                                         String authHeader, String clientId) {
        try {
            String url = UriComponentsBuilder.fromHttpUrl(authServiceBaseUrl + "/auth-service/v1/user-roles/users-of-status")
                    .queryParam("instituteId", instituteId)
                    .queryParam("pageNumber", pageNumber)
                    .queryParam("pageSize", pageSize)
                    .toUriString();

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            if (StringUtils.hasText(authHeader)) {
                headers.set(HttpHeaders.AUTHORIZATION, authHeader);
            }
            if (StringUtils.hasText(clientId)) {
                headers.set("clientId", clientId);
            }
            // The listing is for staff; chat asks for learners too, after applying the chat rules.
            sign(headers);

            Map<String, Object> body = new HashMap<>();
            if (roleNames != null && !roleNames.isEmpty()) {
                body.put("roles", roleNames);
            }
            body.put("status", List.of("ACTIVE"));
            if (StringUtils.hasText(nameQuery)) {
                body.put("name", nameQuery.trim());
            }

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);
            ResponseEntity<PagedUserWithRolesResponse> response = restTemplate.exchange(
                    url, HttpMethod.POST, entity, PagedUserWithRolesResponse.class);
            return response.getBody();

        } catch (Exception e) {
            log.error("Error searching users by roles for institute {}: {}", instituteId, e.getMessage());
            return null;
        }
    }

    /**
     * Get users by list of IDs in batches - with caching and retry
     */
    @Retryable(value = {RestClientException.class}, maxAttempts = 3, backoff = @Backoff(delay = 1000))
    public List<User> getUsersByIds(List<String> userIds) {
        log.debug("Calling auth service to get {} users by IDs", userIds != null ? userIds.size() : 0);
        
        if (userIds == null || userIds.isEmpty()) {
            return new ArrayList<>();
        }
        
        try {
            String url = authServiceBaseUrl + "/auth-service/v1/users/by-ids";
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            sign(headers);
            
            // Use proper DTO for type safety and reliable serialization
            UsersByIdsRequest requestBody = new UsersByIdsRequest(userIds);
            HttpEntity<UsersByIdsRequest> entity = new HttpEntity<>(requestBody, headers);

            ResponseEntity<List<User>> response = restTemplate.exchange(
                    url,
                    HttpMethod.POST,
                    entity,
                    new ParameterizedTypeReference<List<User>>() {}
            );

            List<User> users = response.getBody();
            if (users == null) {
                users = new ArrayList<>();
            }
            
            log.debug("Found {} users out of {} requested IDs", users.size(), userIds.size());
            return users;
            
        } catch (Exception e) {
            log.error("Error calling auth service for users by IDs", e);
            return new ArrayList<>(); // Return empty list on error
        }
    }

    /**
     * Get users by IDs in batches to avoid large payloads
     */
    public List<User> getUsersByIdsInBatches(List<String> userIds, int batchSize) {
        if (userIds == null || userIds.isEmpty()) {
            return new ArrayList<>();
        }
        
        List<User> allUsers = new ArrayList<>();
        
        // Process in batches
        for (int i = 0; i < userIds.size(); i += batchSize) {
            int endIndex = Math.min(i + batchSize, userIds.size());
            List<String> batch = userIds.subList(i, endIndex);
            
            log.debug("Processing batch {}-{} of {} user IDs", i + 1, endIndex, userIds.size());
            List<User> batchUsers = getUsersByIds(batch);
            allUsers.addAll(batchUsers);
        }
        
        log.debug("Retrieved {} users total from {} batches", allUsers.size(),
                (userIds.size() + batchSize - 1) / batchSize);

        return allUsers;
    }

    /**
     * Get login credentials (username/password) for users by IDs.
     * Used to resolve {{password}} placeholders in announcement emails.
     *
     * NOTE: the target route contains "internal", so it is gated by InternalAuthFilter
     * (requires clientName + HMAC Signature headers). A plain RestTemplate call returns
     * 401 here — we MUST go through InternalClientUtils.makeHmacRequest.
     */
    @Retryable(value = {RestClientException.class}, maxAttempts = 3, backoff = @Backoff(delay = 1000))
    public List<UserCredentials> getUsersCredentials(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return new ArrayList<>();
        }

        try {
            String route = "/auth-service/v1/user/internal/users-credential";
            String requestBodyJson = objectMapper.writeValueAsString(userIds);

            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                    clientName,
                    HttpMethod.POST.name(),
                    authServiceBaseUrl,
                    route,
                    requestBodyJson
            );

            if (response.getBody() == null) {
                return new ArrayList<>();
            }

            List<UserCredentials> credentials = objectMapper.readValue(
                    response.getBody(), new TypeReference<List<UserCredentials>>() {});

            log.debug("Found credentials for {} users out of {} requested IDs", credentials.size(), userIds.size());
            return credentials;

        } catch (Exception e) {
            log.error("Error calling auth service for user credentials", e);
            return new ArrayList<>();
        }
    }

    /**
     * The logins of {@code userIds} that {@code viewerUserId} may see, for a mail that goes out in
     * that person's name. Someone who is missing from the answer is not to be sent a login. Unlike
     * {@link #getUsersCredentials}, a call that failed is thrown, so it is never taken for an answer.
     */
    @Retryable(value = {RestClientException.class}, maxAttempts = 3, backoff = @Backoff(delay = 1000))
    public List<UserCredentials> getUsersCredentialsForViewer(List<String> userIds, String viewerUserId) {
        if (userIds == null || userIds.isEmpty() || !StringUtils.hasText(viewerUserId)) {
            return List.of();
        }
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequestWithEncodedRoute(
                    clientName,
                    HttpMethod.POST.name(),
                    authServiceBaseUrl,
                    "/auth-service/v1/user/internal/users-credential/for-viewer?viewerUserId="
                            + URLEncoder.encode(viewerUserId, StandardCharsets.UTF_8),
                    objectMapper.writeValueAsString(userIds));
            if (response.getBody() == null) {
                throw new IllegalStateException("auth-service gave no answer for the logins");
            }
            return objectMapper.readValue(response.getBody(), new TypeReference<List<UserCredentials>>() {});
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("The answer of auth-service for the logins could not be read", e);
        }
    }

    /**
     * Get user by email address - for resolving email exclusions to user IDs
     */
    @Retryable(value = {RestClientException.class}, maxAttempts = 3, backoff = @Backoff(delay = 1000))
    public User getUserByEmail(String email) {
        log.debug("Calling auth service to get user by email: {}", email);
        
        if (email == null || email.trim().isEmpty()) {
            return null;
        }
        
        try {
            // The signed internal lookup: the open by-email route may answer every address the
            // same way (auth-service security.auth.uniform-responses).
            String route = "/auth-service/internal/user/by-email?email="
                    + URLEncoder.encode(email.trim(), StandardCharsets.UTF_8);
            ResponseEntity<String> response = internalClientUtils.makeHmacRequestWithEncodedRoute(
                    clientName, HttpMethod.GET.name(), authServiceBaseUrl, route, null);

            if (response.getBody() == null) {
                return null;
            }
            Map<String, Object> userData = objectMapper.readValue(
                    response.getBody(), new TypeReference<Map<String, Object>>() {});
            
            // Convert Map to User object
            User user = new User();
            user.setId((String) userData.get("id"));
            user.setEmail((String) userData.get("email"));
            user.setFullName((String) userData.get("full_name"));
            user.setMobileNumber((String) userData.get("mobile_number"));
            
            if (user.getId() != null) {
                log.debug("Found user with email: {} -> user ID: {}", email, user.getId());
                return user;
            } else {
                log.debug("No user found with email: {}", email);
                return null;
            }
            
        } catch (Exception e) {
            log.error("Error calling auth service for user by email: {}", email, e);
            return null; // Return null on error
        }
    }

    /**
     * Resolve a user by username (case-insensitive). Returns null when unavailable.
     */
    @Retryable(value = {RestClientException.class}, maxAttempts = 3, backoff = @Backoff(delay = 1000))
    public User getUserByUsername(String username, String instituteId) {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(instituteId)) {
            return null;
        }

        String trimmedUsername = username.trim();
        String trimmedInstituteId = instituteId.trim();

        String[] portals = {"ADMIN", "LEARNER"};
        for (String portal : portals) {
            try {
                String url = UriComponentsBuilder
                        .fromHttpUrl(authServiceBaseUrl + "/auth-service/open/user-details/by-username")
                        .queryParam("username", trimmedUsername)
                        .queryParam("portal", portal)
                        .queryParam("instituteId", trimmedInstituteId)
                        .toUriString();

                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                sign(headers);
                HttpEntity<String> entity = new HttpEntity<>(headers);

                ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                        url,
                        HttpMethod.GET,
                        entity,
                        new ParameterizedTypeReference<Map<String, Object>>() {}
                );

                Map<String, Object> userData = response.getBody();
                if (userData == null || userData.get("id") == null) {
                    continue;
                }

                User user = new User();
                user.setId((String) userData.get("id"));
                user.setUsername((String) userData.get("username"));
                user.setEmail((String) userData.get("email"));
                user.setMobileNumber((String) userData.get("mobile_number"));

                log.debug("Resolved username {} for institute {} using portal {} -> user ID {}",
                        trimmedUsername, trimmedInstituteId, portal, user.getId());
                return user;

            } catch (HttpClientErrorException.NotFound notFound) {
                log.debug("Username {} not found in portal {} for institute {}", trimmedUsername, portal, trimmedInstituteId);
            } catch (RestClientException e) {
                log.warn("Error resolving username {} in portal {} for institute {}: {}",
                        trimmedUsername, portal, trimmedInstituteId, e.getMessage());
            }
        }

        log.warn("Unable to resolve user for username {} in institute {}", trimmedUsername, trimmedInstituteId);
        return null;
    }
}
