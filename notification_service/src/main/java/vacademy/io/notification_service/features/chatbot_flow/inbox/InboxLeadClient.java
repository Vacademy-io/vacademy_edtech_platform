package vacademy.io.notification_service.features.chatbot_flow.inbox;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * Asks admin_core which numbers a lead filter covers, with the signed-in person's own token, so
 * that person's lead visibility is applied there and cannot be widened from here.
 */
@Component
@RequiredArgsConstructor
public class InboxLeadClient {

    static final String ROUTE = "/admin-core-service/v1/inbox-leads/phones";

    private final RestTemplate restTemplate;

    @Value("${admin.core.service.baseurl:http://admin-core-service.vacademy.svc.cluster.local:8072}")
    private String adminCoreServiceBaseUrl;

    /** THROWS when admin_core cannot answer. */
    public InboxLeadPhones byFilter(InboxLeadFilter filter, String instituteId, HttpServletRequest caller) {
        return post(filter.toRequest(instituteId), caller);
    }

    /** Numbers of the leads whose name contains this text. THROWS when admin_core cannot answer. */
    public InboxLeadPhones byName(String name, String instituteId, HttpServletRequest caller) {
        Map<String, Object> body = new HashMap<>();
        body.put("institute_id", instituteId);
        body.put("name", name);
        return post(body, caller);
    }

    private InboxLeadPhones post(Map<String, Object> body, HttpServletRequest caller) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        for (String name : new String[]{HttpHeaders.AUTHORIZATION, "clientId"}) {
            String value = caller.getHeader(name);
            if (value != null) headers.set(name, value);
        }
        InboxLeadPhones answer = restTemplate.postForObject(adminCoreServiceBaseUrl + ROUTE,
                new HttpEntity<>(body, headers), InboxLeadPhones.class);
        if (answer == null || answer.last10s() == null) {
            throw new IllegalStateException("Empty answer from " + ROUTE);
        }
        return answer;
    }
}
