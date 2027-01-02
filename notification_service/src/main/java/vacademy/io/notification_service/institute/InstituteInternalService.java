package vacademy.io.notification_service.institute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.Map;

@Slf4j
@Service
public class InstituteInternalService {

    @Autowired
    private InternalClientUtils internalClientUtils;

    @Value("${spring.application.name}")
    private String clientName;

    @Value("${admin.core.service.baseurl}")
    private String adminCoreServerBaseUrl;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Raw institute JSON for the send path, kept for 10 seconds per pod.
     * Every email used to call admin-core twice (sender config + theme or policy), so a
     * slow admin-core made every email slow. A bulk batch sends many mails per second for
     * one institute, so even 10 seconds removes almost all of those calls, while a change
     * to sender, SMTP login, daily cap or send hour still applies within 10 seconds.
     * Only successful bodies are kept, never a failure, and the raw JSON is cached (not
     * the DTO) so a caller that changes its copy cannot change what the next caller reads.
     */
    private final Cache<String, String> sendPathBodies = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(10))
            .maximumSize(1_000)
            .build();

    /**
     * Same as {@link #getInstituteByInstituteId} but may answer from a 10 second cache.
     * Use it only to read settings for sending (sender, theme, name). Code that reads
     * settings in order to change and save them must call the uncached method, or it
     * could save an old copy over a newer change.
     */
    public InstituteInfoDTO getInstituteByInstituteIdCached(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) {
            return getInstituteByInstituteId(instituteId);
        }
        String cached = sendPathBodies.getIfPresent(instituteId);
        if (cached != null) {
            try {
                return new ObjectMapper().readValue(cached, InstituteInfoDTO.class);
            } catch (Exception e) {
                sendPathBodies.invalidate(instituteId);
            }
        }
        return getInstituteByInstituteId(instituteId);
    }

    public void evictCachedInstitute(String instituteId) {
        if (instituteId != null) {
            sendPathBodies.invalidate(instituteId);
        }
    }

    public InstituteInfoDTO getInstituteByInstituteId(String instituteId) {
        try {
            log.info("Fetching institute details for instituteId: {} from admin-core-service", instituteId);
            log.debug("Using clientName: {}, baseUrl: {}", clientName, adminCoreServerBaseUrl);

            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                    clientName,
                    HttpMethod.GET.name(),
                    adminCoreServerBaseUrl,
                    "/admin-core-service/internal/institute/v1/" + instituteId,
                    null);

            log.info("Response status: {}, for instituteId: {}", response.getStatusCode(), instituteId);

            if (response.getBody() == null || response.getBody().isBlank()) {
                log.warn("Empty response body received for instituteId: {}", instituteId);
                return null;
            }

            try {
                ObjectMapper mapper = new ObjectMapper();
                InstituteInfoDTO result = mapper.readValue(response.getBody(), InstituteInfoDTO.class);
                log.info("Successfully parsed institute data for instituteId: {}", instituteId);
                if (instituteId != null && response.getStatusCode().is2xxSuccessful()) {
                    sendPathBodies.put(instituteId, response.getBody());
                }
                return result;
            } catch (Exception e) {
                log.error("Failed to parse institute data for instituteId: {} ({})", instituteId,
                        e.getClass().getSimpleName());
                throw new VacademyException("Failed to parse institute data");
            }
        } catch (org.springframework.web.client.HttpServerErrorException e) {
            log.error("HTTP Server Error from admin-core-service for instituteId: {}. Status: {}",
                    instituteId, e.getStatusCode());
            // Return null to allow the email service to fall back to default settings
            return null;
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            log.error("HTTP Client Error from admin-core-service for instituteId: {}. Status: {}",
                    instituteId, e.getStatusCode());
            // Return null to allow the email service to fall back to default settings
            return null;
        } catch (org.springframework.web.client.ResourceAccessException e) {
            log.error("Failed to connect to admin-core-service for instituteId: {}. Error: {}",
                    instituteId, e.getMessage(), e);
            // Return null to allow the email service to fall back to default settings
            return null;
        } catch (Exception e) {
            log.error("Unexpected error fetching institute for instituteId: {}", instituteId, e);
            // Return null to allow the email service to fall back to default settings
            return null;
        }
    }

    public boolean updateInstituteSettings(String instituteId, String updatedSettings) {
        return updateInstituteSettings(instituteId, updatedSettings, null);
    }

    /**
     * Saves the EMAIL_SETTING part of {@code updatedSettings} (the institute's whole settings JSON) in
     * admin-core, as the signed-in caller when there is a token. The settings hold mail and WhatsApp
     * logins, so only the institute and the outcome are logged.
     */
    public boolean updateInstituteSettings(String instituteId, String updatedSettings, String authToken) {
        try {
            JsonNode data = objectMapper.readTree(updatedSettings).path("setting").path("EMAIL_SETTING").path("data");
            if (data.isMissingNode() || data.isNull()) {
                log.error("Email settings of institute {} not saved: no EMAIL_SETTING data given", instituteId);
                return false;
            }
            String requestBody = objectMapper.writeValueAsString(
                    Map.of("setting_name", "Email Setting", "setting_data", data));
            String route = "/admin-core-service/institute/setting/v1/save-setting?instituteId=" + instituteId
                    + "&settingKey=EMAIL_SETTING";
            ResponseEntity<String> response = authToken != null && !authToken.isBlank()
                    ? makeAuthenticatedRequest(adminCoreServerBaseUrl, route, requestBody, authToken, instituteId)
                    : internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(), adminCoreServerBaseUrl,
                            route, requestBody);
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.error("Email settings of institute {} not saved: admin-core answered {}", instituteId,
                        response.getStatusCode());
                return false;
            }
            evictCachedInstitute(instituteId);
            log.info("Email settings of institute {} saved", instituteId);
            return true;
        } catch (Exception e) {
            log.error("Email settings of institute {} not saved: {}", instituteId, reasonOf(e));
            return false;
        }
    }

    /** The kind of failure, without its message: that can quote the settings that were sent. */
    private static String reasonOf(Exception e) {
        return e instanceof RestClientResponseException answer
                ? "admin-core answered " + answer.getStatusCode() : e.getClass().getSimpleName();
    }

    /**
     * Make authenticated request to admin-core-service
     */
    private ResponseEntity<String> makeAuthenticatedRequest(String baseUrl, String endpoint, String requestBody,
            String authToken, String instituteId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Content-Type", "application/json");
        headers.set("Authorization", "Bearer " + authToken);
        // admin-core resolves the caller's roles for the clientId institute only, and its
        // save-setting checks the caller is staff of instituteId with clientId == instituteId.
        // Without this header the forwarded token resolves to no role and the save is refused.
        headers.set("clientId", instituteId);
        return new RestTemplate().exchange(baseUrl + endpoint, HttpMethod.POST, new HttpEntity<>(requestBody, headers),
                String.class);
    }
}
