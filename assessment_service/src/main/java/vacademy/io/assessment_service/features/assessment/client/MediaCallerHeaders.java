package vacademy.io.assessment_service.features.assessment.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;

/**
 * Service identity headers for media calls this service makes to media's open
 * {@code /media-service/public/get-public-url} route. Media copies a file that is still only
 * in the private bucket to the public one only for a signed-in or signed internal caller;
 * a server-side caller without these headers counts as anonymous.
 */
@Slf4j
@Component
public class MediaCallerHeaders {

    private final HmacUtils hmacUtils;
    private final String clientName;

    public MediaCallerHeaders(HmacUtils hmacUtils, @Value("${spring.application.name}") String clientName) {
        this.hmacUtils = hmacUtils;
        this.clientName = clientName;
    }

    /** Adds clientName and Signature; leaves the headers unchanged when the key cannot be read. */
    public void sign(HttpHeaders headers) {
        try {
            String key = hmacUtils.retrieveSecretKeyFromDatabase(clientName);
            if (key != null && !key.isBlank()) {
                headers.set("clientName", clientName);
                headers.set("Signature", key);
            }
        } catch (Exception e) {
            log.warn("Media caller headers unavailable: {}", e.getMessage());
        }
    }

    /** Null-safe: callers built by hand in tests have no headers bean. */
    public static void sign(MediaCallerHeaders signer, HttpHeaders headers) {
        if (signer != null) {
            signer.sign(headers);
        }
    }
}
